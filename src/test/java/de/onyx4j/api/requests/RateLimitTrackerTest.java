package de.onyx4j.api.requests;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RateLimitTrackerTest {
    @Test
    void serverLimitsDoNotBlockOtherServersAndLearnChannelMappings() throws Exception {
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/api/v1/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body = "{}";
            int status = 200;
            if (path.equals("/api/v1/servers/s1/channels")) body = "[{\"id\":\"c1\"}]";
            if (path.equals("/api/v1/servers/s2/channels")) body = "[{\"id\":\"c2\"}]";
            if (path.equals("/api/v1/servers/s1/roles")) {
                exchange.getResponseHeaders().set("x-ratelimit-scope", "server");
                exchange.getResponseHeaders().set("x-ratelimit-limit", "300");
                exchange.getResponseHeaders().set("x-ratelimit-remaining", "0");
                exchange.getResponseHeaders().set("x-ratelimit-reset", "30");
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        http.start();
        try (OnyxRestClient rest = new OnyxRestClient("test-token", "http://127.0.0.1:" + http.getAddress().getPort())) {
            rest.get("/servers/s1/channels").get(5, TimeUnit.SECONDS);
            rest.get("/servers/s2/channels").get(5, TimeUnit.SECONDS);
            rest.get("/servers/s1/roles").get(5, TimeUnit.SECONDS);
            assertTrue(rest.getRateLimitRemainingMillis("GET", "/channels/c1/messages") > 20_000);
            assertEquals(0, rest.getRateLimitRemainingMillis("GET", "/channels/c2/messages"));
            assertEquals(0, rest.getRateLimitRemainingMillis("GET", "/apps/@me"));
            rest.get("/servers/s2/roles").get(3, TimeUnit.SECONDS);
            assertEquals("server", rest.getRateLimit().orElseThrow().scope());
        } finally { http.stop(0); }
    }

    @Test
    void bodyRetryAfterAndAppScope() throws Exception {
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger calls = new AtomicInteger();
        http.createContext("/api/v1/", exchange -> {
            boolean limited = calls.incrementAndGet() == 1;
            byte[] body = (limited ? "{\"error\":\"limited\",\"retry_after\":0.1,\"scope\":\"app\"}" : "{}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(limited ? 429 : 200, body.length);
            try (var out = exchange.getResponseBody()) { out.write(body); }
        });
        http.start();
        try (OnyxRestClient rest = new OnyxRestClient("test-token", "http://127.0.0.1:" + http.getAddress().getPort(), new RestOptions(Duration.ofSeconds(3), Duration.ofSeconds(3), 1))) {
            rest.get("/servers/s1").get(5, TimeUnit.SECONDS);
            assertEquals(2, calls.get());
            assertEquals(1, rest.getStatistics().rateLimited());
            assertEquals("app", rest.getRateLimit().orElseThrow().scope());
        } finally { http.stop(0); }
    }
}
