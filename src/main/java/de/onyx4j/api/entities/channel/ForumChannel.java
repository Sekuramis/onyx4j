package de.onyx4j.api.entities.channel;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import de.onyx4j.api.OnyxClient;
import de.onyx4j.api.internal.EntityJson;
import de.onyx4j.api.requests.RestAction;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class ForumChannel extends AbstractServerChannel {
    public ForumChannel(OnyxClient client, JsonObject data) { super(client, data); }

    public List<ForumTag> getTags() {
        JsonObject forum = EntityJson.object(data, "forum");
        if (forum == null || !forum.has("tags") || !forum.get("tags").isJsonArray()) return List.of();
        List<ForumTag> tags = new ArrayList<>();
        for (JsonElement tag : forum.getAsJsonArray("tags")) tags.add(ForumTag.fromJson(EntityJson.requireObject(tag)));
        return List.copyOf(tags);
    }

    public RestAction<List<ForumPost>> retrievePosts(int limit, int offset) {
        return retrievePosts("activity", List.of(), null, limit, offset);
    }

    public RestAction<List<ForumPost>> retrievePosts(String sort, List<String> tags, String query, int limit, int offset) {
        if (!"activity".equals(sort) && !"created".equals(sort)) throw new IllegalArgumentException("Invalid forum sort");
        if (limit < 1 || limit > 50 || offset < 0) throw new IllegalArgumentException("Invalid forum pagination");
        List<String> selectedTags = List.copyOf(tags);
        selectedTags.forEach(EntityJson::encode);
        String path = channelPath() + "/posts?sort=" + sort + "&limit=" + limit + "&offset=" + offset
                + (selectedTags.isEmpty() ? "" : "&tags=" + EntityJson.encode(String.join(",", selectedTags)))
                + (query == null || query.isBlank() ? "" : "&q=" + EntityJson.encode(query));
        return new RestAction<>(() -> client.getRestClient().get(path).thenApply(result -> {
            JsonElement source = result.isJsonObject() ? result.getAsJsonObject().get("posts") : result;
            List<ForumPost> posts = new ArrayList<>();
            for (JsonElement item : EntityJson.requireArray(source)) posts.add(toPost(item));
            return List.copyOf(posts);
        }));
    }

    public RestAction<ForumPost> createPost(String title, String content, List<String> tags) {
        JsonObject body = new JsonObject();
        body.addProperty("title", Objects.requireNonNull(title));
        body.addProperty("content", Objects.requireNonNull(content));
        JsonArray selected = new JsonArray();
        for (String tag : List.copyOf(tags)) {
            EntityJson.encode(tag);
            selected.add(tag);
        }
        body.add("tags", selected);
        return createPost(body);
    }

    public RestAction<ForumPost> createPost(JsonObject payload) {
        JsonObject body = Objects.requireNonNull(payload).deepCopy();
        String title = EntityJson.string(body, "title");
        if (title == null || title.isBlank()) throw new IllegalArgumentException("Post title must not be blank");
        return new RestAction<>(() -> client.getRestClient().post(channelPath() + "/posts", body).thenApply(this::toPost));
    }

    public RestAction<ForumPost> retrievePost(String postId) {
        String path = "/posts/" + EntityJson.encode(postId);
        return new RestAction<>(() -> client.getRestClient().get(path).thenApply(result -> {
            ForumPost post = ForumPost.fromResponse(client, result);
            if (!getId().equals(post.getParentId())) throw new IllegalStateException("Post does not belong to this forum");
            return post;
        }));
    }

    private ForumPost toPost(JsonElement response) {
        ForumPost post = ForumPost.fromResponse(client, response);
        JsonObject raw = post.getRawData();
        if (post.getParentId() == null) raw.addProperty("parent_id", getId());
        else if (!getId().equals(post.getParentId())) throw new IllegalStateException("Post does not belong to this forum");
        if (post.getServerId() == null && getServerId() != null) raw.addProperty("server_id", getServerId());
        return new ForumPost(client, raw);
    }
}
