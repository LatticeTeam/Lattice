package cn.kycraft.lattice.content.document;

import cn.kycraft.lattice.core.rendering.SpecialRenderingRegistry;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.Objects;

/**
 * Client-side registration of map-like pages for arbitrary items. The same page renderer handles
 * first-person display and optional inspection. The item owner controls the use action.
 */
public final class HandheldDocuments {
    private HandheldDocuments() {}

    /** Draws one page on the client render thread. A single renderer serves all stacks of its item. */
    @FunctionalInterface
    public interface Renderer {
        /**
         * Draw the page from its top left corner. Treat the stack as read-only and use the canvas
         * only during this callback. Balance any pushes made on its pose stack.
         *
         * @param stack held stack or the inspection screen's snapshot
         * @param page logical page with the current transform, buffers and light
         */
        void render(ItemStack stack, DocumentCanvas page);
    }

    /**
     * Bind a first-person page once on the main client thread, for example in client setup's
     * {@code enqueueWork}. The longer side fits the standard map pose and the aspect ratio is
     * preserved. A free off hand allows the main-hand page to use both arms.
     *
     * @param item registered item, including ordinary items supplied by other mods or Minecraft
     * @param width horizontal extent in logical page units
     * @param height vertical extent in logical page units
     * @param renderer callback shared by hand and inspection views
     * @throws IllegalArgumentException if either dimension is nonpositive
     * @throws IllegalStateException if the item already has a special first-person renderer
     * @throws NullPointerException if the item or renderer is null
     */
    public static void register(Item item, int width, int height, Renderer renderer) {
        Objects.requireNonNull(item, "item");
        Objects.requireNonNull(renderer, "renderer");
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("Invalid page dimensions");
        if (SpecialRenderingRegistry.rendererFor(item) != null)
            throw new IllegalStateException("First-person renderer already registered for " + item);
        SpecialRenderingRegistry.register(item, new Paper(width, height, renderer));
    }

    /**
     * Open a zoomable copy of a page from the client thread, replacing the current screen.
     *
     * @param stack item to inspect, copied on success
     * @return true if opened, false for empty stacks and items without a registered page
     */
    public static boolean inspect(ItemStack stack) {
        if (stack.isEmpty() || !(SpecialRenderingRegistry.rendererFor(stack.getItem()) instanceof Paper paper))
            return false;
        Minecraft.getInstance().setScreen(new DocumentScreen(stack.copy(), paper));
        return true;
    }

    // Reuse DocumentItemRenderer's hand selection, arm poses and swing animation.
    static final class Paper extends DocumentItemRenderer {
        final int width;
        final int height;
        private final Renderer renderer;

        Paper(int width, int height, Renderer renderer) {
            this.width = width;
            this.height = height;
            this.renderer = renderer;
        }

        @Override
        public void renderItem(ItemStack stack, MultiBufferSource buffers, PoseStack pose, int light) {
            pose.mulPose(Axis.XP.rotationDegrees(180));
            int size = Math.max(width, height);
            float scale = 0.38f / size;
            pose.scale(scale, scale, scale);
            // Keep the lower edge against the hands even for landscape pages.
            pose.translate(-width / 2f, size / 2f - height, 0);
            draw(stack, pose, buffers, light);
        }

        void draw(ItemStack stack, PoseStack pose, MultiBufferSource buffers, int light) {
            renderer.render(stack, new DocumentCanvas(width, height, pose, buffers, light));
        }
    }
}
