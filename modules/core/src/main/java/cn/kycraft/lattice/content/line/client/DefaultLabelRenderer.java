package cn.kycraft.lattice.content.line.client;

import cn.kycraft.lattice.content.line.Label;
import cn.kycraft.lattice.content.line.LineView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.phys.Vec3;

/** Reusable client legend for a line, its ends and intermediate labels. */
public class DefaultLabelRenderer {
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
