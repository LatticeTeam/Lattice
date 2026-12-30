package cn.kycraft.lattice.content.line;

import cn.kycraft.lattice.content.line.Line.Attachment;
import cn.kycraft.lattice.content.line.Line.Port;
import cn.kycraft.lattice.content.line.Section.Pass;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Dimension-local installations. Use on the owning server thread. Only edits and explicit
 * queries do work. Geometry, occupancy and terminal indices are derived from immutable records.
 */
public final class LineNetwork {
    private final Map<UUID, Line> lines = new LinkedHashMap<>();
    private final Map<UUID, LinePath> paths = new HashMap<>();
    private final Map<UUID, Map<UUID, List<Pass>>> members = new HashMap<>();
    private final Map<Section.Anchor, Set<UUID>> supports = new HashMap<>();
    private final Map<Port, UUID> owners = new HashMap<>();
    private final Map<Port, Link> links = new HashMap<>();
    private final Map<Port, LineSocket> sockets = new HashMap<>();
    private final Map<Long, Set<LineSocket>> socketSections = new HashMap<>();
    private final LineIndex index = new LineIndex();
    private final List<Consumer<Change>> listeners = new ArrayList<>();
    private final Runnable dirty;
    private long geometryVersion;
    private LineSampleStore samples;

    long geometryVersion() {
        return geometryVersion;
    }

    /** Creates a detached network for planning or testing. */
    public LineNetwork() {
        this(() -> {});
    }

    LineNetwork(Runnable dirty) {
        this.dirty = dirty;
    }

    /** Gets the server dimension's persistent network without loading endpoint chunks. */
    public static LineNetwork get(ServerLevel level) {
        var storage = level.getDataStorage();
        var net = storage.computeIfAbsent(LineStorage.FACTORY, "lattice_lines").network;
        if (net.samples == null && LineData.enabled())
            net.samples = storage.computeIfAbsent(LineSampleStore.FACTORY, "lattice_line_samples");
        return net;
    }

    LineSampleStore samples() {
        if (samples == null) samples = new LineSampleStore();
        return samples;
    }

    /**
     * Opens a server-thread channel for an installed line. Sample writes never edit the line
     * or rebuild geometry. Removing or changing the resolved path releases its samples.
     */
    public LineSamples data(UUID line, LineData type) {
        return samples().view(this, line, type);
    }

    /**
     * Visits the loaded parts due at this game tick for a channel with a tracking period.
     * Call only while simulation is needed. The callback may edit values, keeping topology fixed.
     */
    public void forEachDue(LineData type, long gameTime, Consumer<LineSamples.Part> action) {
        samples().forEachDue(type, gameTime, action);
    }

    /**
     * Activates or retires a packed X/Z chunk in a detached simulation. Server networks
     * follow the world's chunk events automatically. Unloading preserves stored values.
     */
    public void setChunkLoaded(long chunk, boolean loaded) {
        if (loaded) samples().enter(this, chunk);
        else samples().leave(this, chunk);
    }

    /** A centreline edge with its start distance and outer radius in blocks. */
    public record Segment(UUID id, Vec3 a, Vec3 b, double distance, double radius) {
        /** Projects a world point onto this finite edge and returns the material distance. */
        public double project(Vec3 point) {
            Vec3 axis = b.subtract(a);
            double fraction = Math.clamp(point.subtract(a).dot(axis) / axis.lengthSqr(), 0, 1);
            return distance + fraction * axis.length();
        }
    }

    /** A closed contact interval in normalized sweep time, from zero to one. */
    public record Contact(UUID line, double enter, double leave) {}

    /** A mechanical joint between two whole interfaces. The host determines pin use. */
    public record Link(Port first, Port second) {
        /** Each joint has two distinct endpoints and at least one belongs to a line. */
        public Link {
            if (first.equals(second) || !first.name().isEmpty() && !second.name().isEmpty())
                throw new IllegalArgumentException("Expected two distinct ports including a line end");
        }
    }

    /** One atomic edit. Observers see final geometry and all resulting plug connections. */
    public record Change(List<Line> before, List<Line> after, List<Link> connected, List<Link> disconnected) {
        /** Retains immutable snapshots. */
        public Change {
            before = List.copyOf(before);
            after = List.copyOf(after);
            connected = List.copyOf(connected);
            disconnected = List.copyOf(disconnected);
        }
    }

    /** Registers a synchronous post-commit observer. Return value unsubscribes it on the same thread. */
    public Runnable observe(Consumer<Change> listener) {
        listeners.add(Objects.requireNonNull(listener));
        return () -> listeners.remove(listener);
    }

    /** Resolves shared geometry without reserving capacity. */
    public LinePath preview(List<Section> route) {
        return resolve(route, Map.of(), Set.of());
    }

    /** Installs a new line, initially unplugged. */
    public void install(Line line) {
        installAll(List.of(line));
    }

    /**
     * Installs a new carrier with its chosen slot presets in one change. Returns its inserts in
     * preset order, omitting empty slots. Loading or editing an existing carrier never applies presets.
     */
    public List<Line> install(Line carrier, List<LinePreset> presets) {
        double length = preview(carrier.route()).length();
        var used = new HashSet<Integer>();
        var inserts = new ArrayList<Line>();
        for (var preset : presets) {
            if (preset.slot() >= carrier.slots() || !used.add(preset.slot()))
                throw new IllegalArgumentException("Invalid or repeated preset slot");
            if (preset.mode() != LinePreset.Mode.EMPTY) inserts.add(preset.create(carrier, length));
        }
        var all = new ArrayList<>(inserts);
        all.add(carrier);
        installAll(all);
        return List.copyOf(inserts);
    }

    /** Validates and installs related lines together in arbitrary order. */
    public void installAll(List<Line> additions) {
        for (Line l : additions)
            if (lines.containsKey(l.id())) throw new IllegalArgumentException("Duplicate line " + l.id());
        if (!additions.isEmpty()) replace(List.of(), additions);
    }

    /** Updates one line and re-resolves affected occupants. A failed edit leaves the entire group unchanged. */
    public void update(Line next) {
        Line old = line(next.id());
        if (!old.attachments().stream().filter(Attachment::inline).toList()
                .equals(next.attachments().stream().filter(Attachment::inline).toList()))
            throw new IllegalStateException("Edit inline fittings through attach, detach or reshape");
        if (old.fixed() != next.fixed() || old.fixed() && (!old.route().equals(next.route())
                || !old.type().equals(next.type()) || !old.a().id().equals(next.a().id()) || !old.b().id().equals(next.b().id())))
            throw new IllegalStateException("Fixed insert must stay with its carrier");
        if (next.revision() != Math.incrementExact(old.revision()))
            throw new IllegalStateException("Stale line revision");
        if (old.slots() == next.slots() && old.route().equals(next.route())) {
            replace(List.of(old), List.of(next));
            return;
        }
        List<Line> before = new ArrayList<>(List.of(old)), after = new ArrayList<>(List.of(next));
        var seen = new HashSet<>(Set.of(old.id()));
        for (int i = 0; i < before.size(); i++) {
            for (UUID id : members.getOrDefault(before.get(i).id(), Map.of()).keySet()) {
                if (!seen.add(id)) continue;
                Line member = line(id);
                before.add(member);
                after.add(member.edit(member.route(), member.attachments()));
            }
        }
        replace(before, after);
    }

    /**
     * Moves a batch of top-level carriers and their fastened inserts together. Each map key is the
     * original snapshot, each value the new route in world coordinates. Attachment stations scale
     * with the span. Stale snapshots and independently routed occupants abort the entire edit.
     */
    public void reshape(Map<Line, List<Section>> curves) {
        if (curves.isEmpty()) return;
        var before = new ArrayList<Line>();
        var after = new ArrayList<Line>();
        curves.forEach((carrier, route) -> {
            if (carrier.slots() == 0 || route.stream().anyMatch(Pass.class::isInstance)
                    || carrier.route().stream().anyMatch(Pass.class::isInstance))
                throw new IllegalArgumentException("Expected top-level carrier");
            double length = preview(route).length();
            before.add(carrier);
            Line moved = reposition(carrier, route, length);
            after.add(moved);
            members(carrier.id()).forEach((id, passes) -> {
                Line insert = line(id);
                if (!insert.fixed()) throw new IllegalStateException("Independently routed occupant");
                var pass = FixedSlot.reshape(passes.getFirst(), carrier, moved, length);
                before.add(insert);
                after.add(reposition(insert, List.of(pass), pass.to() - pass.from()));
            });
        });
        replace(before, after);
    }

    private Line reposition(Line line, List<Section> route, double length) {
        double old = path(line.id()).length();
        var attachments = line.attachments().stream()
                .map(item -> item.at(item.distance() / old * length)).toList();
        return line.edit(route, attachments);
    }

    /** Removes the line, its fixed inserts and their joints. Removable occupants retain their measured paths. */
    public void remove(UUID id, long revision) {
        Line old = current(id, revision);
        if (old.fixed()) throw new IllegalStateException("Fixed insert belongs to its carrier");
        var before = new ArrayList<>(List.of(old));
        var after = new ArrayList<Line>();
        rewriteMembers(id, before, after, (pass, route) -> route.add(new Section.Run(
                LineRouting.type("released"), pass.samples(path(id), pass.from(), pass.to()))));
        replace(before, after);
    }

    /** Selects the destination of fittings exactly on the cut. */
    public enum AtCut {
        /** Keep on the piece containing A. */
        A,
        /** Keep on the piece containing B. */
        B,
        /** Remove this fitting and disconnect any tap. */
        REMOVE
    }

    /**
     * Cuts only the selected line. The first piece retains its identity. Outer ends retain
     * their connections. Occupants crossing the cut receive two consecutive route references.
     * Fixed assemblies use {@link #attach} to split a conductor without cutting its carrier.
     * Material distances are in blocks from A. The two pieces inherit labels and host data.
     */
    public List<Line> cut(UUID id, long revision, double distance, AtCut fittings) {
        Objects.requireNonNull(fittings);
        Line old = current(id, revision);
        var path = path(id);
        if (!(distance > 0 && distance < path.length())) throw new IllegalArgumentException("Cut outside line");
        return split(old, distance, distance, fittings);
    }

    // A removed tray interval and a zero-width cut use the same material coordinate transform.
    // All affected occupants and joints are published together, including for a middle block.
    void removeSpan(Line old, double from, double to) {
        current(old.id(), old.revision());
        double length = path(old.id()).length();
        if (from < 1e-8) from = 0;
        if (to > length - 1e-8) to = length;
        if (!(from >= 0 && from < to && to <= length)) throw new IllegalArgumentException("Invalid span");
        if (from == 0 && to == length) remove(old.id(), old.revision());
        else split(old, from, to, AtCut.REMOVE);
    }

    private List<Line> split(Line old, double from, double to, AtCut fittings) {
        if (old.fixed() || members.getOrDefault(old.id(), Map.of()).keySet().stream().anyMatch(key -> line(key).fixed()))
            throw new IllegalStateException("Remove the complete fixed assembly");
        var path = path(old.id());
        var a = new ArrayList<Line.Attachment>();
        var b = new ArrayList<Line.Attachment>();
        for (var item : old.attachments()) {
            if (item.distance() < from || item.distance() == from && (from < to || fittings == AtCut.A)) a.add(item);
            if (item.distance() > to || item.distance() == to && (from < to || fittings == AtCut.B))
                b.add(item.at(item.distance() - to));
        }
        var pieces = new ArrayList<Line>(2);
        if (from > 0) pieces.add(old.edit(path.portion(old.route(), 0, from), a)
                .withEnds(old.a(), Line.End.bare()));
        UUID right = from == 0 ? old.id() : UUID.randomUUID();
        if (to < path.length()) {
            pieces.add(new Line(right, from == 0 ? Math.incrementExact(old.revision()) : 0,
                    old.type(), old.radius(), old.slots(), path.portion(old.route(), to, path.length()),
                    Line.End.bare(), old.b(), old.label(), b, old.data(), false, old.hideContents()));
        }
        var before = new ArrayList<>(List.of(old));
        var after = new ArrayList<>(pieces);
        rewriteMembers(old.id(), before, after, (pass, route) -> {
            // Preserve direction even for a member that crosses both boundaries backwards.
            boolean reverse = pass.from() > pass.to();
            double lo = Math.min(pass.from(), pass.to()), hi = Math.max(pass.from(), pass.to());
            int slot = pass.slot();
            if (reverse && hi > to) route.add(new Pass(right, hi - to, Math.max(to, lo) - to, slot, pass.offset()));
            if (!reverse && lo < from) route.add(new Pass(old.id(), lo, Math.min(hi, from), slot, pass.offset()));
            double start = Math.max(from, lo), end = Math.min(to, hi);
            if (start < end) route.add(new Section.Run(LineRouting.type("released"),
                    pass.samples(path, reverse ? end : start, reverse ? start : end)));
            if (reverse && lo < from) route.add(new Pass(old.id(), Math.min(hi, from), lo, slot, pass.offset()));
            if (!reverse && hi > to) route.add(new Pass(right, Math.max(to, lo) - to, hi - to, slot, pass.offset()));
        });
        replace(before, after);
        return List.copyOf(pieces);
    }

    private void rewriteMembers(UUID id, List<Line> before, List<Line> after,
                                BiConsumer<Pass, List<Section>> rewrite) {
        for (var child : members.getOrDefault(id, Map.of()).keySet()) {
            var line = line(child);
            if (line.fixed()) {
                before.add(line);
                continue;
            }
            var route = new ArrayList<Section>();
            for (var section : line.route()) {
                if (section instanceof Pass pass && pass.carrier().equals(id)) rewrite.accept(pass, route);
                else route.add(section);
            }
            if (line.route().equals(route)) continue;
            before.add(line);
            after.add(line.edit(route, line.attachments()));
        }
    }

    /** Looks up an optional installation by stable identity, including in unloaded chunks. */
    public Optional<Line> find(UUID id) {
        return Optional.ofNullable(lines.get(id));
    }

    /** Returns the fixed insert only when a single piece spans the entire slot. */
    public Optional<Line> fixedInsert(UUID carrier, int slot) {
        return fixedInsertAt(carrier, slot, 0)
                .filter(piece -> FixedSlot.interval(piece).to() == path(carrier).length());
    }

    /**
     * Finds the fixed piece beneath a station in blocks from carrier A. Both outer endpoints
     * belong to the wire. A fitting owns its closed interval, where this returns empty.
     */
    public Optional<Line> fixedInsertAt(UUID carrier, int slot, double distance) {
        for (var entry : members.getOrDefault(carrier, Map.of()).entrySet()) {
            Pass pass = entry.getValue().getFirst();
            if (pass.slot() != slot || !line(entry.getKey()).fixed()) continue;
            if ((distance > pass.from() || distance == 0 && pass.from() == 0)
                    && (distance < pass.to() || distance == pass.to() && distance == path(carrier).length()))
                return Optional.of(line(entry.getKey()));
        }
        return Optional.empty();
    }

    /**
     * Splices a two-interface fitting into one fixed conductor in a single change. The carrier
     * and the piece toward A retain their identities. Returns the updated carrier. A stale
     * snapshot, overlap, covered tap or insufficient room on either side aborts the change.
     */
    public Line attach(Line carrier, Attachment device) {
        if (!device.inline()) throw new IllegalArgumentException("Expected a two-interface attachment");
        Line old = fixedInsertAt(carrier.id(), device.slot(), device.distance())
                .orElseThrow(() -> new IllegalArgumentException("No fixed conductor at this station"));
        var fittings = new ArrayList<>(carrier.attachments());
        fittings.add(device);
        var next = carrier.edit(carrier.route(), fittings);
        var pieces = FixedSlot.split(old, device);
        replace(List.of(carrier, old), List.of(next, pieces.getFirst(), pieces.getLast()));
        return next;
    }

    /**
     * Removes one installed series fitting and rejoins its fixed pieces atomically. Returns
     * the updated carrier. Stale snapshots and differently labelled or specified pieces fail.
     */
    public Line detach(Line carrier, Attachment device) {
        var fittings = new ArrayList<>(carrier.attachments());
        if (!device.inline() || !fittings.remove(device))
            throw new IllegalArgumentException("Missing inline attachment");
        var next = carrier.edit(carrier.route(), fittings);
        if (!carrier.equals(line(carrier.id()))) throw new IllegalStateException("Stale installation");
        Line left = line(owners.get(mate(device.interfaces().getFirst().port()).orElseThrow()));
        Line right = line(owners.get(mate(device.interfaces().getLast().port()).orElseThrow()));
        replace(List.of(carrier, left, right), List.of(next, FixedSlot.join(left, right)));
        return next;
    }

    boolean inlineTerminal(Port port) {
        UUID id = owners.get(port);
        return id != null && line(id).attachments().stream().filter(Attachment::inline)
                .anyMatch(f -> f.interfaces().stream().anyMatch(end -> end.port().equals(port)));
    }

    /** Current record, or NoSuchElementException for an unknown ID. */
    public Line line(UUID id) {
        var value = lines.get(id);
        if (value == null) throw new NoSuchElementException("Unknown line " + id);
        return value;
    }

    /** Current resolved path, or NoSuchElementException for an unknown ID. */
    public LinePath path(UUID id) {
        var value = paths.get(id);
        if (value == null) throw new NoSuchElementException("Unknown path " + id);
        return value;
    }

    /** Snapshot of all installations including hidden connections. */
    public List<Line> lines() {
        return List.copyOf(lines.values());
    }

    /** Direct occupants keyed by line ID, with all their directed intervals. */
    public Map<UUID, List<Pass>> members(UUID carrier) {
        return Map.copyOf(members.getOrDefault(carrier, Map.of()));
    }

    /** Lines fixed directly to this physical anchor. */
    public Set<UUID> supportedBy(Section.Anchor anchor) {
        return Set.copyOf(supports.getOrDefault(anchor, Set.of()));
    }

    /** Owner of an installed line end, tap or inline interface. Device sockets have no line owner. */
    public Optional<UUID> owner(Port port) {
        return Optional.ofNullable(owners.get(port));
    }

    /** Installs a physical socket until its host removes it. Registered sockets require matching plugs. */
    public void installSocket(LineSocket socket) {
        Port port = socket.port();
        if (links.containsKey(port) || sockets.putIfAbsent(port, socket) != null)
            throw new IllegalStateException("Socket in use " + port);
        socketSections.computeIfAbsent(socket.section(), k -> new HashSet<>()).add(socket);
        geometryVersion++;
        dirty.run();
    }

    /** Returns a device socket even while its host chunk is unloaded. */
    public Optional<LineSocket> socket(Port port) {
        return Optional.ofNullable(sockets.get(port));
    }

    /** Removes the physical receptacle and releases its plug, leaving the cable in place. */
    public void removeSocket(Port port) {
        var socket = sockets.remove(port);
        if (socket == null) return;
        var section = socketSections.get(socket.section());
        section.remove(socket);
        if (section.isEmpty()) socketSections.remove(socket.section());
        if (!disconnect(port)) {
            geometryVersion++;
            dirty.run();
        }
    }

    List<LineSocket> sockets() {
        return List.copyOf(sockets.values());
    }

    Set<LineSocket> sockets(long section) {
        return socketSections.getOrDefault(section, Set.of());
    }

    private void checkSocket(Line.End plug, Port port) {
        var socket = sockets.get(port);
        if (socket != null && !plug.fitting().equals(Optional.of(socket.fitting())))
            throw new IllegalArgumentException("Expected " + socket.fitting() + " at " + port);
    }

    /** Returns only the immediate physical mate. Transmission across the line belongs to the host. */
    public Optional<Port> mate(Port port) {
        Link link = links.get(port);
        if (link == null) return Optional.empty();
        return Optional.of(port.equals(link.first()) ? link.second() : link.first());
    }

    /** Snapshot of mechanical connections. */
    public List<Link> links() {
        return links.values().stream().distinct().toList();
    }

    /** Joins two free interfaces. A registered socket accepts its exact fitting ID.
     * The host checks compatibility for logical addresses and direct end-to-end joints. */
    public void connect(Port first, Port second) {
        Link link = new Link(first, second);
        for (Port p : List.of(first, second)) {
            if (p.name().isEmpty() && !owners.containsKey(p)) throw new IllegalArgumentException("Missing end " + p);
            if (links.containsKey(p)) throw new IllegalStateException("Port in use " + p);
        }
        if (sockets.containsKey(first) || sockets.containsKey(second)) {
            Port plug = first.name().isEmpty() ? first : second;
            var end = line(owners.get(plug)).interfaces().filter(e -> e.port().equals(plug)).findFirst().orElseThrow();
            checkSocket(end, first.name().isEmpty() ? second : first);
        }
        links.put(first, link);
        links.put(second, link);
        publish(new Change(List.of(), List.of(), List.of(link), List.of()));
    }

    /** Unplugs an interface. A permanent splice between fixed inserts comes off with its carrier. */
    public boolean disconnect(Port port) {
        if (inlineTerminal(port) || mate(port).filter(this::inlineTerminal).isPresent())
            throw new IllegalStateException("Detach the complete fitting");
        if (owner(port).map(this::line).filter(Line::fixed).isPresent()
                && mate(port).flatMap(this::owner).map(this::line).filter(Line::fixed).isPresent())
            throw new IllegalStateException("Fixed splice belongs to its carriers");
        Link link = unlink(port);
        if (link == null) return false;
        publish(new Change(List.of(), List.of(), List.of(), List.of(link)));
        return true;
    }

    private Link unlink(Port port) {
        Link link = links.remove(port);
        if (link != null) {
            links.remove(link.first());
            links.remove(link.second());
        }
        return link;
    }

    /** Candidate segments around a point. The search region is an axis-aligned cube in blocks. */
    public Set<Segment> nearby(Vec3 point, double range) {
        checkSweep(point, point, range);
        return Set.copyOf(index.query(point, point, range));
    }

    /** Exact contacts of a ball moving at constant velocity from start to end, ordered by first contact. */
    public List<Contact> sweep(Vec3 start, Vec3 end, double radius) {
        checkSweep(start, end, radius);
        return Contacts.sweep(index.query(start, end, radius), start, end, radius);
    }

    /**
     * Returns a snapshot of candidate line IDs for a packed world chunk on the owning thread.
     * The spatial index includes cable radii. Use {@link LinePath#chunkIntervals()} for exact
     * centreline distances. This query only reads the index and keeps no chunks loaded.
     */
    public Set<UUID> linesInChunk(long chunk) {
        return index.inChunk(chunk);
    }

    int chunkCount() {
        return index.size();
    }

    private static void checkSweep(Vec3 start, Vec3 end, double radius) {
        if (!Double.isFinite(radius) || radius < 0 || !Double.isFinite(start.lengthSqr() + end.lengthSqr()))
            throw new IllegalArgumentException("Invalid sweep");
    }

    private Line current(UUID id, long revision) {
        Line line = line(id);
        if (line.revision() != revision) throw new IllegalStateException("Stale line revision");
        return line;
    }

    private LinePath resolve(List<Section> route, Map<UUID, LinePath> staged, Set<UUID> removed) {
        return new LinePath(route, id -> {
            if (staged.containsKey(id)) return staged.get(id);
            if (removed.contains(id) || !lines.containsKey(id) || line(id).slots() == 0)
                throw new IllegalArgumentException("Missing carrier " + id);
            return path(id);
        });
    }

    // Validate the whole affected subgraph before changing any index or exposing new records.
    private void replace(List<Line> before, List<Line> after) {
        for (Line old : before)
            if (!old.equals(lines.get(old.id()))) throw new IllegalStateException("Stale installation");
        Set<UUID> removed = new HashSet<>();
        before.forEach(l -> removed.add(l.id()));
        Map<UUID, Line> additions = new LinkedHashMap<>();
        Map<Port, UUID> newOwners = new HashMap<>();
        for (Line l : after) {
            if (additions.put(l.id(), l) != null || lines.containsKey(l.id()) && !removed.contains(l.id()))
                throw new IllegalArgumentException("Duplicate line " + l.id());
            l.interfaces().forEach(end -> {
                mate(end.port()).ifPresent(other -> checkSocket(end, other));
                UUID prior = owners.get(end.port());
                if (prior != null && !removed.contains(prior) || newOwners.put(end.port(), l.id()) != null)
                    throw new IllegalArgumentException("Duplicate line end " + end.id());
            });
        }
        Map<UUID, LinePath> staged = new HashMap<>();
        Map<UUID, List<Pass>> pending = new HashMap<>();
        for (Line l : dependencyOrder(additions)) {
            boolean reuse = lines.containsKey(l.id()) && line(l.id()).type().equals(l.type())
                    && line(l.id()).route().equals(l.route());
            for (Section section : l.route()) {
                if (!(section instanceof Pass pass)) continue;
                UUID host = pass.carrier();
                Line source = additions.getOrDefault(host, lines.get(host));
                if (source == null || removed.contains(host) && !additions.containsKey(host) || pass.slot() >= source.slots())
                    throw new IllegalArgumentException("Unavailable slot on " + host);
                if (staged.containsKey(host) && staged.get(host) != paths.get(host)) reuse = false;
                for (var entry : members.getOrDefault(host, Map.of()).entrySet())
                    if (!removed.contains(entry.getKey()) && entry.getValue().stream().anyMatch(pass::overlaps))
                        throw new IllegalArgumentException("Slot occupied by " + entry.getKey());
                for (var fitting : source.attachments())
                    if (fitting.slot() == pass.slot() && Math.min(pass.from(), pass.to()) < fitting.to()
                            && Math.max(pass.from(), pass.to()) > fitting.from())
                        throw new IllegalArgumentException("Slot occupied by inline fitting");
                var assigned = pending.computeIfAbsent(host, key -> new ArrayList<>());
                if (assigned.stream().anyMatch(pass::overlaps)) throw new IllegalArgumentException("Overlapping slots");
                assigned.add(pass);
            }
            LinePath path = reuse ? path(l.id()) : resolve(l.route(), staged, removed);
            for (var item : l.attachments())
                if (item.distance() > path.length() + 1e-8) throw new IllegalArgumentException("Attachment outside path");
            if (!reuse) {
                for (var type : LineData.types())
                    if (l.type().equals(type.tracked) && type.count == 0) type.cells(path.length());
            }
            staged.put(l.id(), path);
        }

        var connected = validateFixed(additions, removed, staged);
        var disconnected = new ArrayList<Link>();
        var retained = new HashSet<UUID>();
        for (Line l : before) {
            if (samples != null && paths.get(l.id()) != staged.get(l.id()))
                samples.invalidate(l.id(), paths.get(l.id()));
            l.interfaces().forEach(end -> {
                owners.remove(end.port());
                if (!newOwners.containsKey(end.port())) {
                    Link dropped = unlink(end.port());
                    if (dropped != null) disconnected.add(dropped);
                }
            });
            if (paths.get(l.id()) == staged.get(l.id()) && l.radius() == additions.get(l.id()).radius()) {
                retained.add(l.id());
            } else {
                index.update(l.id(), paths.remove(l.id()), l.radius(), false);
                release(l.id(), l.route());
            }
            lines.remove(l.id());
        }
        for (Line l : after) {
            lines.put(l.id(), l);
            if (retained.contains(l.id())) continue;
            LinePath path = staged.get(l.id());
            paths.put(l.id(), path);
            reserve(l.id(), l.route());
            index.update(l.id(), path, l.radius(), true);
            if (samples != null) samples.activate(this, l, null);
        }
        owners.putAll(newOwners);
        for (Link joint : connected) {
            links.put(joint.first(), joint);
            links.put(joint.second(), joint);
        }
        publish(new Change(before, after, connected, disconnected));
    }

    private List<Link> validateFixed(Map<UUID, Line> additions, Set<UUID> removed, Map<UUID, LinePath> staged) {
        var layouts = new HashMap<UUID, Map<Integer, List<Line>>>();
        for (Line line : additions.values()) {
            if (line.slots() > 0) layouts.computeIfAbsent(line.id(), k -> new HashMap<>());
            if (line.fixed()) {
                var pass = FixedSlot.interval(line);
                layouts.computeIfAbsent(pass.carrier(), k -> new HashMap<>())
                        .computeIfAbsent(pass.slot(), k -> new ArrayList<>()).add(line);
            }
        }
        var connected = new ArrayList<Link>();
        layouts.forEach((id, slots) -> {
            Line carrier = additions.getOrDefault(id, lines.get(id));
            for (var fitting : carrier.attachments())
                if (fitting.inline()) slots.computeIfAbsent(fitting.slot(), k -> new ArrayList<>());
            members.getOrDefault(id, Map.of()).forEach((child, passes) -> {
                if (!removed.contains(child) && line(child).fixed())
                    slots.computeIfAbsent(passes.getFirst().slot(), k -> new ArrayList<>()).add(line(child));
            });
            double length = staged.getOrDefault(id, paths.get(id)).length();
            slots.forEach((slot, pieces) -> FixedSlot.validate(carrier, slot, length, pieces, joint -> {
                if (joint.equals(links.get(joint.first()))) return;
                if (links.containsKey(joint.first()) || links.containsKey(joint.second()))
                    throw new IllegalStateException("Inline terminal already connected");
                connected.add(joint);
            }));
        });
        return connected;
    }

    private static List<Line> dependencyOrder(Map<UUID, Line> additions) {
        Map<UUID, List<UUID>> children = new HashMap<>();
        Map<UUID, Integer> pending = new HashMap<>();
        var ready = new ArrayDeque<Line>();
        for (Line l : additions.values()) {
            for (Section section : l.route()) {
                if (!(section instanceof Pass p) || !additions.containsKey(p.carrier())) continue;
                children.computeIfAbsent(p.carrier(), key -> new ArrayList<>()).add(l.id());
                pending.merge(l.id(), 1, Integer::sum);
            }
            if (!pending.containsKey(l.id())) ready.add(l);
        }
        var result = new ArrayList<Line>();
        while (!ready.isEmpty()) {
            var next = ready.remove();
            result.add(next);
            for (var child : children.getOrDefault(next.id(), List.of()))
                if (pending.merge(child, -1, Integer::sum) == 0) ready.add(additions.get(child));
        }
        if (result.size() != additions.size()) throw new IllegalArgumentException("Cyclic line containment");
        return result;
    }

    private void reserve(UUID id, List<Section> route) {
        anchors(route, anchor -> supports.computeIfAbsent(anchor, key -> new HashSet<>()).add(id));
        Map<UUID, List<Pass>> byCarrier = new HashMap<>();
        for (var section : route)
            if (section instanceof Pass pass) byCarrier.computeIfAbsent(pass.carrier(), k -> new ArrayList<>()).add(pass);
        byCarrier.forEach((carrier, passes) -> members.computeIfAbsent(carrier, k -> new HashMap<>())
                .put(id, List.copyOf(passes)));
    }

    private static void anchors(List<Section> route, Consumer<Section.Anchor> visitor) {
        for (var section : route) {
            if (section instanceof Section.Run run) {
                run.start().ifPresent(visitor);
                run.end().ifPresent(visitor);
            }
        }
    }

    private void release(UUID id, List<Section> route) {
        anchors(route, anchor -> supports.computeIfPresent(anchor, (key, ids) -> {
            ids.remove(id);
            return ids.isEmpty() ? null : ids;
        }));
        for (var section : route) {
            if (!(section instanceof Pass pass)) continue;
            var occupants = members.get(pass.carrier());
            if (occupants != null && occupants.remove(id) != null && occupants.isEmpty()) members.remove(pass.carrier());
        }
    }

    private void publish(Change change) {
        geometryVersion++;
        dirty.run();
        for (var listener : List.copyOf(listeners)) listener.accept(change);
    }
}
