package de.onyx4j.api.events;

import com.google.gson.JsonObject;
import de.onyx4j.api.OnyxClient;
import de.onyx4j.api.internal.EntityJson;
import java.util.Objects;

public final class ResumedEvent {
    private final OnyxClient client;
    private final JsonObject data;

    public ResumedEvent(OnyxClient client, JsonObject data) {
        this.client = Objects.requireNonNull(client);
        this.data = Objects.requireNonNull(data).deepCopy();
    }

    public OnyxClient getClient() { return client; }
    public int getReplayed() { return EntityJson.number(data, "replayed"); }
    public boolean isLost() { return EntityJson.bool(data, "lost"); }
    public JsonObject getRawData() { return data.deepCopy(); }
}
