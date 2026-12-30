package cn.kycraft.lattice.content.document;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

/** Full-window inspection of the same page drawn in the player's hand. */
final class DocumentScreen extends Screen {
    private final ItemStack stack;
    private final HandheldDocuments.Paper paper;
    private float zoom = 1;
    private float panX;
    private float panY;

    DocumentScreen(ItemStack stack, HandheldDocuments.Paper paper) {
        super(stack.getHoverName());
        this.stack = stack;
        this.paper = paper;
    }

    private float scale() {
        return zoom * 0.94f * Math.min((float) width / paper.width, (float) height / paper.height);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        float scale = scale();
        float dx = (width - paper.width * scale) / 2f;
        float dy = (height - paper.height * scale) / 2f;
        panX = Mth.clamp(panX, Math.min(0, dx), Math.max(0, -dx));
        panY = Mth.clamp(panY, Math.min(0, dy), Math.max(0, -dy));
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.translate(dx + panX, dy + panY, 0);
            pose.scale(scale, scale, -scale);
            paper.draw(stack, pose, graphics.bufferSource(), LightTexture.FULL_BRIGHT);
            graphics.flush();
        } finally {
            pose.popPose();
        }
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        float previous = zoom;
        zoom = Mth.clamp(zoom * (float) Math.pow(1.25, vertical), 1, 8);
        // Keep the point under the cursor stationary while zooming.
        panX += (panX + width / 2f - (float) x) * (zoom / previous - 1);
        panY += (panY + height / 2f - (float) y) * (zoom / previous - 1);
        return true;
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (button != 0) return false;
        panX += (float) dx;
        panY += (float) dy;
        return true;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
