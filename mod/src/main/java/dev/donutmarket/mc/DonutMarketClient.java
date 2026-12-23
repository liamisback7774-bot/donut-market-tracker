package dev.donutmarket.mc;

import com.mojang.blaze3d.platform.InputConstants;
import dev.donutmarket.core.ChatParser;
import dev.donutmarket.core.ItemSearch;
import dev.donutmarket.core.MarketService;
import dev.donutmarket.core.Trade;
import dev.donutmarket.ui.Dashboard;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public final class DonutMarketClient implements ClientModInitializer {
    /** How long after the auction screen closes a "You bought" message still counts as an AH buy. */
    private static final long AUCTION_GRACE_MS = 15_000;

    private final Map<String, ItemStack> icons = new HashMap<>();
    private Path directory;
    private MarketService service;
    private ItemSearch items;
    private ChatParser parser;
    private Dashboard dashboard;
    private boolean inAuction;
    private long auctionSeenAt;
    private int ticks;

    @Override
    public void onInitializeClient() {
        directory = FabricLoader.getInstance().getConfigDir().resolve("donutmarket");
        service = new MarketService(directory);
        KeyMapping.Category category = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath("donutmarket", "main"));
        KeyMapping open = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.donutmarket.open", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, category));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            trackAuctionScreen(client);
            while (open.consumeClick()) {
                if (client.player != null && client.gui.screen() == null) {
                    loadItems();
                    dashboard.open();
                    client.gui.setScreen(new MarketScreen(dashboard, icons));
                }
            }
            if (++ticks % 600 == 0) service.flush();
        });
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            onSystemMessage(message, overlay);
        });
    }

    /** Item stacks can only be created once a world is joined, so this runs on first use. */
    private void loadItems() {
        if (items != null) return;
        List<ItemSearch.Entry> entries = new ArrayList<>();
        for (Item item : BuiltInRegistries.ITEM) {
            if (item == Items.AIR) continue;
            String id = BuiltInRegistries.ITEM.getKey(item).toString();
            ItemStack stack = item.getDefaultInstance();
            icons.put(id, stack);
            entries.add(new ItemSearch.Entry(id, item.getName(stack).getString(), stack.getMaxStackSize()));
        }
        items = new ItemSearch(entries);
        parser = new ChatParser(service.config, items.all());
        dashboard = new Dashboard(service, items, () -> Minecraft.getInstance().keyboardHandler.getClipboard());
    }

    private void trackAuctionScreen(Minecraft client) {
        Screen screen = client.gui.screen();
        if (screen instanceof AbstractContainerScreen<?>) {
            String title = screen.getTitle().getString();
            if (Pattern.compile(service.config.notAuctionTitlePattern).matcher(title).find()) {
                inAuction = false;
                auctionSeenAt = 0;
            } else if (Pattern.compile(service.config.auctionTitlePattern).matcher(title).find()) {
                inAuction = true;
            }
            // other titles (for example a confirm window) keep the current state
            if (inAuction) auctionSeenAt = System.currentTimeMillis();
        } else {
            inAuction = false;
        }
    }

    private boolean onDonut() {
        if (!service.config.onlyOnDonutSmp) return true;
        ServerData server = Minecraft.getInstance().getCurrentServer();
        if (server == null) return false;
        String host = server.ip.toLowerCase(Locale.ROOT).replaceAll(":\\d+$", "").replaceAll("\\.$", "");
        return host.equals("donutsmp.net") || host.endsWith(".donutsmp.net");
    }

    /** Action-bar (overlay) text is only logged, never recorded, so a sale cannot be counted twice. */
    private void onSystemMessage(Component message, boolean overlay) {
        Minecraft client = Minecraft.getInstance();
        if (!service.config.captureChat || client.player == null || !onDonut()) return;
        loadItems();
        String text = message.getString();
        long now = System.currentTimeMillis();
        boolean auction = now - auctionSeenAt < AUCTION_GRACE_MS;
        Trade trade = overlay ? null : parser.parse(text, auction, client.player.getName().getString(), now);
        if (trade != null) {
            service.record(trade);
        } else if (service.config.logUnmatchedChat && text.contains("$") && (text.startsWith("You ") || text.contains(" your "))) {
            // Kept locally so the patterns can be corrected if the server words things differently.
            try {
                Files.createDirectories(directory);
                Files.writeString(directory.resolve("unmatched-chat.log"),
                        Instant.ofEpochMilli(now) + " auctionScreen=" + auction + " actionBar=" + overlay + " " + text + "\n",
                        StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException ignored) {
                // diagnostics only
            }
        }
    }
}
