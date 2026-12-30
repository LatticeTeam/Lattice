package cn.kycraft.lattice.content.cable;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CableNetworkTest {
    private static final ResourceLocation TYPE = ResourceLocation.parse("test:copper");
    private final CableNetwork net = new CableNetwork();
    private final Cable.Port a = new Cable.Port(UUID.randomUUID(), "1");
    private final Cable.Port b = new Cable.Port(UUID.randomUUID(), "1");
    private final Cable.Core core = new Cable.Core("blue", a, b);

    private static Vec3 x(double distance) {
        return new Vec3(distance, 1, 0.5);
    }

    private static Section.Run line(double start, double end) {
        return new Section.Run(TYPE, List.of(x(start), x(end)));
    }

    private Cable wire(Section... route) {
        return Cable.create(TYPE, 0.01, List.of(core), List.of(route));
    }

    @Test
    void reversePassCutPreservesMaterialTerminalsAndOtherMembersAcrossReload() {
        CableStorage storage = new CableStorage();
        var n = storage.network;
        UUID duct = UUID.randomUUID();
        n.install(new Bundle(duct, 2, List.of(line(0, 40))));
        Cable other = wire(new Section.Pass(duct, 4, 20, 1));
        n.install(other);
        Cable c = new Cable(UUID.randomUUID(), 7, TYPE, 0.02, List.of(core),
                List.of(line(42, 36), line(36, 32), new Section.Pass(duct, 32, 8, 0), line(8, 0)),
                List.of(new Cable.Attachment(TYPE, 18), new Cable.Attachment(TYPE, 21)), Map.of(TYPE, "v1"));
        n.install(c);
        assertEquals(42, n.path(c.id()).length());
        assertEquals(x(24), n.path(c.id()).at(18));
        var changes = new ArrayList<CableNetwork.Change>();
        var unsubscribe = n.observe(changes::add);
        var pieces = n.cut(c.id(), 7, 18, CableNetwork.AtCut.B);
        unsubscribe.run();
        assertEquals(List.of(new CableNetwork.Change(List.of(c), pieces)), changes);
        assertThrows(IllegalStateException.class, () -> n.cut(c.id(), 7, 18, CableNetwork.AtCut.B));
        var right = pieces.getLast();
        assertEquals(18, n.path(c.id()).length());
        assertEquals(24, n.path(right.id()).length());
        assertEquals(List.of(new Section.Pass(duct, 32, 24, 0)), n.members(duct).get(c.id()));
        assertEquals(List.of(new Section.Pass(duct, 24, 8, 0)), n.members(duct).get(right.id()));
        assertEquals(List.of(new Cable.Attachment(TYPE, 0), new Cable.Attachment(TYPE, 3)), right.attachments());
        assertTrue(pieces.getFirst().attachments().isEmpty());
        assertEquals(other, n.cable(other.id()));
        assertTrue(storage.isDirty());
        var restored = CableStorage.load(storage.save(new CompoundTag(), null), null);
        assertFalse(restored.isDirty());
        var loaded = restored.network;
        assertEquals(n.cables(), loaded.cables());
        assertEquals(n.members(duct), loaded.members(duct));
        assertEquals(Set.of(other.id(), right.id()), loaded.attached(b));
        loaded.remove(other.id(), 0);
        assertEquals(Set.of(c.id()), loaded.attached(a));
        assertTrue(loaded.peers(a).isEmpty());
        assertTrue(loaded.peers(b).isEmpty());
        assertTrue(loaded.nearby(x(24), 0.01).stream().anyMatch(s -> s.id().equals(right.id())));
    }

    @Test
    void hiddenAndMulticoreConnectionsDependOnlyOnPinMapping() {
        var a2 = new Cable.Port(a.device(), "2");
        var b2 = new Cable.Port(b.device(), "2");
        var hidden = Cable.create(TYPE, 0, List.of(core, new Cable.Core("red", a2, b2)), List.of());
        net.install(hidden);
        assertEquals(Set.of(b), net.peers(a));
        assertEquals(Set.of(a2), net.peers(b2));
        assertEquals(0, net.chunkCount());
        assertThrows(IllegalArgumentException.class, () -> net.cut(hidden.id(), 0, 1, CableNetwork.AtCut.A));
        net.remove(hidden.id(), 0);
        assertTrue(net.attached(b2).isEmpty());
    }

    @Test
    void nestedBundlesRejectCyclesAndOverlapsWithoutPartialChanges() {
        UUID h = UUID.randomUUID(), j = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> net.install(new Bundle(h, 1,
                List.of(new Section.Pass(h, 0, 1, 0)))));
        net.install(new Bundle(h, 1, List.of(line(0, 15), line(15, 40))));
        net.install(new Bundle(j, 1, List.of(new Section.Pass(h, 30, 5, 0))));
        var c = wire(new Section.Pass(j, 22, 0, 0));
        net.install(c);
        assertEquals(List.of(x(8), x(15), x(30)), net.path(c.id()).points());
        var adjacent = wire(new Section.Pass(h, 30, 40, 0));
        net.install(adjacent);
        assertThrows(IllegalArgumentException.class, () -> net.install(wire(new Section.Pass(h, 6, 2, 0))));
        assertThrows(IllegalArgumentException.class, () -> net.update(adjacent.edit(List.of(),
                List.of(new Section.Pass(h, 29, 40, 0)), List.of())));
        assertEquals(adjacent, net.cable(adjacent.id()));
        assertThrows(IllegalStateException.class, () -> net.removeBundle(h));
        assertEquals(2, net.members(h).size());
        net.remove(c.id(), 0);
        net.removeBundle(j);
        net.remove(adjacent.id(), 0);
        net.removeBundle(h);
        assertEquals(0, net.chunkCount());
    }

    @Test
    void tenKilometresUseOnlyIntersectedChunksAndOnePickResult() {
        Vec3 start = new Vec3(.5, 64, .5), end = start.add(6000, 0, 8000);
        Cable c = Cable.create(TYPE, 0, List.of(core), List.of(new Section.Run(TYPE, List.of(start, end))));
        net.install(c);
        assertEquals(876, net.chunkCount());
        var middle = start.lerp(end, .5);
        var found = net.nearby(middle, 32);
        assertEquals(1, found.size());
        double distance = found.iterator().next().project(middle);
        assertEquals(5000, distance);
        net.cut(c.id(), 0, distance, CableNetwork.AtCut.REMOVE);
        assertTrue(net.peers(a).isEmpty());
        assertEquals(876, net.chunkCount());
        assertEquals(2, net.nearby(middle, .5).size());
    }

    @Test
    void changesAreAtomicAndAnEmptyFormerChunkIsReleased() {
        var c = wire(line(-33, -16), line(-16, -2));
        net.install(c);
        assertEquals(3, net.chunkCount());
        assertThrows(IllegalArgumentException.class,
                () -> net.update(c.edit(List.of(), List.of(line(1, 2), line(3, 4)), List.of())));
        assertEquals(c, net.cable(c.id()));
        var moved = c.edit(List.of(), List.of(line(100, 101)), List.of());
        net.update(moved);
        assertTrue(net.nearby(x(-16), 2).isEmpty());
        assertEquals(1, net.chunkCount());
        assertTrue(net.peers(a).isEmpty());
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
        assertEquals(List.of(new CableNetwork.Contact(first.id(), .375, .625)), across);
        assertEquals(1, net.sweep(x(2), x(2), 0).size());
        assertTrue(net.sweep(x(1).add(0, 1, 0), x(3).add(0, 1, 0), .5).isEmpty());
    }

    @Test
    void supportIsIndependentOfPortAndCutEndsAreFree() {
        var storage = new CableStorage();
        var pole = new Section.Anchor(UUID.randomUUID(), "pole");
        var end = new Section.Anchor(UUID.randomUUID(), "wall");
        var c = wire(line(0, 10).anchored(pole, end));
        var cosmetic = Cable.create(TYPE, .05, List.of(), List.of(line(0, -5).anchored(pole, end)));
        storage.network.install(c);
        storage.network.install(cosmetic);
        var loaded = CableStorage.load(storage.save(new CompoundTag(), null), null).network;
        assertEquals(Set.of(c.id(), cosmetic.id()), loaded.supportedBy(pole));
        assertEquals(Set.of(b), loaded.peers(a));
        var parts = loaded.cut(c.id(), 0, 4, CableNetwork.AtCut.REMOVE);
        assertEquals(Set.of(c.id(), cosmetic.id()), loaded.supportedBy(pole));
        assertEquals(Set.of(parts.getLast().id(), cosmetic.id()), loaded.supportedBy(end));
        assertTrue(loaded.peers(a).isEmpty());
    }

    @Test
    void distantInstallationsAndRepinningDoNotRebuildTheLocalPath() {
        var c = wire(line(1, 9));
        net.install(c);
        var path = net.path(c.id());
        var candidates = net.nearby(x(4), .1);
        for (int i = 0; i < 1000; i++) net.install(wire(line(1000 + 20 * i, 1001 + 20 * i)));
        assertEquals(candidates, net.nearby(x(4), .1));
        var replacement = new Cable.Port(UUID.randomUUID(), "1");
        net.update(c.edit(List.of(new Cable.Core("blue", a, replacement)), c.route(), List.of()));
        assertSame(path, net.path(c.id()));
        assertEquals(Set.of(c.id()), net.attached(replacement));
        assertEquals(candidates, net.nearby(x(4), .1));
    }

    @Test
    void exactMixedDirectionCornerStillHitsAZeroRadiusWire() {
        var run = new Section.Run(TYPE, List.of(new Vec3(-1, 1, 1), new Vec3(1, 1, -1)));
        var c = Cable.create(TYPE, 0, List.of(core), List.of(run));
        net.install(c);
        assertEquals(1, net.nearby(new Vec3(0, 1, 0), 0).size());
    }
}
