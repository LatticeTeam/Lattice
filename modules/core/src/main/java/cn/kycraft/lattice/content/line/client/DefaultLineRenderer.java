package cn.kycraft.lattice.content.line.client;

import cn.kycraft.lattice.content.line.LineView;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.nio.FloatBuffer;
import java.util.List;

/** Builds compact, reusable cable instances on the client thread when the visible route changes. */
public class DefaultLineRenderer {
    private final int colour;

    /** Creates a jacket with an opaque 0xRRGGBB base colour. */
    public DefaultLineRenderer(int colour) {
        this.colour = colour;
    }

    /** Accent used by both the sheath and the default hover legend. */
    public int colour(LineView line) {
        return colour;
    }

    /** Emits the jacket followed by the physical ends and intermediate tags. */
    protected void build(LineView line, Mesh mesh) {
        mesh.tube(line.points(), line.radius(), colour(line));
        for (var mark : line.marks()) fitting(line, mark, mesh);
    }

    /** Uses the registered interface model for fitted ends and taps. Plain tags receive a narrow band. */
    protected void fitting(LineView line, LineView.Mark mark, Mesh mesh) {
        double r = line.radius();
        if (mark.kind() == LineView.Kind.ATTACHMENT) mesh.band(mark, -1.2 * r, 1.2 * r, 1.26 * r, 0xfff1c1);
        LineRenderers.fitting(mark, mesh);
    }

    /** Temporary builder using world coordinates in blocks and opaque RGB colours. */
    public static final class Mesh {
        private final LineInstanceCache.Builder cache;

        Mesh(LineInstanceCache.Builder cache) {
            this.cache = cache;
        }

        /** Emits a cylindrical sleeve between two signed distances along a fitting's direction. */
        public void band(LineView.Mark mark, double from, double to, double radius, int rgb) {
            tube(List.of(mark.point().add(mark.direction().scale(from)),
                    mark.point().add(mark.direction().scale(to))), radius, rgb);
        }

        /** Places a solid oriented box using a corner and three edge vectors in world blocks. */
        public void box(Vec3 corner, Vec3 x, Vec3 y, Vec3 z, int rgb) {
            cache.add(LineModel.BOX, corner, x, y, z, rgb, -1);
        }

        /**
         * Imports a NeoKuayue-style matrix store. Each column-major affine matrix maps
         * a unit model into blocks relative to origin. Supply one raw brightness (0–15)
         * per matrix. The buffer's current position and its contents remain unchanged.
         */
        public void instances(LineModel model, Vec3 origin, FloatBuffer matrices, int[] brightness, int rgb) {
            if (matrices.remaining() != 16L * brightness.length) throw new IllegalArgumentException("Matrix count");
            // NeoKuayue uses heap FloatBuffers. JOML's native fast path expects direct memory.
            var values = new float[16];
            var m = new Matrix4f();
            for (int i = 0; i < brightness.length; i++) {
                matrices.get(matrices.position() + i * 16, values);
                m.set(values);
                int light = brightness[i];
                if (!m.isFinite() || !m.isAffine() || light < 0 || light > 15) throw new IllegalArgumentException("Invalid instance");
                cache.add(model, origin.add(m.m30(), m.m31(), m.m32()),
                        new Vec3(m.m00(), m.m01(), m.m02()), new Vec3(m.m10(), m.m11(), m.m12()),
                        new Vec3(m.m20(), m.m21(), m.m22()), rgb, light << 4 | light << 20);
            }
        }

        /** Merges straight runs, keeping bends and limiting the number of additional light samples on long spans. */
        public void tube(List<Vec3> points, double radius, int rgb) {
            if (points.size() < 2 || radius <= 0) return;
            double length = 0;
            for (int i = 1; i < points.size(); i++) length += points.get(i).distanceTo(points.get(i - 1));
            double spacing = Math.max(4, length / 64);
            Vec3 a = points.getFirst(), b = a;
            boolean bent = false;
            for (int i = 1; i < points.size(); i++) {
                var c = points.get(i);
                var ab = b.subtract(a);
                var bc = c.subtract(b);
                if (bc.lengthSqr() < 1e-16) continue;
                if (ab.lengthSqr() > 0 && (ab.dot(bc) <= 0 ||
                        ab.cross(bc).lengthSqr() > 1e-14 * ab.lengthSqr() * bc.lengthSqr())) {
                    run(a, b, radius, rgb, spacing, bent, true);
                    bent = true;
                    a = b;
                }
                b = c;
            }
            if (!a.equals(b)) run(a, b, radius, rgb, spacing, bent, false);
        }

        private void run(Vec3 a, Vec3 b, double r, int rgb, double spacing, boolean startBend, boolean endBend) {
            Vec3 delta = b.subtract(a);
            Vec3 tangent = delta.scale(1 / delta.length());
            Vec3 right = right(tangent);
            Vec3 up = tangent.cross(right);
            Vec3 base = a.subtract(right.add(up).scale(r));
            int count = (int) Math.ceil(delta.length() / spacing);
            Vec3 step = delta.scale(1d / count);
            // A small overlap closes the outside of a bend without extending either terminal.
            double overlap = Math.min(r, step.length() * .45);
            for (int i = 0; i < count; i++) {
                double before = i == 0 && startBend ? overlap : 0;
                double after = i == count - 1 && endBend ? overlap : 0;
                cache.add(LineModel.TUBE, base.add(step.scale(i)).subtract(tangent.scale(before)),
                        right.scale(2 * r), up.scale(2 * r), step.add(tangent.scale(before + after)), rgb, -1);
            }
        }

        static Vec3 right(Vec3 tangent) {
            return Math.abs(tangent.y) > .9999 ? new Vec3(0, 0, 1).cross(tangent).normalize()
                    : new Vec3(tangent.z, 0, -tangent.x).normalize();
        }
    }
}
