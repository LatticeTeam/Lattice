package cn.kycraft.lattice.content.line;

import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SplittableRandom;
import java.util.UUID;

/**
 * One channel on a resolved centreline. Use on the owning game thread. Server views expire
 * when the path is replaced. Client views read the current watched values and are read-only.
 * All distances are in blocks from end A.
 */
public final class LineSamples {
    private final LineSampleStore store;
    private final LineNetwork network;
    private final UUID line;
    private final LineData type;
    private final LinePath path;
    private final List<Part> parts;

    LineSamples(LineSampleStore store, LineNetwork network, UUID line, LineData type, LinePath path) {
        this.store = store;
        this.network = network;
        this.line = line;
        this.type = type;
        this.path = path;
        var built = new ArrayList<Part>();
        var visits = new HashMap<Long, Integer>();
        if (type.count > 0) {
            for (var range : path.chunkIntervals())
                built.add(new Part(range.chunk(), visits, range.from(), range.to(), type.count, 0));
        } else {
            int count = type.cells(path.length());
            int first = 0;
            // Search only at chunk crossings. A finer resolution costs no per-cell setup.
            for (var range : path.chunkIntervals()) {
                int next = first, high = count;
                while (next < high) {
                    int mid = (next + high) >>> 1;
                    if (middle(mid) < range.to()) next = mid + 1;
                    else high = mid;
                }
                if (next < count && middle(next) == range.to()) {
                    Vec3 point = path.at(range.to());
                    if (ChunkPos.asLong(Grid.chunk(point.x), Grid.chunk(point.z)) == range.chunk()) next++;
                }
                if (next == first) continue;
                double end = next == count ? path.length() : next * type.step;
                built.add(new Part(range.chunk(), visits, first * type.step, end, next - first, first));
                first = next;
            }
        }
        parts = List.copyOf(built);
    }

    private double middle(int cell) {
        double start = cell * type.step;
        return start + (Math.min(path.length(), (cell + 1) * type.step) - start) * .5;
    }

    /** Returns consecutive chunk visits in traversal order. A hidden line has no parts. */
    public List<Part> parts() {
        return parts;
    }

    /** True when every sample in the current view has its channel's default value. */
    public boolean isEmpty() {
        for (var part : parts) if (!part.isEmpty()) return false;
        return true;
    }

    /** Reads the cell containing distance. Shared boundaries belong to the next cell, except at end B. */
    public int get(double distance) {
        var part = parts.get(index(distance));
        return part.get(part.slot(distance));
    }

    /** Reads the cell nearest the world point. Ties use the first projection along the line. */
    public int get(Vec3 point) {
        return get(path.project(point));
    }

    /** Writes an in-range value at the given distance on the server. */
    public void set(double distance, int value) {
        var part = parts.get(index(distance));
        part.set(part.slot(distance), value);
    }

    /** Projects a world point to the closest cell and writes its value on the server. */
    public void set(Vec3 point, int value) {
        set(path.project(point), value);
    }

    private int index(double distance) {
        if (!(distance >= 0 && distance <= path.length()) || parts.isEmpty())
            throw new IllegalArgumentException("No sample at " + distance);
        int low = 0, high = parts.size() - 1;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (parts.get(mid).end <= distance) low = mid + 1;
            else high = mid;
        }
        return low;
    }

    /** Receives a local slot index without allocating an object for each sample. */
    @FunctionalInterface
    public interface Visitor {
        /** Reads or edits a sample on the owning thread. Keep the geometry unchanged during traversal. */
        void visit(Part part, int slot);
    }

    /** Visits the cells containing either endpoint and all intervening cells, in travel order. */
    public void visit(double from, double to, Visitor visitor) {
        int first = index(from), last = index(to), direction = from <= to ? 1 : -1;
        for (int i = first; ; i += direction) {
            var part = parts.get(i);
            int lo = i == first ? part.slot(from) : direction > 0 ? 0 : part.count - 1;
            int hi = i == last ? part.slot(to) : direction > 0 ? part.count - 1 : 0;
            for (int slot = lo; ; slot += direction) {
                visitor.visit(part, slot);
                if (slot == hi) break;
            }
            if (i == last) break;
        }
    }

    /** A packed group owned by one chunk. Slots are numbered locally from zero. */
    public final class Part {
        final LineSampleStore.Key key;
        final long chunk;
        private final int count, first;
        private final double start, end;

        private Part(long chunk, Map<Long, Integer> visits, double start, double end, int count, int first) {
            this.chunk = chunk;
            this.key = new LineSampleStore.Key(line, type, visits.merge(chunk, 1, Integer::sum) - 1);
            this.start = start;
            this.end = end;
            this.count = count;
            this.first = first;
        }

        /** Identity of the sampled line. */
        public UUID line() { return line; }

        /** Packed X/Z chunk coordinate. */
        public long chunk() { return chunk; }

        /** Zero-based occurrence of this chunk along the sampled path. */
        public int visit() { return key.visit(); }

        /** Number of samples in this group. */
        public int size() { return count; }

        /** Resolved world-space centreline owning these samples. */
        public LinePath path() { return path; }

        /** True while this part belongs to a loaded server chunk. */
        public boolean loaded() { return store.loaded.contains(chunk); }

        private double boundary(int slot) {
            if (slot == count) return end;
            return type.count == 0 ? (first + slot) * type.step : start + slot * ((end - start) / count);
        }

        private int slot(double distance) {
            int lo = 0, hi = count - 1;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (boundary(mid + 1) <= distance) lo = mid + 1;
                else hi = mid;
            }
            return lo;
        }

        /** Arc distance of a fractional position in this slot, e.g. 0.5 for its centre. */
        public double distance(int slot, double fraction) {
            Objects.checkIndex(slot, count);
            if (!(fraction >= 0 && fraction <= 1)) throw new IllegalArgumentException("Fraction outside cell");
            double a = boundary(slot);
            return a + (boundary(slot + 1) - a) * fraction;
        }

        /** Reproducible per-slot stream, shared by clients with the same geometry. */
        public SplittableRandom random(int slot) {
            Objects.checkIndex(slot, count);
            long seed = line.getMostSignificantBits() ^ Long.rotateLeft(line.getLeastSignificantBits(), 23)
                    ^ chunk ^ (0xd1b54a32d192ed03L * visit());
            return new SplittableRandom(seed + 0x9e3779b97f4a7c15L * slot);
        }

        /** True when this part has no allocated value bytes. */
        public boolean isEmpty() {
            checkPath();
            return store.bytes(chunk, key) == null;
        }

        /** Reads an unsigned value or the implicit default. */
        public int get(int slot) {
            checkPath();
            return store.read(this, Objects.checkIndex(slot, count));
        }

        /** Writes one slot, releasing the packed bytes when the last value returns to default. */
        public void set(int slot, int value) {
            writable();
            type.check(value);
            store.write(this, Objects.checkIndex(slot, count), value);
        }

        /** Adds transient flags to this tick's client update. Flags combine by bitwise OR and never persist. */
        public void signal(int flags) {
            writable();
            if (!type.synced) throw new IllegalStateException("Private line channel " + type.id);
            if (flags != 0) store.queue(chunk, key, flags);
        }

        /** Flags pending delivery on the server or received since the last client tick ended. */
        public int flags() {
            checkPath();
            return store.flags(chunk, key);
        }

        private void checkPath() {
            if (network != null && network.path(line) != path) throw new IllegalStateException("Expired sample geometry");
        }

        private void writable() {
            if (network == null) throw new IllegalStateException("Client samples are read-only");
            checkPath();
        }
    }
}
