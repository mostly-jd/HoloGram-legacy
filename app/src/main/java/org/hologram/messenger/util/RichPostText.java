package org.hologram.messenger.util;

import org.json.JSONArray;
import org.json.JSONObject;

public final class RichPostText {
    private static final String[] FIELDS = {"text", "title", "header", "subheader", "subtitle", "author", "kicker",
            "footer", "caption", "credit", "texts", "blocks", "items", "cells", "cover"};

    private RichPostText() {}

    public static String summary(JSONObject post) {
        StringBuilder result = new StringBuilder(160);
        if (post != null) append(post.optJSONArray("blocks"), result, 0, 160, new int[]{256});
        return result.toString().trim().replaceAll("\\s+", " ");
    }

    private static void append(Object item, StringBuilder out, int depth, int limit, int[] budget) {
        if (item == null || out.length() >= limit || depth > 24 || --budget[0] < 0) return;
        if (item instanceof JSONObject) {
            JSONObject node = (JSONObject) item;
            String kind = node.optString("@type");
            if ("richTextSpoiler".equals(kind)) append("•••", out, depth + 1, limit, budget);
            else if ("richTextCustomEmoji".equals(kind)) append(node.optString("alternative_text"), out, depth + 1, limit, budget);
            else for (String field : FIELDS) {
                append(node.opt(field), out, depth + 1, limit, budget);
                if (out.length() >= limit || budget[0] <= 0) break;
            }
        } else if (item instanceof JSONArray) {
            JSONArray array = (JSONArray) item;
            for (int i = 0; i < array.length() && out.length() < limit && budget[0] > 0; i++) {
                Object child = array.opt(i);
                append(child, out, depth + 1, limit, budget);
                if (child instanceof JSONObject && ((JSONObject) child).optString("@type").startsWith("pageBlock")
                        && out.length() > 0 && out.length() < limit) out.append(' ');
            }
        } else if (item instanceof String) {
            String text = (String) item;
            int count = Math.min(text.length(), limit - out.length());
            if (count > 0 && Character.isHighSurrogate(text.charAt(count - 1))) count--;
            out.append(text, 0, count);
        }
    }
}
