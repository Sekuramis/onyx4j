package de.onyx4j.api.requests;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.*;

final class RateLimitTracker {
    private static final String APP = "app";
    private static final String GLOBAL = "global";
    private static final String UNKNOWN_SERVER = "server:?";
    private static final Set<String> RESOURCE_TYPES = Set.of("channels", "messages", "posts", "roles", "panels", "scheduled", "invites", "webhooks", "categories", "automod");
    private static final Set<String> NON_SERVER = Set.of("apps", "users", "dm", "dms", "upload", "event-subs");
    private static final Set<String> ROUTE_PARTS = Set.of("members", "roles", "messages", "posts", "channels", "categories", "bans", "bulk-ban", "bulk-delete", "reactions", "pin", "pins", "state", "typing", "panels", "scheduled", "voice-token", "voice-states", "invites", "automod", "webhooks", "overwrites", "permissions", "search", "callback", "followup", "original", "votes", "audit", "commands", "presence", "emojis", "subs", "test", "secret", "deliveries", "resend", "public", "move", "timeout", "kick", "ban");
    private final Map<String, Bucket> buckets = new HashMap<>();
    private final Map<String, String> resources = new LinkedHashMap<>(128, 0.75f, true);
    private RateLimitSnapshot latest;

    private record Bucket(long remaining, long expires) {}

    synchronized void associate(String type, String id, String server) {
        if (!RESOURCE_TYPES.contains(type) || id == null || id.isBlank() || server == null || server.isBlank()) return;
        resources.put(type + ":" + id, server);
        while (resources.size() > 20_000) resources.remove(resources.keySet().iterator().next());
    }

    synchronized Optional<RateLimitSnapshot> latest() { return Optional.ofNullable(latest); }

    synchronized long maximumWait(long now) {
        expire(now);
        return buckets.values().stream().filter(b -> b.remaining == 0).mapToLong(b -> Math.max(0, b.expires - now)).max().orElse(0);
    }

    synchronized long waitMillis(String method, String path, long now) {
        expire(now);
        return keys(method, path).stream().map(buckets::get).filter(Objects::nonNull)
                .filter(b -> b.remaining == 0).mapToLong(b -> Math.max(0, b.expires - now)).max().orElse(0);
    }

    synchronized long acquire(String method, String path, long now) {
        long wait = waitMillis(method, path, now);
        if (wait > 0) return wait;
        for (String key : keys(method, path)) {
            Bucket b = buckets.get(key);
            if (b != null && b.remaining > 0) buckets.put(key, new Bucket(b.remaining - 1, b.expires));
        }
        return 0;
    }

    synchronized void observe(String method, String path, HttpResponse<String> response, long retryMillis, long now) {
        JsonElement body = parse(response.body());
        if (response.statusCode() >= 200 && response.statusCode() < 300) learn(path, body);
        String scope = response.headers().firstValue("x-ratelimit-scope").orElse("");
        long limit = header(response, "x-ratelimit-limit");
        long remaining = header(response, "x-ratelimit-remaining");
        long reset = header(response, "x-ratelimit-reset");
        if (response.statusCode() == 429) {
            if (body != null && body.isJsonObject()) {
                String actual = string(body.getAsJsonObject(), "scope");
                if (actual != null && Set.of("app", "global", "server", "route").contains(actual)) scope = actual;
            }
            if (!Set.of("app", "global", "server", "route").contains(scope)) scope = APP;
            remaining = 0;
        }
        if (!Set.of("app", "global", "server", "route").contains(scope) || remaining < 0) return;
        if (reset < 0 && response.statusCode() != 429) return;
        long resetMs = reset < 0 ? 0 : Math.min(reset, 86_400L) * 1000L;
        long delay = response.statusCode() == 429 ? Math.max(resetMs, Math.min(retryMillis, Long.MAX_VALUE - now - 50)) : resetMs;
        long expires = now + Math.max(0, delay) + 50;
        String key = switch (scope) {
            case "global" -> GLOBAL;
            case "server" -> serverKey(path);
            case "route" -> routeKey(method, path);
            default -> APP;
        };
        if (GLOBAL.equals(key) && "server".equals(scope)) key = UNKNOWN_SERVER;
        expire(now);
        Bucket previous = buckets.get(key);
        if (previous != null) {
            remaining = Math.min(previous.remaining, remaining);
            expires = Math.max(previous.expires, expires);
        }
        buckets.put(key, new Bucket(remaining, expires));
        latest = new RateLimitSnapshot(scope, limit, remaining, Instant.ofEpochMilli(expires - 50));
    }

    private Set<String> keys(String method, String path) {
        String server = serverKey(path);
        Set<String> keys = new HashSet<>();
        keys.add(APP);
        keys.add(routeKey(method, path));
        keys.add(server);
        if (!GLOBAL.equals(server)) keys.add(UNKNOWN_SERVER);
        if (UNKNOWN_SERVER.equals(server)) keys.add(GLOBAL);
        return keys;
    }

    private String serverKey(String path) {
        String[] parts = parts(path);
        if (parts.length == 0) return UNKNOWN_SERVER;
        String root = parts[0];
        if ("servers".equals(root) && parts.length > 1) return "server:" + parts[1];
        if (NON_SERVER.contains(root)) return GLOBAL;
        if (parts.length > 1) {
            String server = resources.get(root + ":" + parts[1]);
            if (server != null) return "server:" + server;
        }
        return UNKNOWN_SERVER;
    }

    private static String routeKey(String method, String path) {
        String[] parts = parts(path);
        StringJoiner key = new StringJoiner("/", "route:" + method + "/", "");
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            key.add(i == 0 || (i == 1 && part.equals("@me")) || (i > 1 && ROUTE_PARTS.contains(part)) ? part : "{}");
        }
        return key.toString();
    }

    private void learn(String path, JsonElement body) {
        String[] parts = parts(path);
        if (body == null || parts.length < 2) return;
        String server = serverKey(path);
        String known = server.startsWith("server:") && !UNKNOWN_SERVER.equals(server) ? server.substring(7) : null;
        if (RESOURCE_TYPES.contains(parts[0]) && body.isJsonObject()) {
            JsonObject obj = body.getAsJsonObject();
            String explicit = string(obj, "server_id");
            if (explicit != null) associate(parts[0], parts[1], explicit);
        }
        String type = parts.length >= 3 && RESOURCE_TYPES.contains(parts[2]) ? parts[2] : parts[0];
        if (!RESOURCE_TYPES.contains(type)) return;
        if (body.isJsonArray()) for (JsonElement element : body.getAsJsonArray()) learnEntity(type, element, known);
        else if (body.isJsonObject()) {
            JsonObject obj = body.getAsJsonObject();
            learnEntity(type, obj, known);
            JsonElement nested = obj.get(type);
            if (nested != null && nested.isJsonArray()) for (JsonElement element : nested.getAsJsonArray()) learnEntity(type, element, known);
            String singular = type.equals("categories") ? "category" : type.endsWith("s") ? type.substring(0, type.length() - 1) : type;
            if (obj.has(singular)) learnEntity(type, obj.get(singular), known);
        }
    }

    private void learnEntity(String type, JsonElement element, String server) {
        if (element == null || !element.isJsonObject()) return;
        JsonObject obj = element.getAsJsonObject();
        String explicit = string(obj, "server_id");
        if (explicit != null) server = explicit;
        if (server == null) {
            String channel = string(obj, "channel_id");
            if (channel != null) server = resources.get("channels:" + channel);
        }
        associate(type, string(obj, "id"), server);
    }

    private void expire(long now) { buckets.entrySet().removeIf(entry -> entry.getValue().expires <= now); }

    private static String[] parts(String path) {
        String raw = URI.create(path.startsWith("/") ? path : "/" + path).getRawPath();
        return raw.substring(1).split("/");
    }

    private static long header(HttpResponse<?> response, String name) {
        try { return Long.parseLong(response.headers().firstValue(name).orElse("-1")); }
        catch (NumberFormatException ignored) { return -1; }
    }

    private static JsonElement parse(String body) {
        try { return body == null || body.isBlank() ? null : JsonParser.parseString(body); }
        catch (RuntimeException ignored) { return null; }
    }

    private static String string(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : null;
    }
}
