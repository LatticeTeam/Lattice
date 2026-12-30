package test.lattice.core.line;

import cn.kycraft.lattice.content.line.Label;
import cn.kycraft.lattice.content.line.Line;
import cn.kycraft.lattice.content.line.LineBlocks;
import cn.kycraft.lattice.content.line.LineEntry;
import cn.kycraft.lattice.content.line.LineNetwork;
import cn.kycraft.lattice.content.line.LinePull;
import cn.kycraft.lattice.content.line.LineRouting;
import cn.kycraft.lattice.content.line.LineSocket;
import cn.kycraft.lattice.content.line.Section;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;

final class CableReel extends Item {
    private enum Mode { STRAIGHT, SUSPENDED, GROUND, CONDUIT, TRAY }
    private record Pick(BlockPos pos, Vec3 point, LineEntry.Request request, LineEntry entry) {}
    private record Start(ResourceLocation dimension, Pick pick) {}
    private final Map<Player, Start> starts = new WeakHashMap<>();
    private final Map<Player, Mode> modes = new WeakHashMap<>();
    private final ResourceLocation type;
    private final Label label;

    CableReel(Properties properties, ResourceLocation type, Label label) {
        super(properties.stacksTo(1));
        this.type = type;
        this.label = label;
    }

    static double radius(ResourceLocation type) {
        return type.equals(TestCables.COPPER) ? .0034 : .0015;
    }

    static Optional<ResourceLocation> fitting(ResourceLocation type) {
        if (type.equals(TestCables.COPPER)) return Optional.of(TestCables.RJ45);
        if (type.equals(TestCables.FIBRE)) return Optional.of(TestCables.LC);
        return Optional.empty();
    }

    private static Line.End end(ResourceLocation type, Label text) {
        return new Line.End(UUID.randomUUID(), fitting(type), text);
    }

    static Line prepare(ResourceLocation type, List<Section> route, Label label,
                        LineEntry a, LineEntry b, List<Line.Attachment> tags) {
        var line = Line.create(type, radius(type), route).labelled(label)
                .withEnds(end(type, a == null ? Label.EMPTY : new Label(label.text() + " / " + a.socket().name())),
                        end(type, b == null ? Label.EMPTY : new Label(label.text() + " / " + b.socket().name())));
        return tags.isEmpty() ? line : line.edit(route, tags);
    }

    static Line install(LineNetwork net, ResourceLocation type, List<Section> route, Label label,
                        LineEntry a, LineEntry b, List<Line.Attachment> tags) {
        if ((a != null && net.mate(a.socket()).isPresent()) || (b != null && net.mate(b.socket()).isPresent())
                || (a != null && b != null && a.socket().equals(b.socket())))
            throw new IllegalArgumentException("Socket occupied");
        for (var entry : new LineEntry[]{a, b}) {
            if (entry != null && !net.socket(entry.socket()).map(LineSocket::fitting).equals(fitting(type)))
                throw new IllegalArgumentException("Wrong plug for " + entry.socket().name());
        }
        var line = prepare(type, route, label, a, b, tags);
        net.install(line);
        if (a != null) net.connect(line.a().port(), a.socket());
        if (b != null) net.connect(line.b().port(), b.socket());
        return line;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (!player.isShiftKeyDown()) return InteractionResultHolder.pass(player.getItemInHand(hand));
        if (!level.isClientSide) {
            if (starts.remove(player) == null) {
                var mode = modes.getOrDefault(player, Mode.STRAIGHT);
                modes.put(player, Mode.values()[(mode.ordinal() + 1) % Mode.values().length]);
            }
            player.displayClientMessage(Component.literal(modes.getOrDefault(player, Mode.STRAIGHT).name()), true);
        }
        return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (!(context.getLevel() instanceof ServerLevel server)) return InteractionResult.SUCCESS;
        var player = context.getPlayer();
        if (player == null) return InteractionResult.PASS;
        try {
            var pos = context.getClickedPos().immutable();
            var hit = context.getClickLocation();
            var mode = modes.getOrDefault(player, Mode.STRAIGHT);
            var request = new LineEntry.Request(type, fitting(type), context.getClickedFace(),
                    hit.subtract(Vec3.atLowerCornerOf(pos)), "");
            var entry = server.getCapability(LineEntry.CAPABILITY, pos, request);
            if (server.getBlockState(pos).is(TestCables.RACK.getEntry()) && entry == null)
                throw new IllegalArgumentException("Select a matching "
                        + (type.equals(TestCables.COPPER) ? "RJ45" : "LC") + " socket or the rack guide");
            var point = entry == null ? hit.relative(request.face(), radius(type) + .001) : entry.entrance(pos);
            var pick = new Pick(pos, point, request, entry);
            var start = starts.get(player);
            if (start == null || !start.dimension.equals(server.dimension().location())) {
                starts.put(player, new Start(server.dimension().location(), pick));
                player.displayClientMessage(Component.literal("A  ·  " + mode), true);
            } else {
                var a = start.pick;
                if (!server.hasChunkAt(a.pos) || !java.util.Objects.equals(a.entry,
                        server.getCapability(LineEntry.CAPABILITY, a.pos, a.request))) {
                    starts.remove(player);
                    throw new IllegalArgumentException("Select start again");
                }
                var net = LineNetwork.get(server);
                var route = route(server, net, a, pick, mode);
                var custom = context.getItemInHand().get(DataComponents.CUSTOM_NAME);
                var text = custom == null ? label : new Label(custom.getString());
                var line = install(net, type, route, text, a.entry, entry, List.of());
                starts.remove(player);
                player.displayClientMessage(Component.literal(String.format(java.util.Locale.ROOT,
                        "%s  ·  %.2f m", text.text(), net.path(line.id()).length())), true);
            }
            return InteractionResult.CONSUME;
        } catch (IllegalArgumentException | IllegalStateException e) {
            player.displayClientMessage(Component.literal(e.getMessage()), true);
            return InteractionResult.FAIL;
        }
    }

    private List<Section> route(ServerLevel level, LineNetwork net, Pick a, Pick b, Mode mode) {
        if (mode == Mode.TRAY) {
            if (a.entry != null || b.entry != null) throw new IllegalArgumentException("Select two tray openings");
            return LinePull.route(net, port(net, a), port(net, b))
                    .orElseThrow(() -> new IllegalArgumentException("No free route"));
        }
        if (a.entry != null && b.entry != null && a.pos.getX() == b.pos.getX() && a.pos.getZ() == b.pos.getZ()
                && a.pos.getY() != b.pos.getY() && level.getBlockState(a.pos).is(TestCables.RACK.getEntry())
                && level.getBlockState(b.pos).is(TestCables.RACK.getEntry())) {
            var side = a.pos.getY() < b.pos.getY() ? Direction.UP : Direction.DOWN;
            var head = PatchRackBlock.entry(a.pos, level.getBlockState(a.pos),
                    new LineEntry.Request(type, fitting(type), side, Vec3.ZERO, a.entry.socket().name()));
            var tail = PatchRackBlock.entry(b.pos, level.getBlockState(b.pos),
                    new LineEntry.Request(type, fitting(type), side.getOpposite(), Vec3.ZERO, b.entry.socket().name()));
            return PatchRackBlock.patch(net, a.pos, head, b.pos, tail);
        }
        var route = new ArrayList<Section>();
        if (a.entry != null) route.addAll(a.entry.sections(net, a.pos, false));
        var terrain = LineRouting.loaded(level);
        var r = radius(type);
        route.add(switch (mode) {
            case STRAIGHT -> LineRouting.straight(terrain, a.point, b.point, r);
            case SUSPENDED -> LineRouting.suspended(terrain, a.point, b.point, a.point.distanceTo(b.point) * 1.04, r, 24);
            case CONDUIT -> LineRouting.conduit(a.point, b.point);
            case GROUND -> {
                if (a.entry != null || b.entry != null || a.request.face() != Direction.UP
                        || b.request.face() != Direction.UP)
                    throw new IllegalArgumentException("Select two support surfaces");
                yield LineRouting.ground(terrain, a.point.add(0, -r - .001, 0), b.point.x, b.point.z, 1, r);
            }
            default -> throw new IllegalStateException("Unsupported route");
        });
        if (b.entry != null) route.addAll(b.entry.sections(net, b.pos, true));
        return route;
    }

    private static Line.Port port(LineNetwork net, Pick pick) {
        var tray = LineBlocks.find(net, pick.pos, TestTrays.CHANNEL)
                .orElseThrow(() -> new IllegalArgumentException("Select a tray opening"));
        var path = net.path(tray.id()).points();
        return pick.point.distanceToSqr(path.getFirst()) < pick.point.distanceToSqr(path.getLast())
                ? tray.a().port() : tray.b().port();
    }
}
