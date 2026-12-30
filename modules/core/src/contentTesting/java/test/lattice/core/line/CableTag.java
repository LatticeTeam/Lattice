package test.lattice.core.line;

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

import java.util.ArrayList;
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
            for (var contact : net.sweep(eye, stop, .001)) {
                var line = net.line(contact.line());
                if (!line.type().equals(TestCables.COPPER) && !line.type().equals(TestCables.FIBRE)) continue;
                var hit = eye.lerp(stop, contact.enter());
                var path = net.path(line.id());
                double distance = net.nearby(hit, .05).stream().filter(edge -> edge.id().equals(line.id()))
                        .map(edge -> edge.project(hit)).min(java.util.Comparator.comparingDouble(d -> path.at(d).distanceToSqr(hit)))
                        .orElseThrow();
                var tags = new ArrayList<>(line.attachments());
                tags.removeIf(tag -> tag.type().equals(TestCables.TAG) && Math.abs(tag.distance() - distance) < .18);
                var name = stack.get(DataComponents.CUSTOM_NAME);
                if (!player.isShiftKeyDown()) tags.add(new Line.Attachment(TestCables.TAG, distance,
                        name == null ? label : new Label(name.getString()), Optional.empty()));
                net.update(line.edit(line.route(), tags));
                break;
            }
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }
}
