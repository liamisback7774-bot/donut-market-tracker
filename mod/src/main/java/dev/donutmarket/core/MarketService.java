package dev.donutmarket.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.concurrent.atomic.AtomicBoolean;

/** Everything the screen needs, always asynchronously. Nothing here blocks the game thread. */
public final class MarketService {
    /**
     * @param fetchedAt when the server produced this data
     * @param warning   non-null when showing a cached copy because the server is unreachable
     */
    public record Result<T>(T value, long fetchedAt, String warning) {
    }

    private final Path directory;
    private final Path cache;
    private final BackendClient client = new BackendClient();
    private final AtomicBoolean uploading = new AtomicBoolean();
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "donutmarket-io");
        t.setDaemon(true);
        return t;
    });
    public final Config config;
    public final TradeStore trades;
    private volatile String uploadError;

    public MarketService(Path directory) {
        this.directory = directory;
        this.cache = directory.resolve("cache");
        this.config = Config.load(directory.resolve("config.json"));
        this.trades = new TradeStore(directory);
    }

    public boolean remote() {
        return !config.apiUrl.isEmpty();
    }

    public String uploadError() {
        return uploadError;
    }

    public void saveConfig() {
        config.clamp();
        io.execute(() -> {
            try {
                config.save(directory.resolve("config.json"));
            } catch (IOException e) {
                System.err.println("[donutmarket] could not save config: " + e);
            }
        });
    }

    public void record(Trade trade) {
        io.execute(() -> {
            trades.add(trade, config.shareTrades && remote() && !config.ingestToken.isEmpty());
            flush();
        });
    }

    /** Uploads queued trades. Safe to call often; the server ignores repeats. */
    public void flush() {
        if (!config.shareTrades || !remote() || config.ingestToken.isEmpty()) return;
        List<Trade> batch = trades.pending(200);
        if (batch.isEmpty() || !uploading.compareAndSet(false, true)) return;
        client.upload(config.apiUrl, config.ingestToken, batch).whenCompleteAsync((rejected, error) -> {
            if (error == null) {
                trades.uploaded(batch);
                // refused reports would be refused again; they stay in trades.jsonl
                uploadError = rejected == 0 ? null : "server rejected " + rejected + " trade(s)";
            } else {
                uploadError = message(error);
            }
            uploading.set(false);
        }, io);
    }

    public CompletableFuture<Result<Report>> report(String itemId, Range range, boolean allVariants, boolean mine) {
        if (mine || !remote()) {
            return CompletableFuture.supplyAsync(() -> {
                long now = System.currentTimeMillis();
                return new Result<>(Stats.report(trades.all(), itemId, range, now), now, null);
            }, io);
        }
        return fetch(BackendClient.reportPath(itemId, range, allVariants),
                json -> BackendClient.GSON.fromJson(json, Report.class));
    }

    public CompletableFuture<Result<Report.Overview>> overview(Range range, boolean allVariants, boolean mine) {
        if (mine || !remote()) {
            return CompletableFuture.supplyAsync(() -> {
                long now = System.currentTimeMillis();
                return new Result<>(Stats.overview(trades.all(), range, now), now, null);
            }, io);
        }
        return fetch(BackendClient.overviewPath(range, allVariants),
                json -> BackendClient.GSON.fromJson(json, Report.Overview.class));
    }

    private <T> CompletableFuture<Result<T>> fetch(String path, Function<String, T> parse) {
        String base = config.apiUrl;
        Path file = cache.resolve(hash(base + path) + ".json");
        return client.get(base, path).handleAsync((body, error) -> {
            if (error == null) {
                T value = parse.apply(body);
                if (value == null) throw new IllegalStateException("Empty answer from server");
                try {
                    Files.createDirectories(cache);
                    Files.writeString(file, body, StandardCharsets.UTF_8);
                } catch (IOException ignored) {
                    // caching is best effort
                }
                return new Result<>(value, System.currentTimeMillis(), null);
            }
            try {
                if (Files.exists(file)) {
                    return new Result<>(parse.apply(Files.readString(file, StandardCharsets.UTF_8)),
                            Files.getLastModifiedTime(file).toMillis(), message(error));
                }
            } catch (IOException | RuntimeException ignored) {
                // unreadable cache: report the original error
            }
            throw new CompletionException(error);
        }, io);
    }

    public static String message(Throwable error) {
        while (error.getCause() != null && error instanceof CompletionException) error = error.getCause();
        if (error instanceof java.net.ConnectException) return "Cannot connect to the server";
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }

    private static String hash(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
