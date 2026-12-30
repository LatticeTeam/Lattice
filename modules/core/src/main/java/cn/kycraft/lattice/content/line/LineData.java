package cn.kycraft.lattice.content.line;

import net.minecraft.resources.ResourceLocation;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A namespaced channel of unsigned samples along a line. Register the same layout on both
 * sides during common setup. Each network owns its values independently of line revisions.
 */
public final class LineData {
    private static final Map<ResourceLocation, LineData> TYPES = new ConcurrentHashMap<>();
    final ResourceLocation id;
    final int count, bits, initial, period;
    final double step;
    final boolean saved, synced;
    final ResourceLocation tracked;

    private LineData(ResourceLocation id, Builder builder) {
        this.id = Objects.requireNonNull(id);
        count = builder.count;
        step = builder.step;
        bits = builder.bits;
        initial = builder.initial;
        saved = builder.saved;
        synced = builder.synced;
        tracked = builder.tracked;
        period = builder.period;
        check(initial);
    }

    /** Registers one layout per id. Give incompatible layouts new identifiers. */
    public static LineData register(ResourceLocation id, Builder builder) {
        var type = new LineData(id, builder);
        if (TYPES.putIfAbsent(id, type) != null) throw new IllegalArgumentException("Duplicate line channel " + id);
        return type;
    }

    /** Divides every continuous visit to an X/Z chunk into count equal arc intervals. */
    public static Builder packed(int count, int bits) {
        if (count <= 0) throw new IllegalArgumentException("Expected a positive sample count");
        return new Builder(count, 0, bits);
    }

    /**
     * Samples every step blocks from the first end, clipping only the last cell. The chunk
     * containing the cell centre owns its value. At a corner touching a third chunk
     * for zero length, the next continuous visit owns a centre exactly on that corner.
     */
    public static Builder perLength(double step, int bits) {
        if (!(step > 0 && Double.isFinite(step))) throw new IllegalArgumentException("Expected a finite positive step");
        return new Builder(0, step, bits);
    }

    /** Configures a channel before registration. Fields use 1 to 32 bits, with 32 accepting any int. */
    public static final class Builder {
        private final int count, bits;
        private final double step;
        private int initial, period;
        private boolean saved, synced;
        private ResourceLocation tracked;

        private Builder(int count, double step, int bits) {
            if (bits < 1 || bits > 32) throw new IllegalArgumentException("Expected 1 to 32 bits");
            this.count = count;
            this.step = step;
            this.bits = bits;
        }

        /** Sets the implicit value of an unallocated slot. Defaults to zero. */
        public Builder defaultValue(int value) {
            initial = value;
            return this;
        }

        /** Saves non-default samples in dimension storage across server restarts. */
        public Builder persistent() {
            saved = true;
            return this;
        }

        /**
         * Enables chunk snapshots and coalesced updates for watching clients. A single
         * packed chunk visit can hold up to 512 KiB. Larger batches are sent in pages.
         */
        public Builder synchronizedToClient() {
            synced = true;
            return this;
        }

        /**
         * Indexes loaded parts of one line type in staggered time buckets for
         * {@link LineNetwork#forEachDue}. The host supplies time and decides when to run.
         */
        public Builder track(ResourceLocation lineType, int ticks) {
            if (ticks < 1) throw new IllegalArgumentException("Expected a positive update period");
            tracked = Objects.requireNonNull(lineType);
            period = ticks;
            return this;
        }
    }

    /** Creates a read-only client view on a complete centreline in server traversal order. */
    public LineSamples client(UUID line, LinePath path) {
        if (!synced) throw new IllegalStateException("Private line channel " + id);
        return new LineSamples(LineSampleSync.CLIENT, null, line, this, path);
    }

    static LineData resolve(ResourceLocation id) {
        var type = TYPES.get(id);
        if (type == null) throw new IllegalArgumentException("Unregistered line channel " + id);
        return type;
    }

    static boolean enabled() {
        return !TYPES.isEmpty();
    }

    static Iterable<LineData> types() {
        return TYPES.values();
    }

    int cells(double length) {
        double cells = Math.ceil(length / step);
        if (cells > Integer.MAX_VALUE) throw new IllegalArgumentException("Too many samples for " + id);
        int size = (int) cells;
        // For example, 2.1 / 0.3 may round just above the integer boundary.
        return size > 0 && (size - 1) * step >= length ? size - 1 : size;
    }

    void check(int value) {
        if (bits < 32 && value >>> bits != 0) throw new IllegalArgumentException("Value outside " + bits + " bits");
    }
}
