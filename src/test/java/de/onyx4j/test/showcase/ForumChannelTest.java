package de.onyx4j.test.showcase;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import de.onyx4j.api.OnyxClient;
import de.onyx4j.api.entities.channel.*;
import de.onyx4j.api.entities.server.Server;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import static org.junit.jupiter.api.Assertions.*;

class ForumChannelTest {
    @Test
    void channelTypesAndForumRoutes() throws Exception {
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        LinkedBlockingQueue<String> requests = new LinkedBlockingQueue<>();
        String forum = """
                {"id":"f1","type":"forum","forum":{"tags":[{"id":"t1","name":"Solved","mod":true}]}}
                """;
        String post = """
                {"id":"p1","type":"post","parent_id":"f1","name":"Hello","tags":["t1"],"locked":true}
                """;
        http.createContext("/api/v1/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " " + body);
            String response = switch (path) {
                case "/api/v1/servers/s1/channels" -> "[" + forum + ",{\"id\":\"x1\",\"type\":\"future\"}]";
                case "/api/v1/channels/f1" -> forum;
                case "/api/v1/channels/p1", "/api/v1/posts/p1" -> post;
                case "/api/v1/channels/f1/posts" -> exchange.getRequestMethod().equals("GET") ? "[" + post + "]" : post;
                case "/api/v1/channels/p1/messages" -> "{\"id\":\"m1\",\"content\":\"Reply\"}";
                default -> "{}";
            };
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        http.start();
        try {
            var ctor = OnyxClient.class.getDeclaredConstructor(String.class, String.class, List.class);
            ctor.setAccessible(true);
            try (OnyxClient client = ctor.newInstance("test-token", "http://127.0.0.1:" + http.getAddress().getPort(), List.of())) {
                Server server = new Server(client, JsonParser.parseString("{\"id\":\"s1\"}").getAsJsonObject());
                var channels = server.retrieveChannels().complete();
                ForumChannel channel = assertInstanceOf(ForumChannel.class, channels.getFirst());
                assertEquals("s1", channel.getServerId());
                assertTrue(channel.getTags().getFirst().moderated());
                assertEquals("future", assertInstanceOf(UnknownChannel.class, channels.getLast()).getType());
                assertInstanceOf(ForumChannel.class, client.retrieveChannelById("f1").complete());
                assertInstanceOf(ForumPost.class, client.retrieveChannelById("p1").complete());
                ForumPost item = channel.retrievePosts("created", List.of("t1"), "hello world", 20, 0).complete().getFirst();
                assertEquals("s1", item.getServerId());
                assertTrue(item.isLocked());
                assertEquals(List.of("t1"), item.getTags());
                assertEquals("p1", channel.createPost("Hello", "Content", List.of("t1")).complete().getId());
                assertEquals("p1", channel.retrievePost("p1").complete().getId());
                item.editName("Renamed").complete();
                item.setLocked(false).complete();
                assertEquals("p1", item.sendMessage("Reply").complete().getChannelId());
                item.delete().complete();
                assertTrue(requests.stream().anyMatch(x -> x.startsWith("PATCH /api/v1/posts/p1 ") && x.contains("\"title\":\"Renamed\"")));
                assertTrue(requests.stream().anyMatch(x -> x.startsWith("GET /api/v1/channels/f1/posts?") && x.contains("q=hello+world")));
                assertTrue(requests.stream().anyMatch(x -> x.startsWith("DELETE /api/v1/posts/p1")));
                assertThrows(IllegalArgumentException.class, () -> channel.retrievePosts(51, 0));
            }
        } finally { http.stop(0); }
    }
}
