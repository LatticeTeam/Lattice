package cn.kycraft.lattice.content.line;

import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class LineDataTest {
    private static final ResourceLocation TYPE = ResourceLocation.parse("test:sampled_wire");
    private static final LineData ICE = LineData.register(ResourceLocation.parse("test:ice"),
            LineData.packed(16, 2).persistent().synchronizedToClient().track(TYPE, 32));
    private static final LineData TEMP = LineData.register(ResourceLocation.parse("test:temperature"),
            LineData.perLength(1, 8).defaultValue(20).persistent());
    private static final LineData LIVE = LineData.register(ResourceLocation.parse("test:live"),
            LineData.packed(5, 3).synchronizedToClient());

    private final LineNetwork net = new LineNetwork();

    private static Vec3 x(double x) { return new Vec3(x, 64, .5); }

    private Line line(Vec3... points) {
        Line line = Line.create(TYPE, .02, List.of(new Section.Run(TYPE, List.of(points))));
        net.install(line);
        return line;
    }

    @Test void packingHandlesEveryBitWidthWithoutAffectingNeighboursOrGeometry() {
        var wire = line(x(0), x(16));
        var random = new Random(123);
        long version = net.geometryVersion();
        for (int bits = 1; bits <= 32; bits++) {
            int mask = -1 >>> (32 - bits);
            int initial = mask & 13;
            var type = LineData.register(ResourceLocation.parse("test:width_" + bits),
                    LineData.packed(29, bits).defaultValue(initial));
            var view = net.data(wire.id(), type);
            var part = view.parts().getFirst();
            assertTrue(view.isEmpty());
            int[] values = new int[29];
            for (int slot = 0; slot < values.length; slot++) {
                assertEquals(initial, part.get(slot));
                values[slot] = slot == 0 ? initial ^ mask : random.nextInt() & mask;
                part.set(slot, values[slot]);
            }
            assertEquals((bits * 29 + 7) / 8, net.samples().bytes(0, part.key).length);
            for (int slot = 28; slot >= 0; slot--) {
                assertEquals(values[slot], part.get(slot));
                part.set(slot, initial);
            }
            assertTrue(view.isEmpty());
            if (bits < 32) assertThrows(IllegalArgumentException.class, () -> part.set(0, mask + 1));
        }
        assertFalse(net.samples().isDirty());
        assertEquals(version, net.geometryVersion());
        assertEquals(wire, net.line(wire.id()));
    }

    @Test void lengthCellsContinueAcrossChunksAndOnlyTheLastCellIsShortened() {
        var wire = line(x(-.25), x(16.5));
        var view = net.data(wire.id(), TEMP);
        assertEquals(List.of(16, 1), view.parts().stream().map(LineSamples.Part::size).toList());
        assertEquals(0, view.parts().getFirst().chunk());
        assertEquals(ChunkPos.asLong(1, 0), view.parts().getLast().chunk());
        view.set(.05, 7);
        assertEquals(7, view.get(x(.7).add(0, .5, 0)));
        view.set(x(.75), 12);
        assertEquals(12, view.get(1));
        assertEquals(20, view.get(2));
        var part = view.parts().getLast();
        assertEquals(16.75, part.distance(0, 1));
        view.set(16.75, 50);
        assertEquals(50, view.get(16));
        var seen = new ArrayList<Double>();
        view.visit(16.75, 14.4, (p, slot) -> seen.add(p.distance(slot, 0)));
        assertEquals(List.of(16d, 15d, 14d), seen);
        assertThrows(IllegalArgumentException.class, () -> view.get(-1));
        assertThrows(IllegalArgumentException.class, () -> view.get(Double.NaN));
    }

    @Test void returningToAChunkKeepsSeparateSlotsAndSchedulesOnlyLoadedParts() {
        net.setChunkLoaded(0, true);
        var wire = line(x(0), x(20), x(8));
        var view = net.data(wire.id(), ICE);
        assertEquals(3, view.parts().size());
        view.set(0, 1);
        view.set(24, 3);
        assertEquals(2, net.samples().snapshot(0).size());
        var first = view.parts().getFirst();
        var last = view.parts().getLast();
        assertEquals(1, first.get(0));
        assertEquals(3, last.get(0));
        assertEquals(1, last.visit());
        assertEquals(first.random(4).nextLong(), first.random(4).nextLong());
        assertNotEquals(first.random(4).nextLong(), last.random(4).nextLong());
        var visits = new ArrayList<LineSamples.Part>();
        for (int tick = 0; tick < 32; tick++) net.forEachDue(ICE, tick, visits::add);
        assertEquals(2, visits.size());
        assertTrue(visits.containsAll(List.of(first, last)));
        net.setChunkLoaded(0, false);
        net.forEachDue(ICE, 32, p -> fail("Unloaded part still scheduled"));
        net.setChunkLoaded(0, true);
        assertEquals(3, net.data(wire.id(), ICE).get(24));
        assertFalse(net.samples().snapshot(0).isEmpty());
    }

    @Test void snapshotsAreIndependentOfSubsequentEditsAndNeverReplayTransientFlags() {
        var wire = line(x(0), x(16));
        var view = net.data(wire.id(), ICE);
        var store = net.samples();
        var part = view.parts().getFirst();
        part.set(15, 3);
        part.signal(0x8000);
        net.data(wire.id(), TEMP).set(0, 15);
        var snapshot = store.snapshot(0);
        assertEquals(1, snapshot.size());
        assertEquals(0, snapshot.getFirst().flags());
        assertArrayEquals(new byte[]{0,0,0,(byte) 0xc0}, snapshot.getFirst().bytes());
        var client = new LineSampleStore();
        var read = new LineSamples(client, null, wire.id(), ICE, net.path(wire.id()));
        client.receive(0, roundTrip(snapshot));
        assertEquals(3, read.get(16));
        assertThrows(IllegalStateException.class, () -> read.set(1, 3));
        part.set(15, 0);
        part.signal(4);
        assertEquals(0x8004, part.flags());
        store.flush((chunk, updates) -> {
            assertEquals(1, updates.size());
            assertEquals(0, updates.getFirst().bytes().length);
            client.receive(chunk, roundTrip(updates));
        });
        assertTrue(read.isEmpty());
        assertEquals(0x8004, read.parts().getFirst().flags());
        client.endTick();
        assertEquals(0, read.parts().getFirst().flags());
        assertEquals(0, part.flags());
        store.flush((c, u) -> fail("Repeated delta"));
        client.receive(0, snapshot);
        assertEquals(3, read.get(16));
        client.forget(0);
        assertTrue(read.isEmpty());
        assertThrows(IllegalStateException.class, () -> TEMP.client(wire.id(), net.path(wire.id())));
    }

    private List<LineSampleStore.Entry> roundTrip(List<LineSampleStore.Entry> entries) {
        var update = new LineSampleSync.Update(TYPE, 0, entries);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        try {
            LineSampleSync.Update.CODEC.encode(buffer, update);
            var result = LineSampleSync.Update.CODEC.decode(buffer);
            assertEquals(TYPE, result.dimension());
            assertEquals(0, result.chunk());
            assertFalse(buffer.isReadable());
            return result.entries();
        } finally {
            buffer.release();
        }
    }

    @Test void denseUpdatesSplitBetweenWholeChunkVisits() {
        var wire = line(x(0), x(16));
        var key = net.data(wire.id(), ICE).parts().getFirst().key;
        var bytes = new byte[LineSampleSync.PAGE_BYTES / 2];
        var updates = List.of(new LineSampleStore.Entry(key, bytes, 1),
                new LineSampleStore.Entry(key, bytes, 2));
        var pages = new ArrayList<LineSampleSync.Update>();
        LineSampleSync.send(TYPE, 0, updates, pages::add);
        assertEquals(2, pages.size());
        assertEquals(1, pages.getFirst().entries().getFirst().flags());
        assertEquals(2, pages.getLast().entries().getFirst().flags());
        var oversize = LineData.register(ResourceLocation.parse("test:oversize"),
                LineData.packed(LineSampleSync.PAGE_BYTES + 1, 8).synchronizedToClient());
        assertThrows(IllegalArgumentException.class, () -> net.data(wire.id(), oversize).set(0, 1));
        assertTrue(net.samples().snapshot(0).isEmpty());
    }

    @Test void saveLoadRetainsOnlyPersistentChannelsWithoutReplay() {
        var wire = line(x(0), x(16));
        var part = net.data(wire.id(), ICE).parts().getFirst();
        part.set(5, 2);
        part.signal(32);
        net.data(wire.id(), TEMP).set(1, 0);
        net.data(wire.id(), LIVE).set(1, 3);
        var tag = net.samples().save(new CompoundTag(), RegistryAccess.EMPTY);
        part.set(5, 0);
        var copy = LineSampleStore.load(tag, RegistryAccess.EMPTY);
        assertEquals(2, copy.read(part, 5));
        assertEquals(0, copy.read(net.data(wire.id(), TEMP).parts().getFirst(), 1));
        assertEquals(0, copy.read(net.data(wire.id(), LIVE).parts().getFirst(), 0));
        assertEquals(1, copy.snapshot(0).size());
        assertEquals(0, copy.snapshot(0).getFirst().flags());
        copy.flush((c,u) -> fail("Replayed old update"));
    }

    @Test void metadataAndFailedEditsKeepDataButReroutingAndRemovalClearIt() {
        var wire = line(x(0), x(16));
        var view = net.data(wire.id(), ICE);
        view.set(1, 3);
        var revised = wire.edit(wire.route(), List.of());
        net.update(revised);
        assertThrows(IllegalStateException.class, () -> net.remove(wire.id(), 0));
        assertEquals(3, view.get(1));
        var moved = revised.edit(List.of(new Section.Run(TYPE, List.of(x(16), x(32)))), List.of());
        net.update(moved);
        assertTrue(net.samples().snapshot(0).isEmpty());
        assertThrows(IllegalStateException.class, () -> view.set(0, 1));
        var current = net.data(moved.id(), ICE);
        current.set(1, 1);
        net.remove(moved.id(), moved.revision());
        assertTrue(net.samples().snapshot(ChunkPos.asLong(1,0)).isEmpty());
    }

    @Test void midpointOnBoundaryUsesItsWorldChunkInEitherDirection() {
        var forward = net.data(line(x(15.5), x(17.5)).id(), TEMP);
        assertEquals(1, forward.parts().size());
        assertEquals(1, forward.parts().getFirst().chunk());
        var back = net.data(line(x(16.5), x(14.5)).id(), TEMP);
        assertEquals(1, back.parts().getFirst().chunk());
        assertEquals(0, back.parts().getLast().chunk());
        var corner = line(new Vec3(-.5, 64, .5), new Vec3(.5, 64, -.5));
        var once = LineData.register(ResourceLocation.parse("test:corner"), LineData.perLength(2, 8).synchronizedToClient());
        var view = net.data(corner.id(), once);
        assertEquals(1, view.parts().size());
        assertEquals(ChunkPos.asLong(0, -1), view.parts().getFirst().chunk());
        view.set(0, 1);
        net.remove(corner.id(), corner.revision());
        assertTrue(net.samples().snapshot(ChunkPos.asLong(0, -1)).isEmpty());
    }

    @Test void veryFineLengthLayoutNeedsOnlyPartMetadataUntilFirstWrite() {
        var fine = LineData.register(ResourceLocation.parse("test:fine"), LineData.perLength(.00001, 1));
        var view = net.data(line(x(0), x(10_000)).id(), fine);
        assertEquals(625, view.parts().size());
        assertEquals(1_000_000_000, view.parts().stream().mapToInt(LineSamples.Part::size).sum());
        assertTrue(view.isEmpty());
        var fractional = LineData.register(ResourceLocation.parse("test:fraction"), LineData.perLength(.3, 1));
        assertEquals(7, net.data(line(x(0), x(2.1)).id(), fractional).parts().getFirst().size());
    }

    @Test void changingTheHostInvalidatesTheResolvedPathOfItsPassenger() {
        var host = Line.create(TYPE, 0, List.of(new Section.Run(TYPE, List.of(x(0),x(16))))).withSlots(1);
        net.install(host);
        var child = Line.create(TYPE, 0, List.of(new Section.Pass(host.id(), 0, 16, 0)));
        net.install(child);
        net.setChunkLoaded(0, true);
        var old = net.data(child.id(), ICE);
        old.set(0, 2);
        net.update(host.edit(List.of(new Section.Run(TYPE, List.of(x(16), x(32)))), List.of()));
        assertThrows(IllegalStateException.class, () -> old.get(0));
        assertTrue(net.data(child.id(), ICE).isEmpty());
        assertTrue(net.samples().snapshot(0).isEmpty());
        net.forEachDue(ICE, 0, p -> fail("Old path still in update bucket"));
    }

    @Test void tenKilometreWireOnlySchedulesTheLoadedChunk() {
        var wire = line(x(0), x(10_000));
        net.setChunkLoaded(315, true);
        var view = net.data(wire.id(), ICE);
        assertEquals(625, view.parts().size());
        var visits = new ArrayList<LineSamples.Part>();
        for (int t = 0; t < 32; t++) net.forEachDue(ICE, t, visits::add);
        assertEquals(1, visits.size());
        assertEquals(315, visits.getFirst().chunk());
        assertTrue(view.isEmpty());
        view.set(5042, 1);
        assertEquals(4, net.samples().snapshot(315).getFirst().bytes().length);
        assertTrue(net.samples().snapshot(314).isEmpty());
    }
}
