package cn.kycraft.lattice.content.line;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Optional;

/**
 * Placement of the stock cable-end label in world blocks. The face is fixed to the
 * cable. Horizontal cables carry the flag above the collar and vertical drops to its side.
 * Use the same placement on both sides for drawing and picking.
 */
public record EndFlag(Vec3 mount, Vec3 centre, Vec3 right, Vec3 up) {
    /** Printed face width in blocks. */
    public static final double WIDTH = .036;
    /** Printed face height in blocks. */
    public static final double HEIGHT = .016;
    /** Thickness of the folded strip in blocks. */
    public static final double THICKNESS = .0008;
    /** Material distance from the tip to the collar in blocks. */
    public static final double OFFSET = .062;

    /** Follows the physical path from the selected end, including short bends behind a plug. */
    public static EndFlag at(List<Vec3> points, boolean fromA, double radius) {
        var path = fromA ? points : points.reversed();
        double remaining = OFFSET;
        for (int i = 1; i < path.size(); i++) {
            var a = path.get(i - 1);
            var delta = path.get(i).subtract(a);
            double length = delta.length();
            if (length == 0) continue;
            if (remaining <= length || i == path.size() - 1) {
                var axis = delta.scale(1 / length);
                var mount = a.add(axis.scale(Math.min(remaining, length)));
                if (Math.abs(axis.y) > .75) {
                    var up = axis.y < 0 ? axis.scale(-1) : axis;
                    var right = up.cross(new Vec3(0, 0, 1)).normalize();
                    return new EndFlag(mount, mount.add(right.scale(WIDTH * .5 + radius + .004)), right, up);
                }
                var right = new Vec3(axis.z, 0, -axis.x).normalize();
                var up = axis.cross(right);
                return new EndFlag(mount, mount.add(up.scale(HEIGHT * .5 + radius + .004)), right, up);
            }
            remaining -= length;
        }
        throw new IllegalArgumentException("Missing cable at end flag");
    }

    /** Front normal for the printed face. */
    public Vec3 normal() {
        return right.cross(up);
    }

    /** Clips a finite world-space sight ray against both faces of the tag. */
    public Optional<Vec3> pick(Vec3 eye, Vec3 target) {
        var n = normal();
        var a = eye.subtract(centre);
        var b = target.subtract(centre);
        var face = new AABB(-WIDTH / 2, -HEIGHT / 2, -THICKNESS / 2, WIDTH / 2, HEIGHT / 2, THICKNESS / 2);
        return face.clip(new Vec3(a.dot(right), a.dot(up), a.dot(n)), new Vec3(b.dot(right), b.dot(up), b.dot(n)))
                .map(p -> centre.add(right.scale(p.x)).add(up.scale(p.y)).add(n.scale(p.z)));
    }
}
