package de.onyx4j.api.entities.channel;

import com.google.gson.JsonObject;
import de.onyx4j.api.OnyxClient;
import de.onyx4j.api.internal.EntityJson;

public final class ChannelFactory {
    private ChannelFactory() {}

    public static ServerChannel fromJson(OnyxClient client, JsonObject data) {
        String type = EntityJson.string(data, "type");
        return switch (type == null ? "" : type) {
            case "text" -> new TextChannel(client, data);
            case "voice" -> new VoiceChannel(client, data);
            case "forum" -> new ForumChannel(client, data);
            case "post" -> new ForumPost(client, data);
            default -> new UnknownChannel(client, data);
        };
    }
}
