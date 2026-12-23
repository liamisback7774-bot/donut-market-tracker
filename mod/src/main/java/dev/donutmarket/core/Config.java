package dev.donutmarket.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** config/donutmarket/config.json */
public final class Config {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** Empty = local mode: statistics from your own trades only. */
    public String apiUrl = "";
    public String ingestToken = "";
    public int refreshSeconds = 60;
    public boolean captureChat = true;
    /** Uploading your trades to the backend is opt-in. */
    public boolean shareTrades = false;
    public boolean onlyOnDonutSmp = true;
    public boolean logUnmatchedChat = true;
    /** Named groups: item, price, and optionally qty. */
    public String buyPattern = "^You bought (?<qty>[\\d,]+)x? (?<item>.+?) for \\$ ?(?<price>[\\d.,]+ ?[KMBTkmbt]?)[.!]?$";
    /** Named groups: buyer, item, price, and optionally qty. */
    public String sellPattern = "^(?<buyer>\\.?\\w{1,16}) bought your (?:(?<qty>[\\d,]+)x? )?(?<item>.+?) for \\$ ?(?<price>[\\d.,]+ ?[KMBTkmbt]?)[.!]?$";
    public String auctionTitlePattern = "(?i)auction";
    public String notAuctionTitlePattern = "(?i)shop|order";

    public static Config load(Path file) {
        Config config = new Config();
        try {
            if (Files.exists(file)) {
                Config read = GSON.fromJson(Files.readString(file), Config.class);
                if (read != null) config = read;
            } else {
                config.save(file);
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("[donutmarket] could not read config, using defaults: " + e);
        }
        config.clamp();
        return config;
    }

    public void clamp() {
        refreshSeconds = Math.max(15, Math.min(3600, refreshSeconds));
        apiUrl = apiUrl == null ? "" : apiUrl.trim().replaceAll("/+$", "");
        ingestToken = ingestToken == null ? "" : ingestToken.trim();
        // a broken hand-edited pattern must never crash the game
        Config defaults = new Config();
        if (!valid(buyPattern, "item", "price", "qty")) buyPattern = defaults.buyPattern;
        if (!valid(sellPattern, "item", "price", "qty", "buyer")) sellPattern = defaults.sellPattern;
        if (!valid(auctionTitlePattern)) auctionTitlePattern = defaults.auctionTitlePattern;
        if (!valid(notAuctionTitlePattern)) notAuctionTitlePattern = defaults.notAuctionTitlePattern;
    }

    private static boolean valid(String regex, String... groups) {
        if (regex == null) return false;
        for (String g : groups) if (!regex.contains("(?<" + g + ">")) return false;
        try {
            Pattern.compile(regex);
            return true;
        } catch (PatternSyntaxException e) {
            return false;
        }
    }

    public void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, GSON.toJson(this));
    }
}
