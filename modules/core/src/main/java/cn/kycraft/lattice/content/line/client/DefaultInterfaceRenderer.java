package cn.kycraft.lattice.content.line.client;

import cn.kycraft.lattice.content.line.LineView;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;

/**
 * Reusable mechanical interface renderer for device receptacles and loose or
 * seated plugs. Override the two shapes independently to supply custom models.
 */
public class DefaultInterfaceRenderer {
    private final double width;
    private final double height;
    private final int accent;

    /** Sets the plug shell dimensions in blocks and the RGB of the latch and socket surround. */
    public DefaultInterfaceRenderer(double width, double height, int accent) {
        if (!(width > 0 && height > 0)) throw new IllegalArgumentException("Plug size");
        this.width = width;
        this.height = height;
        this.accent = accent;
    }

    /** Builds a recessed opening and a latch indicator, including for an empty socket. */
    protected void socket(LineView.Mark mark, DefaultLineRenderer.Mesh mesh) {
        box(mesh, mark, 0, 0, -.001, width + .008, height + .008, .004, accent);
        box(mesh, mark, 0, 0, .003, width + .002, height + .002, .001, 0x0d1117);
        box(mesh, mark, 0, height * .5 + .0025, .003, .004, .0016, .001,
                mark.connected() ? 0x80ffbb : 0x535966);
    }

    /** Builds the plug body, exposed nose, latch and strain relief along the end's inward direction. */
    protected void plug(LineView.Mark mark, DefaultLineRenderer.Mesh mesh) {
        double z = mark.connected() ? .002 : .012;
        if (!mark.connected()) box(mesh, mark, 0, 0, 0, width * .8, height * .75, z, 0xdcc789);
        box(mesh, mark, 0, 0, z, width, height, .017, 0xd7e3ea);
        box(mesh, mark, 0, height * .5, z + .004, width * .48, .003, .018, accent);
        box(mesh, mark, 0, 0, z + .017, width * .88, height * .91, .009, accent);
        mesh.band(mark, z + .026, z + .038, Math.min(width, height) * .42, accent);
    }

    /** Clips the finite crosshair ray to the plug housing, including the shoulders outside the cable. */
    protected Optional<Vec3> pick(LineView.Mark mark, Vec3 from, Vec3 to) {
        double reach = from.distanceTo(to) + .04 + width + height;
        if (from.distanceToSqr(mark.point()) > reach * reach) return Optional.empty();
        Vec3 forward = mark.direction();
        Vec3 right = DefaultLineRenderer.Mesh.right(forward);
        Vec3 up = forward.cross(right);
        Vec3 a = from.subtract(mark.point()), b = to.subtract(mark.point());
        var shell = new AABB(-width / 2, -height / 2, 0, width / 2, height / 2, mark.connected() ? .028 : .038);
        return shell.clip(new Vec3(a.dot(right), a.dot(up), a.dot(forward)),
                        new Vec3(b.dot(right), b.dot(up), b.dot(forward)))
                .map(hit -> mark.point().add(right.scale(hit.x)).add(up.scale(hit.y)).add(forward.scale(hit.z)));
    }

    /** Adds a box centred at local X and Y, extending out from local Z. All distances are in blocks. */
    protected static void box(DefaultLineRenderer.Mesh mesh, LineView.Mark mark, double x, double y, double z,
                              double width, double height, double depth, int colour) {
        Vec3 forward = mark.direction();
        Vec3 right = DefaultLineRenderer.Mesh.right(forward);
        Vec3 up = forward.cross(right);
        var corner = mark.point().add(right.scale(x - width * .5)).add(up.scale(y - height * .5)).add(forward.scale(z));
        mesh.box(corner, right.scale(width), up.scale(height), forward.scale(depth), colour);
    }
}
