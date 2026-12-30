package cn.kycraft.lattice.content.line;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.BlockCapability;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Objects;

/**
 * A device-selected path from the housing surface to a named socket. Samples are
 * block-local, in blocks. The device owns compatibility, channel selection and bends.
 * The caller saves the resolved material with the line and plugs its end separately.
 */
public record LineEntry(Line.Port socket, List<Vec3> points, Optional<Lane> lane) {
    /** A shared straight section between local samples edge and edge + 1. */
    public record Lane(int edge, ResourceLocation channel, int slot) {
        /** The compartment is installed by the block. Edges and slots are zero-based. */
        public Lane {
            Objects.requireNonNull(channel);
            if (edge < 0 || slot < 0) throw new IllegalArgumentException("Invalid lane");
        }
    }

    /** Uses independent material for all internal sections. */
    public LineEntry(Line.Port socket, List<Vec3> points) {
        this(socket, points, Optional.empty());
    }

    /** Providers return null for an unsupported entry. Query again before committing a placement. */
    public static final BlockCapability<LineEntry, Request> CAPABILITY =
            BlockCapability.create(LineRouting.type("line_entry"), LineEntry.class, Request.class);

    /** Cable type, optional plug family, approached face and local pick point. An empty socket name lets the device choose. */
    public record Request(ResourceLocation cable, Optional<ResourceLocation> fitting, Direction face, Vec3 hit, String socket) {
        /** The host interprets the requested local socket name. */
        public Request {
            Objects.requireNonNull(cable);
            Objects.requireNonNull(fitting);
            Objects.requireNonNull(face);
            Objects.requireNonNull(hit);
            Objects.requireNonNull(socket);
        }
    }

    /** Requires a named socket and a continuous path starting at a block face. */
    public LineEntry {
        if (socket.name().isBlank()) throw new IllegalArgumentException("Expected a named socket");
        points = List.copyOf(points);
        if (points.size() < 2) throw new IllegalArgumentException("Missing socket path");
        if (lane.isPresent() && lane.get().edge >= points.size() - 1)
            throw new IllegalArgumentException("Lane outside entry path");
        LineBlocks.face(points.getFirst());
        Vec3 last = null;
        for (var point : points) {
            if (!(point.x >= 0 && point.x <= 1 && point.y >= 0 && point.y <= 1
                    && point.z >= 0 && point.z <= 1) || point.equals(last))
                throw new IllegalArgumentException("Invalid socket path");
            last = point;
        }
    }

    /** World-space junction between the external span and the device's internal run. */
    public Vec3 entrance(BlockPos pos) {
        return Vec3.atLowerCornerOf(pos).add(points.getFirst());
    }

    /**
     * Resolves local bends and any shared slot against the current installation.
     * Use inward at the destination and outward at the source. No material is reserved
     * until the caller installs the resulting line.
     */
    public List<Section> sections(LineNetwork net, BlockPos pos, boolean inward) {
        var origin = Vec3.atLowerCornerOf(pos);
        var path = (inward ? points : points.reversed()).stream().map(origin::add).toList();
        var shape = LineRouting.type("device");
        if (lane.isEmpty()) return List.of(new Section.Run(shape, path));
        var shared = lane.get();
        int i = inward ? shared.edge : path.size() - 2 - shared.edge;
        var sections = new ArrayList<Section>();
        if (i > 0) sections.add(new Section.Run(shape, path.subList(0, i + 1)));
        sections.add(LineBlocks.pass(net, pos, shared.channel, shared.slot, path.get(i), path.get(i + 1)));
        if (i + 2 < path.size()) sections.add(new Section.Run(shape, path.subList(i + 1, path.size())));
        return List.copyOf(sections);
    }
}
