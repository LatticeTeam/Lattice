package cn.kycraft.lattice.content.line;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LineNetworkTest {
    private static final ResourceLocation TYPE = ResourceLocation.parse("test:copper");
    private final LineNetwork net = new LineNetwork();
    private final Line.Port a = new Line.Port(UUID.randomUUID(), "1");
    private final Line.Port b = new Line.Port(UUID.randomUUID(), "1");

    private static Vec3 x(double distance) {
        return new Vec3(distance, 1, 0.5);
    }

    private static Section.Run line(double start, double end) {
        return new Section.Run(TYPE, List.of(x(start), x(end)));
    }

    private Line wire(Section... route) {
        return Line.create(TYPE, 0.01, List.of(route));
    }

    @Test
    void reversePassCutPreservesMaterialTerminalsAndOtherMembersAcrossReload() {
        LineStorage storage = new LineStorage();
        var n = storage.network;
        var pipe = wire(line(0, 40)).withSlots(2);
        UUID duct = pipe.id();
        n.install(pipe);
        Line other = wire(new Section.Pass(duct, 4, 20, 1));
        n.install(other);
        Line c = new Line(UUID.randomUUID(), 7, TYPE, 0.02, 0,
                List.of(line(42, 36), line(36, 32), new Section.Pass(duct, 32, 8, 0), line(8, 0)),
                Line.End.bare(), Line.End.bare(), new Label("A"),
                List.of(new Line.Attachment(TYPE, 18), new Line.Attachment(TYPE, 21)), Map.of(TYPE, "v1"));
        n.install(c);
        n.connect(c.a().port(), a);
        n.connect(c.b().port(), b);
        assertEquals(42, n.path(c.id()).length());
        assertEquals(x(24), n.path(c.id()).at(18));
        var changes = new ArrayList<LineNetwork.Change>();
        var unsubscribe = n.observe(changes::add);
        var pieces = n.cut(c.id(), 7, 18, LineNetwork.AtCut.B);
        unsubscribe.run();
        assertEquals(List.of(new LineNetwork.Change(List.of(c), pieces, List.of(), List.of())), changes);
        assertThrows(IllegalStateException.class, () -> n.cut(c.id(), 7, 18, LineNetwork.AtCut.B));
        var right = pieces.getLast();
        assertEquals(18, n.path(c.id()).length());
        assertEquals(24, n.path(right.id()).length());
        assertEquals(List.of(new Section.Pass(duct, 32, 24, 0)), n.members(duct).get(c.id()));
        assertEquals(List.of(new Section.Pass(duct, 24, 8, 0)), n.members(duct).get(right.id()));
        assertEquals(List.of(new Line.Attachment(TYPE, 0), new Line.Attachment(TYPE, 3)), right.attachments());
        assertTrue(pieces.getFirst().attachments().isEmpty());
        assertEquals(other, n.line(other.id()));
        assertTrue(storage.isDirty());
        var restored = LineStorage.load(storage.save(new CompoundTag(), null), null);
        assertFalse(restored.isDirty());
        var loaded = restored.network;
        assertEquals(n.lines(), loaded.lines());
        assertEquals(n.members(duct), loaded.members(duct));
        assertEquals(Optional.of(right.id()), loaded.owner(loaded.mate(b).orElseThrow()));
        assertEquals(Optional.of(c.id()), loaded.owner(loaded.mate(a).orElseThrow()));
        assertTrue(loaded.mate(pieces.getFirst().b().port()).isEmpty());
        assertTrue(loaded.mate(right.a().port()).isEmpty());
        assertTrue(loaded.nearby(x(24), 0.01).stream().anyMatch(s -> s.id().equals(right.id())));
    }

    @Test
    void oneHostDefinedMulticoreLineHasOnlyTwoExternalEnds() {
        var label = new Label("DL-1", Map.of("to", "A"));
        var hidden = Line.create(TYPE, 0, List.of()).labelled(label).withData(Map.of(TYPE, "nine-pin"));
        net.install(hidden);
        net.connect(hidden.a().port(), a);
        net.connect(hidden.b().port(), b);
        assertEquals(1, net.lines().size());
        assertEquals(2, hidden.interfaces().count());
        assertEquals(Optional.of(hidden.b().port()), net.mate(b));
        assertEquals(Optional.of(hidden.a().port()), net.mate(a));
        assertThrows(IllegalStateException.class, () -> net.connect(hidden.a().port(), b));
        assertEquals(0, net.chunkCount());
        assertThrows(IllegalArgumentException.class, () -> net.cut(hidden.id(), 0, 1, LineNetwork.AtCut.A));
        net.remove(hidden.id(), 0);
        assertTrue(net.links().isEmpty());
    }

    @Test
    void nestedLinesRejectCyclesAndOverlapsWithoutPartialChanges() {
        var outer = wire(line(0, 15), line(15, 40)).withSlots(1);
        var h = outer.id();
        var inner = wire(new Section.Pass(h, 30, 5, 0)).withSlots(1);
        var j = inner.id();
        net.installAll(List.of(inner, outer));
        assertThrows(IllegalArgumentException.class, () -> net.update(outer.edit(
                List.of(new Section.Pass(j, 0, 10, 0)), List.of())));
        var c = wire(new Section.Pass(j, 22, 0, 0));
        net.install(c);
        assertEquals(List.of(x(8), x(15), x(30)), net.path(c.id()).points());
        var adjacent = wire(new Section.Pass(h, 30, 40, 0));
        net.install(adjacent);
        assertThrows(IllegalArgumentException.class, () -> net.install(wire(new Section.Pass(h, 6, 2, 0))));
        assertThrows(IllegalArgumentException.class, () -> net.update(adjacent.edit(
                List.of(new Section.Pass(h, 29, 40, 0)), List.of())));
        assertEquals(adjacent, net.line(adjacent.id()));
        assertEquals(2, net.members(h).size());
        net.remove(c.id(), 0);
        net.remove(j, 0);
        net.remove(adjacent.id(), 0);
        net.remove(h, 0);
        assertEquals(0, net.chunkCount());
    }

    @Test
    void tenKilometresUseOnlyIntersectedChunksAndOnePickResult() {
        Vec3 start = new Vec3(.5, 64, .5), end = start.add(6000, 0, 8000);
        Line c = Line.create(TYPE, 0, List.of(new Section.Run(TYPE, List.of(start, end))));
        net.install(c);
        assertEquals(876, net.chunkCount());
        var middle = start.lerp(end, .5);
        var found = net.nearby(middle, 32);
        assertEquals(1, found.size());
        double distance = found.iterator().next().project(middle);
        assertEquals(5000, distance);
        net.cut(c.id(), 0, distance, LineNetwork.AtCut.REMOVE);
        assertTrue(net.mate(a).isEmpty());
        assertEquals(876, net.chunkCount());
        assertEquals(2, net.nearby(middle, .5).size());
    }

    @Test
    void changesAreAtomicAndAnEmptyFormerChunkIsReleased() {
        var c = wire(line(-33, -16), line(-16, -2));
        net.install(c);
        assertEquals(3, net.chunkCount());
        assertThrows(IllegalArgumentException.class,
                () -> net.update(c.edit(List.of(line(1, 2), line(3, 4)), List.of())));
        assertEquals(c, net.line(c.id()));
        var moved = c.edit(List.of(line(100, 101)), List.of());
        net.update(moved);
        assertTrue(net.nearby(x(-16), 2).isEmpty());
        assertEquals(1, net.chunkCount());
        assertTrue(net.mate(a).isEmpty());
        assertThrows(IllegalStateException.class, () -> net.update(moved));
        assertThrows(IllegalStateException.class, () -> net.remove(c.id(), 0));
        net.remove(c.id(), 1);
        assertEquals(0, net.chunkCount());
    }

    @Test
    void aMovingCollectorCanBridgeTwoWiresOnlyDuringOverlap() {
        var first = wire(line(0, 2), line(2, 4));
        var second = wire(line(5, 7));
        net.install(first);
        net.install(second);
        var separate = net.sweep(x(-1), x(9), .2);
        assertEquals(2, separate.size());
        assertTrue(separate.get(0).leave() < separate.get(1).enter());
        var bridge = net.sweep(x(-1), x(9), .59);
        assertEquals(2, bridge.size());
        assertEquals(.56, bridge.get(0).leave(), 1e-10);
        assertEquals(.54, bridge.get(1).enter(), 1e-10);
        var across = net.sweep(x(2).add(0, -2, 0), x(2).add(0, 2, 0), .49);
        assertEquals(List.of(new LineNetwork.Contact(first.id(), .375, .625)), across);
        assertEquals(1, net.sweep(x(2), x(2), 0).size());
        assertTrue(net.sweep(x(1).add(0, 1, 0), x(3).add(0, 1, 0), .5).isEmpty());
    }

    @Test
    void supportIsIndependentOfPortAndCutEndsAreFree() {
        var storage = new LineStorage();
        var pole = new Section.Anchor(UUID.randomUUID(), "pole");
        var end = new Section.Anchor(UUID.randomUUID(), "wall");
        var c = wire(line(0, 10).anchored(pole, end));
        var cosmetic = Line.create(TYPE, .05, List.of(line(0, -5).anchored(pole, end)));
        storage.network.install(c);
        storage.network.connect(c.a().port(), a);
        storage.network.connect(c.b().port(), b);
        storage.network.install(cosmetic);
        var loaded = LineStorage.load(storage.save(new CompoundTag(), null), null).network;
        assertEquals(Set.of(c.id(), cosmetic.id()), loaded.supportedBy(pole));
        assertEquals(Optional.of(c.a().port()), loaded.mate(a));
        var parts = loaded.cut(c.id(), 0, 4, LineNetwork.AtCut.REMOVE);
        assertEquals(Set.of(c.id(), cosmetic.id()), loaded.supportedBy(pole));
        assertEquals(Set.of(parts.getLast().id(), cosmetic.id()), loaded.supportedBy(end));
        assertTrue(loaded.mate(parts.getFirst().b().port()).isEmpty());
    }

    @Test
    void distantInstallationsAndRepinningDoNotRebuildTheLocalPath() {
        var c = wire(line(1, 9));
        net.install(c);
        var path = net.path(c.id());
        var candidates = net.nearby(x(4), .1);
        for (int i = 0; i < 1000; i++) net.install(wire(line(1000 + 20 * i, 1001 + 20 * i)));
        assertEquals(candidates, net.nearby(x(4), .1));
        var replacement = new Line.Port(UUID.randomUUID(), "1");
        net.connect(c.a().port(), a);
        net.disconnect(a);
        net.connect(c.a().port(), replacement);
        net.update(c.edit(c.route(), List.of()).labelled(new Label("updated")));
        assertSame(path, net.path(c.id()));
        assertEquals(Optional.of(c.a().port()), net.mate(replacement));
        assertEquals(candidates, net.nearby(x(4), .1));
    }

    @Test
    void exactMixedDirectionCornerStillHitsAZeroRadiusWire() {
        var run = new Section.Run(TYPE, List.of(new Vec3(-1, 1, 1), new Vec3(1, 1, -1)));
        var c = Line.create(TYPE, 0, List.of(run));
        net.install(c);
        assertEquals(1, net.nearby(new Vec3(0, 1, 0), 0).size());
    }
}
