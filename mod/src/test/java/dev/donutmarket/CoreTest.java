package dev.donutmarket;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.donutmarket.core.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Dependency-free tests. Set BACKEND_URL and BACKEND_TOKEN to include the live server round trip. */
public final class CoreTest {
    private static int checks;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    private static void near(double got, double want, String what) {
        check(Math.abs(got - want) < 1e-6, what + ": got " + got + " want " + want);
    }

    public static void main(String[] args) throws Exception {
        vectors(Path.of(args[0]));
        ItemSearch search = new ItemSearch(List.of(
                new ItemSearch.Entry("minecraft:diamond", "Diamond", 64),
                new ItemSearch.Entry("minecraft:diamond_sword", "Diamond Sword", 1),
                new ItemSearch.Entry("minecraft:elytra", "Elytra", 1),
                new ItemSearch.Entry("minecraft:netherite_ingot", "Netherite Ingot", 64),
                new ItemSearch.Entry("minecraft:music_disc_cat", "Music Disc", 1),
                new ItemSearch.Entry("minecraft:music_disc_13", "Music Disc", 1)));
        search(search);
        chat(search);
        storage();
        format();
        if (System.getenv("BACKEND_URL") != null) backend(System.getenv("BACKEND_URL"), System.getenv("BACKEND_TOKEN"));
        else System.out.println("live backend round trip skipped");
        System.out.println("OK: " + checks + " checks passed");
    }

    private static void vectors(Path file) throws Exception {
        JsonObject root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        long now = root.get("now").getAsLong();
        for (JsonElement element : root.getAsJsonArray("cases")) {
            JsonObject c = element.getAsJsonObject();
            String name = c.get("name").getAsString();
            List<Trade> trades = new ArrayList<>();
            JsonArray sales = c.getAsJsonArray("sales");
            for (JsonElement s : sales) {
                JsonObject o = s.getAsJsonObject();
                trades.add(new Trade("id" + trades.size(), "buy", "minecraft:diamond", o.get("quantity").getAsLong(),
                        o.get("total").getAsDouble(), o.get("sold_at").getAsLong(), false, "a", null));
            }
            Report r = Stats.report(trades, "minecraft:diamond", Range.of(c.get("range").getAsString()), now);
            if (c.get("expect").isJsonNull()) {
                check(r.stats() == null, name);
                continue;
            }
            for (Map.Entry<String, JsonElement> e : c.getAsJsonObject("expect").entrySet()) {
                Object got = e.getKey().equals("change_pct") ? (Object) r.changePct() : (Object) switch (e.getKey()) {
                    case "transactions" -> r.stats().transactions();
                    case "quantity" -> r.stats().quantity();
                    case "revenue" -> r.stats().revenue();
                    case "avg_unit" -> r.stats().avgUnit();
                    case "avg_sale" -> r.stats().avgSale();
                    case "median_unit" -> r.stats().medianUnit();
                    case "low_unit" -> r.stats().lowUnit();
                    case "high_unit" -> r.stats().highUnit();
                    default -> throw new IllegalStateException(e.getKey());
                };
                if (e.getValue().isJsonNull()) check(got == null, name + " " + e.getKey());
                else near(((Number) got).doubleValue(), e.getValue().getAsDouble(), name + " " + e.getKey());
            }
        }
    }

    private static void search(ItemSearch s) {
        check(s.search("diam", Map.of()).get(0).name().equals("Diamond"), "prefix");
        check(s.search("ingot", Map.of()).get(0).id().equals("minecraft:netherite_ingot"), "word prefix");
        check(s.search("nthrt", Map.of()).get(0).id().equals("minecraft:netherite_ingot"), "fuzzy");
        check(s.search("zzz", Map.of()).isEmpty(), "no match");
        check(s.byId("minecraft:music_disc_cat").name().equals("Music Disc Cat"), "duplicate names split");
        var market = Map.of("minecraft:elytra", new Report.Overview.Entry(1, null, 1, 9));
        check(s.search("", market).get(0).id().equals("minecraft:elytra"), "busiest first");
    }

    private static void chat(ItemSearch s) {
        ChatParser p = new ChatParser(new Config(), s.all());
        Trade buy = p.parse("You bought 64 Diamonds for $ 440K", true, "me", 5);
        check(buy != null && buy.quantity() == 64 && buy.total() == 440_000 && buy.approximate()
                && buy.buyer().equals("me") && buy.seller() == null, "buy");
        check(p.parse("You bought 64 Diamond for $ 440K", false, "me", 5) == null, "shop buy ignored");
        Trade sell = p.parse("§aSteve bought your Elytra for $7.7M", false, "me", 5);
        check(sell != null && sell.total() == 7_700_000 && sell.quantity() == 1 && sell.seller().equals("me"), "sale");
        check(p.parse("Steve bought your Diamond for $900", false, "me", 5) == null, "unknown quantity rejected");
        Trade exact = p.parse("Steve bought your 3 Netherite Ingot for $1,250", false, "me", 5);
        check(exact != null && exact.total() == 1250 && !exact.approximate(), "exact price");
        check(p.parse("Alex: Steve bought your Elytra for $1", false, "me", 5) == null, "player chat ignored");
        check(p.parse("You bought 1 Music Disc for $5", true, "me", 5) == null, "ambiguous name rejected");
        check(p.parse("You bought 1 Elytra for $1.2.3", true, "me", 5) == null, "bad number rejected");
    }

    private static void storage() throws Exception {
        Path dir = Files.createTempDirectory("dmt");
        TradeStore store = new TradeStore(dir);
        Trade t = new Trade("abc", "buy", "minecraft:elytra", 1, 10, 1, false, "me", null);
        store.add(t, true);
        Files.writeString(dir.resolve("trades.jsonl"), Files.readString(dir.resolve("trades.jsonl")) + "{\"broken");
        TradeStore reloaded = new TradeStore(dir);
        check(reloaded.all().equals(List.of(t)) && reloaded.pending(10).equals(List.of(t)), "reload");
        reloaded.uploaded(reloaded.pending(10));
        check(new TradeStore(dir).pending(10).isEmpty(), "queue cleared");
        Config c = Config.load(dir.resolve("config.json"));
        c.refreshSeconds = 1;
        c.apiUrl = "https://x.example/ ";
        c.clamp();
        check(c.refreshSeconds == 15 && c.apiUrl.equals("https://x.example"), "config clamp");
    }

    private static void format() {
        check(Format.compact(440_000).equals("440K"), "440K " + Format.compact(440_000));
        check(Format.compact(7_700_000).equals("7.7M"), "7.7M");
        check(Format.compact(999).equals("999"), "999");
        check(Format.compact(999_999).equals("1M"), "rollover");
        check(Format.compact(100).equals("100"), "keeps zeros");
    }

    private static void backend(String url, String token) throws Exception {
        Path dir = Files.createTempDirectory("dmt");
        MarketService service = new MarketService(dir);
        service.config.apiUrl = url;
        service.config.ingestToken = token;
        service.config.shareTrades = true;
        long now = System.currentTimeMillis();
        service.record(new Trade("javatest-0001", "buy", "minecraft:elytra", 1, 1_000, now - 1000, true, "me", null));
        service.record(new Trade("javatest-0002", "sell", "minecraft:elytra", 3, 9_000, now - 500, false, "you", "me"));
        for (int i = 0; i < 100 && (service.trades.all().size() < 2 || !service.trades.pending(10).isEmpty()); i++) {
            service.flush();
            Thread.sleep(100);
        }
        check(service.trades.pending(10).isEmpty(), "uploaded: " + service.uploadError());
        var result = service.report("minecraft:elytra", Range.H24, false, false).get();
        Report r = result.value();
        check(result.warning() == null && r.itemId().equals("minecraft:elytra") && r.stats().transactions() == 2, "report");
        near(r.stats().avgUnit(), 2500, "server weighted average");
        near(r.stats().medianUnit(), 3000, "server weighted median");
        check(r.recent().size() == 2 && r.buckets().stream().anyMatch(b -> b.avgUnit() != null), "lists");
        check(r.sources().get("player") == 2 && r.approximateCount() == 1 && r.coverage().firstSale() != null, "meta");
        var overview = service.overview(Range.H24, false, false).get().value();
        check(overview.items().get("minecraft:elytra").quantity() == 4, "overview");
        // stop the server: the cached copy must be served with a warning
        if (System.getenv("BACKEND_PID") != null) {
            ProcessHandle.of(Long.parseLong(System.getenv("BACKEND_PID"))).ifPresent(ProcessHandle::destroy);
            Thread.sleep(1000);
            var cached = service.report("minecraft:elytra", Range.H24, false, false).get();
            check(cached.warning() != null && cached.value().stats().transactions() == 2, "offline cache");
        }
    }
}
