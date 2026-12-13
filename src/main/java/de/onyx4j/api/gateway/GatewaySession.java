package de.onyx4j.api.gateway;

import com.google.gson.JsonObject;
import de.onyx4j.api.internal.EntityJson;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

final class GatewaySession {
    private final Map<String, Object> auth = new ConcurrentHashMap<>();
    private String sessionId;
    private long sequence = -1;
    private long readySequence = -1;

    GatewaySession(String token) {
        auth.put("token", token);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    Map<String, String> auth() {
        return (Map) auth;
    }

    synchronized void setEvents(List<String> events) {
        List<String> copy = List.copyOf(events);
        if (copy.stream().anyMatch(String::isBlank)) throw new IllegalArgumentException("Event types must not be blank");
        if (copy.isEmpty() || copy.contains("*")) auth.remove("events");
        else auth.put("events", new JSONArray(copy));
    }

    synchronized void ready(JsonObject payload) {
        String id = EntityJson.string(payload, "session_id");
        if (id == null || id.isBlank() || !hasSequence(payload)) {
            reset();
            return;
        }
        long current = payload.get("seq").getAsLong();
        if (current < 0) {
            reset();
            return;
        }
        readySequence = current;
        if (!id.equals(sessionId)) {
            sessionId = id;
            sequence = current;
        }
        updateAuth();
    }

    synchronized boolean acceptEvent(JsonObject payload) {
        if (sessionId == null || !hasSequence(payload)) return true;
        long next = payload.get("seq").getAsLong();
        if (next < 0) return true;
        if (next <= sequence) return false;
        sequence = next;
        updateAuth();
        return true;
    }

    synchronized void resumed(JsonObject payload) {
        if (sessionId != null && EntityJson.bool(payload, "lost")) {
            sequence = Math.max(sequence, readySequence);
            updateAuth();
        }
    }

    synchronized void reset() {
        sessionId = null;
        sequence = -1;
        readySequence = -1;
        auth.remove("resume");
    }

    private boolean hasSequence(JsonObject payload) {
        return payload.has("seq") && payload.get("seq").isJsonPrimitive()
                && payload.getAsJsonPrimitive("seq").isNumber();
    }

    private void updateAuth() {
        auth.put("resume", new JSONObject().put("session_id", sessionId).put("seq", sequence));
    }
}
