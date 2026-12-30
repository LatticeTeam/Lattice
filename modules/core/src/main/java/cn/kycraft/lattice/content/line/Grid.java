package cn.kycraft.lattice.content.line;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Visits non-empty intervals of an XZ segment, including vertical segments. */
final class Grid {
    @FunctionalInterface
    interface Visitor {
        void visit(double from, double to);
    }

    static void walk(Vec3 start, Vec3 end, int size, Visitor visitor) {
        checkPoint(start);
        checkPoint(end);
        double dx = end.x - start.x, dz = end.z - start.z;
        double x = boundary(start.x, dx, size), z = boundary(start.z, dz, size);
        double t = 0;
        while (t < 1) {
            double tx = dx == 0 ? Double.POSITIVE_INFINITY : (x - start.x) / dx;
            double tz = dz == 0 ? Double.POSITIVE_INFINITY : (z - start.z) / dz;
            double next = Math.min(1, Math.min(tx, tz));
            if (next > t) visitor.visit(t, next);
            if (tx <= tz) x += Math.copySign(size, dx);
            if (tz <= tx) z += Math.copySign(size, dz);
            t = next;
        }
    }

    static void checkPoint(Vec3 p) {
        if (!(Math.abs(p.x) <= 30_000_000 && Math.abs(p.z) <= 30_000_000 && Math.abs(p.y) <= 30_000_000))
            throw new IllegalArgumentException("Point outside world bounds: " + p);
    }

    // AABB.clip is for picking block faces and tolerates slightly out-of-face hits.
    // A wire lying on top of a step must be allowed to touch the expanded face.
    static boolean intersects(AABB box, Vec3 a, Vec3 b) {
        return clip(box, a, b, null);
    }

    static boolean clip(AABB box, Vec3 a, Vec3 b, double[] interval) {
        double lo = 0, hi = 1;
        for (int axis = 0; axis < 3; axis++) {
            double min = axis == 0 ? box.minX : axis == 1 ? box.minY : box.minZ;
            double max = axis == 0 ? box.maxX : axis == 1 ? box.maxY : box.maxZ;
            double origin = axis == 0 ? a.x : axis == 1 ? a.y : a.z;
            double delta = (axis == 0 ? b.x : axis == 1 ? b.y : b.z) - origin;
            if (delta == 0) {
                if (origin < min || origin > max) return false;
            } else {
                double t0 = (min - origin) / delta, t1 = (max - origin) / delta;
                lo = Math.max(lo, Math.min(t0, t1));
                hi = Math.min(hi, Math.max(t0, t1));
                if (lo > hi) return false;
            }
        }
        if (interval != null) {
            interval[0] = lo;
            interval[1] = hi;
        }
        return true;
    }

    private static double boundary(double v, double delta, int size) {
        return (delta < 0 ? Math.ceil(v / size) - 1 : Math.floor(v / size) + 1) * size;
    }

    static int chunk(double coordinate) {
        return Mth.floor(coordinate) >> 4;
    }
}
