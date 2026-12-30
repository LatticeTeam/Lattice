package cn.kycraft.lattice.content.cable;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/** Follows one selected level through a stack of possible supports. */
final class GroundRoute {
    private final CableRouting.Collision terrain;
    private final Vec3 start;
    private final Vec3 end;
    private final double step;
    private final double radius;
    private final List<Vec3> points = new ArrayList<>();
    private double height;
    private double lastTurn;

    GroundRoute(CableRouting.Collision terrain, Vec3 start, Vec3 end, double step, double radius) {
        this.terrain = terrain;
        this.start = start;
        this.end = end;
        this.step = step;
        this.radius = radius;
        this.height = start.y;
    }

    Section.Run build() {
        if (start.equals(end)) throw new IllegalArgumentException("Missing ground direction");
        points.add(start.add(0, radius, 0));
        Grid.walk(start, end, 1, this::column);
        points.add(new Vec3(end.x, height + radius, end.z));
        return CableRouting.exposed(terrain, CableRouting.type("ground"), points, radius);
    }

    private void column(double from, double to) {
        Vec3 mid = start.lerp(end, (from + to) / 2);
        int x = Mth.floor(mid.x), z = Mth.floor(mid.z);
        List<AABB> boxes = new ArrayList<>();
        var boundaries = new TreeMap<Double, Double>();
        Vec3 entry = start.lerp(end, from);
        double dx = end.x - start.x, dz = end.z - start.z;
        double normal = dx != 0 && Math.abs(entry.x - Math.rint(entry.x)) < 1e-8 ? dx : dz;
        boundaries.put(from, Math.abs(normal));
        boundaries.put(to, 0.0);
        for (int y = Mth.floor(height - step) - 2; y <= Mth.floor(height + step) + 1; y++) {
            for (AABB box : terrain.at(new BlockPos(x, y, z))) {
                boxes.add(box);
                // A stair can have multiple top faces inside one block.
                split(boundaries, from, to, start.x, dx, box.minX, box.maxX);
                split(boundaries, from, to, start.z, dz, box.minZ, box.maxZ);
            }
        }
        for (var edge : boundaries.headMap(to).entrySet()) {
            double t = edge.getKey();
            Vec3 sample = start.lerp(end, (t + boundaries.higherKey(t)) / 2);
            double support = Double.NEGATIVE_INFINITY;
            for (var box : boxes) {
                if (sample.x < box.minX || sample.x >= box.maxX || sample.z < box.minZ || sample.z >= box.maxZ)
                    continue;
                if (box.minY <= height + 1e-8 && Math.abs(box.maxY - height) <= step + 1e-8)
                    support = Math.max(support, box.maxY);
            }
            if (!Double.isFinite(support) || t == 0 && Math.abs(support - height) > 1e-8)
                throw new IllegalArgumentException("Missing ground support at " + sample);
            if (support == height) continue;
            double turn = t - Math.copySign(radius / edge.getValue(), support - height);
            if (turn <= lastTurn || turn >= 1) throw new IllegalArgumentException("Insufficient room at " + sample);
            Vec3 corner = start.lerp(end, turn);
            points.add(new Vec3(corner.x, height + radius, corner.z));
            points.add(new Vec3(corner.x, support + radius, corner.z));
            lastTurn = turn;
            height = support;
        }
    }

    private static void split(TreeMap<Double, Double> boundaries, double from, double to,
                              double start, double delta, double min, double max) {
        if (delta == 0) return;
        double a = (min - start) / delta, b = (max - start) / delta;
        if (a > from && a < to) boundaries.put(a, Math.abs(delta));
        if (b > from && b < to) boundaries.put(b, Math.abs(delta));
    }
}
