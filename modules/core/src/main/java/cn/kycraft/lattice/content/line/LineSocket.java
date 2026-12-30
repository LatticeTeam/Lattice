package cn.kycraft.lattice.content.line;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.Objects;

/**
 * A device receptacle. The point is the seated plug's origin in world blocks and the
 * normal points out of the panel. Its fitting ID names the mechanical family accepted
 * by the socket. The host defines contact assignments and electrical behaviour.
 */
public record LineSocket(Line.Port port, ResourceLocation fitting, Vec3 point, Vec3 normal) {
    /** Requires a named device port, a finite position and a nonzero outward direction. */
    public LineSocket {
        Objects.requireNonNull(fitting);
        if (port.name().isBlank() || !Double.isFinite(point.lengthSqr())
                || !Double.isFinite(normal.lengthSqr()) || normal.lengthSqr() < 1e-8)
            throw new IllegalArgumentException("Invalid line socket");
        normal = normal.normalize();
    }

    long section() {
        return SectionPos.asLong(BlockPos.containing(point));
    }
}
