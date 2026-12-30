package cn.kycraft.lattice.content.line;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction.Axis;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * A physical line crossing a host-defined wall. Centre and clipped rectangular cutout
 * use block-local coordinates in blocks. The unit tangent follows the line from A to B.
 * Coincident lines retain separate identities so a host can group their openings.
 */
public record TrayOpening(UUID line, Vec3 centre, Vec3 tangent, double radius, AABB cutout) {
    /**
     * Finds centreline crossings of a wall's middle plane using the server's spatial index.
     * Supply a wall inside the unit cube, its thickness axis, nonnegative radial clearance
     * in blocks and a selector for the physical lines of interest (excluding the tray).
     * A line touching the plane and turning back or ending there leaves the wall intact.
     * Refresh after material or geometry edits. No chunks are loaded.
     */
    public static List<TrayOpening> scan(LineNetwork network, BlockPos pos, AABB wall, Axis axis,
                                          double clearance, Predicate<Line> include) {
        if (!(clearance >= 0 && Double.isFinite(clearance)))
            throw new IllegalArgumentException("Invalid wall clearance");
        var origin = Vec3.atLowerCornerOf(pos);
        double plane = wall.getCenter().get(axis);
        var result = new ArrayList<TrayOpening>();
        record Vertex(UUID line, double distance) {}
        var joints = new HashMap<Vertex, TrayOpening>();
        for (var edge : network.nearby(Vec3.atCenterOf(pos), .5)) {
            if (!include.test(network.line(edge.id()))) continue;
            var a = edge.a().subtract(origin);
            var b = edge.b().subtract(origin);
            double start = a.get(axis) - plane, end = b.get(axis) - plane;
            if (start == end || start * end > 0) continue;
            var point = start == 0 ? a : end == 0 ? b : a.lerp(b, start / (start - end));
            if (!wall.contains(point)) continue;
            var delta = b.subtract(a);
            var slope = delta.scale(1 / (end - start));
            double depth = (wall.max(axis) - wall.min(axis)) / 2;
            double r = edge.radius() + clearance;
            var extent = new Vec3(extent(slope.x, r, depth), extent(slope.y, r, depth), extent(slope.z, r, depth));
            var bounds = new AABB(point.subtract(extent), point.add(extent)).intersect(wall);
            var hit = new TrayOpening(edge.id(), point, delta.scale(1 / delta.length()), edge.radius(), bounds);
            if (start == 0 || end == 0) {
                // At a sample on the plane, require a second edge continuing to the other side.
                var vertex = new Vertex(edge.id(), start == 0 ? edge.distance() : edge.distance() + delta.length());
                var other = joints.put(vertex, hit);
                if (other == null || other.tangent.get(axis) * hit.tangent.get(axis) <= 0) continue;
                var outgoing = start == 0 ? hit : other;
                hit = new TrayOpening(edge.id(), point, outgoing.tangent, edge.radius(), bounds.minmax(other.cutout));
            }
            result.add(hit);
        }
        return List.copyOf(result);
    }

    // Project the cylinder onto the panel and include its travel across the wall thickness.
    private static double extent(double slope, double radius, double depth) {
        return Math.hypot(1, slope) * radius + Math.abs(slope) * depth;
    }

    /** Subtracts the cutouts from a local wall for collision, picking or model boxes via VoxelShape.toAabbs(). */
    public static VoxelShape perforate(AABB wall, List<TrayOpening> openings) {
        VoxelShape shape = Shapes.create(wall);
        for (var opening : openings)
            shape = Shapes.joinUnoptimized(shape, Shapes.create(opening.cutout), BooleanOp.ONLY_FIRST);
        return shape.optimize();
    }
}
