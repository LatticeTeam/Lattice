package cn.kycraft.lattice.content.line;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LineAssemblyTest {
    private static final ResourceLocation TYPE = ResourceLocation.parse("test:line");
    private final LineStorage storage = new LineStorage();
    private final LineNetwork net = storage.network;

    private static Vec3 at(double x) {
        return new Vec3(x, 0, 0);
    }

    private static Line straight(double from, double to) {
        return Line.create(TYPE, .02, List.of(LineRouting.conduit(at(from), at(to))));
    }

    private static Line inside(Line parent, double from, double to, int slot) {
        return Line.create(TYPE, .01, List.of(new Section.Pass(parent.id(), from, to, slot)));
    }

    @Test
    void carrierMayAlsoHaveConnectionsLabelsAndAnIndependentHostPayload() {
        var device = new Line.Port(UUID.randomUUID(), "9-pin");
        var code = new Label("DL-001", Map.of("from", "A", "to", "B"));
        var mark = new Label("printed before rewiring");
        var tap = new Line.End(UUID.randomUUID(), Optional.of(TYPE), mark);
        var tag = new Line.Attachment(TYPE, 7, mark, Optional.of(tap));
        var raw = straight(0, 12);
        var first = new Line.End(UUID.randomUUID(), Optional.of(TYPE), new Label("first"));
        var outer = raw.edit(raw.route(), List.of(tag)).withSlots(3).labelled(code)
                .withData(Map.of(TYPE, "host-specific")).withEnds(first, raw.b());
        var cable = inside(outer, 10, 2, 0).labelled(code);
        var branch = straight(7, 16);
        net.installAll(List.of(cable, outer, branch));
        net.connect(first.port(), device);
        net.connect(tap.port(), branch.a().port());
        var pieces = net.cut(outer.id(), outer.revision(), 5, LineNetwork.AtCut.A);
        assertEquals(2, pieces.size());
        var right = pieces.getLast();
        assertEquals(new Line.Attachment(TYPE, 2, mark, Optional.of(tap)), right.attachments().getFirst());
        assertEquals(List.of(new Section.Pass(right.id(), 5, 0, 0), new Section.Pass(outer.id(), 5, 2, 0)),
                net.line(cable.id()).route());
        assertEquals(8, net.path(cable.id()).length());
        assertEquals(at(7), net.path(cable.id()).at(3));
        var encoded = storage.save(new CompoundTag(), null);
        assertEquals(java.util.Set.of("version", "lines", "links", "sockets"), encoded.getAllKeys());
        var copy = LineStorage.load(encoded, null).network;
        assertEquals(net.lines(), copy.lines());
        assertEquals(code, copy.line(cable.id()).label());
        assertEquals(Optional.of(right.id()), copy.owner(tap.port()));
        assertEquals(Optional.of(first.port()), copy.mate(device));
        assertEquals(Optional.of(branch.a().port()), copy.mate(tap.port()));
        copy.remove(right.id(), right.revision());
        assertTrue(copy.mate(branch.a().port()).isEmpty());
        assertEquals(8, copy.path(cable.id()).length());
        assertEquals(Optional.of(first.port()), copy.mate(device));
    }

    @Test
    void pullingSelectsBranchByReceiverAndRejectsFullOrUnconnectedRoutes() {
        var t = Line.End.bare();
        var raw = straight(0, 10);
        var main = raw.edit(raw.route(), List.of(new Line.Attachment(TYPE, 6, Label.EMPTY, Optional.of(t)))).withSlots(2);
        var side = Line.create(TYPE, .02, List.of(LineRouting.conduit(new Vec3(6, 0, 4), at(6)))).withSlots(1);
        net.installAll(List.of(main, side));
        var start = main.a().port();
        var goal = side.a().port();
        assertTrue(LinePull.route(net, start, goal).isEmpty());
        net.connect(t.port(), side.b().port());
        var occupied = inside(main, 2, 4, 0);
        net.install(occupied);
        var route = LinePull.route(net, start, goal).orElseThrow();
        assertEquals(List.of(new Section.Pass(main.id(), 0, 6, 1), new Section.Pass(side.id(), 4, 0, 0)), route);
        var wire = Line.create(TYPE, .01, route);
        net.install(wire);
        assertEquals(10, net.path(wire.id()).length());
        assertTrue(net.mate(wire.a().port()).isEmpty());
        assertTrue(net.mate(wire.b().port()).isEmpty());
        assertTrue(LinePull.route(net, start, goal).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> net.install(Line.create(TYPE, .01, route)));
        net.disconnect(t.port());
        assertEquals(route, net.line(wire.id()).route());
    }

    @Test
    void movingAParentRefreshesDescendantsAndInvalidEditRollsBackAll() {
        var outer = straight(0, 15).withSlots(2);
        var middle = inside(outer, 12, 4, 1).withSlots(1);
        var inner = inside(middle, 3, 5, 0);
        net.installAll(List.of(inner, middle, outer));
        var oldPath = net.path(inner.id());
        assertThrows(IllegalArgumentException.class, () -> net.update(outer.edit(straight(1, 5).route(), List.of())));
        assertThrows(IllegalArgumentException.class,
                () -> net.update(outer.edit(outer.route(), List.of()).withSlots(1)));
        assertSame(oldPath, net.path(inner.id()));
        assertEquals(outer, net.line(outer.id()));
        net.update(outer.edit(straight(100, 115).route(), List.of()));
        assertEquals(at(109), net.path(inner.id()).at(0));
        assertEquals(at(107), net.path(inner.id()).at(2));
        assertTrue(net.nearby(at(8), 1).isEmpty());
        assertEquals(3, net.nearby(at(108), 1).size());
        assertThrows(IllegalStateException.class, () -> net.remove(inner.id(), 0));
    }

    @Test
    void removeMiddleAsOneEditPreservesReversedOccupantAndOuterInterfaces() {
        var path = straight(0, 30).withSlots(1);
        var passenger = inside(path, 25, 5, 0);
        net.installAll(List.of(passenger, path));
        var edits = new java.util.ArrayList<LineNetwork.Change>();
        net.observe(edits::add);
        net.removeSpan(path, 10, 20);
        var retained = net.line(passenger.id());
        assertEquals(1, edits.size());
        assertEquals(3, retained.route().size());
        assertEquals(20, net.path(passenger.id()).length());
        assertEquals(at(15), net.path(passenger.id()).at(10));
        var right = net.owner(path.b().port()).orElseThrow();
        assertEquals(new Section.Pass(right, 5, 0, 0), retained.route().getFirst());
        assertEquals(new Section.Pass(path.id(), 10, 5, 0), retained.route().getLast());
        assertEquals(List.of(at(20), at(10)), ((Section.Run) retained.route().get(1)).points());
        net.removeSpan(net.line(right), 0, 2);
        assertEquals(20, net.path(passenger.id()).length());
        assertEquals(at(25), net.path(passenger.id()).at(0));
    }
}
