package de.onyx4j.api.gateway;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GatewaySessionTest {
    private JsonObject json(String value) { return JsonParser.parseString(value).getAsJsonObject(); }
    private JSONObject handshake(GatewaySession session) { return new JSONObject(session.auth()); }

    @Test
    void nestedHandshakeAndReplayCursor() {
        GatewaySession session = new GatewaySession("test-token");
        session.setEvents(List.of("message.created", "member.*"));
        JSONObject first = handshake(session);
        assertEquals("test-token", first.getString("token"));
        assertEquals("member.*", first.getJSONArray("events").getString(1));
        assertFalse(first.has("resume"));
        session.ready(json("{\"session_id\":\"s1\",\"seq\":10}"));
        assertTrue(session.acceptEvent(json("{\"seq\":12}")));
        JSONObject resume = handshake(session).getJSONObject("resume");
        assertEquals("s1", resume.getString("session_id"));
        assertEquals(12L, resume.getLong("seq"));
        session.ready(json("{\"session_id\":\"s1\",\"seq\":15}"));
        assertEquals(12L, handshake(session).getJSONObject("resume").getLong("seq"));
        assertFalse(session.acceptEvent(json("{\"seq\":12}")));
        assertTrue(session.acceptEvent(json("{\"seq\":14}")));
        assertTrue(session.acceptEvent(json("{\"seq\":15}")));
        session.resumed(json("{\"replayed\":2,\"lost\":false}"));
        assertEquals(15L, handshake(session).getJSONObject("resume").getLong("seq"));
    }

    @Test
    void lostReplayAndChangedSessionAndLegacyGateway() {
        GatewaySession session = new GatewaySession("test-token");
        session.ready(json("{\"session_id\":\"s1\",\"seq\":10}"));
        session.ready(json("{\"session_id\":\"s1\",\"seq\":99}"));
        session.resumed(json("{\"replayed\":0,\"lost\":true}"));
        assertEquals(99L, handshake(session).getJSONObject("resume").getLong("seq"));
        session.ready(json("{\"session_id\":\"s2\",\"seq\":0}"));
        assertTrue(session.acceptEvent(json("{\"seq\":1}")));
        assertEquals("s2", handshake(session).getJSONObject("resume").getString("session_id"));
        session.ready(json("{\"app_id\":\"app\"}"));
        assertFalse(handshake(session).has("resume"));
        assertTrue(session.acceptEvent(json("{}")));
        session.setEvents(List.of("*"));
        assertFalse(handshake(session).has("events"));
    }
}
