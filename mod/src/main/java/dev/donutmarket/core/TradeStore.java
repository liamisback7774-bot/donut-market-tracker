package dev.donutmarket.core;

import com.google.gson.Gson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Append-only JSON-lines history of your trades, plus the list still waiting to be uploaded. */
public final class TradeStore {
    private static final Gson GSON = new Gson();
    private final Path history;
    private final Path pending;
    private final List<Trade> trades = new ArrayList<>();
    private final List<Trade> queue = new ArrayList<>();

    public TradeStore(Path directory) {
        history = directory.resolve("trades.jsonl");
        pending = directory.resolve("pending.jsonl");
        read(history, trades);
        read(pending, queue);
    }

    private static void read(Path file, List<Trade> into) {
        if (!Files.exists(file)) return;
        Set<String> seen = new HashSet<>();
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                try {
                    Trade t = GSON.fromJson(line, Trade.class);
                    if (t != null && t.itemId() != null && t.quantity() > 0 && seen.add(t.reportId())) into.add(t);
                } catch (RuntimeException ignored) {
                    // a line cut off by a crash; keep the rest
                }
            }
        } catch (IOException e) {
            System.err.println("[donutmarket] could not read " + file + ": " + e);
        }
    }

    public synchronized List<Trade> all() {
        return List.copyOf(trades);
    }

    public synchronized List<Trade> pending(int limit) {
        return List.copyOf(queue.subList(0, Math.min(limit, queue.size())));
    }

    /** Does disk IO; call off the game thread. */
    public synchronized void add(Trade trade, boolean upload) {
        trades.add(trade);
        append(history, trade);
        if (upload) {
            queue.add(trade);
            append(pending, trade);
        }
    }

    public synchronized void uploaded(List<Trade> sent) {
        queue.removeAll(sent);
        try {
            Path temp = pending.resolveSibling("pending.tmp");
            Files.write(temp, queue.stream().map(GSON::toJson).toList(), StandardCharsets.UTF_8);
            Files.move(temp, pending, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            System.err.println("[donutmarket] could not update upload queue: " + e);
        }
    }

    private static void append(Path file, Trade trade) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(trade) + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.err.println("[donutmarket] could not save trade: " + e);
        }
    }
}
