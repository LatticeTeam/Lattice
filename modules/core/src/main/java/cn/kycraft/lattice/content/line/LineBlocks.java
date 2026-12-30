package cn.kycraft.lattice.content.line;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.BlockCapability;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Server-thread integration for trays whose state describes one or more independent routes. */
public final class LineBlocks {
    private LineBlocks() {}

    /**
     * Providers return a template for the requested compartment or null. Its type identifies
     * the compartment. Supply one world-space run between block faces and a positive slot
     * count. Templates need no block entity. The network assigns identity to a continuous run.
     */
    public static final BlockCapability<Line, ResourceLocation> CAPABILITY =
            BlockCapability.create(LineRouting.type("block_line"), Line.class, ResourceLocation.class);

    private static final ResourceLocation SHAPE = LineRouting.type("block_run");

    /** Makes a block template from local coordinates in the unit cube, e.g. two opposite face centres. */
    public static Line template(BlockPos pos, ResourceLocation channel, int slots, double radius, Vec3... local) {
        Vec3 offset = Vec3.atLowerCornerOf(pos);
        var points = new ArrayList<Vec3>();
        for (Vec3 point : local) {
            if (point.x < 0 || point.x > 1 || point.y < 0 || point.y > 1 || point.z < 0 || point.z > 1)
                throw new IllegalArgumentException("Route outside block");
            points.add(point.add(offset));
        }
        return Line.create(channel, radius, List.of(new Section.Run(SHAPE, points))).withSlots(slots);
    }

    /** Finds a captured compartment from the saved spatial index, including in unloaded chunks. */
    public static Optional<Line> find(LineNetwork net, BlockPos pos, ResourceLocation channel) {
        for (var segment : net.nearby(Vec3.atCenterOf(pos), .5)) {
            Line line = net.line(segment.id());
            if (line.type().equals(channel) && line.route().size() == 1
                    && line.route().getFirst() instanceof Section.Run run && run.shape().equals(SHAPE)
                    && interior(segment, pos) != null) return Optional.of(line);
        }
        return Optional.empty();
    }

    /**
     * Captures adjacent loaded blocks with matching openings and capacity, or reuses the
     * existing run. Straight sections share two samples. Call on initial access or placement.
     */
    public static Line install(ServerLevel level, BlockPos pos, ResourceLocation channel) {
        var net = LineNetwork.get(level);
        var existing = find(net, pos, channel);
        if (existing.isPresent()) return existing.get();
        var first = read(level, pos, channel);
        if (first == null) throw new IllegalArgumentException("No loaded line at " + pos);
        var points = new ArrayDeque<>(samples(first, channel));
        var visited = new HashSet<BlockPos>();
        visited.add(pos.immutable());
        Line.Port left = extend(level, net, pos, first, points, visited, true);
        Line.Port right = extend(level, net, pos, first, points, visited, false);

        var compact = new ArrayList<Vec3>();
        for (Vec3 p : points) {
            if (compact.size() >= 2) {
                var a = compact.get(compact.size() - 2);
                var b = compact.getLast();
                var u = b.subtract(a);
                var v = p.subtract(b);
                if (u.dot(v) > 0 && u.cross(v).lengthSqr() == 0) compact.removeLast();
            }
            compact.add(p);
        }
        Line line = Line.create(channel, first.radius(), List.of(new Section.Run(SHAPE, compact)))
                .withSlots(first.slots()).withData(first.data()).labelled(first.label());
        net.install(line);
        if (left != null) net.connect(line.a().port(), left);
        if (right != null) net.connect(line.b().port(), right);
        return line;
    }

    /**
     * Resolves a parallel strand in one straight compartment. The supplied world-space
     * points must lie on the same translated segment within its outer radius. Slot
     * occupancy is checked when the caller installs the line.
     */
    public static Section.Pass pass(LineNetwork net, BlockPos pos, ResourceLocation channel, int slot, Vec3 a, Vec3 b) {
        var line = find(net, pos, channel).orElseThrow(() -> new IllegalStateException("Missing compartment"));
        var path = net.path(line.id());
        for (var edge : net.nearby(Vec3.atCenterOf(pos), .5)) {
            if (!edge.id().equals(line.id()) || interior(edge, pos) == null) continue;
            double start = edge.project(a), end = edge.project(b);
            if (start == end) continue;
            var offset = a.subtract(path.at(start));
            if (offset.length() <= line.radius() && b.distanceToSqr(path.at(end).add(offset)) < 1e-16)
                return new Section.Pass(line.id(), start, end, slot, offset);
        }
        throw new IllegalArgumentException("No parallel path through compartment");
    }

    private static List<Vec3> samples(Line line, ResourceLocation channel) {
        if (!line.type().equals(channel) || line.slots() == 0 || line.route().size() != 1
                || !(line.route().getFirst() instanceof Section.Run run))
            throw new IllegalArgumentException("Expected one through route with capacity");
        return run.points();
    }

    private static Line read(ServerLevel level, BlockPos pos, ResourceLocation channel) {
        return level.hasChunkAt(pos) ? level.getCapability(CAPABILITY, pos, channel) : null;
    }

    private static Line.Port extend(ServerLevel level, LineNetwork net, BlockPos pos, Line spec,
                                    ArrayDeque<Vec3> points, Set<BlockPos> visited, boolean left) {
        while (true) {
            Vec3 opening = left ? points.getFirst() : points.getLast();
            pos = pos.relative(face(opening.subtract(Vec3.atLowerCornerOf(pos))));
            if (!visited.add(pos)) return null;
            var existing = find(net, pos, spec.type());
            if (existing.isPresent()) {
                var other = existing.get();
                var samples = net.path(other.id()).points();
                var port = opening.equals(samples.getFirst()) ? other.a().port()
                        : opening.equals(samples.getLast()) ? other.b().port() : null;
                return port != null && net.mate(port).isEmpty() ? port : null;
            }
            var next = read(level, pos, spec.type());
            if (next == null || next.slots() != spec.slots() || next.radius() != spec.radius()
                    || !next.data().equals(spec.data()) || !next.label().equals(spec.label())) return null;
            var part = samples(next, spec.type());
            if (opening.equals(part.getLast())) part = part.reversed();
            if (!opening.equals(part.getFirst())) return null;
            for (int i = 1; i < part.size(); i++) {
                if (left) points.addFirst(part.get(i));
                else points.addLast(part.get(i));
            }
        }
    }

    static Direction face(Vec3 point) {
        if (point.x == 0) return Direction.WEST;
        if (point.x == 1) return Direction.EAST;
        if (point.y == 0) return Direction.DOWN;
        if (point.y == 1) return Direction.UP;
        if (point.z == 0) return Direction.NORTH;
        if (point.z == 1) return Direction.SOUTH;
        throw new IllegalArgumentException("A compartment must terminate on block faces");
    }

    /**
     * Called by the host on actual removal or geometry replacement, never on chunk unload.
     * Releases only the removed block's portion. Occupants keep their length and connections.
     */
    public static void remove(ServerLevel level, BlockPos pos, ResourceLocation channel) {
        var net = LineNetwork.get(level);
        var found = find(net, pos, channel);
        if (found.isEmpty()) return;
        Line line = found.get();
        double from = Double.POSITIVE_INFINITY, to = 0;
        for (var edge : net.nearby(Vec3.atCenterOf(pos), .5)) {
            if (!edge.id().equals(line.id())) continue;
            var interval = interior(edge, pos);
            if (interval == null) continue;
            from = Math.min(from, interval[0]);
            to = Math.max(to, interval[1]);
        }
        net.removeSpan(line, from, to);
    }

    // Ignore a neighbour that merely touches the face of this block.
    private static double[] interior(LineNetwork.Segment edge, BlockPos pos) {
        double lo = 0, hi = 1;
        for (var axis : Direction.Axis.values()) {
            double start = edge.a().get(axis);
            double delta = edge.b().get(axis) - start;
            int min = pos.get(axis);
            if (delta == 0) {
                if (start <= min || start >= min + 1) return null;
                continue;
            }
            double p = (min - start) / delta, q = (min + 1 - start) / delta;
            lo = Math.max(lo, Math.min(p, q));
            hi = Math.min(hi, Math.max(p, q));
            if (lo >= hi) return null;
        }
        double length = edge.a().distanceTo(edge.b());
        return new double[] {edge.distance() + lo * length, edge.distance() + hi * length};
    }
}
