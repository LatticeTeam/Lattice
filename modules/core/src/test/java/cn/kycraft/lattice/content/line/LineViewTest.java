package cn.kycraft.lattice.content.line;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LineViewTest {
    private static final ResourceLocation CABLE = ResourceLocation.parse("test:ethernet");
    private final LineNetwork net = new LineNetwork();

    private Line create(Vec3... points) {
        var line = Line.create(CABLE, .04, List.of(LineRouting.conduit(points)))
                .labelled(new Label("SW-A", Map.of("internal", "private")));
        net.install(line);
        return line;
    }

    @Test
    void clipsLongSpanWithoutInventingEndsOrSendingInternalData() {
        var line = create(new Vec3(-5000, 0, 0), new Vec3(5000, 0, 0));
        assertTrue(LineView.capture(net, Vec3.ZERO, 32, type -> false).isEmpty());
        var view = LineView.capture(net, Vec3.ZERO, 32, CABLE::equals).get(line.id()).getFirst();
        assertEquals(2, view.points().size());
        assertEquals(-32.04, view.points().getFirst().x, 1e-9);
        assertEquals(32.04, view.points().getLast().x, 1e-9);
        assertTrue(view.marks().isEmpty());
        assertEquals(new Label("SW-A"), view.label());
    }

    @Test
    void sightStopsAtWallAndChoosesEndAttachmentOrLine() {
        var line = create(new Vec3(0, 1, 0), new Vec3(4, 1, 0));
        var tag = new Line.Attachment(CABLE, 2, new Label("PATCH"), Optional.empty());
        var end = new Line.End(line.a().id(), Optional.empty(), new Label("A01"));
        net.update(line.edit(line.route(), List.of(tag)).withEnds(end, line.b()));
        var view = LineView.capture(net, Vec3.ZERO, 8, CABLE::equals).get(line.id()).getFirst();
        var eye = new Vec3(2, 1, 3);
        assertTrue(view.pick(eye, new Vec3(2, 1, 1), .01).isEmpty());
        var hit = view.pick(eye, new Vec3(2, 1, -1), .01).orElseThrow();
        assertEquals("PATCH", view.labelAt(hit, .18).text());
        assertEquals("A01", view.labelAt(new Vec3(0, 1, 0), .18).text());
        assertEquals("SW-A", view.labelAt(new Vec3(3, 1, 0), .18).text());
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            var update = new LineViews.Update(CABLE, line.id(), true, view);
            LineViews.Update.CODEC.encode(buf, update);
            assertEquals(update, LineViews.Update.CODEC.decode(buf));
            var remove = new LineViews.Update(CABLE, line.id(), true, null);
            LineViews.Update.CODEC.encode(buf, remove);
            assertEquals(remove, LineViews.Update.CODEC.decode(buf));
        } finally {
            buf.release();
        }
    }

    @Test
    void neverDrawsShortcutAcrossAnInvisibleExcursion() {
        var line = create(Vec3.ZERO, new Vec3(50, 0, 0), new Vec3(50, 0, 2), new Vec3(0, 0, 2));
        var parts = LineView.capture(net, Vec3.ZERO, 5, CABLE::equals).get(line.id());
        assertEquals(2, parts.size());
        assertEquals(LineView.Kind.A, parts.getFirst().marks().getFirst().kind());
        assertEquals(LineView.Kind.B, parts.getLast().marks().getFirst().kind());
    }

    @Test
    void devicePathReversesFromTerminalToEntranceWithoutChangingMaterial() {
        var pos = new BlockPos(13, 25, -18);
        var entry = new LineEntry(new Line.Port(UUID.randomUUID(), "ETH2"), List.of(
                new Vec3(.125, 1, .8), new Vec3(.125, .5, .8), new Vec3(.375, .5, .8)));
        var outward = net.preview(entry.sections(net, pos, false));
        var inward = net.preview(entry.sections(net, pos, true));
        assertEquals(inward.points().reversed(), outward.points());
        assertEquals(.75, inward.length(), 1e-9);
        assertEquals(entry.entrance(pos), outward.at(outward.length()));
    }

    @Test
    void separateStrandsKeepOffsetsThroughReloadCutAndCarrierRemoval() {
        var storage = new LineStorage();
        var n = storage.network;
        var trunk = Line.create(CABLE, .05, List.of(LineRouting.conduit(Vec3.ZERO, new Vec3(0, 3, 0)))).withSlots(6);
        n.install(trunk);
        var left = new Vec3(-.01, 0, .008);
        var right = new Vec3(.01, 0, -.008);
        var a = Line.create(CABLE, .0034, List.of(new Section.Pass(trunk.id(), 3, 0, 1, left)));
        var b = Line.create(CABLE, .0034, List.of(new Section.Pass(trunk.id(), 0, 3, 2, right)));
        n.installAll(List.of(a, b));
        assertEquals(2, n.members(trunk.id()).size());
        var loaded = LineStorage.load(storage.save(new net.minecraft.nbt.CompoundTag(), null), null).network;
        loaded.removeSpan(loaded.line(trunk.id()), 1, 2);
        for (double y : new double[]{.25, 1.5, 2.75}) {
            assertEquals(left.add(0, y, 0), loaded.path(a.id()).at(3 - y));
            assertEquals(right.add(0, y, 0), loaded.path(b.id()).at(y));
        }
        var parts = loaded.cut(a.id(), loaded.line(a.id()).revision(), .25, LineNetwork.AtCut.REMOVE);
        loaded.remove(trunk.id(), loaded.line(trunk.id()).revision());
        assertEquals(left, loaded.path(parts.getLast().id()).at(2.75));
        assertEquals(right, loaded.path(b.id()).at(0));
    }
}
