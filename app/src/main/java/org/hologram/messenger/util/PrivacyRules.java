package org.hologram.messenger.util;

import org.hologram.messenger.model.ChatItem;
import org.hologram.messenger.tdlib.TdLibManager;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Parses and serializes TDLib UserPrivacySettingRules with per-user and per-chat exceptions. */
public final class PrivacyRules {
    public static final int MODE_EVERYBODY = 0;
    public static final int MODE_CONTACTS = 1;
    public static final int MODE_NOBODY = 2;

    public static final class Entry {
        public final boolean isUser;
        public final long id;
        public String name;

        public Entry(boolean isUser, long id, String name) {
            this.isUser = isUser;
            this.id = id;
            this.name = name == null ? "" : name;
        }

        public String key() {
            return (isUser ? "u:" : "c:") + id;
        }
    }

    public int mode = MODE_EVERYBODY;
    public final LinkedHashMap<String, Entry> exceptions = new LinkedHashMap<>();

    public static PrivacyRules fromJson(JSONObject result) {
        PrivacyRules rules = new PrivacyRules();
        if (result == null) return rules;
        JSONArray raw = result.optJSONArray("rules");
        boolean allowAll = false, allowContacts = false, restrictAll = false;
        boolean hasBase = false;
        if (raw != null) {
            for (int i = 0; i < raw.length(); i++) {
                JSONObject rule = raw.optJSONObject(i);
                if (rule == null) continue;
                String type = rule.optString("@type", "");
                if ("userPrivacySettingRuleAllowAll".equals(type)) { allowAll = true; hasBase = true; }
                else if ("userPrivacySettingRuleAllowContacts".equals(type)) { allowContacts = true; hasBase = true; }
                else if ("userPrivacySettingRuleRestrictAll".equals(type)) { restrictAll = true; hasBase = true; }
                else if ("userPrivacySettingRuleAllowUsers".equals(type)) addIds(rules, rule.optJSONArray("user_ids"), true);
                else if ("userPrivacySettingRuleAllowChatMembers".equals(type)) addIds(rules, rule.optJSONArray("chat_ids"), false);
                else if ("userPrivacySettingRuleRestrictUsers".equals(type)) addIds(rules, rule.optJSONArray("user_ids"), true);
                else if ("userPrivacySettingRuleRestrictChatMembers".equals(type)) addIds(rules, rule.optJSONArray("chat_ids"), false);
            }
        }
        if (allowAll) rules.mode = MODE_EVERYBODY;
        else if (allowContacts) rules.mode = MODE_CONTACTS;
        else if (restrictAll || hasBase) rules.mode = MODE_NOBODY;
        else rules.mode = MODE_EVERYBODY;
        return rules;
    }

    private static void addIds(PrivacyRules rules, JSONArray ids, boolean users) {
        if (ids == null) return;
        for (int i = 0; i < ids.length(); i++) {
            long id = ids.optLong(i, 0L);
            if (id == 0L) continue;
            Entry entry = new Entry(users, id, "");
            rules.exceptions.put(entry.key(), entry);
        }
    }

    public void resolveNames() {
        TdLibManager manager = TdLibManager.getInstance();
        for (Entry entry : exceptions.values()) {
            if (entry.name != null && !entry.name.isEmpty()) continue;
            if (entry.isUser) {
                String name = manager.getKnownUserName(entry.id);
                if (name == null || name.isEmpty()) {
                    for (ChatItem chat : manager.getKnownChats()) {
                        if (chat.peerUserId == entry.id && chat.title != null && !chat.title.isEmpty()) {
                            name = chat.title;
                            break;
                        }
                    }
                }
                entry.name = name == null || name.isEmpty() ? "User #" + entry.id : name;
            } else {
                ChatItem chat = manager.getChat(entry.id);
                entry.name = chat != null && chat.title != null && !chat.title.isEmpty()
                        ? chat.title : "Chat #" + entry.id;
            }
        }
    }

    public JSONObject toRequestJson(String settingType) throws JSONException {
        JSONArray array = new JSONArray();
        if (mode == MODE_EVERYBODY) {
            array.put(new JSONObject().put("@type", "userPrivacySettingRuleAllowAll"));
        } else if (mode == MODE_CONTACTS) {
            array.put(new JSONObject().put("@type", "userPrivacySettingRuleAllowContacts"));
        } else {
            array.put(new JSONObject().put("@type", "userPrivacySettingRuleRestrictAll"));
        }
        JSONArray userIds = new JSONArray();
        JSONArray chatIds = new JSONArray();
        for (Entry entry : exceptions.values()) {
            if (entry.isUser) userIds.put(entry.id);
            else chatIds.put(entry.id);
        }
        boolean restricting = mode != MODE_NOBODY;
        if (userIds.length() > 0) {
            array.put(new JSONObject()
                    .put("@type", restricting ? "userPrivacySettingRuleRestrictUsers" : "userPrivacySettingRuleAllowUsers")
                    .put("user_ids", userIds));
        }
        if (chatIds.length() > 0) {
            array.put(new JSONObject()
                    .put("@type", restricting ? "userPrivacySettingRuleRestrictChatMembers" : "userPrivacySettingRuleAllowChatMembers")
                    .put("chat_ids", chatIds));
        }
        return new JSONObject().put("@type", "setUserPrivacySettingRules")
                .put("setting", new JSONObject().put("@type", settingType))
                .put("rules", array);
    }

    public String describe() {
        String base = mode == MODE_EVERYBODY ? "Everybody"
                : (mode == MODE_CONTACTS ? "My contacts" : "Nobody");
        int count = exceptions.size();
        if (count == 0) return base;
        if (mode == MODE_NOBODY) return base + " · " + count + " allowed";
        return base + " · " + count + " excluded";
    }

    public String exceptionSectionTitle() {
        return mode == MODE_NOBODY ? "PEOPLE & CHATS ALLOWED" : "PEOPLE & CHATS EXCLUDED";
    }

    public String exceptionHelp() {
        return mode == MODE_NOBODY
                ? "Only the selected people and chats can see/contact you under this setting."
                : "The selected people and chats will never be included in this setting.";
    }

    public static String token(Entry entry) {
        return (entry.isUser ? "u" : "c") + ":" + entry.id + ":" + (entry.name == null ? "" : entry.name.replace(":", " "));
    }

    public static Entry parseToken(String token) {
        if (token == null) return null;
        String[] parts = token.split(":", 3);
        if (parts.length < 2) return null;
        try {
            boolean isUser = "u".equals(parts[0]);
            long id = Long.parseLong(parts[1]);
            String name = parts.length > 2 ? parts[2] : "";
            return new Entry(isUser, id, name);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static List<Entry> parseTokens(ArrayList<String> tokens) {
        List<Entry> list = new ArrayList<>();
        if (tokens == null) return list;
        for (String token : tokens) {
            Entry entry = parseToken(token);
            if (entry != null) list.add(entry);
        }
        return list;
    }
}
