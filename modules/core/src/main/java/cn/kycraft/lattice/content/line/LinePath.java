package cn.kycraft.lattice.content.line;

import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/** Immutable resolved centreline. Material distances are measured in blocks from the start. */
public final class LinePath {
    private final List<Vec3> points;
    private final double[] offsets;
    private final int[] ends;

    LinePath(List<Section> route, Function<UUID, LinePath> carriers) {
        var vertices = new ArrayList<Vec3>();
        ends = new int[route.size()];
        for (int i = 0; i < route.size(); i++) {
            List<Vec3> part = switch (route.get(i)) {
                case Section.Run run -> run.points();
                case Section.Pass pass -> pass.samples(carriers.apply(pass.carrier()), pass.from(), pass.to());
            };
            if (vertices.isEmpty()) vertices.add(part.getFirst());
            else if (vertices.getLast().distanceToSqr(part.getFirst()) > 1e-16)
                throw new IllegalArgumentException("Gap before section " + i);
            vertices.addAll(part.subList(1, part.size()));
            ends[i] = vertices.size() - 1;
        }
        points = List.copyOf(vertices);
        offsets = new double[points.size()];
        for (int i = 1; i < points.size(); i++) {
            offsets[i] = offsets[i - 1] + points.get(i - 1).distanceTo(points.get(i));
            if (!Double.isFinite(offsets[i]) || offsets[i] <= offsets[i - 1])
                throw new IllegalArgumentException("Unrepresentable segment length");
        }
    }

    /** World-space samples in route order, empty for a hidden connection. */
    public List<Vec3> points() {
        return points;
    }

    /** Installed length, including bends and slack. */
    public double length() {
        return offsets.length == 0 ? 0 : offsets[offsets.length - 1];
    }

    /** Cumulative distance at the vertex with the supplied zero-based index. */
    public double distanceAt(int index) {
        return offsets[index];
    }

    /** Interpolates a material point on this path. A hidden link has no sampleable positions. */
    public Vec3 at(double distance) {
        if (points.isEmpty() || !(distance >= 0 && distance <= length()))
            throw new IllegalArgumentException("Position outside path: " + distance);
        if (distance == 0) return points.getFirst();
        int i = Arrays.binarySearch(offsets, distance);
        if (i >= 0) return points.get(i);
        int b = -i - 1;
        return points.get(b - 1).lerp(points.get(b), (distance - offsets[b - 1]) / (offsets[b] - offsets[b - 1]));
    }

    /** Nearest station in blocks on a visible path. Ties select the first edge from A. */
    public double project(Vec3 point) {
        if (points.isEmpty()) throw new IllegalStateException("Hidden line has no projection");
        double nearest = Double.POSITIVE_INFINITY, station = 0;
        for (int i = 1; i < points.size(); i++) {
            Vec3 a = points.get(i - 1), axis = points.get(i).subtract(a);
            double t = Math.clamp(point.subtract(a).dot(axis) / axis.lengthSqr(), 0, 1);
            double squared = point.distanceToSqr(a.add(axis.scale(t)));
            if (squared < nearest) {
                nearest = squared;
                station = offsets[i - 1] + t * (offsets[i] - offsets[i - 1]);
            }
        }
        return station;
    }

    /** Extracts a directed interval with all intermediate bends. */
    public List<Vec3> slice(double from, double to) {
        if (from == to) throw new IllegalArgumentException("Empty interval");
        double low = Math.min(from, to), high = Math.max(from, to);
        var result = new ArrayList<Vec3>();
        result.add(at(low));
        int i = Arrays.binarySearch(offsets, low == 0 ? 0 : low);
        for (int j = i >= 0 ? i + 1 : -i - 1; j < offsets.length && offsets[j] < high; j++)
            result.add(points.get(j));
        result.add(at(high));
        if (from > to) Collections.reverse(result);
        return List.copyOf(result);
    }

    int sectionAt(double distance) {
        int lo = 0, hi = ends.length - 1;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (offsets[ends[mid]] > distance) hi = mid;
            else lo = mid + 1;
        }
        return lo;
    }

    List<Section> portion(List<Section> route, double from, double to) {
        var result = new ArrayList<Section>();
        double start = 0;
        for (int i = 0; i < route.size(); i++) {
            double end = offsets[ends[i]];
            double lo = Math.max(start, from), hi = Math.min(end, to);
            if (hi > lo) {
                Section section = route.get(i);
                if (lo == start && hi == end) result.add(section);
                else if (section instanceof Section.Pass p) {
                    double sign = Math.signum(p.to() - p.from());
                    result.add(new Section.Pass(p.carrier(), lo == start ? p.from() : p.from() + sign * (lo - start),
                            hi == end ? p.to() : p.from() + sign * (hi - start), p.slot(), p.offset()));
                } else {
                    Section.Run run = (Section.Run) section;
                    result.add(new Section.Run(run.shape(), slice(lo, hi),
                            lo == start ? run.start() : Optional.empty(), hi == end ? run.end() : Optional.empty()));
                }
            }
            start = end;
        }
        return List.copyOf(result);
    }
}
