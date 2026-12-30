package cn.kycraft.lattice.content.cable;

import net.minecraft.resources.ResourceLocation;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Immutable installed cable in one dimension. A route runs from the A ends to the B ends.
 * An empty route is a hidden logical connection. Radius is in blocks. The host owns the
 * specification and the format of each namespaced extension payload.
 */
public record Cable(UUID id, long revision, ResourceLocation type, double radius, List<Core> cores,
                    List<Section> route, List<Attachment> attachments, Map<ResourceLocation, String> data) {
    /** Copies all collections. Core names are unique within this cable. */
    public Cable {
        Objects.requireNonNull(id);
        Objects.requireNonNull(type);
        if (revision < 0 || !Double.isFinite(radius) || radius < 0)
            throw new IllegalArgumentException("Invalid revision or radius");
        cores = List.copyOf(cores);
        route = List.copyOf(route);
        attachments = List.copyOf(attachments);
        data = Map.copyOf(data);
        var names = new HashSet<String>();
        for (var core : cores)
            if (!names.add(core.name())) throw new IllegalArgumentException("Duplicate core " + core.name());
        if (route.isEmpty() && (!attachments.isEmpty() || cores.isEmpty()))
            throw new IllegalArgumentException("A hidden connection needs cores and has no attachment positions");
    }

    /** A device-provided stable terminal identity, independent of coordinates and chunk loading. */
    public record Port(UUID device, String terminal) {
        /** Terminal names are local to one device. */
        public Port {
            Objects.requireNonNull(device);
            if (terminal.isBlank()) throw new IllegalArgumentException("Empty terminal");
        }
    }

    /** A channel's two terminations. Empty means a loose end. */
    public record Core(String name, Optional<Port> a, Optional<Port> b) {
        /** Checks the channel name and both optional endpoints. */
        public Core {
            if (name.isBlank()) throw new IllegalArgumentException("Empty core name");
            Objects.requireNonNull(a);
            Objects.requireNonNull(b);
        }

        /** Creates a terminated channel between two ports. */
        public Core(String name, Port a, Port b) {
            this(name, Optional.of(a), Optional.of(b));
        }
    }

    /** A fitting fixed to the material at a distance in blocks from A. */
    public record Attachment(ResourceLocation type, double distance) {
        /** Distances are checked against the installed path when committing the cable. */
        public Attachment {
            Objects.requireNonNull(type);
            if (!(distance >= 0 && Double.isFinite(distance))) throw new IllegalArgumentException("Invalid distance");
        }
    }

    /** Starts a new cable with an independent identity and no fittings or extra data. */
    public static Cable create(ResourceLocation type, double radius, List<Core> cores, List<Section> route) {
        return new Cable(UUID.randomUUID(), 0, type, radius, cores, route, List.of(), Map.of());
    }

    /** Prepares a revision retaining the cable identity and specification. */
    public Cable edit(List<Core> cores, List<Section> route, List<Attachment> attachments) {
        return new Cable(id, Math.incrementExact(revision), type, radius, cores, route, attachments, data);
    }
}
