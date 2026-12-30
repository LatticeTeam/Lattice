package cn.kycraft.lattice.content.line;

import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LineSocketTest {
    private static final ResourceLocation RJ45 = ResourceLocation.parse("test:rj45");
    private static final ResourceLocation LC = ResourceLocation.parse("test:lc");
    private final LineStorage storage = new LineStorage();
    private final LineNetwork net = storage.network;
    private final LineSocket socket = new LineSocket(new Line.Port(UUID.randomUUID(), "1"), RJ45,
            new Vec3(-18.2, 5, 9), new Vec3(1, 0, 0));
    private final Line.End end = new Line.End(UUID.randomUUID(), Optional.of(RJ45), new Label("A"));
    private final Line.End other = new Line.End(UUID.randomUUID(), Optional.of(LC), Label.EMPTY);
    private final Line cable = Line.create(ResourceLocation.parse("test:wire"), .003,
            List.of(LineRouting.conduit(socket.point(), socket.point().add(1, 0, 0)))).withEnds(end, other);

    @Test
    void matchingIsSymmetricAndSurvivesReloadAndEdits() {
        net.installSocket(socket);
        net.install(cable);
        assertThrows(IllegalArgumentException.class, () -> net.connect(other.port(), socket.port()));
        assertThrows(IllegalArgumentException.class, () -> net.connect(socket.port(), other.port()));
        assertTrue(net.links().isEmpty());
        net.connect(socket.port(), end.port());
        var changed = new Line.End(end.id(), other.fitting(), end.label());
        assertThrows(IllegalArgumentException.class,
                () -> net.update(cable.edit(cable.route(), List.of()).withEnds(changed, other)));
        assertEquals(cable, net.line(cable.id()));
        var copy = LineStorage.load(storage.save(new CompoundTag(), null), null).network;
        assertEquals(socket, copy.socket(socket.port()).orElseThrow());
        assertEquals(Optional.of(socket.port()), copy.mate(end.port()));
        assertTrue(copy.sockets(socket.section()).contains(socket));
        copy.removeSocket(socket.port());
        assertTrue(copy.mate(end.port()).isEmpty());
        assertTrue(copy.socket(socket.port()).isEmpty());
        assertTrue(copy.sockets(socket.section()).isEmpty());
        assertEquals(cable, copy.line(cable.id()));
    }

    @Test
    void unpluggingChangesBothViewsWithoutEditingTheCable() {
        net.installSocket(socket);
        net.install(cable);
        var loose = view();
        assertFalse(loose.marks().getFirst().connected());
        assertFalse(LineView.Mark.socket(net, socket).connected());
        var version = net.geometryVersion();
        net.connect(end.port(), socket.port());
        assertTrue(net.geometryVersion() > version);
        var seated = view();
        assertTrue(seated.marks().getFirst().connected());
        assertEquals(Optional.of(RJ45), seated.marks().getFirst().fitting());
        assertEquals(Optional.of(LC), seated.marks().getLast().fitting());
        assertFalse(seated.marks().getLast().connected());
        var mark = LineView.Mark.socket(net, socket);
        assertTrue(mark.connected());
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            var panel = new LineViews.Panel(RJ45, socket.section(), true, List.of(mark));
            LineViews.Panel.CODEC.encode(buf, panel);
            assertEquals(panel, LineViews.Panel.CODEC.decode(buf));
            var update = new LineViews.Update(RJ45, cable.id(), true, seated);
            LineViews.Update.CODEC.encode(buf, update);
            assertEquals(update, LineViews.Update.CODEC.decode(buf));
        } finally {
            buf.release();
        }
        version = net.geometryVersion();
        assertTrue(net.disconnect(end.port()));
        assertTrue(net.geometryVersion() > version);
        assertEquals(loose, view());
        assertFalse(LineView.Mark.socket(net, socket).connected());
        assertEquals(cable, net.line(cable.id()));
    }

    private LineView view() {
        return LineView.capture(net, socket.point(), 3, t -> true).get(cable.id()).getFirst();
    }
}
