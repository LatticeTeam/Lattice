package cn.kycraft.lattice.content.line.client;

import cn.kycraft.lattice.content.line.LineView;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Client-side cylindrical cable renderer. Subclasses can change the jacket, collars
 * and end treatment. Geometry is built on receipt of a changed view, then reused.
 */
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

    /** Draws a light ferrule on each end and a narrow band around each attachment. */
    protected void fitting(LineView line, LineView.Mark mark, Mesh mesh) {
        double r = line.radius();
        if (mark.kind() == LineView.Kind.ATTACHMENT) {
            mesh.band(mark, -1.2 * r, 1.2 * r, 1.26 * r, 0xfff1c1);
        } else {
            mesh.band(mark, 0, 3 * r, 1.4 * r, 0x384251);
            mesh.band(mark, 0, 1.2 * r, 1.55 * r, 0xd6dfe5);
        }
    }

    /** A temporary mesh builder. Points are in world blocks and colours are opaque RGB. */
    public static final class Mesh {
        private static final int SIDES = 8;
        private final List<Quad> quads;

        Mesh(List<Quad> quads) {
            this.quads = quads;
        }

        /** Emits a cylindrical sleeve between two signed distances along a fitting's direction. */
        public void band(LineView.Mark mark, double from, double to, double radius, int rgb) {
            tube(List.of(mark.point().add(mark.direction().scale(from)),
                    mark.point().add(mark.direction().scale(to))), radius, rgb);
        }

        /** Builds a continuous tube with shared rings at bends and closed end faces. */
        public void tube(List<Vec3> points, double radius, int rgb) {
            if (points.size() < 2 || radius <= 0) return;
            Vec3 u = new Vec3(0, 1, 0);
            Vec3[] last = null;
            for (int i = 0; i < points.size(); i++) {
                Vec3 p = points.get(i);
                var in = i == 0 ? Vec3.ZERO : p.subtract(points.get(i - 1)).normalize();
                var out = i + 1 == points.size() ? Vec3.ZERO : points.get(i + 1).subtract(p).normalize();
                Vec3 tangent = in.add(out).normalize();
                if (tangent.lengthSqr() == 0) tangent = in;
                if (Math.abs(tangent.dot(u)) > .999)
                    u = Math.abs(tangent.x) < .9 ? new Vec3(1, 0, 0) : new Vec3(0, 0, 1);
                Vec3 v = tangent.cross(u).normalize();
                u = v.cross(tangent).normalize();
                Vec3[] ring = new Vec3[SIDES];
                for (int j = 0; j < SIDES; j++) {
                    double angle = Math.PI * 2 * j / SIDES;
                    ring[j] = p.add(u.scale(radius * Math.cos(angle))).add(v.scale(radius * Math.sin(angle)));
                }
                for (int j = 0; j < SIDES; j++) {
                    int k = (j + 1) % SIDES;
                    if (last == null) quad(p, ring[k], ring[j], p, rgb);
                    else quad(last[j], last[k], ring[k], ring[j], rgb);
                    if (i + 1 == points.size()) quad(p, ring[j], ring[k], p, rgb);
                }
                last = ring;
            }
        }

        /** Adds a counter-clockwise, directionally shaded face. */
        public void quad(Vec3 a, Vec3 b, Vec3 c, Vec3 d, int rgb) {
            Vec3 normal = b.subtract(a).cross(c.subtract(a)).normalize();
            double light = .78 + .21 * normal.y + .09 * normal.x - .08 * normal.z;
            int colour = 0xff000000 | shade(rgb >> 16, light) << 16 | shade(rgb >> 8, light) << 8 | shade(rgb, light);
            quads.add(new Quad(a, b, c, d, colour));
        }

        private static int shade(int component, double light) {
            return Math.min(255, (int) ((component & 255) * light));
        }
    }

    record Quad(Vec3 a, Vec3 b, Vec3 c, Vec3 d, int colour) {}
}
