package dev.donutmarket.core;

import com.google.gson.FieldNamingPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Non-blocking HTTP client for the backend. */
public final class BackendClient {
    public static final Gson GSON = new GsonBuilder()
            .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES).create();

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private HttpRequest.Builder request(String base, String path) {
        URI uri = URI.create(base + path);
        boolean local = "localhost".equals(uri.getHost()) || "127.0.0.1".equals(uri.getHost());
        if (!"https".equals(uri.getScheme()) && !local) {
            throw new IllegalArgumentException("API URL must use https (http is allowed for localhost only)");
        }
        return HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10));
    }

    private CompletableFuture<String> send(HttpRequest request) {
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString()).thenApply(r -> {
            if (r.statusCode() != 200) throw new IllegalStateException("Server answered HTTP " + r.statusCode());
            return r.body();
        });
    }

    /** Resolves to the raw JSON so it can be cached on disk unchanged. */
    public CompletableFuture<String> get(String base, String path) {
        try {
            return send(request(base, path).GET().build());
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    public static String reportPath(String itemId, Range range, boolean allVariants) {
        return "/v1/items/" + itemId + "/stats?range=" + range.id + "&variants=" + (allVariants ? "all" : "plain");
    }

    public static String overviewPath(Range range, boolean allVariants) {
        return "/v1/overview?range=" + URLEncoder.encode(range.id, StandardCharsets.UTF_8)
                + "&variants=" + (allVariants ? "all" : "plain");
    }

    /** Resolves to the number of reports the server refused. */
    public CompletableFuture<Integer> upload(String base, String token, List<Trade> trades) {
        try {
            HttpRequest r = request(base, "/v1/reports")
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(Map.of("reports", trades))))
                    .build();
            return send(r).thenApply(body -> {
                JsonElement rejected = JsonParser.parseString(body).getAsJsonObject().get("rejected");
                return rejected == null ? 0 : rejected.getAsInt();
            });
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }
}
