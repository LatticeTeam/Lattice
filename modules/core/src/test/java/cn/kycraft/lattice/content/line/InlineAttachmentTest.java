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

import static org.junit.jupiter.api.Assertions.*;

class InlineAttachmentTest {
    private static final ResourceLocation TYPE = ResourceLocation.parse("test:slot");
    private static final ResourceLocation DEVICE = ResourceLocation.parse("test:isolator");
    private final LineStorage storage = new LineStorage();
    private final LineNetwork net = storage.network;
    private final Line carrier = Line.create(TYPE, .01, route(20)).withSlots(2).enclosed();
    private final Line.Attachment first = Line.Attachment.inline(DEVICE, 0, 5, 2);
    private final Line.Attachment last = Line.Attachment.inline(DEVICE, 0, 15, 2);

    private static List<Section> route(double x) {
        return List.of(new Section.Run(TYPE, List.of(Vec3.ZERO, new Vec3(x, 0, 0))));
    }

    private static LinePreset preset(int slot) {
        return new LinePreset(slot, LinePreset.Mode.FIXED, path -> Line.create(TYPE, 0, path));
    }

    @Test void bothJointsArePublishedTogetherAndPreservedOnReload() {
        var inserts = net.install(carrier, List.of(preset(0), preset(1)));
        var old = inserts.getFirst();
        var outer = new Line.Port(java.util.UUID.randomUUID(), "outside");
        net.connect(old.b().port(), outer);
        var changes = new ArrayList<LineNetwork.Change>();
        net.observe(changes::add);
        var next = net.attach(carrier, first);
        assertEquals(1, changes.size());
        assertEquals(2, changes.getFirst().connected().size());
        assertEquals(carrier.id(), next.id());
        assertTrue(net.fixedInsert(next.id(), 0).isEmpty());
        assertEquals(inserts.getLast(), net.fixedInsert(next.id(), 1).orElseThrow());
        var a = net.fixedInsertAt(next.id(), 0, 0).orElseThrow();
        var b = net.fixedInsertAt(next.id(), 0, 20).orElseThrow();
        assertEquals(old.id(), a.id());
        assertNotEquals(a.id(), b.id());
        assertEquals(old.b(), b.b());
        for (double at : new double[]{4, 5, 6}) assertTrue(net.fixedInsertAt(next.id(), 0, at).isEmpty());
        assertEquals(Optional.of(first.interfaces().getFirst().port()), net.mate(a.b().port()));
        assertEquals(Optional.of(first.interfaces().getLast().port()), net.mate(b.a().port()));
        assertThrows(IllegalStateException.class, () -> net.disconnect(b.a().port()));
        assertThrows(IllegalStateException.class, () -> net.disconnect(first.interfaces().getFirst().port()));
        var view = LineView.capture(net, Vec3.ZERO, 24, TYPE::equals).get(next.id()).getFirst();
        assertTrue(view.marks().stream().anyMatch(m -> m.kind() == LineView.Kind.INLINE
                && m.point().x == 5 && m.fitting().orElseThrow().equals(DEVICE)));
        var copy = LineStorage.load(storage.save(new CompoundTag(), null), null).network;
        assertEquals(Set.copyOf(net.links()), Set.copyOf(copy.links()));
        copy.detach(next, first);
        var wire = copy.fixedInsert(next.id(), 0).orElseThrow();
        assertEquals(old.id(), wire.id());
        assertEquals(old.a(), wire.a());
        assertEquals(old.b(), wire.b());
        assertEquals(Optional.of(outer), copy.mate(wire.b().port()));
        assertEquals(1, copy.links().size());
    }

    @Test void twoDevicesKeepTheirLengthsAndCanBeRemovedInEitherOrder() {
        net.install(carrier, List.of(preset(0)));
        var next = net.attach(net.attach(carrier, first), last);
        var neutral = net.fixedInsertAt(next.id(), 0, 10).orElseThrow();
        var joints = Set.copyOf(net.links());
        net.reshape(Map.of(next, route(40)));
        assertEquals(joints, Set.copyOf(net.links()));
        assertEquals(18, net.path(neutral.id()).length());
        var moved = net.line(carrier.id());
        assertEquals(10, moved.attachments().getFirst().distance());
        assertEquals(2, moved.attachments().getFirst().length());
        assertThrows(IllegalArgumentException.class, () -> net.reshape(Map.of(moved, route(3))));
        assertEquals(moved, net.line(carrier.id()));
        var one = net.detach(moved, moved.attachments().getFirst());
        assertEquals(2, net.links().size());
        assertEquals(29, net.path(net.fixedInsertAt(one.id(), 0, 20).orElseThrow().id()).length());
        net.remove(one.id(), one.revision());
        assertTrue(net.lines().isEmpty());
        assertTrue(net.links().isEmpty());
    }

    @Test void overlappingDevicesAndAttemptsToFillTheGapAreAtomic() {
        net.install(carrier, List.of(preset(0)));
        var next = net.attach(carrier, first);
        var changes = new ArrayList<LineNetwork.Change>();
        net.observe(changes::add);
        assertThrows(IllegalStateException.class, () -> net.attach(carrier, last));
        assertThrows(IllegalArgumentException.class, () -> net.attach(next, Line.Attachment.inline(DEVICE, 0, 7, 3)));
        assertThrows(IllegalArgumentException.class, () -> net.attach(next, Line.Attachment.inline(DEVICE, 0, 1, 2)));
        assertThrows(IllegalArgumentException.class, () -> net.install(Line.create(TYPE, 0,
                List.of(new Section.Pass(next.id(), 6, 4, 0)))));
        assertThrows(IllegalStateException.class, () -> net.update(next.edit(next.route(), List.of())));
        assertEquals(2, net.links().size());
        assertTrue(changes.isEmpty());
        assertEquals(1, ((Section.Pass) LinePull.route(net, carrier.a().port(),
                carrier.b().port()).orElseThrow().getFirst()).slot());
    }

    @Test void branchTapKeepsItsMaterialPositionAndExternalLink() {
        var tap = Line.End.bare();
        var tag = new Line.Attachment(TYPE, 12, Label.EMPTY, Optional.of(tap));
        var old = net.install(carrier, List.of(new LinePreset(0, LinePreset.Mode.FIXED,
                path -> Line.create(TYPE, 0, path).edit(path, List.of(tag))))).getFirst();
        var remote = new Line.Port(java.util.UUID.randomUUID(), "remote");
        net.connect(tap.port(), remote);
        assertThrows(IllegalArgumentException.class, () -> net.attach(carrier, Line.Attachment.inline(DEVICE, 0, 12, 1)));
        var next = net.attach(carrier, first);
        var end = net.fixedInsertAt(next.id(), 0, 12).orElseThrow();
        assertEquals(6, end.attachments().getFirst().distance());
        assertEquals(Optional.of(end.id()), net.owner(tap.port()));
        net.detach(next, first);
        assertEquals(List.of(tag), net.line(old.id()).attachments());
        assertEquals(Optional.of(remote), net.mate(tap.port()));
    }
}
