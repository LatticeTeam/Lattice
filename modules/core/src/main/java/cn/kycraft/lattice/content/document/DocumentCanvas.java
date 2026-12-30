package cn.kycraft.lattice.content.document;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

/**
 * Page-local drawing context. Origin is top left, x points right, y down, negative z toward the
 * viewer. Use only for the duration of the render callback. Leave flushing to the owner.
 *
 * @param width page width in logical units
 * @param height page height in logical units
 * @param pose borrowed stack transformed into page space
 * @param buffers borrowed vertex buffers for this frame
 * @param light packed Minecraft light for this view
 */
public record DocumentCanvas(int width, int height, PoseStack pose, MultiBufferSource buffers, int light) {
    private static final RenderType SOLID = RenderType.create("lattice_document",
            DefaultVertexFormat.POSITION_COLOR_LIGHTMAP, VertexFormat.Mode.QUADS, 8192,
            RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.RENDERTYPE_TEXT_BACKGROUND_SHADER)
                    .setLightmapState(RenderStateShard.LIGHTMAP)
                    .setCullState(RenderStateShard.NO_CULL)
                    .createCompositeState(false));

    /** Stretch the complete texture at the given resource path over the page at z=0. */
    public void background(ResourceLocation texture) {
        var vertices = buffers.getBuffer(RenderType.text(texture));
        var matrix = pose.last().pose();
        vertices.addVertex(matrix, 0, 0, 0).setColor(-1).setUv(0, 0).setLight(light);
        vertices.addVertex(matrix, 0, height, 0).setColor(-1).setUv(0, 1).setLight(light);
        vertices.addVertex(matrix, width, height, 0).setColor(-1).setUv(1, 1).setLight(light);
        vertices.addVertex(matrix, width, 0, 0).setColor(-1).setUv(1, 0).setLight(light);
    }

    /** Fill a rectangle from (x, y) extending w units right and h down with a solid ARGB color. */
    public void fill(float x, float y, float w, float h, int argb) {
        quad(x, y, x, y + h, x + w, y + h, x + w, y, argb);
    }

    /** Connect the two endpoints with a solid ARGB line of the given thickness in page units. */
    public void line(float x1, float y1, float x2, float y2, float thickness, int argb) {
        float length = (float) Math.hypot(x2 - x1, y2 - y1);
        if (length == 0 || thickness <= 0) return;
        float dx = (y1 - y2) * thickness / (2 * length);
        float dy = (x2 - x1) * thickness / (2 * length);
        quad(x1 - dx, y1 - dy, x1 + dx, y1 + dy, x2 + dx, y2 + dy, x2 - dx, y2 - dy, argb);
    }

    private void quad(float x1, float y1, float x2, float y2, float x3, float y3,
                      float x4, float y4, int argb) {
        var vertices = buffers.getBuffer(SOLID);
        var matrix = pose.last().pose();
        vertices.addVertex(matrix, x1, y1, 0).setColor(argb).setLight(light);
        vertices.addVertex(matrix, x2, y2, 0).setColor(argb).setLight(light);
        vertices.addVertex(matrix, x3, y3, 0).setColor(argb).setLight(light);
        vertices.addVertex(matrix, x4, y4, 0).setColor(argb).setLight(light);
    }

    /**
     * Center one line of text using the current game font and ARGB color. The rectangle starts
     * at (x, y) and extends w units right and h down. The text scales uniformly to fit.
     */
    public void text(String value, int x, int y, int w, int h, int argb) {
        if (value.isBlank() || w <= 0 || h <= 0) return;
        Font font = Minecraft.getInstance().font;
        int length = font.width(value);
        if (length == 0) return;
        float scale = Math.min((float) h / font.lineHeight, (float) w / length);
        Matrix4f matrix = new Matrix4f(pose.last().pose())
                .translate(x + (w - length * scale) / 2, y + (h - font.lineHeight * scale) / 2,
                        -Math.max(width, height) * 0.001f)
                .scale(scale, scale, 1);
        font.drawInBatch(value, 0, 0, argb, false, matrix, buffers, Font.DisplayMode.NORMAL, 0, light);
    }
}
