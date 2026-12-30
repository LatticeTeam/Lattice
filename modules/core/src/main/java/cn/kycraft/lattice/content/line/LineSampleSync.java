package cn.kycraft.lattice.content.line;

import net.minecraft.client.Minecraft;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.ChunkWatchEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.List;
import java.util.function.Consumer;

/** Chunk subscription and transport for sample data, independent of geometry snapshots. */
@EventBusSubscriber(modid = "lattice")
final class LineSampleSync {
    static final int PAGE_BYTES = 512 * 1024;
    static final LineSampleStore CLIENT = new LineSampleStore();

    record Update(ResourceLocation dimension, long chunk, List<LineSampleStore.Entry> entries)
            implements CustomPacketPayload {
        static final Type<Update> TYPE = new Type<>(LineRouting.type("line_samples"));
        static final StreamCodec<RegistryFriendlyByteBuf, Update> CODEC = StreamCodec.of((buf, packet) -> {
            buf.writeResourceLocation(packet.dimension);
            buf.writeLong(packet.chunk);
            buf.writeCollection(packet.entries, (b, entry) -> {
                b.writeUUID(entry.key().line());
                b.writeResourceLocation(entry.key().type().id);
                b.writeVarInt(entry.key().visit());
                b.writeByteArray(entry.bytes());
                b.writeVarInt(entry.flags());
            });
        }, buf -> new Update(buf.readResourceLocation(), buf.readLong(), buf.readList(b -> {
            var key = new LineSampleStore.Key(b.readUUID(), LineData.resolve(b.readResourceLocation()), b.readVarInt());
            return new LineSampleStore.Entry(key, b.readByteArray(), b.readVarInt());
        })));

        @Override
        public Type<Update> type() { return TYPE; }
    }

    @SubscribeEvent
    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(Update.TYPE, Update.CODEC, (update, context) -> Client.accept(update));
    }

    @SubscribeEvent
    static void load(ChunkEvent.Load event) {
        if (LineData.enabled() && event.getLevel() instanceof ServerLevel level)
            LineNetwork.get(level).setChunkLoaded(event.getChunk().getPos().toLong(), true);
    }

    @SubscribeEvent
    static void unload(ChunkEvent.Unload event) {
        if (LineData.enabled() && event.getLevel() instanceof ServerLevel level)
            LineNetwork.get(level).setChunkLoaded(event.getChunk().getPos().toLong(), false);
    }

    // Leave headroom for the payload identifier and framing on large, densely cabled chunks.
    static void send(ResourceLocation dimension, long chunk, List<LineSampleStore.Entry> entries, Consumer<Update> send) {
        int start = 0, size = 0;
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.get(i);
            int bytes = 36 + entry.key().type().id.toString().length() + entry.bytes().length;
            if (i > start && size + bytes > PAGE_BYTES) {
                send.accept(new Update(dimension, chunk, entries.subList(start, i)));
                size = 0;
                start = i;
            }
            size += bytes;
        }
        if (start < entries.size()) send.accept(new Update(dimension, chunk, entries.subList(start, entries.size())));
    }

    @SubscribeEvent
    static void sent(ChunkWatchEvent.Sent event) {
        if (!LineData.enabled()) return;
        var level = event.getLevel();
        long chunk = event.getPos().toLong();
        send(level.dimension().location(), chunk, LineNetwork.get(level).samples().snapshot(chunk),
                update -> PacketDistributor.sendToPlayer(event.getPlayer(), update));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    static void tick(LevelTickEvent.Post event) {
        if (!LineData.enabled() || !(event.getLevel() instanceof ServerLevel level)) return;
        LineNetwork.get(level).samples().flush((chunk, entries) ->
                send(level.dimension().location(), chunk, entries, update ->
                        PacketDistributor.sendToPlayersTrackingChunk(level, new ChunkPos(chunk), update)));
    }

    @EventBusSubscriber(modid = "lattice", value = Dist.CLIENT)
    static final class Client {
        static void accept(Update update) {
            var level = Minecraft.getInstance().level;
            if (level != null && level.dimension().location().equals(update.dimension))
                CLIENT.receive(update.chunk, update.entries);
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        static void tick(ClientTickEvent.Post event) {
            CLIENT.endTick();
        }

        @SubscribeEvent
        static void unload(ChunkEvent.Unload event) {
            if (event.getLevel() == Minecraft.getInstance().level) CLIENT.forget(event.getChunk().getPos().toLong());
        }

        @SubscribeEvent
        static void clear(LevelEvent.Unload event) {
            if (event.getLevel().isClientSide()) CLIENT.clearClient();
        }
    }
}
