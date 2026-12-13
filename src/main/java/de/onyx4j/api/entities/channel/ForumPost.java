package de.onyx4j.api.entities.channel;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import de.onyx4j.api.OnyxClient;
import de.onyx4j.api.entities.Message;
import de.onyx4j.api.entities.message.MessageData;
import de.onyx4j.api.internal.EntityJson;
import de.onyx4j.api.requests.RestAction;
import java.util.List;
import java.util.Objects;

public final class ForumPost extends AbstractServerChannel implements MessageChannel {
    private final TextChannel messages;

    public ForumPost(OnyxClient client, JsonObject data) {
        super(client, data);
        messages = new TextChannel(client, data);
    }

    static ForumPost fromResponse(OnyxClient client, JsonElement response) {
        JsonObject root = EntityJson.requireObject(response);
        JsonObject post = EntityJson.object(root, "post");
        return new ForumPost(client, post == null ? root : post);
    }

    @Override public String getType() { return "post"; }
    public String getOwnerId() { return EntityJson.string(data, "owner_id"); }
    public List<String> getTags() { return EntityJson.strings(data, "tags"); }
    public boolean isLocked() { return EntityJson.bool(data, "locked"); }
    public boolean isPinned() { return EntityJson.bool(data, "pinned"); }
    public int getMessageCount() { return EntityJson.number(data, "message_count"); }
    public long getLastMessageAt() { return EntityJson.longNumber(data, "last_message_at"); }
    public Message getStarter() {
        JsonObject starter = EntityJson.object(data, "starter");
        if (starter == null) return null;
        JsonObject message = starter.deepCopy();
        if (!message.has("channel_id") || message.get("channel_id").isJsonNull()) message.addProperty("channel_id", getId());
        return new Message(client, message);
    }

    private String postPath() { return "/posts/" + EntityJson.encode(getId()); }

    public RestAction<ForumPost> edit(JsonObject changes) {
        JsonObject body = Objects.requireNonNull(changes).deepCopy();
        return new RestAction<>(() -> client.getRestClient().patch(postPath(), body)
                .thenApply(result -> fromResponse(client, result)));
    }

    @Override public RestAction<Void> editName(String title) {
        if (title == null || title.isBlank()) throw new IllegalArgumentException("Post title must not be blank");
        JsonObject body = new JsonObject();
        body.addProperty("title", title);
        return new RestAction<>(() -> client.getRestClient().patch(postPath(), body).thenApply(result -> null));
    }

    public RestAction<ForumPost> setLocked(boolean locked) {
        JsonObject body = new JsonObject();
        body.addProperty("locked", locked);
        return edit(body);
    }

    public RestAction<ForumPost> setPinned(boolean pinned) {
        JsonObject body = new JsonObject();
        body.addProperty("pinned", pinned);
        return edit(body);
    }

    public RestAction<ForumPost> setTags(List<String> tags) {
        JsonArray selected = new JsonArray();
        for (String tag : List.copyOf(tags)) {
            EntityJson.encode(tag);
            selected.add(tag);
        }
        JsonObject body = new JsonObject();
        body.add("tags", selected);
        return edit(body);
    }

    @Override public RestAction<Void> delete() {
        return new RestAction<>(() -> client.getRestClient().delete(postPath()).thenApply(result -> null));
    }

    @Override public RestAction<Message> sendMessage(String content) { return messages.sendMessage(content); }
    @Override public RestAction<Message> sendMessage(MessageData data) { return messages.sendMessage(data); }
    @Override public RestAction<Message> retrieveMessageById(String messageId) { return messages.retrieveMessageById(messageId); }
    @Override public RestAction<List<Message>> getHistory(int limit) { return messages.getHistory(limit); }
    @Override public RestAction<Void> sendTyping() { return messages.sendTyping(); }
}
