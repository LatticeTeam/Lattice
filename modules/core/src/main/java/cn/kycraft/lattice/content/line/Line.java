package cn.kycraft.lattice.content.line;

import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * One installed physical line, or one hidden connection when the route is empty.
 * Radius and material distances use blocks. Slots are for other independently routed
 * lines. The consuming mod owns the material specification, internal construction and
 * namespaced data. The two ends and optional taps expose whole mating interfaces.
 */
public record Line(UUID id, long revision, ResourceLocation type, double radius, int slots, List<Section> route,
                   End a, End b, Label label, List<Attachment> attachments, Map<ResourceLocation, String> data,
                   boolean fixed, boolean hideContents) {
    /** Creates an independently removable line with visible occupants. */
    public Line(UUID id, long revision, ResourceLocation type, double radius, int slots, List<Section> route,
                End a, End b, Label label, List<Attachment> attachments, Map<ResourceLocation, String> data) {
        this(id, revision, type, radius, slots, route, a, b, label, attachments, data, false, false);
    }

    /** Delegates the appearance of all occupied intervals to the carrier's own renderer. */
    public Line enclosed() {
        return new Line(id, revision, type, radius, slots, route, a, b, label, attachments, data, fixed, true);
    }

    Line fastened() {
        return new Line(id, revision, type, radius, slots, route, a, b, label, attachments, data, true, hideContents);
    }

    /** Snapshots the route, markings and extension data. Hidden connections have no physical intervals. */
    public Line {
        Objects.requireNonNull(id);
        Objects.requireNonNull(type);
        Objects.requireNonNull(label);
        Objects.requireNonNull(a);
        Objects.requireNonNull(b);
        if (slots < 0 || revision < 0 || !Double.isFinite(radius) || radius < 0)
            throw new IllegalArgumentException("Invalid capacity, revision or radius");
        route = List.copyOf(route);
        attachments = List.copyOf(attachments);
        data = Map.copyOf(data);
        if (fixed && (slots != 0 || route.size() != 1 || !(route.getFirst() instanceof Section.Pass)))
            throw new IllegalArgumentException("A fixed insert belongs to one carrier slot");
        if (route.isEmpty() && (slots > 0 || !attachments.isEmpty()))
            throw new IllegalArgumentException("A hidden connection has no physical path");
    }

    /** Stable address of a whole device socket or an individual line end. Empty name denotes a line end. */
    public record Port(UUID owner, String name) {
        /** Device socket names are local to a host and independent of display labels. */
        public Port {
            Objects.requireNonNull(owner);
            Objects.requireNonNull(name);
        }
    }

    /** One end or tap. The optional fitting is the mod-defined mechanical interface type. */
    public record End(UUID id, Optional<ResourceLocation> fitting, Label label) {
        /** The identity stays with this end when a line is cut or moved. */
        public End {
            Objects.requireNonNull(id);
            Objects.requireNonNull(fitting);
            Objects.requireNonNull(label);
        }

        /** Creates a fresh, unterminated end. */
        public static End bare() {
            return new End(UUID.randomUUID(), Optional.empty(), Label.EMPTY);
        }

        /** Replaces this end's label, retaining its plug and physical connection identity. */
        public End labelled(Label text) {
            return new End(id, fitting, text);
        }

        /** Address used for whole-interface connections. */
        public Port port() {
            return new Port(id, "");
        }
    }

    /** A marker, support or optional branch interface fixed to a material distance from A. */
    public record Attachment(ResourceLocation type, double distance, Label label, Optional<End> tap) {
        /** Creates a plain mechanical fitting. */
        public Attachment(ResourceLocation type, double distance) {
            this(type, distance, Label.EMPTY, Optional.empty());
        }

        /** Distance is checked against the resolved route at installation. */
        public Attachment {
            Objects.requireNonNull(type);
            Objects.requireNonNull(label);
            Objects.requireNonNull(tap);
            if (!(distance >= 0 && Double.isFinite(distance))) throw new IllegalArgumentException("Invalid distance");
        }
    }

    /** Both ends and all exposed taps. */
    public Stream<End> interfaces() {
        return Stream.concat(Stream.of(a, b), attachments.stream().flatMap(f -> f.tap.stream()));
    }

    /** Starts a new independent line with two loose ends. */
    public static Line create(ResourceLocation type, double radius, List<Section> route) {
        return new Line(UUID.randomUUID(), 0, type, radius, 0, route, End.bare(), End.bare(),
                Label.EMPTY, List.of(), Map.of());
    }

    /** Adds shared route capacity to a new line or a prepared revision. Slots are zero-based. */
    public Line withSlots(int count) {
        return new Line(id, revision, type, radius, count, route, a, b, label, attachments, data, fixed, hideContents);
    }

    /** Returns a labelled copy of the same revision. */
    public Line labelled(Label text) {
        return new Line(id, revision, type, radius, slots, route, a, b, text, attachments, data, fixed, hideContents);
    }

    /** Returns a copy with the selected end treatments, keeping the same revision. */
    public Line withEnds(End first, End last) {
        return new Line(id, revision, type, radius, slots, route, first, last, label, attachments, data, fixed, hideContents);
    }

    /** Returns a copy with host-owned namespaced extension payloads. */
    public Line withData(Map<ResourceLocation, String> fields) {
        return new Line(id, revision, type, radius, slots, route, a, b, label, attachments, fields, fixed, hideContents);
    }

    /** Starts the next revision while retaining identity, material, extensions and ends. */
    public Line edit(List<Section> sections, List<Attachment> fittings) {
        return new Line(id, Math.incrementExact(revision), type, radius, slots, sections, a, b, label, fittings, data, fixed, hideContents);
    }
}
