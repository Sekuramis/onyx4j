package de.onyx4j.api.entities.channel;

import com.google.gson.JsonObject;
import de.onyx4j.api.internal.EntityJson;

public record ForumTag(String id, String name, String emoji, boolean moderated) {
    public static ForumTag fromJson(JsonObject data) {
        return new ForumTag(EntityJson.string(data, "id"), EntityJson.string(data, "name"),
                EntityJson.string(data, "emoji"), EntityJson.bool(data, "mod"));
    }
}
