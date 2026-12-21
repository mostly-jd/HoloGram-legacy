package org.hologram.messenger.model;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Inline keyboard attached to a bot message. */
public final class BotKeyboard {
    public static final int TYPE_UNKNOWN = 0;
    public static final int TYPE_CALLBACK = 1;
    public static final int TYPE_URL = 2;
    public static final int TYPE_USER = 3;
    public static final int TYPE_COPY = 4;
    public static final int TYPE_WEB_APP = 5;
    public static final int TYPE_DISABLED = 6;
    public static final int TYPE_CALLBACK_WITH_PASSWORD = 7;
    public static final int TYPE_TEXT = 8;
    public static final int TYPE_CONTACT = 9;
    public static final int TYPE_LOCATION = 10;

    public static final class Button {
        public final String text;
        public final int type;
        public final String data;
        public final long userId;

        Button(String text, int type, String data, long userId) {
            this.text = text == null ? "" : text;
            this.type = type;
            this.data = data == null ? "" : data;
            this.userId = userId;
        }
    }

    public final List<List<Button>> rows;
    public final boolean persistent;
    public final boolean oneTime;
    public final boolean resizeKeyboard;
    public final String placeholder;
    public final boolean isReplyKeyboard;

    private BotKeyboard(List<List<Button>> rows) {
        this(rows, false, false, false, "", false);
    }

    private BotKeyboard(List<List<Button>> rows, boolean persistent, boolean oneTime,
                        boolean resizeKeyboard, String placeholder) {
        this(rows, persistent, oneTime, resizeKeyboard, placeholder, true);
    }

    private BotKeyboard(List<List<Button>> rows, boolean persistent, boolean oneTime,
                        boolean resizeKeyboard, String placeholder, boolean isReplyKeyboard) {
        this.rows = Collections.unmodifiableList(rows);
        this.persistent = persistent;
        this.oneTime = oneTime;
        this.resizeKeyboard = resizeKeyboard;
        this.placeholder = placeholder == null ? "" : placeholder;
        this.isReplyKeyboard = isReplyKeyboard;
    }

    public static BotKeyboard fromJson(JSONObject markup) {
        if (markup == null) return null;
        String markupType = markup.optString("@type", "");
        if ("replyMarkupShowKeyboard".equals(markupType)) return parseReplyKeyboard(markup);
        if (!"replyMarkupInlineKeyboard".equals(markupType)) return null;
        JSONArray rawRows = markup.optJSONArray("rows");
        if (rawRows == null) return null;
        List<List<Button>> rows = new ArrayList<>();
        for (int i = 0; i < rawRows.length(); i++) {
            JSONArray rawRow = rawRows.optJSONArray(i);
            if (rawRow == null) continue;
            List<Button> row = new ArrayList<>();
            for (int j = 0; j < rawRow.length(); j++) {
                JSONObject rawButton = rawRow.optJSONObject(j);
                if (rawButton == null) continue;
                Button button = parseButton(rawButton);
                if (button != null) row.add(button);
            }
            if (!row.isEmpty()) rows.add(Collections.unmodifiableList(row));
        }
        return rows.isEmpty() ? null : new BotKeyboard(rows);
    }

    private static Button parseButton(JSONObject rawButton) {
        String text = rawButton.optString("text", "");
        if (text.isEmpty()) return null;
        JSONObject typeObj = rawButton.optJSONObject("type");
        String kind = typeObj == null ? "" : typeObj.optString("@type", "");
        if ("inlineKeyboardButtonTypeCallback".equals(kind)) {
            return new Button(text, TYPE_CALLBACK, typeObj.optString("data", ""), 0L);
        } else if ("inlineKeyboardButtonTypeCallbackWithPassword".equals(kind)) {
            return new Button(text, TYPE_CALLBACK_WITH_PASSWORD, typeObj.optString("data", ""), 0L);
        } else if ("inlineKeyboardButtonTypeUrl".equals(kind)) {
            return new Button(text, TYPE_URL, typeObj.optString("url", ""), 0L);
        } else if ("inlineKeyboardButtonTypeWebApp".equals(kind)) {
            return new Button(text, TYPE_WEB_APP, typeObj.optString("url", ""), 0L);
        } else if ("inlineKeyboardButtonTypeUser".equals(kind)) {
            return new Button(text, TYPE_USER, "", StickerAsset.longId(typeObj, "user_id"));
        } else if ("inlineKeyboardButtonTypeCopyText".equals(kind)) {
            return new Button(text, TYPE_COPY, typeObj.optString("text", ""), 0L);
        } else if ("inlineKeyboardButtonTypeDisabled".equals(kind)) {
            return new Button(text, TYPE_DISABLED, "", 0L);
        }
        return new Button(text, TYPE_UNKNOWN, "", 0L);
    }

    public static BotKeyboard parseReplyKeyboard(JSONObject markup) {
        if (markup == null) return null;
        JSONArray rawRows = markup.optJSONArray("rows");
        if (rawRows == null) return null;
        List<List<Button>> rows = new ArrayList<>();
        for (int i = 0; i < rawRows.length(); i++) {
            JSONArray rawRow = rawRows.optJSONArray(i);
            if (rawRow == null) continue;
            List<Button> row = new ArrayList<>();
            for (int j = 0; j < rawRow.length(); j++) {
                JSONObject rawButton = rawRow.optJSONObject(j);
                if (rawButton == null) continue;
                String text = rawButton.optString("text", "");
                if (text.isEmpty()) continue;
                JSONObject typeObj = rawButton.optJSONObject("type");
                String kind = typeObj == null ? "" : typeObj.optString("@type", "");
                if ("keyboardButtonTypeText".equals(kind)) {
                    row.add(new Button(text, TYPE_TEXT, text, 0L));
                } else if ("keyboardButtonTypeUrl".equals(kind)) {
                    row.add(new Button(text, TYPE_URL, typeObj.optString("url", ""), 0L));
                } else if ("keyboardButtonTypeCopyText".equals(kind)) {
                    row.add(new Button(text, TYPE_COPY, typeObj.optString("text", ""), 0L));
                } else if ("keyboardButtonTypeWebApp".equals(kind)) {
                    row.add(new Button(text, TYPE_WEB_APP, typeObj.optString("url", ""), 0L));
                } else if ("keyboardButtonTypeUser".equals(kind)) {
                    row.add(new Button(text, TYPE_USER, "", StickerAsset.longId(typeObj, "user_id")));
                } else if ("keyboardButtonTypeRequestPhoneNumber".equals(kind)) {
                    row.add(new Button(text, TYPE_CONTACT, "", 0L));
                } else if ("keyboardButtonTypeRequestLocation".equals(kind)) {
                    row.add(new Button(text, TYPE_LOCATION, "", 0L));
                } else {
                    row.add(new Button(text, TYPE_TEXT, text, 0L));
                }
            }
            if (!row.isEmpty()) rows.add(Collections.unmodifiableList(row));
        }
        if (rows.isEmpty()) return null;
        return new BotKeyboard(rows, markup.optBoolean("is_persistent", false),
                markup.optBoolean("is_one_time", false), markup.optBoolean("resize_keyboard", false),
                markup.optString("input_field_placeholder", ""));
    }

    public long memoryBytes() {
        long size = 48L;
        for (List<Button> row : rows) {
            size += 16L + row.size() * 24L;
            for (Button button : row) size += 2L * button.text.length() + 2L * button.data.length();
        }
        return size + 2L * placeholder.length() + 16L;
    }
}
