package cn.kycraft.lattice.core.rendering;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.HashMap;

public class SpecialRenderingRegistry {

    private static final HashMap<Item, ISpecialItemRenderer> RENDERERS = new HashMap<>();

    /**
     * Look up the first-person renderer on the client thread.
     *
     * @param item registered item instance
     * @return the current renderer, or null if the item has no binding
     */
    @Nullable
    public static ISpecialItemRenderer rendererFor(Item item) {
        return RENDERERS.get(item);
    }

    public static void render(ItemInHandRenderer mixinItemInHandRenderer, AbstractClientPlayer player, float partialTicks, float pitch, InteractionHand hand, float swingProgress, ItemStack stack, float equippedProgress, PoseStack poseStack, MultiBufferSource buffer, int combinedLight) {
        ISpecialItemRenderer i = rendererFor(stack.getItem());
        if(i == null)
            return;
        poseStack.pushPose();
        try {
            i.render(mixinItemInHandRenderer, player, partialTicks, pitch, hand, swingProgress, stack,
                    equippedProgress, poseStack, buffer, combinedLight);
        } finally {
            poseStack.popPose();
        }
    }

    /**
     * Set or replace the item's first-person renderer on the client thread. Ordinary items use
     * vanilla hand selection. Implement {@link ISpecialRenderingItem} to customize hand priority.
     *
     * @param item registered item instance
     * @param renderer renderer used for all stacks of the item
     * @param <T> item type
     */
    public static <T extends Item> void register(T item, ISpecialItemRenderer renderer) {
        RENDERERS.put(item, renderer);
    }
}
