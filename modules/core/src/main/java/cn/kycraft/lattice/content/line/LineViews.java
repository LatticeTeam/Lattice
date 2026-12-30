package cn.kycraft.lattice.content.line;

import cn.kycraft.lattice.content.line.client.LineRenderers;
import net.minecraft.core.SectionPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/** Opt-in delivery of local cable geometry to nearby players. The server retains the authoritative network. */
@EventBusSubscriber(modid = "lattice")
public final class LineViews {
    private LineViews() {}

    private static final Set<ResourceLocation> TYPES = ConcurrentHashMap.newKeySet();
    private static final Set<ResourceLocation> INLINE = ConcurrentHashMap.newKeySet();
    private static final Set<ResourceLocation> FITTINGS = ConcurrentHashMap.newKeySet();
    private static final Map<ServerPlayer, Watch> WATCHES = new WeakHashMap<>();

    /** Opts a line type into geometry and visible text synchronization during common setup. */
    public static void register(ResourceLocation type) {
        TYPES.add(type);
    }

    /** Syncs local views of this carrier type only while it holds two-ended attachments.
     * Register the carrier renderer separately on the client to draw the inline marks. */
    public static void registerInline(ResourceLocation carrierType) {
        INLINE.add(carrierType);
    }

    /** Opts a socket family into nearby panel rendering, including unoccupied receptacles. */
    public static void registerSockets(ResourceLocation fitting) {
        FITTINGS.add(fitting);
    }

    private record Watch(ResourceLocation dimension, SectionPos section, long version, Map<UUID, List<LineView>> parts,
                         Map<Long, List<LineView.Mark>> panels) {}

    private static Map<Long, List<LineView.Mark>> panels(LineNetwork network, SectionPos centre) {
        if (FITTINGS.isEmpty()) return Map.of();
        var panels = new HashMap<Long, List<LineView.Mark>>();
        SectionPos.cube(centre, 4).forEach(section -> {
            long key = section.asLong();
            var sockets = network.sockets(key);
            if (sockets.isEmpty()) return;
            var marks = sockets.stream().filter(s -> FITTINGS.contains(s.fitting()))
                    .map(s -> LineView.Mark.socket(network, s)).toList();
            if (!marks.isEmpty()) panels.put(key, marks);
        });
        return panels;
    }

    /** Rechecks local geometry on edits and section changes, sending only changed or removed lines. */
    @SubscribeEvent
    public static void tick(PlayerTickEvent.Post event) {
        if ((TYPES.isEmpty() && INLINE.isEmpty() && FITTINGS.isEmpty()) || !(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 5 != 0) return;
        var level = player.serverLevel();
        var dimension = level.dimension().location();
        var net = LineNetwork.get(level);
        var section = SectionPos.of(player);
        var previous = WATCHES.get(player);
        boolean reset = previous == null || !previous.dimension.equals(dimension);
        if (!reset && previous.section.equals(section) && previous.version == net.geometryVersion()) return;
        var views = LineView.captureLines(net, Vec3.atCenterOf(section.center()), 56, line ->
                TYPES.contains(line.type()) || INLINE.contains(line.type()) && line.attachments().stream().anyMatch(Line.Attachment::inline));
        Map<UUID, List<LineView>> old = reset ? Map.of() : previous.parts;
        for (var id : old.keySet()) {
            if (!views.containsKey(id)) PacketDistributor.sendToPlayer(player, new Update(dimension, id, true, null));
        }
        views.forEach((id, parts) -> {
            if (parts.equals(old.get(id))) return;
            boolean first = true;
            for (var part : parts) {
                for (int i = 0, j = 0; i < part.points().size() - 1 || j < part.marks().size(); ) {
                    int end = Math.min(i + 1024, part.points().size() - 1);
                    int tags = Math.min(j + 128, part.marks().size());
                    var page = new LineView(id, part.type(), part.radius(), part.label(),
                            part.points().subList(i, end + 1), part.marks().subList(j, tags));
                    PacketDistributor.sendToPlayer(player, new Update(dimension, id, first, page));
                    first = false;
                    i = end;
                    j = tags;
                }
            }
        });
        var panels = panels(net, section);
        Map<Long, List<LineView.Mark>> prior = reset ? Map.of() : previous.panels;
        for (var key : prior.keySet()) {
            if (!panels.containsKey(key)) PacketDistributor.sendToPlayer(player, new Panel(dimension, key, true, List.of()));
        }
        panels.forEach((key, marks) -> {
            if (marks.equals(prior.get(key))) return;
            for (int i = 0; i < marks.size(); i += 128) {
                PacketDistributor.sendToPlayer(player, new Panel(dimension, key, i == 0,
                        marks.subList(i, Math.min(i + 128, marks.size()))));
            }
        });
        WATCHES.put(player, new Watch(dimension, section, net.geometryVersion(), views, panels));
    }

    record Update(ResourceLocation dimension, UUID id, boolean first, LineView view) implements CustomPacketPayload {
        private static final Type<Update> TYPE = new Type<>(LineRouting.type("visible_line"));

        @Override
        public Type<Update> type() {
            return TYPE;
        }

        private static void text(FriendlyByteBuf buf, Label label) {
            var value = label.text();
            buf.writeUtf(value.substring(0, Math.min(value.length(), 256)));
        }

        static final StreamCodec<RegistryFriendlyByteBuf, Update> CODEC = StreamCodec.of((buf, packet) -> {
            buf.writeResourceLocation(packet.dimension);
            buf.writeUUID(packet.id);
            buf.writeBoolean(packet.first);
            var view = packet.view;
            buf.writeBoolean(view != null);
            if (view == null) return;
            buf.writeResourceLocation(view.type());
            buf.writeDouble(view.radius());
            text(buf, view.label());
            buf.writeCollection(view.points(), FriendlyByteBuf::writeVec3);
            buf.writeCollection(view.marks(), LineViews::writeMark);
        }, buf -> {
            var dimension = buf.readResourceLocation();
            var id = buf.readUUID();
            boolean first = buf.readBoolean();
            var view = !buf.readBoolean() ? null : new LineView(id, buf.readResourceLocation(), buf.readDouble(),
                    new Label(buf.readUtf(256)), buf.readList(FriendlyByteBuf::readVec3),
                    buf.readList(LineViews::readMark));
            return new Update(dimension, id, first, view);
        });
    }

    private static void writeMark(FriendlyByteBuf buf, LineView.Mark mark) {
        buf.writeEnum(mark.kind());
        buf.writeVec3(mark.point());
        buf.writeVec3(mark.direction());
        Update.text(buf, mark.label());
        buf.writeOptional(mark.fitting(), FriendlyByteBuf::writeResourceLocation);
        buf.writeBoolean(mark.connected());
    }

    private static LineView.Mark readMark(FriendlyByteBuf buf) {
        return new LineView.Mark(buf.readEnum(LineView.Kind.class), buf.readVec3(), buf.readVec3(),
                new Label(buf.readUtf(256)), buf.readOptional(FriendlyByteBuf::readResourceLocation), buf.readBoolean());
    }

    record Panel(ResourceLocation dimension, long section, boolean first, List<LineView.Mark> sockets)
            implements CustomPacketPayload {
        private static final Type<Panel> TYPE = new Type<>(LineRouting.type("visible_sockets"));

        @Override
        public Type<Panel> type() {
            return TYPE;
        }

        static final StreamCodec<RegistryFriendlyByteBuf, Panel> CODEC = StreamCodec.of((buf, panel) -> {
            buf.writeResourceLocation(panel.dimension);
            buf.writeLong(panel.section);
            buf.writeBoolean(panel.first);
            buf.writeCollection(panel.sockets, LineViews::writeMark);
        }, buf -> new Panel(buf.readResourceLocation(), buf.readLong(), buf.readBoolean(), buf.readList(LineViews::readMark)));
    }

    /** Registers geometry and device payloads handled on the client game thread. */
    @SubscribeEvent
    public static void payloads(RegisterPayloadHandlersEvent event) {
        event.registrar("2")
                .playToClient(Update.TYPE, Update.CODEC, (packet, context) ->
                        LineRenderers.accept(packet.dimension, packet.id, packet.first, packet.view))
                .playToClient(Panel.TYPE, Panel.CODEC, (packet, context) ->
                        LineRenderers.sockets(packet.dimension, packet.section, packet.first, packet.sockets));
    }
}
