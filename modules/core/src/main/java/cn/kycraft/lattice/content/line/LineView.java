package cn.kycraft.lattice.content.line;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * One continuous visible interval of an installed line. Geometry uses world coordinates
 * in blocks. Only public label text is included. Host data and port identities stay on
 * the server. A line leaving and re-entering the viewing volume has separate intervals.
 */
public record LineView(UUID id, ResourceLocation type, double radius, Label label,
                       List<Vec3> points, List<Mark> marks) {
    /** Snapshots the local samples and fittings for a renderer. */
    public LineView {
        points = List.copyOf(points);
        marks = List.copyOf(marks);
    }

    /** Physical positions at which a cable may carry a separate marking. */
    public enum Kind {
        /** First physical end. */
        A,
        /** Last physical end. */
        B,
        /** Intermediate fitting or printed tag. */
        ATTACHMENT,
        /** Fixed receptacle on a device panel. */
        SOCKET,
        /** Centre of a series fitting. Its fitting identifier selects the body model. */
        INLINE
    }

    /** Direction points into the line at a plug, along the path at a tap, and out of a device at a socket.
     * The mechanical family and mating state are independent of the public label. */
    public record Mark(Kind kind, Vec3 point, Vec3 direction, Label label,
                       Optional<ResourceLocation> fitting, boolean connected) {
        static Mark socket(LineNetwork net, LineSocket socket) {
            return new Mark(Kind.SOCKET, socket.point(), socket.normal(), Label.EMPTY, Optional.of(socket.fitting()),
                    net.mate(socket.port()).isPresent());
        }
    }

    private static Mark plug(LineNetwork net, Kind kind, Vec3 point, Vec3 direction, Label label, Line.End end) {
        return new Mark(kind, point, direction.normalize(), visible(label),
                end == null ? Optional.empty() : end.fitting(), end != null && net.mate(end.port()).isPresent());
    }

    private static Label visible(Label label) {
        return new Label(label.text());
    }

    /** Queries the existing spatial index on the network thread and clips the result to a local cube. */
    public static Map<UUID, List<LineView>> capture(LineNetwork net, Vec3 centre, double range,
                                                     Predicate<ResourceLocation> include) {
        return captureLines(net, centre, range, line -> include.test(line.type()));
    }

    static Map<UUID, List<LineView>> captureLines(LineNetwork net, Vec3 centre, double range,
                                                  Predicate<Line> include) {
        var edges = new HashMap<UUID, List<LineNetwork.Segment>>();
        for (var edge : net.nearby(centre, range)) {
            var line = net.line(edge.id());
            if (line.route().get(net.path(edge.id()).sectionAt(edge.distance())) instanceof Section.Pass pass
                    && net.line(pass.carrier()).hideContents()) continue;
            if (include.test(line))
                edges.computeIfAbsent(edge.id(), key -> new ArrayList<>()).add(edge);
        }
        var result = new HashMap<UUID, List<LineView>>();
        edges.forEach((id, group) -> {
            group.sort(Comparator.comparingDouble(LineNetwork.Segment::distance));
            var line = net.line(id);
            var path = net.path(id);
            var bounds = new AABB(centre, centre).inflate(range + line.radius());
            var parts = new ArrayList<LineView>();
            var interval = new double[2];
            double from = 0, to = -1;
            for (var edge : group) {
                if (!Grid.clip(bounds, edge.a(), edge.b(), interval)) continue;
                var length = edge.a().distanceTo(edge.b());
                double begin = edge.distance() + length * interval[0];
                double end = Math.min(path.length(), edge.distance() + length * interval[1]);
                if (end <= begin) continue;
                if (begin != to) {
                    if (to > from) parts.add(part(net, line, path, from, to));
                    from = begin;
                }
                to = end;
            }
            if (to > from) parts.add(part(net, line, path, from, to));
            if (!parts.isEmpty()) result.put(id, List.copyOf(parts));
        });
        return Map.copyOf(result);
    }

    private static LineView part(LineNetwork net, Line line, LinePath path, double from, double to) {
        var points = path.slice(from, to);
        var marks = new ArrayList<Mark>();
        if (from == 0)
            marks.add(plug(net, Kind.A, points.getFirst(), points.get(1).subtract(points.getFirst()),
                    line.a().label(), line.a()));
        if (to == path.length())
            marks.add(plug(net, Kind.B, points.getLast(), points.get(points.size() - 2).subtract(points.getLast()),
                    line.b().label(), line.b()));
        for (var attachment : line.attachments()) {
            if (attachment.inline()) {
                if (attachment.distance() >= from && attachment.distance() <= to) {
                    var axis = path.at(attachment.to()).subtract(path.at(attachment.from())).normalize();
                    marks.add(new Mark(Kind.INLINE, path.at(attachment.distance()), axis, visible(attachment.label()),
                            Optional.of(attachment.type()), true));
                }
                continue;
            }
            double distance = attachment.distance();
            if (distance < from || distance > to) continue;
            Vec3 tangent = path.at(Math.min(distance + .001, to)).subtract(path.at(Math.max(distance - .001, from)));
            marks.add(plug(net, Kind.ATTACHMENT, path.at(distance), tangent, attachment.label(), attachment.tap().orElse(null)));
        }
        return new LineView(line.id(), line.type(), line.radius(), visible(line.label()), points, marks);
    }

    /** First cable surface under a finite sight ray. Stop the ray at the nearest obstruction. */
    public Optional<Vec3> pick(Vec3 eye, Vec3 end, double tolerance) {
        var edges = new ArrayList<LineNetwork.Segment>();
        for (int i = 1; i < points.size(); i++)
            edges.add(new LineNetwork.Segment(id, points.get(i - 1), points.get(i), 0, radius));
        var hits = Contacts.sweep(edges, eye, end, tolerance);
        return hits.isEmpty() ? Optional.empty() : Optional.of(eye.lerp(end, hits.getFirst().enter()));
    }

    /** Chooses the closest labelled end or attachment within reach, falling back to the cable legend. */
    public Label labelAt(Vec3 hit, double reach) {
        Label chosen = label;
        double nearest = reach * reach;
        for (var mark : marks) {
            double distance = hit.distanceToSqr(mark.point);
            if (!mark.label.text().isBlank() && distance <= nearest) {
                nearest = distance;
                chosen = mark.label;
            }
        }
        return chosen;
    }
}
