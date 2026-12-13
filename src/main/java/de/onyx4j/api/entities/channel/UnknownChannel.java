package de.onyx4j.api.entities.channel;

import com.google.gson.JsonObject;
import de.onyx4j.api.OnyxClient;

public final class UnknownChannel extends AbstractServerChannel {
    public UnknownChannel(OnyxClient client, JsonObject data) {
        super(client, data);
    }
}
