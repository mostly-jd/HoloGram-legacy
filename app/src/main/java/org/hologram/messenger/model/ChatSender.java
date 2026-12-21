package org.hologram.messenger.model;

import org.json.JSONException;
import org.json.JSONObject;

public final class ChatSender {
    public final long id;
    public final boolean isChat;
    public final boolean needsPremium;

    private ChatSender(long id, boolean isChat, boolean needsPremium) {
        this.id = id;
        this.isChat = isChat;
        this.needsPremium = needsPremium;
    }

    public static ChatSender fromJson(JSONObject object, boolean needsPremium) {
        if (object == null) return null;
        String type = object.optString("@type");
        if ("messageSenderChat".equals(type)) {
            long id = object.optLong("chat_id");
            return id == 0 ? null : new ChatSender(id, true, needsPremium);
        }
        if ("messageSenderUser".equals(type)) {
            long id = object.optLong("user_id");
            return id <= 0 ? null : new ChatSender(id, false, needsPremium);
        }
        return null;
    }

    public JSONObject toJson() throws JSONException {
        return new JSONObject().put("@type", isChat ? "messageSenderChat" : "messageSenderUser")
                .put(isChat ? "chat_id" : "user_id", id);
    }

    public boolean sameIdentity(ChatSender other) {
        return other != null && other.id == id && other.isChat == isChat;
    }
}
