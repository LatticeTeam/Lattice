package cn.kycraft.lattice.content.cable;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** Placement helpers. All points, clearances and material distances are in world blocks. */
public final class CableRouting {
    private CableRouting() {}

    /** Supplies world-space solid collision boxes for a block. Missing data must be reported to the caller. */
    @FunctionalInterface
    public interface Collision {
        /** Reads the boxes owned by this position. An empty list means known empty space. */
        List<AABB> at(BlockPos position);
    }

    /** Reads real collision shapes on the server thread. Rejects a preview entering unloaded terrain. */
    public static Collision loaded(ServerLevel level) {
        return pos -> {
            if (!level.hasChunkAt(pos)) throw new IllegalStateException("Terrain unavailable at " + pos);
            return level.getBlockState(pos).getCollisionShape(level, pos).toAabbs().stream()
                    .map(box -> box.move(pos)).toList();
        };
    }

    /** Creates a clear straight run, rejecting obstructed segments. */
    public static Section.Run straight(Collision terrain, Vec3 a, Vec3 b, double radius) {
        return exposed(terrain, type("straight"), List.of(a, b), radius);
    }

    /** Conduits may cross solids. The points are the entrance, optional bends and exit. */
    public static Section.Run conduit(Vec3... points) {
        return new Section.Run(type("conduit"), List.of(points));
    }

    /** Offsets a measured terrain profile downwards by the chosen burial depth. */
    public static Section.Run buried(List<Vec3> surface, double depth) {
        if (!(depth > 0)) throw new IllegalArgumentException("Expected a positive depth");
        return new Section.Run(type("buried"), surface.stream().map(p -> p.add(0, -depth, 0)).toList());
    }

    /** Checks the installed centreline against solids. Extensions can submit a custom shape here. */
    public static Section.Run exposed(Collision terrain, ResourceLocation shape, List<Vec3> points, double radius) {
        checkRadius(radius);
        var run = new Section.Run(shape, points);
        for (int i = 1; i < points.size(); i++) {
            Vec3 a = points.get(i - 1), b = points.get(i);
            Grid.walk(a, b, 1, (from, to) -> {
                Vec3 p = a.lerp(b, from), q = a.lerp(b, to);
                var region = new AABB(p, q).inflate(radius);
                // Include a lower block for shapes such as fences that extend above their cell.
                for (int x = Mth.floor(region.minX); x <= Mth.floor(region.maxX); x++)
                    for (int z = Mth.floor(region.minZ); z <= Mth.floor(region.maxZ); z++)
                        for (int y = Mth.floor(region.minY) - 1; y <= Mth.floor(region.maxY); y++) {
                            var pos = new BlockPos(x, y, z);
                            for (var box : terrain.at(pos)) {
                                var bounds = box.inflate(radius - 1e-8);
                                if (Grid.intersects(bounds, a, b))
                                    throw new IllegalArgumentException("Obstructed at " + pos);
                            }
                        }
            });
        }
        return run;
    }

    /**
     * Follows the upper collision surfaces beneath the horizontal projection of the route.
     * Start is a point on the first support. Step limits apply to each successive change
     * in support height. Unsupported gaps and obstructed risers fail the preview.
     */
    public static Section.Run ground(Collision terrain, Vec3 start, double endX, double endZ,
                                     double step, double radius) {
        checkRadius(radius);
        if (!(step >= 0 && Double.isFinite(step))) throw new IllegalArgumentException("Invalid step height");
        return new GroundRoute(terrain, start, new Vec3(endX, start.y, endZ), step, radius).build();
    }

    /**
     * Samples a freely suspended span. Fits the catenary parameter to the installed
     * polyline length, including unequal support heights. Rendering can reuse the samples.
     */
    public static Section.Run suspended(Collision terrain, Vec3 a, Vec3 b, double length, double radius, int segments) {
        double horizontal = Math.hypot(b.x - a.x, b.z - a.z);
        if (segments < 2 || horizontal == 0 || !Double.isFinite(length) || length < a.distanceTo(b))
            throw new IllegalArgumentException("Invalid suspended span");
        if (length == a.distanceTo(b)) return exposed(terrain, type("suspended"), List.of(a, b), radius);
        double lo = 0, hi = 1;
        while (arc(a, b, horizontal, hi, segments, null) < length) {
            hi *= 2;
            if (hi > 512) throw new IllegalArgumentException("Unrepresentable sag");
        }
        for (int i = 0; i < 55; i++) {
            double mid = (lo + hi) / 2;
            if (arc(a, b, horizontal, mid, segments, null) < length) lo = mid;
            else hi = mid;
        }
        List<Vec3> points = new ArrayList<>();
        arc(a, b, horizontal, hi, segments, points);
        return exposed(terrain, type("suspended"), points, radius);
    }

    private static double arc(Vec3 a, Vec3 b, double width, double u, int segments, List<Vec3> output) {
        // u = width / (2 * catenary scale). The second sinh term accounts for unequal supports.
        double slope = (b.y - a.y) * u / (width * Math.sinh(u));
        double shift = Math.copySign(Math.log(Math.abs(slope) + Math.hypot(1, slope)), slope);
        double length = 0;
        Vec3 previous = a;
        if (output != null) output.add(a);
        for (int i = 1; i <= segments; i++) {
            double t = (double) i / segments;
            double y = a.y + width / u * Math.sinh(t * u) * Math.sinh((t - 1) * u + shift);
            Vec3 p = i == segments ? b : new Vec3(Mth.lerp(t, a.x, b.x), y, Mth.lerp(t, a.z, b.z));
            length += p.distanceTo(previous);
            if (output != null) output.add(p);
            previous = p;
        }
        return length;
    }

    private static void checkRadius(double radius) {
        if (!Double.isFinite(radius) || radius < 0) throw new IllegalArgumentException("Invalid cable radius");
    }

    static ResourceLocation type(String name) {
        return ResourceLocation.fromNamespaceAndPath("lattice", name);
    }
}
