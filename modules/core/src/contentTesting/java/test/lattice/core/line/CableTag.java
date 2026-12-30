package test.lattice.core.line;

import cn.kycraft.lattice.content.line.EndFlag;
import cn.kycraft.lattice.content.line.Label;
import cn.kycraft.lattice.content.line.Line;
import cn.kycraft.lattice.content.line.LineNetwork;
import net.minecraft.core.component.DataComponents;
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
import java.util.Optional;

final class CableTag extends Item {
    private final Label label;

    CableTag(Properties properties, Label label) {
        super(properties);
        this.label = label;
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (context.getPlayer() == null) return InteractionResult.PASS;
        return use(context.getLevel(), context.getPlayer(), context.getHand()).getResult();
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        if (level instanceof ServerLevel server) {
            var net = LineNetwork.get(server);
            var eye = player.getEyePosition();
            var stop = player.pick(player.blockInteractionRange(), 1, false).getLocation();
            var name = stack.get(DataComponents.CUSTOM_NAME);
            var text = player.isShiftKeyDown() ? Label.EMPTY : name == null ? label : new Label(name.getString());
            apply(net, eye, stop, text);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    static void apply(LineNetwork net, Vec3 eye, Vec3 stop, Label text) {
        var wire = net.sweep(eye, stop, .001).stream().filter(hit -> cable(net.line(hit.line()))).findFirst();
        var hit = wire.map(contact -> eye.lerp(stop, contact.enter())).orElse(stop);
        var closest = hit;
        Line tagged = null;
        boolean first = false;
        // A tab extends past the cable's collision radius. Respect any nearer jacket.
        for (var contact : net.sweep(eye, hit, .046)) {
            var candidate = net.line(contact.line());
            if (!cable(candidate)) continue;
            for (var end : List.of(candidate.a(), candidate.b())) {
                if (end.label().text().isBlank()) continue;
                var flag = EndFlag.at(net.path(candidate.id()).points(), end == candidate.a(), candidate.radius());
                var pick = flag.pick(eye, closest);
                if (pick.isEmpty()) continue;
                closest = pick.get();
                tagged = candidate;
                first = end == candidate.a();
            }
        }
        if (tagged != null) {
            labelEnd(net, tagged, first, text);
            return;
        }
        if (wire.isEmpty()) return;
        var line = net.line(wire.get().line());
        var path = net.path(line.id());
        double distance = net.nearby(hit, .05).stream().filter(edge -> edge.id().equals(line.id()))
                .map(edge -> edge.project(hit)).min(java.util.Comparator.comparingDouble(d -> path.at(d).distanceToSqr(hit)))
                .orElseThrow();
        if (Math.min(distance, path.length() - distance) <= EndFlag.OFFSET + .025) {
            labelEnd(net, line, distance <= path.length() / 2, text);
            return;
        }
        var tags = new ArrayList<>(line.attachments());
        tags.removeIf(tag -> tag.type().equals(TestCables.TAG) && Math.abs(tag.distance() - distance) < .18);
        if (!text.text().isBlank()) tags.add(new Line.Attachment(TestCables.TAG, distance, text, Optional.empty()));
        net.update(line.edit(line.route(), tags));
    }

    private static boolean cable(Line line) {
        return line.type().equals(TestCables.COPPER) || line.type().equals(TestCables.FIBRE);
    }

    private static void labelEnd(LineNetwork net, Line line, boolean first, Label label) {
        var next = line.edit(line.route(), line.attachments());
        net.update(next.withEnds(first ? line.a().labelled(label) : line.a(), first ? line.b() : line.b().labelled(label)));
    }
}
