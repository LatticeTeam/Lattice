package cn.kycraft.lattice.content.line.client;

import cn.kycraft.lattice.content.line.EndFlag;
import cn.kycraft.lattice.content.line.Label;
import cn.kycraft.lattice.content.line.LineView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.List;

/** Reusable client legend for a line, its ends and intermediate labels. */
public class DefaultLabelRenderer {
    /** Builds a collar, folded stem and thin printable face in the cable's instance batch. */
    protected void flag(EndFlag flag, double radius, int accent, DefaultLineRenderer.Mesh mesh) {
        var right = flag.right();
        var up = flag.up();
        var normal = flag.normal();
        var stem = flag.centre().subtract(flag.mount());
        boolean side = stem.dot(right) > 0.001;
        var axis = side ? up : normal;
        mesh.tube(List.of(flag.mount().subtract(axis.scale(.002)), flag.mount().add(axis.scale(.002))),
                radius + .0008, 0xf8f4de);
        Vec3 x = side ? stem : right.scale(.004);
        Vec3 y = side ? up.scale(.004) : stem;
        var depth = normal.scale(EndFlag.THICKNESS);
        mesh.box(flag.mount().subtract((side ? y : x).add(depth).scale(.5)), x, y, depth, 0xf8f4de);
        var origin = flag.centre().subtract(right.scale(EndFlag.WIDTH / 2))
                .subtract(up.scale(EndFlag.HEIGHT / 2)).subtract(depth.scale(.5));
        var width = right.scale(EndFlag.WIDTH);
        mesh.box(origin, width, up.scale(.002), depth, accent);
        mesh.box(origin.add(up.scale(.002)), width, up.scale(EndFlag.HEIGHT - .002), depth, 0xfff9e5);
    }

    /** Prints the visible side in the world's font batch. The reverse side also reads left to right. */
    protected void print(EndFlag flag, Label label, Vec3 eye, MultiBufferSource buffers) {
        var font = Minecraft.getInstance().font;
        var text = font.plainSubstrByWidth(label.text(), 64);
        if (text.isEmpty()) return;
        var normal = flag.normal();
        var right = flag.right();
        if (eye.subtract(flag.centre()).dot(normal) < 0) {
            right = right.scale(-1);
            normal = normal.scale(-1);
        }
        var up = flag.up();
        var p = flag.centre().subtract(eye).add(normal.scale(EndFlag.THICKNESS / 2 + .00012)).add(up.scale(.001));
        var matrix = new Matrix4f().set(
                (float) right.x, (float) right.y, (float) right.z, 0,
                (float) -up.x, (float) -up.y, (float) -up.z, 0,
                (float) normal.x, (float) normal.y, (float) normal.z, 0,
                (float) p.x, (float) p.y, (float) p.z, 1);
        int width = font.width(text);
        matrix.scale(Math.min(.00125f, .032f / Math.max(1, width)));
        font.drawInBatch(text, -width * .5f, -4, 0xff132138, false, matrix, buffers,
                Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
    }

    /** Selects the closest marked part, allowing a small pointing tolerance in blocks. */
    public Label select(LineView line, Vec3 hit) {
        return line.labelAt(hit, Math.max(.18, line.radius() * 4));
    }

    /** Draws a single centred nameplate above the crosshair. Empty labels leave the HUD clear. */
    public void render(GuiGraphics gui, Label label, int accent) {
        if (label.text().isBlank()) return;
        var font = Minecraft.getInstance().font;
        String text = font.plainSubstrByWidth(label.text(), Math.max(1, gui.guiWidth() - 28));
        int width = font.width(text);
        int x = (gui.guiWidth() - width) / 2, y = gui.guiHeight() / 2 - 34;
        gui.fill(x - 8, y - 5, x + width + 8, y + 13, 0xe0101824);
        gui.fill(x - 8, y - 5, x - 5, y + 13, accent | 0xff000000);
        gui.drawString(font, text, x, y, 0xfff5f7ff, false);
    }
}
