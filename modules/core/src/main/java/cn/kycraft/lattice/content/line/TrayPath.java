package cn.kycraft.lattice.content.line;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * A reusable centreline for one block compartment. Points are block-local, in blocks.
 * Use the same points for model placement, picking and the server capability. Order
 * describes geometry only and allows pulling from either end.
 */
public record TrayPath(List<Vec3> points) {
    private static final Vec3 CENTRE = new Vec3(.5, .5, .5);

    /** Copies a path with distinct consecutive samples inside the block and endpoints on faces. */
    public TrayPath {
        points = List.copyOf(points);
        if (points.size() < 2) throw new IllegalArgumentException("Missing tray ends");
        Vec3 last = null;
        for (Vec3 point : points) {
            if (!(point.x >= 0 && point.x <= 1 && point.y >= 0 && point.y <= 1
                    && point.z >= 0 && point.z <= 1) || point.equals(last))
                throw new IllegalArgumentException("Invalid tray sample");
            last = point;
        }
        LineBlocks.face(points.getFirst());
        LineBlocks.face(points.getLast());
    }

    /** Joins two different face centres, turning at the block centre for an elbow. */
    public static TrayPath between(Direction from, Direction to) {
        if (from == to) throw new IllegalArgumentException("Coincident tray ends");
        return new TrayPath(from.getOpposite() == to
                ? List.of(end(from), end(to)) : List.of(end(from), CENTRE, end(to)));
    }

    /**
     * One half of a 45-degree rise along a horizontal direction. Place the upper
     * half immediately above the lower one. The two halves share a face centre.
     */
    public static TrayPath slope(Direction rising, boolean upper) {
        if (rising.getAxis().isVertical()) throw new IllegalArgumentException("Expected horizontal rise direction");
        return new TrayPath(upper ? List.of(end(Direction.DOWN), end(rising))
                : List.of(end(rising.getOpposite()), end(Direction.UP)));
    }

    private static Vec3 end(Direction face) {
        return CENTRE.relative(face, .5);
    }

    /** Outward normal at the first sample, using the block routing convention. */
    public Direction entry() {
        return LineBlocks.face(points.getFirst());
    }

    /** Outward normal at the last sample, using the block routing convention. */
    public Direction exit() {
        return LineBlocks.face(points.getLast());
    }

    /**
     * Bounds equal parts of each edge in route order, expanding each side by the supplied
     * nonnegative X, Y and Z margins in blocks. Local boxes may extend beyond the cell.
     * Cache the result per shape for stepped collision or picking. Subdivision leaves
     * the material path unchanged.
     */
    public List<AABB> boxes(int partsPerEdge, Vec3 margins) {
        if (partsPerEdge < 1 || !(margins.x >= 0 && margins.y >= 0 && margins.z >= 0 && Double.isFinite(margins.lengthSqr())))
            throw new IllegalArgumentException("Invalid tray subdivision or margin");
        var boxes = new ArrayList<AABB>();
        for (int edge = 1; edge < points.size(); edge++) {
            var start = points.get(edge - 1);
            var end = points.get(edge);
            var a = start;
            for (int i = 0; i < partsPerEdge; i++) {
                var b = start.lerp(end, (i + 1d) / partsPerEdge);
                boxes.add(new AABB(a, b).inflate(margins.x, margins.y, margins.z));
                a = b;
            }
        }
        return List.copyOf(boxes);
    }

    /** Creates a world-space capability template for the given channel, capacity and radius in blocks. */
    public Line template(BlockPos pos, ResourceLocation channel, int slots, double radius) {
        return LineBlocks.template(pos, channel, slots, radius, points.toArray(Vec3[]::new));
    }
}
