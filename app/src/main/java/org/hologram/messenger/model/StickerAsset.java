package org.hologram.messenger.model;

import org.json.JSONObject;

public final class StickerAsset {
    public static final String TGS = "stickerFormatTgs";
    public static final String WEBM = "stickerFormatWebm";
    public final long customEmojiId;
    public final int fileId, thumbnailId, width, height;
    public final String path, thumbnailPath, emoji, format;

    public StickerAsset(long customEmojiId, int fileId, int thumbnailId, int width, int height,
                        String path, String thumbnailPath, String emoji, String format) {
        this.customEmojiId = customEmojiId;
        this.fileId = fileId;
        this.thumbnailId = thumbnailId;
        this.width = width;
        this.height = height;
        this.path = path;
        this.thumbnailPath = thumbnailPath;
        this.emoji = emoji == null ? "" : emoji;
        this.format = format == null ? "" : format;
    }

    public static StickerAsset fromJson(JSONObject sticker) {
        if (sticker == null) return null;
        JSONObject file = sticker.optJSONObject("sticker");
        int id = file == null ? 0 : file.optInt("id");
        if (id <= 0) return null;
        JSONObject thumb = sticker.optJSONObject("thumbnail");
        JSONObject preview = thumb == null ? null : thumb.optJSONObject("file");
        JSONObject details = sticker.optJSONObject("full_type");
        JSONObject format = sticker.optJSONObject("format");
        return new StickerAsset(details == null ? 0L : longId(details, "custom_emoji_id"), id,
                preview == null ? 0 : preview.optInt("id"), sticker.optInt("width"), sticker.optInt("height"),
                localPath(file), localPath(preview), sticker.optString("emoji", ""), format == null ? "" : format.optString("@type"));
    }

    public boolean isAnimated() { return TGS.equals(format) || WEBM.equals(format); }
    public String fallback() { return emoji.isEmpty() ? "✦" : emoji; }

    public static long longId(JSONObject json, String field) {
        try { return Long.parseLong(json.optString(field, "0")); }
        catch (NumberFormatException e) { return 0L; }
    }

    private static String localPath(JSONObject file) {
        JSONObject local = file == null ? null : file.optJSONObject("local");
        return local != null && local.optBoolean("is_downloading_completed") ? local.optString("path", null) : null;
    }
}
