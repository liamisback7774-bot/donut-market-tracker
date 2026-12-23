package dev.donutmarket.mc;

import dev.donutmarket.ui.Dashboard;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.Map;

final class MarketScreen extends Screen {
    private final Dashboard dashboard;
    private final Map<String, ItemStack> icons;

    MarketScreen(Dashboard dashboard, Map<String, ItemStack> icons) {
        super(Component.literal("Donut Market Tracker"));
        this.dashboard = dashboard;
        this.icons = icons;
        dashboard.onClose(this::onClose);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, this.width, this.height, 0x88000000);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        dashboard.render(new McGfx(graphics, this.font, icons), this.width, this.height, mouseX, mouseY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        return dashboard.keyPressed(event.key()) || super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        dashboard.charTyped(event.codepointAsString());
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0 && dashboard.mouseClicked(event.x(), event.y())) return true;
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        return dashboard.mouseScrolled(mouseX, mouseY, vertical);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
