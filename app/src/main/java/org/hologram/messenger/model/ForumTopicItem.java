package org.hologram.messenger.model;

import org.json.JSONObject;

/** Lightweight row model for a forum supergroup topic. */
public final class ForumTopicItem {
    public final int id;
    public String name;
    public String lastMessage = "";
    public long lastMessageDate;
    public int unreadCount;
    public long order;
    public boolean closed;
    public boolean pinned;
    public boolean general;

    public ForumTopicItem(int id, String name) {
        this.id = id;
        this.name = name == null ? "" : name;
    }

    public static ForumTopicItem fromJson(JSONObject topic, String preview) {
        if (topic == null) return null;
        JSONObject info = topic.optJSONObject("info");
        if (info == null) return null;
        int id = info.optInt("forum_topic_id", 0);
        if (id <= 0) return null;
        ForumTopicItem item = new ForumTopicItem(id, info.optString("name", ""));
        item.general = info.optBoolean("is_general", false);
        item.closed = info.optBoolean("is_closed", false);
        item.pinned = topic.optBoolean("is_pinned", false);
        item.unreadCount = topic.optInt("unread_count", 0);
        item.order = StickerAsset.longId(topic, "order");
        item.lastMessage = preview == null ? "" : preview;
        JSONObject last = topic.optJSONObject("last_message");
        item.lastMessageDate = last == null ? 0L : last.optLong("date", 0L);
        return item;
    }
}
