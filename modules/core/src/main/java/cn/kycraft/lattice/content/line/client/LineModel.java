package cn.kycraft.lattice.content.line.client;

import net.minecraft.world.phys.Vec3;

/**
 * Shared unit geometry for line backends. Coordinates span [0,1] on each axis,
 * with Z pointing along the cable. Each face contains four counterclockwise vertices.
 */
public enum LineModel {
    /** Solid unit box for sockets, plugs and other hardware. */
    BOX(4),
    /** Octagonal jacket with its centre at (0.5, 0.5) and two closed ends. */
    TUBE(8);

    private final float[] vertices;
    private int cursor;

    LineModel(int sides) {
        vertices = new float[24 * (2 * sides - 2)];
        var ring = new Vec3[sides];
        for (int i = 0; i < sides; i++) {
            double angle = (i + (sides == 4 ? .5 : 0)) * 2 * Math.PI / sides;
            double r = sides == 4 ? Math.sqrt(.5) : .5;
            ring[i] = new Vec3(.5 + r * Math.cos(angle), .5 + r * Math.sin(angle), 0);
        }
        for (int i = 0; i < sides; i++) {
            var a = ring[i];
            var b = ring[(i + 1) % sides];
            face(a, b, b.add(0, 0, 1), a.add(0, 0, 1));
        }
        // Each pair of consecutive cap triangles forms one quad.
        for (int i = 1; i < sides - 1; i += 2) {
            face(ring[0], ring[i + 2], ring[i + 1], ring[i]);
            face(ring[0].add(0, 0, 1), ring[i].add(0, 0, 1),
                    ring[i + 1].add(0, 0, 1), ring[i + 2].add(0, 0, 1));
        }
    }

    private void face(Vec3 a, Vec3 b, Vec3 c, Vec3 d) {
        Vec3 n = b.subtract(a).cross(c.subtract(a)).normalize();
        for (Vec3 p : new Vec3[]{a, b, c, d}) {
            vertices[cursor++] = (float) p.x;
            vertices[cursor++] = (float) p.y;
            vertices[cursor++] = (float) p.z;
            vertices[cursor++] = (float) n.x;
            vertices[cursor++] = (float) n.y;
            vertices[cursor++] = (float) n.z;
        }
    }

    /** Number of vertices in quad order. */
    public int vertexCount() {
        return vertices.length / 6;
    }

    /** Reads one of x, y, z, nx, ny, nz at component index 0 through 5. */
    public float component(int vertex, int component) {
        return vertices[vertex * 6 + component];
    }
}
