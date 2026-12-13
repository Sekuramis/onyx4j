package de.onyx4j.api.requests;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import de.onyx4j.api.exceptions.OnyxApiException;

import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Files;
import java.io.IOException;
import java.util.UUID;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.Objects;
import com.google.gson.JsonObject;
import java.util.concurrent.atomic.LongAdder;
/**
 * © Copyright 23.11.2026 - 16:51 – Urheberrechtshinweis
 * Alle Inhalte dieser Software, insbesondere der Quellcode, sind urheberrechtlich geschützt.
 * Das Urheberrecht liegt, soweit nicht ausdrücklich anders gekennzeichnet,
 * bei @author Sekuramis | Jannik.
 * Bitte fragen Sie mich, falls Sie die Inhalte dieser Software verwenden möchten.
 * Diese Software kann soweit möglich, als API von anderen Entwicklern verwendet werden.
 * Wer gegen das Urheberrecht verstößt (z.B. Quellcode unerlaubt kopiert), macht sich
 * gem. §§ 106 ff. UrhG strafbar und wird zudem kostenpflichtig abgemahnt und muss Schadensersatz leisten (§ 97 UrhG).
 */
public final class OnyxRestClient implements AutoCloseable {

    private volatile boolean closed;

    private static final long MAX_RETRY_DELAY = 60_000;
    private final RestOptions options;
    private final RateLimitTracker rateLimits = new RateLimitTracker();
    private final LongAdder requests = new LongAdder();
    private final LongAdder attempts = new LongAdder();
    private final LongAdder successful = new LongAdder();
    private final LongAdder failed = new LongAdder();
    private final LongAdder retries = new LongAdder();
    private final LongAdder rateLimited = new LongAdder();
    private final LongAdder inFlight = new LongAdder();
    private final LongAdder durationNanos = new LongAdder();

    private final HttpClient client;
    private final String token;
    private final String baseUrl;

    public OnyxRestClient(String token, String baseUrl) {
        this(token, baseUrl, RestOptions.defaults());
    }

    public OnyxRestClient(String token, String baseUrl, RestOptions options) {
        this.options = Objects.requireNonNull(options, "options");
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("Onyx bot token must not be blank");
        }
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("Onyx base URL must not be blank");
        }

        URI origin = URI.create(baseUrl);
        if (origin.getHost() == null || origin.getUserInfo() != null || origin.getRawQuery() != null
                || origin.getRawFragment() != null
                || !("https".equalsIgnoreCase(origin.getScheme()) || "http".equalsIgnoreCase(origin.getScheme())))
            throw new IllegalArgumentException("Invalid Onyx base URL");
        this.token = token;
        this.baseUrl = baseUrl.replaceAll("/+$", "") + "/api/v1";
        this.client = HttpClient.newBuilder()
                .connectTimeout(options.connectTimeout())
                .build();
    }

    public CompletableFuture<JsonElement> request(String method, String path, JsonElement body) {
        if (method == null || method.isBlank() || path == null || path.isBlank()) {
            throw new IllegalArgumentException("HTTP method and path must be provided");
        }
        if (closed) return CompletableFuture.failedFuture(new IllegalStateException("REST client is closed"));
        String route = path.startsWith("/") ? path : "/" + path;
        URI relative = URI.create(route);
        if (relative.getRawAuthority() != null || relative.getRawFragment() != null
                || relative.getPath() == null || java.util.Arrays.stream(relative.getPath().split("/"))
                .anyMatch(segment -> segment.equals("..") || segment.equals(".")))
            throw new IllegalArgumentException("Invalid API route");
        path = route;
        HttpRequest.BodyPublisher publisher = body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8);
        return request(method, path, publisher, body == null ? null : "application/json", options.requestTimeout(), true);
    }

    public CompletableFuture<JsonElement> upload(Path file, String name, String type) {
        Objects.requireNonNull(file, "file");
        try {
            if (!Files.isRegularFile(file)) throw new IllegalArgumentException("Upload requires a regular file");
            String filename = name == null ? file.getFileName().toString() : name;
            String mime = type == null ? Files.probeContentType(file) : type;
            return multipart(filename, mime, HttpRequest.BodyPublishers.ofFile(file));
        } catch (IOException exception) {
            return CompletableFuture.failedFuture(exception);
        }
    }

    public CompletableFuture<JsonElement> upload(byte[] bytes, String name, String type) {
        return multipart(name, type, HttpRequest.BodyPublishers.ofByteArray(Objects.requireNonNull(bytes, "bytes").clone()));
    }

    private CompletableFuture<JsonElement> multipart(String name, String type, HttpRequest.BodyPublisher file) {
        if (name == null || name.isBlank() || name.chars().anyMatch(ch -> ch < 32 || ch == 127 || ch == 34 || ch == 92))
            throw new IllegalArgumentException("Invalid upload filename");
        String mime = type == null ? "application/octet-stream" : type;
        if (!mime.matches("[a-zA-Z0-9!#$&^_.+\\-]+/[a-zA-Z0-9!#$&^_.+\\-]+"))
            throw new IllegalArgumentException("Invalid MIME type");
        String boundary = "Onyx4J-" + UUID.randomUUID();
        String prefix = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + name
                + "\"\r\nContent-Type: " + mime + "\r\n\r\n";
        String suffix = "\r\n--" + boundary + "--\r\n";
        HttpRequest.BodyPublisher body = HttpRequest.BodyPublishers.concat(
                HttpRequest.BodyPublishers.ofString(prefix, StandardCharsets.UTF_8), file,
                HttpRequest.BodyPublishers.ofString(suffix, StandardCharsets.UTF_8));
        return request("POST", "/upload", body, "multipart/form-data; boundary=" + boundary,
                Duration.ofSeconds(120), false);
    }

    private CompletableFuture<JsonElement> request(String method, String path, HttpRequest.BodyPublisher body,
            String contentType, Duration timeout, boolean retryable) {
        if (closed) return CompletableFuture.failedFuture(new IllegalStateException("REST client is closed"));
        requests.increment();
        inFlight.increment();
        long start = System.nanoTime();
        CompletableFuture<JsonElement> future;
        try {
            future = execute(method.toUpperCase(java.util.Locale.ROOT), path, body, contentType, timeout, retryable, 0);
        } catch (RuntimeException exception) {
            future = CompletableFuture.failedFuture(exception);
        }
        return future.whenComplete((result, error) -> {
            inFlight.decrement();
            durationNanos.add(System.nanoTime() - start);
            if (error == null) successful.increment();
            else failed.increment();
        });
    }

    private CompletableFuture<JsonElement> execute(String method, String path, HttpRequest.BodyPublisher body,
            String contentType, Duration timeout, boolean retryable, int attempt) {
        if (closed) return CompletableFuture.failedFuture(new IllegalStateException("REST client is closed"));
        long wait = rateLimits.acquire(method, path, System.currentTimeMillis());
        if (wait > 0) {
            if (wait > MAX_RETRY_DELAY || (path.startsWith("/interactions/") && wait > 1000)) {
                return CompletableFuture.failedFuture(new OnyxApiException(429, method, path, null));
            }
            return CompletableFuture.supplyAsync(() -> (Void) null,
                    CompletableFuture.delayedExecutor(wait, TimeUnit.MILLISECONDS))
                    .thenCompose(ignored -> execute(method, path, body, contentType, timeout, retryable, attempt));
        }
        attempts.increment();
        String url = baseUrl + (path.startsWith("/") ? path : "/" + path);
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(timeout)
                .header("Accept", "application/json")
                .header("Authorization", "Bot " + token)
                .header("User-Agent", "onyx4j/1.0.0-RC2");

        if (contentType != null) builder.header("Content-Type", contentType);
        HttpRequest request = builder.method(method, body).build();

        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .handle((response, exception) -> {
                    if (exception != null) {
                        if (!closed && retryable && attempt < options.maxRetries() && method.equals("GET")) {
                            return retryLater(method, path, body, contentType, timeout, retryable, attempt, backoff(attempt));
                        }
                        return CompletableFuture.<JsonElement>failedFuture(
                                new OnyxApiException(0, method, path, null, unwrap(exception))
                        );
                    }

                    int status = response.statusCode();

                    long delay = status == 429 ? retryAfter(response) : 0;
                    rateLimits.observe(method, path, response, delay, System.currentTimeMillis());

                    if (status == 429) {
                        rateLimited.increment();
                        if (retryable && attempt < options.maxRetries() && delay <= MAX_RETRY_DELAY
                                && !path.startsWith("/interactions/")) {
                            return retryLater(method, path, body, contentType, timeout, retryable, attempt, delay + 50);
                        }
                    }

                    if (retryable && method.equals("GET") && attempt < options.maxRetries()
                            && (status == 502 || status == 503 || status == 504)) {
                        return retryLater(method, path, body, contentType, timeout, retryable, attempt, backoff(attempt));
                    }

                    if (status < 200 || status >= 300) {
                        return CompletableFuture.<JsonElement>failedFuture(
                                new OnyxApiException(status, method, path, response.body())
                        );
                    }

                    String data = response.body();
                    if (data == null || data.isBlank()) {
                        return CompletableFuture.<JsonElement>completedFuture(JsonNull.INSTANCE);
                    }

                    try {
                        return CompletableFuture.completedFuture(JsonParser.parseString(data));
                    } catch (RuntimeException ignored) {
                        return CompletableFuture.<JsonElement>completedFuture(new JsonPrimitive(data));
                    }
                })
                .thenCompose(Function.identity());
    }

    private CompletableFuture<JsonElement> retryLater(
            String method, String path, HttpRequest.BodyPublisher body, String contentType,
            Duration timeout, boolean retryable, int attempt, long delay
    ) {
        retries.increment();
        return CompletableFuture.supplyAsync(
                () -> (Void) null,
                CompletableFuture.delayedExecutor(delay, TimeUnit.MILLISECONDS)
        ).thenCompose(ignored -> execute(method, path, body, contentType, timeout, retryable, attempt + 1));
    }

    private static long backoff(int attempt) {
        return Math.min(8000, 500L * (1L << attempt));
    }

    private static long retryAfter(HttpResponse<?> response) {
        String header = response.headers().firstValue("Retry-After").orElse(null);
        if (header == null || header.isBlank()) {
            try {
                JsonObject body = JsonParser.parseString(String.valueOf(response.body())).getAsJsonObject();
                double seconds = body.get("retry_after").getAsDouble();
                if (Double.isFinite(seconds) && seconds >= 0)
                    return (long) Math.ceil(seconds * 1000);
            } catch (RuntimeException ignored) {}
            return 1000;
        }

        try {
            double seconds = Double.parseDouble(header);
            if (!Double.isFinite(seconds) || seconds < 0) return 1000;
            return (long) Math.ceil(seconds * 1000);
        } catch (NumberFormatException ignored) {
            try {
                long date = ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME)
                        .toInstant().toEpochMilli();
                return Math.max(0, date - System.currentTimeMillis());
            } catch (RuntimeException ignoredDate) {
                return 1000;
            }
        }
    }

    private static Throwable unwrap(Throwable error) {
        return error instanceof CompletionException && error.getCause() != null
                ? error.getCause() : error;
    }

    @Override
    public void close() {
        closed = true;
        client.shutdownNow();
    }

    public RestStatistics getStatistics() {
        long completed = successful.sum() + failed.sum();
        return new RestStatistics(requests.sum(), attempts.sum(), successful.sum(), failed.sum(),
                retries.sum(), rateLimited.sum(), inFlight.sum(),
                completed == 0 ? 0 : TimeUnit.NANOSECONDS.toMillis(durationNanos.sum() / completed));
    }

    public long getRateLimitRemainingMillis() {
        return rateLimits.maximumWait(System.currentTimeMillis());
    }

    public long getRateLimitRemainingMillis(String method, String path) {
        return rateLimits.waitMillis(method.toUpperCase(java.util.Locale.ROOT), path, System.currentTimeMillis());
    }

    public java.util.Optional<RateLimitSnapshot> getRateLimit() {
        return rateLimits.latest();
    }

    public void associateServerResource(String resourceType, String resourceId, String serverId) {
        rateLimits.associate(resourceType, resourceId, serverId);
    }

    public CompletableFuture<JsonElement> get(String path) {
        return request("GET", path, null);
    }

    public CompletableFuture<JsonElement> post(String path, JsonElement body) {
        return request("POST", path, body);
    }

    public CompletableFuture<JsonElement> put(String path, JsonElement body) {
        return request("PUT", path, body);
    }

    public CompletableFuture<JsonElement> patch(String path, JsonElement body) {
        return request("PATCH", path, body);
    }

    public CompletableFuture<JsonElement> delete(String path) {
        return request("DELETE", path, null);
    }
}
