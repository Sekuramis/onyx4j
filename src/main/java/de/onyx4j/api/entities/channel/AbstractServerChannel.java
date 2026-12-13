package de.onyx4j.api.entities.channel;

import com.google.gson.JsonObject;
import de.onyx4j.api.OnyxClient;
import de.onyx4j.api.internal.EntityJson;
import de.onyx4j.api.requests.RestAction;
import java.util.Objects;

abstract class AbstractServerChannel implements ServerChannel {
    protected final OnyxClient client;
    protected final JsonObject data;

    AbstractServerChannel(OnyxClient client, JsonObject data) {
        this.client = Objects.requireNonNull(client);
        this.data = Objects.requireNonNull(data).deepCopy();
        EntityJson.encode(getId());
    }

    public OnyxClient getClient() { return client; }
    public String getId() { return EntityJson.string(data, "id"); }
    public String getServerId() { return EntityJson.string(data, "server_id"); }
    public String getName() { return EntityJson.string(data, "name"); }
    public String getType() { return EntityJson.string(data, "type"); }
    public String getParentId() { return EntityJson.string(data, "parent_id"); }
    public JsonObject getRawData() { return data.deepCopy(); }

    protected String channelPath() { return "/channels/" + EntityJson.encode(getId()); }

    public RestAction<Void> editName(String name) {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("Channel name must not be blank");
        JsonObject body = new JsonObject();
        body.addProperty("name", name);
        return new RestAction<>(() -> client.getRestClient().patch(channelPath(), body).thenApply(result -> null));
    }

    public RestAction<Void> delete() {
        return new RestAction<>(() -> client.getRestClient().delete(channelPath()).thenApply(result -> null));
    }
}
