package cn.kycraft.lattice.content.cable;

import cn.kycraft.lattice.content.cable.Cable.Port;
import cn.kycraft.lattice.content.cable.Section.Pass;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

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
import java.util.function.Consumer;

/**
 * Dimension-local installations. Use on the owning server thread. Only edits and explicit
 * queries do work. Geometry, occupancy and terminal indices are derived from immutable records.
 */
public final class CableNetwork {
    private final Map<UUID, Cable> cables = new LinkedHashMap<>();
    // Insertion order is dependency order: a bundle may only refer to existing bundles.
    private final Map<UUID, Bundle> bundles = new LinkedHashMap<>();
    private final Map<UUID, CablePath> paths = new HashMap<>();
    private final Map<UUID, Map<UUID, List<Pass>>> members = new HashMap<>();
    private final Map<Section.Anchor, Set<UUID>> supports = new HashMap<>();
    private final Map<Port, Set<UUID>> terminals = new HashMap<>();
    private final CableIndex index = new CableIndex();
    private final List<Consumer<Change>> listeners = new ArrayList<>();
    private final Runnable dirty;

    /** Creates a detached network for planning or testing. */
    public CableNetwork() {
        this(() -> {});
    }

    CableNetwork(Runnable dirty) {
        this.dirty = dirty;
    }

    /** Gets the server dimension's persistent network without loading endpoint chunks. */
    public static CableNetwork get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(CableStorage.FACTORY, "lattice_cables").network;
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
    public record Contact(UUID cable, double enter, double leave) {}

    /** Before and after records for one committed edit. Cutting publishes both pieces together. */
    public record Change(List<Cable> before, List<Cable> after) {
        /** Retains immutable snapshots. */
        public Change {
            before = List.copyOf(before);
            after = List.copyOf(after);
        }
    }

    /** Registers a synchronous post-commit observer. Return value unsubscribes it on the same thread. */
    public Runnable observe(Consumer<Change> listener) {
        listeners.add(Objects.requireNonNull(listener));
        return () -> listeners.remove(listener);
    }

    /** Resolves references and checks geometric continuity without reserving space. */
    public CablePath preview(List<Section> route) {
        return new CablePath(route, id -> {
            if (!bundles.containsKey(id)) throw new IllegalArgumentException("Missing bundle " + id);
            return path(id);
        });
    }

    /** Installs an empty carrier, optionally using slots on earlier carriers. */
    public void install(Bundle bundle) {
        requireUnused(bundle.id());
        CablePath path = preview(bundle.route());
        checkSlots(bundle.route(), null);
        bundles.put(bundle.id(), bundle);
        paths.put(bundle.id(), path);
        reserve(bundle.id(), bundle.route());
        dirty.run();
    }

    /** Installs a new physical cable or hidden connection. */
    public void install(Cable cable) {
        requireUnused(cable.id());
        CablePath path = prepare(cable, null);
        add(cable, path);
        publish(List.of(), List.of(cable));
    }

    /** Replaces the preceding revision of one cable. Failed validation leaves the installation intact. */
    public void update(Cable next) {
        Cable previous = cable(next.id());
        if (next.revision() != Math.incrementExact(previous.revision()))
            throw new IllegalStateException("Stale cable revision");
        if (previous.radius() == next.radius() && previous.route().equals(next.route())) {
            // Changing a pin or a fitting on a long run leaves every chunk reference intact.
            checkFittings(next, path(previous.id()));
            unbind(previous);
            cables.put(next.id(), next);
            bind(next);
        } else {
            CablePath path = prepare(next, previous.id());
            detach(previous);
            add(next, path);
        }
        publish(List.of(previous), List.of(next));
    }

    /** Disconnects a cable provided the caller still holds the current revision. */
    public void remove(UUID id, long revision) {
        Cable old = current(id, revision);
        detach(old);
        publish(List.of(old), List.of());
    }

    /** Removes an empty carrier. Move its occupants out first. */
    public void removeBundle(UUID id) {
        Bundle bundle = bundles.get(id);
        if (bundle == null) throw new NoSuchElementException("Unknown bundle " + id);
        if (!members(id).isEmpty()) throw new IllegalStateException("Bundle in use");
        release(id, bundle.route());
        paths.remove(id);
        bundles.remove(id);
        dirty.run();
    }

    /** Decides the fate of fittings located exactly at the cut. */
    public enum AtCut {
        /** Retain on the piece containing A. */
        A,
        /** Retain on the piece containing B. */
        B,
        /** Detach the fitting. */
        REMOVE
    }

    /**
     * Splits a cable at an interior material distance in blocks. A keeps the ID. The returned
     * pieces are ordered A then B. Specifications and immutable extension payloads carry over.
     */
    public List<Cable> cut(UUID id, long revision, double distance, AtCut fittings) {
        Objects.requireNonNull(fittings);
        Cable old = current(id, revision);
        var path = path(id);
        if (!(distance > 0 && distance < path.length())) throw new IllegalArgumentException("Cut outside cable");
        var a = new ArrayList<Cable.Attachment>();
        var b = new ArrayList<Cable.Attachment>();
        for (var item : old.attachments()) {
            if (item.distance() < distance || item.distance() == distance && fittings == AtCut.A) a.add(item);
            if (item.distance() > distance || item.distance() == distance && fittings == AtCut.B)
                b.add(new Cable.Attachment(item.type(), item.distance() - distance));
        }
        Cable left = old.edit(old.cores().stream().map(c -> new Cable.Core(c.name(), c.a(), Optional.empty())).toList(),
                path.portion(old.route(), 0, distance), a);
        Cable right = new Cable(UUID.randomUUID(), 0, old.type(), old.radius(),
                old.cores().stream().map(c -> new Cable.Core(c.name(), Optional.empty(), c.b())).toList(),
                path.portion(old.route(), distance, path.length()), b, old.data());
        var leftPath = prepare(left, id);
        var rightPath = prepare(right, id);
        detach(old);
        add(left, leftPath);
        add(right, rightPath);
        var pieces = List.of(left, right);
        publish(List.of(old), pieces);
        return pieces;
    }

    /** Looks up a current cable snapshot. Missing IDs throw NoSuchElementException. */
    public Cable cable(UUID id) {
        var value = cables.get(id);
        if (value == null) throw new NoSuchElementException("Unknown cable " + id);
        return value;
    }

    /** Returns a resolved cable or bundle path. Missing IDs throw NoSuchElementException. */
    public CablePath path(UUID id) {
        var path = paths.get(id);
        if (path == null) throw new NoSuchElementException("Unknown path " + id);
        return path;
    }

    /** Snapshot of all cable records, including hidden connections. */
    public List<Cable> cables() {
        return List.copyOf(cables.values());
    }

    /** Snapshot of carriers in dependency order. */
    public List<Bundle> bundles() {
        return List.copyOf(bundles.values());
    }

    /** Direct occupants, keyed by cable or nested bundle ID, with all their directed intervals. */
    public Map<UUID, List<Pass>> members(UUID bundle) {
        return Map.copyOf(members.getOrDefault(bundle, Map.of()));
    }

    /** Cables and carriers fixed directly to this physical anchor. */
    public Set<UUID> supportedBy(Section.Anchor anchor) {
        return Set.copyOf(supports.getOrDefault(anchor, Set.of()));
    }

    /** All cable IDs terminated at this port, including cables with a loose opposite end. */
    public Set<UUID> attached(Port port) {
        return Set.copyOf(terminals.getOrDefault(port, Set.of()));
    }

    /** Directly connected peer terminals. Device-internal wiring belongs to the consuming mod. */
    public Set<Port> peers(Port port) {
        Set<Port> result = new HashSet<>();
        for (var id : attached(port)) {
            for (var core : cable(id).cores()) {
                if (port.equals(core.a().orElse(null))) core.b().ifPresent(result::add);
                if (port.equals(core.b().orElse(null))) core.a().ifPresent(result::add);
            }
        }
        return Set.copyOf(result);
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

    int chunkCount() {
        return index.size();
    }

    private static void checkSweep(Vec3 start, Vec3 end, double radius) {
        if (!Double.isFinite(radius) || radius < 0 || !Double.isFinite(start.lengthSqr() + end.lengthSqr()))
            throw new IllegalArgumentException("Invalid sweep");
    }

    private void requireUnused(UUID id) {
        if (paths.containsKey(id)) throw new IllegalArgumentException("Duplicate installation " + id);
    }

    private Cable current(UUID id, long revision) {
        Cable cable = cable(id);
        if (cable.revision() != revision) throw new IllegalStateException("Stale cable revision");
        return cable;
    }

    private CablePath prepare(Cable cable, UUID replacing) {
        var path = preview(cable.route());
        checkSlots(cable.route(), replacing);
        checkFittings(cable, path);
        return path;
    }

    private static void checkFittings(Cable cable, CablePath path) {
        for (var item : cable.attachments()) {
            if (item.distance() > path.length() + 1e-8) throw new IllegalArgumentException("Attachment outside path");
        }
    }

    private void checkSlots(List<Section> route, UUID replacing) {
        Map<UUID, List<Pass>> pending = new HashMap<>();
        for (var section : route) {
            if (!(section instanceof Pass pass)) continue;
            if (pass.slot() >= bundles.get(pass.bundle()).slots()) throw new IllegalArgumentException("Unknown slot");
            var assigned = pending.computeIfAbsent(pass.bundle(), id -> new ArrayList<>());
            for (var entry : members.getOrDefault(pass.bundle(), Map.of()).entrySet()) {
                if (!entry.getKey().equals(replacing) && entry.getValue().stream().anyMatch(pass::overlaps))
                    throw new IllegalArgumentException("Slot in use by " + entry.getKey());
            }
            if (assigned.stream().anyMatch(pass::overlaps)) throw new IllegalArgumentException("Repeated slot");
            assigned.add(pass);
        }
    }

    private void reserve(UUID id, List<Section> route) {
        anchors(route, anchor -> supports.computeIfAbsent(anchor, key -> new HashSet<>()).add(id));
        Map<UUID, List<Pass>> byBundle = new HashMap<>();
        for (var section : route)
            if (section instanceof Pass pass) byBundle.computeIfAbsent(pass.bundle(), k -> new ArrayList<>()).add(pass);
        byBundle.forEach((bundle, passes) -> members.computeIfAbsent(bundle, k -> new HashMap<>())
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
            var occupants = members.get(pass.bundle());
            if (occupants != null && occupants.remove(id) != null && occupants.isEmpty()) members.remove(pass.bundle());
        }
    }

    private void add(Cable cable, CablePath path) {
        cables.put(cable.id(), cable);
        paths.put(cable.id(), path);
        reserve(cable.id(), cable.route());
        bind(cable);
        index.update(cable.id(), path, cable.radius(), true);
    }

    private void detach(Cable cable) {
        index.update(cable.id(), paths.remove(cable.id()), cable.radius(), false);
        cables.remove(cable.id());
        release(cable.id(), cable.route());
        unbind(cable);
    }

    private void bind(Cable cable) {
        ports(cable, port -> terminals.computeIfAbsent(port, k -> new HashSet<>()).add(cable.id()));
    }

    private void unbind(Cable cable) {
        ports(cable, port -> terminals.computeIfPresent(port, (k, ids) -> {
            ids.remove(cable.id());
            return ids.isEmpty() ? null : ids;
        }));
    }

    private static void ports(Cable cable, Consumer<Port> visitor) {
        for (var core : cable.cores()) {
            core.a().ifPresent(visitor);
            core.b().ifPresent(visitor);
        }
    }

    private void publish(List<Cable> before, List<Cable> after) {
        dirty.run();
        if (listeners.isEmpty()) return;
        var change = new Change(before, after);
        for (var listener : List.copyOf(listeners)) listener.accept(change);
    }
}
