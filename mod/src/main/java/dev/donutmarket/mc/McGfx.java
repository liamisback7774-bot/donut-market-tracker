package dev.donutmarket.mc;

import dev.donutmarket.ui.Gfx;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;

import java.util.Map;

/** Maps the dashboard's drawing calls onto Minecraft 26.2's GUI renderer. */
record McGfx(GuiGraphicsExtractor graphics, Font font, Map<String, ItemStack> icons) implements Gfx {
    @Override
    public void fill(int x1, int y1, int x2, int y2, int color) {
        graphics.fill(x1, y1, x2, y2, color);
    }

    @Override
    public void text(String s, int x, int y, int color) {
        graphics.text(font, s, x, y, color, false);
    }

    @Override
    public int width(String s) {
        return font.width(s);
    }

    @Override
    public void item(String itemId, int x, int y) {
        ItemStack stack = icons.get(itemId);
        if (stack != null) graphics.fakeItem(stack, x, y);
    }

    @Override
    public void clip(int x1, int y1, int x2, int y2) {
        graphics.enableScissor(x1, y1, x2, y2);
    }

    @Override
    public void unclip() {
        graphics.disableScissor();
    }
}
