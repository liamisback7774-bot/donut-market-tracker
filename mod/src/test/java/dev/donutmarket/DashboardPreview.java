package dev.donutmarket;

import dev.donutmarket.core.*;
import dev.donutmarket.ui.Dashboard;
import dev.donutmarket.ui.Gfx;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.Random;

/**
 * Developer tool: draws the real dashboard layout to PNG without Minecraft. Font and icons are
 * stand-ins and the trades are random SAMPLE DATA written to a temporary folder, never to the game.
 */
public final class DashboardPreview {
    public static void main(String[] args) throws Exception {
        MarketService service = new MarketService(Files.createTempDirectory("preview"));
        List<ItemSearch.Entry> entries = java.util.stream.Stream.of("Diamond", "Netherite Ingot", "Emerald", "Elytra",
                        "Obsidian", "Diamond Block", "Golden Apple", "Totem of Undying", "Shulker Box", "Ancient Debris")
                .map(n -> new ItemSearch.Entry("minecraft:" + n.toLowerCase().replace(' ', '_'), n, 64)).toList();
        Random random = new Random(1);
        long now = System.currentTimeMillis();
        int n = 0;
        for (String id : List.of("minecraft:diamond", "minecraft:elytra", "minecraft:emerald")) {
            for (int i = 0; i < 160; i++) {
                long quantity = 1 + random.nextInt(64);
                long at = now - random.nextInt(48 * 3_600_000);
                double unit = 1000 + 250 * Math.sin(at / 2.0e7) + random.nextInt(120);
                service.trades.add(new Trade("p" + n++, "buy", id, quantity, Math.round(unit * quantity), at, false,
                        "sample", null), false);
            }
        }
        Dashboard dashboard = new Dashboard(service, new ItemSearch(entries), () -> "");
        dashboard.open();
        dashboard.select("minecraft:diamond");
        int width = Integer.parseInt(args[1]), height = Integer.parseInt(args[2]);
        BufferedImage image = new BufferedImage(width * 3, height * 3, BufferedImage.TYPE_INT_RGB);
        for (int frame = 0; frame < 3; frame++) {
            Graphics2D g = image.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.scale(3, 3);
            g.setColor(new Color(0x30402f));
            g.fillRect(0, 0, width, height);
            dashboard.render(new AwtGfx(g), width, height, width * 3 / 4, height * 3 / 4);
            g.dispose();
            Thread.sleep(200);
        }
        ImageIO.write(image, "png", new File(args[0]));
        System.exit(0);
    }

    private record AwtGfx(Graphics2D g) implements Gfx {
        private static final Font FONT = new Font("DejaVu Sans Mono", Font.PLAIN, 9);

        public void fill(int x1, int y1, int x2, int y2, int color) {
            g.setColor(new Color(color, true));
            g.fillRect(x1, y1, x2 - x1, y2 - y1);
        }

        public void text(String s, int x, int y, int color) {
            g.setFont(FONT);
            g.setColor(new Color(color, true));
            g.drawString(s, x, y + 8);
        }

        public int width(String s) {
            return g.getFontMetrics(FONT).stringWidth(s);
        }

        public void item(String id, int x, int y) {
            fill(x + 2, y + 2, x + 14, y + 14, 0xFF000000 | (id.hashCode() & 0x7F7F7F) + 0x505050);
        }

        public void clip(int x1, int y1, int x2, int y2) {
            g.setClip(x1, y1, x2 - x1, y2 - y1);
        }

        public void unclip() {
            g.setClip(null);
        }
    }
}
