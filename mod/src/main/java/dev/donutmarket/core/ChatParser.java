package dev.donutmarket.core;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the player's own Auction House confirmations out of server system messages.
 * Anything that is not certain (unknown item, unknown quantity) is rejected, never guessed.
 */
public final class ChatParser {
    private final Pattern buy;
    private final Pattern sell;
    private final Map<String, ItemSearch.Entry> byName = new HashMap<>();

    public ChatParser(Config config, Iterable<ItemSearch.Entry> items) {
        buy = Pattern.compile(config.buyPattern);
        sell = Pattern.compile(config.sellPattern);
        for (ItemSearch.Entry e : items) {
            byName.put(normalize(e.id().substring(e.id().indexOf(':') + 1)), e);
        }
        for (ItemSearch.Entry e : items) byName.put(normalize(e.name()), e);
    }

    private static String normalize(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private ItemSearch.Entry item(String name) {
        String key = normalize(name);
        ItemSearch.Entry e = byName.get(key);
        if (e == null && key.endsWith("s")) e = byName.get(key.substring(0, key.length() - 1));
        return e;
    }

    /** @return a trade, or null if this message is not a sale we can record exactly. */
    public Trade parse(String message, boolean auctionScreenSeen, String self, long now) {
        String text = message.replaceAll("§.", "").trim();
        Matcher m = buy.matcher(text);
        if (m.matches()) {
            // /shop purchases print a similar line; only count buys made from the auction screen.
            return auctionScreenSeen ? trade(m, "buy", self, null, now) : null;
        }
        m = sell.matcher(text);
        return m.matches() ? trade(m, "sell", m.group("buyer"), self, now) : null;
    }

    private Trade trade(Matcher m, String role, String buyer, String seller, long now) {
        ItemSearch.Entry item = item(m.group("item"));
        if (item == null) return null;
        String qty = m.group("qty");
        if (qty == null && item.maxStack() > 1) return null;
        try {
            long quantity = qty == null ? 1 : Long.parseLong(qty.replace(",", ""));
            String price = m.group("price").replace(",", "").replace(" ", "").toUpperCase(Locale.ROOT);
            int power = "KMBT".indexOf(price.charAt(price.length() - 1)) + 1;
            if (power > 0) price = price.substring(0, price.length() - 1);
            double total = new java.math.BigDecimal(price).movePointRight(3 * power).doubleValue();
            if (quantity <= 0 || total <= 0) return null;
            return new Trade(UUID.randomUUID().toString(), role, item.id(), quantity, total, now, power > 0, buyer, seller);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
