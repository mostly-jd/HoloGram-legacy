package org.hologram.messenger.util;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.BackgroundColorSpan;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.QuoteSpan;
import android.text.style.ReplacementSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.URLSpan;
import android.text.style.UnderlineSpan;
import android.view.View;
import android.widget.TextView;

import org.hologram.messenger.model.StickerAsset;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.ui.ThemeManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class TextFormatHelper {

    private TextFormatHelper() {}

    public static final class FormattedPayload {
        public final String text;
        public final JSONArray entities;

        public FormattedPayload(String text, JSONArray entities) {
            this.text = text;
            this.entities = entities;
        }
    }

    private static final class EditEntity {
        final JSONObject type;
        final String original;

        EditEntity(JSONObject type, String original) {
            this.type = type;
            this.original = original;
        }
    }

    /** The editor moves these spans with the text, keeping TDLib's UTF-16 offsets current. */
    public static CharSequence prepareEditorText(Context context, String text, String entitiesJson) {
        if (entitiesJson == null || entitiesJson.isEmpty()) return text;
        SpannableStringBuilder editable = new SpannableStringBuilder(applyEntities(context, text, entitiesJson));
        try {
            JSONArray entities = new JSONArray(entitiesJson);
            for (int i = 0; i < entities.length(); i++) {
                JSONObject entry = entities.optJSONObject(i);
                if (entry == null) continue;
                JSONObject type = entry.optJSONObject("type");
                int start = entry.optInt("offset", -1);
                int size = entry.optInt("length");
                if (type == null || start < 0 || size <= 0 || start > editable.length() || size > editable.length() - start) continue;
                // Auto-detected URLs, mentions, etc. are only carried over when their text is intact.
                String kind = type.optString("@type");
                String original = isStyle(kind) ? null : text.substring(start, start + size);
                editable.setSpan(new EditEntity(type, original), start, start + size, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        } catch (Exception ignored) {}
        return editable;
    }

    public static FormattedPayload readEditorText(Editable editable, boolean hadEntities) {
        String text = editable.toString();
        if (!hadEntities) return parseMarkdownForTdLib(text);
        EditEntity[] spans = editable.getSpans(0, editable.length(), EditEntity.class);
        Arrays.sort(spans, (left, right) -> {
            int l = editable.getSpanStart(left);
            int r = editable.getSpanStart(right);
            return l == r ? editable.getSpanEnd(right) - editable.getSpanEnd(left) : l - r;
        });
        JSONArray entities = new JSONArray();
        for (EditEntity span : spans) {
            int start = editable.getSpanStart(span);
            int end = editable.getSpanEnd(span);
            if (start < 0 || end <= start || end > text.length()) continue;
            if (span.original != null && !span.original.equals(text.substring(start, end))) continue;
            try {
                entities.put(new JSONObject().put("@type", "textEntity").put("offset", start)
                        .put("length", end - start).put("type", span.type));
            } catch (Exception ignored) {}
        }
        return new FormattedPayload(text, entities);
    }

    private static boolean isStyle(String kind) {
        return "textEntityTypeBold".equals(kind) || "textEntityTypeItalic".equals(kind)
                || "textEntityTypeUnderline".equals(kind) || "textEntityTypeStrikethrough".equals(kind)
                || "textEntityTypeSpoiler".equals(kind) || "textEntityTypeCode".equals(kind)
                || "textEntityTypePre".equals(kind) || "textEntityTypePreCode".equals(kind)
                || "textEntityTypeTextUrl".equals(kind) || "textEntityTypeBlockQuote".equals(kind)
                || "textEntityTypeExpandableBlockQuote".equals(kind);
    }

    public static CharSequence applyEntities(Context ctx, String text, String entitiesJson) {
        return applyEntities(ctx, text, entitiesJson, null);
    }

    public static CharSequence applyEntities(Context ctx, String text, String entitiesJson, TextView host) {
        if (text == null || text.length() == 0) return "";
        if (entitiesJson == null || entitiesJson.length() == 0) return text;

        try {
            JSONArray arr = new JSONArray(entitiesJson);
            if (arr.length() == 0) return text;

            SpannableStringBuilder sb = new SpannableStringBuilder(text);
            int totalLen = sb.length();

            for (int i = 0; i < arr.length(); i++) {
                JSONObject ent = arr.optJSONObject(i);
                if (ent == null) continue;
                int offset = ent.optInt("offset", 0);
                int length = ent.optInt("length", 0);
                int start = Math.max(0, Math.min(offset, totalLen));
                int end = Math.max(start, Math.min(offset + length, totalLen));
                if (start >= end) continue;

                JSONObject typeObj = ent.optJSONObject("type");
                String eType = typeObj != null ? typeObj.optString("@type", "") : "";

                if ("textEntityTypeCustomEmoji".equals(eType) && host != null) {
                    long id = StickerAsset.longId(typeObj, "custom_emoji_id");
                    TdLibManager manager = TdLibManager.getInstance();
                    StickerAsset asset = manager.getCustomEmoji(id);
                    if (asset != null) sb.setSpan(new InlineEmoji(host, asset), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    else manager.loadCustomEmoji(id);
                } else if ("textEntityTypeBold".equals(eType)) {
                    sb.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else if ("textEntityTypeItalic".equals(eType)) {
                    sb.setSpan(new StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else if ("textEntityTypeUnderline".equals(eType)) {
                    sb.setSpan(new UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else if ("textEntityTypeStrikethrough".equals(eType)) {
                    sb.setSpan(new StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else if ("textEntityTypeCode".equals(eType)
                        || "textEntityTypePre".equals(eType)
                        || "textEntityTypePreCode".equals(eType)) {
                    sb.setSpan(new TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new BackgroundColorSpan(0x33888888), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else if ("textEntityTypeSpoiler".equals(eType)) {
                    if (org.hologram.messenger.util.SettingsStore.premiumClientPack()) {
                        int hidden = ThemeManager.isHoloDark() ? 0xFF2D3940 : 0xFFB5C4CC;
                        sb.setSpan(new SpoilerSpan(hidden), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                } else if ("textEntityTypeBlockQuote".equals(eType)
                        || "textEntityTypeExpandableBlockQuote".equals(eType)) {
                    sb.setSpan(new QuoteSpan(0xFF33B5E5), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else if ("textEntityTypeTextUrl".equals(eType)) {
                    String url = typeObj.optString("url", "");
                    if (url.length() > 0) {
                        sb.setSpan(new URLSpan(url), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                    sb.setSpan(new ForegroundColorSpan(0xFF33B5E5), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else if ("textEntityTypeUrl".equals(eType)) {
                    String url = sb.subSequence(start, end).toString();
                    if (!url.startsWith("http://") && !url.startsWith("https://")) {
                        url = "https://" + url;
                    }
                    sb.setSpan(new URLSpan(url), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new ForegroundColorSpan(0xFF33B5E5), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else if ("textEntityTypeMention".equals(eType)
                        || "textEntityTypeHashtag".equals(eType)
                        || "textEntityTypeCashtag".equals(eType)
                        || "textEntityTypeBotCommand".equals(eType)
                        || "textEntityTypeEmailAddress".equals(eType)
                        || "textEntityTypePhoneNumber".equals(eType)) {
                    sb.setSpan(new ForegroundColorSpan(0xFF33B5E5), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            return sb;
        } catch (Exception e) {
            return text;
        }
    }

    public static boolean needsLinkMovement(String entitiesJson) {
        return entitiesJson != null && (entitiesJson.contains("Url") || entitiesJson.contains("Spoiler"));
    }

    /** Hidden-until-tapped spoiler; links and spoilers share LinkMovementMethod. */
    public static final class SpoilerSpan extends ClickableSpan {
        private final int hiddenColor;
        private boolean revealed;

        SpoilerSpan(int hiddenColor) {
            this.hiddenColor = hiddenColor;
        }

        public boolean isRevealed() {
            return revealed;
        }

        @Override
        public void updateDrawState(TextPaint ds) {
            if (revealed) {
                ds.bgColor = 0;
            } else {
                ds.bgColor = hiddenColor;
                ds.setColor(hiddenColor);
            }
            ds.setUnderlineText(false);
        }

        @Override
        public void onClick(View widget) {
            revealed = !revealed;
            if (widget != null) widget.invalidate();
        }
    }

    private static final class InlineEmoji extends ReplacementSpan {
        final StickerArtwork artwork;
        final int size;
        InlineEmoji(TextView host, StickerAsset asset) {
            size = Math.max(14, Math.round(host.getTextSize() * 1.12f));
            artwork = new StickerArtwork(host, asset, size, true);
        }
        @Override public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            if (fm != null) {
                fm.ascent = Math.min(fm.ascent, -size + 2);
                fm.top = Math.min(fm.top, fm.ascent);
                fm.descent = Math.max(fm.descent, 2);
                fm.bottom = Math.max(fm.bottom, fm.descent);
            }
            return size;
        }
        @Override public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top,
                                   int y, int bottom, Paint paint) {
            artwork.setBounds((int) x, y + 2 - size, (int) x + size, y + 2);
            artwork.draw(canvas);
        }
    }

    public static void releaseInlineEmoji(TextView view) {
        CharSequence current = view.getText();
        if (!(current instanceof Spanned)) return;
        for (InlineEmoji span : ((Spanned) current).getSpans(0, current.length(), InlineEmoji.class)) span.artwork.close();
    }

    public static int insertCustomEmoji(Editable edit, int from, int to, long id, String fallback) {
        int a = from < 0 ? edit.length() : Math.min(from, edit.length());
        int b = to < 0 ? a : Math.min(to, edit.length());
        int start = Math.min(a, b);
        String glyph = fallback == null || fallback.isEmpty() ? "✦" : fallback;
        edit.replace(start, Math.max(a, b), glyph);
        try {
            JSONObject type = new JSONObject().put("@type", "textEntityTypeCustomEmoji")
                    .put("custom_emoji_id", Long.toString(id));
            edit.setSpan(new EditEntity(type, glyph), start, start + glyph.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } catch (org.json.JSONException ignored) {}
        return start + glyph.length();
    }

    public static FormattedPayload composerText(Editable edit) {
        String raw = edit.toString();
        EditEntity[] marks = edit.getSpans(0, edit.length(), EditEntity.class);
        if (marks.length == 0) return parseMarkdownForTdLib(raw.trim());
        int[] offsets = new int[raw.length()];
        Arrays.fill(offsets, -1);
        FormattedPayload parsed = parseMarkdownForTdLib(raw, offsets);
        List<JSONObject> ordered = new ArrayList<>();
        for (int i = 0; i < parsed.entities.length(); i++) ordered.add(parsed.entities.optJSONObject(i));
        for (EditEntity mark : marks) {
            int start = edit.getSpanStart(mark), end = edit.getSpanEnd(mark);
            if (start < 0 || end <= start || end > offsets.length || offsets[start] < 0
                    || offsets[end - 1] - offsets[start] != end - start - 1) continue;
            if (mark.original != null && !mark.original.equals(raw.substring(start, end))) continue;
            try {
                ordered.add(new JSONObject().put("@type", "textEntity").put("offset", offsets[start])
                        .put("length", end - start).put("type", mark.type));
            } catch (org.json.JSONException ignored) {}
        }
        Collections.sort(ordered, (left, right) -> {
            int diff = left.optInt("offset") - right.optInt("offset");
            return diff == 0 ? right.optInt("length") - left.optInt("length") : diff;
        });
        return new FormattedPayload(parsed.text, new JSONArray(ordered));
    }

    public static FormattedPayload parseMarkdownForTdLib(String raw) {
        return parseMarkdownForTdLib(raw, null);
    }

    private static FormattedPayload parseMarkdownForTdLib(String raw, int[] offsets) {
        JSONArray entities = new JSONArray();
        if (raw == null || raw.length() == 0) {
            return new FormattedPayload("", entities);
        }

        StringBuilder out = new StringBuilder(raw.length());
        int len = raw.length();
        int i = 0;

        while (i < len) {
            if (raw.startsWith("```", i)) {
                int close = raw.indexOf("```", i + 3);
                if (close > i + 3) {
                    String inner = raw.substring(i + 3, close);
                    if (inner.startsWith("\n")) inner = inner.substring(1);
                    if (inner.length() > 0) {
                        int offset = out.length();
                        appendRange(out, raw, close - inner.length(), close, offsets);
                        addEntity(entities, offset, inner.length(), "textEntityTypePre", null);
                        i = close + 3;
                        continue;
                    }
                }
            }

            if (raw.charAt(i) == '`') {
                int close = raw.indexOf('`', i + 1);
                if (close > i + 1) {
                    String inner = raw.substring(i + 1, close);
                    if (!inner.contains("\n")) {
                        int offset = out.length();
                        appendRange(out, raw, i + 1, close, offsets);
                        addEntity(entities, offset, inner.length(), "textEntityTypeCode", null);
                        i = close + 1;
                        continue;
                    }
                }
            }

            String matchedType = null;
            if (raw.startsWith("**", i)) matchedType = "textEntityTypeBold";
            else if (raw.startsWith("__", i)) matchedType = "textEntityTypeItalic";
            else if (raw.startsWith("~~", i)) matchedType = "textEntityTypeStrikethrough";
            else if (raw.startsWith("||", i)) matchedType = "textEntityTypeSpoiler";

            if (matchedType != null) {
                String marker = raw.substring(i, i + 2);
                int close = raw.indexOf(marker, i + 2);
                if (close > i + 2) {
                    String inner = raw.substring(i + 2, close);
                    int offset = out.length();
                    appendRange(out, raw, i + 2, close, offsets);
                    addEntity(entities, offset, inner.length(), matchedType, null);
                    i = close + 2;
                    continue;
                }
            }

            if (raw.charAt(i) == '[') {
                int mid = raw.indexOf("](", i + 1);
                if (mid > i + 1) {
                    int closeParen = raw.indexOf(')', mid + 2);
                    if (closeParen > mid + 2) {
                        String label = raw.substring(i + 1, mid);
                        String url = raw.substring(mid + 2, closeParen).trim();
                        if (url.startsWith("http://") || url.startsWith("https://") || url.startsWith("tg://")) {
                            int offset = out.length();
                            appendRange(out, raw, i + 1, mid, offsets);
                            addEntity(entities, offset, label.length(), "textEntityTypeTextUrl", url);
                            i = closeParen + 1;
                            continue;
                        }
                    }
                }
            }

            if (offsets != null) offsets[i] = out.length();
            out.append(raw.charAt(i));
            i++;
        }

        return new FormattedPayload(out.toString(), entities);
    }

    private static void appendRange(StringBuilder out, String raw, int start, int end, int[] offsets) {
        if (offsets != null) for (int i = start; i < end; i++) offsets[i] = out.length() + i - start;
        out.append(raw, start, end);
    }

    private static void addEntity(JSONArray entities, int offset, int length, String entityType, String url) {
        if (length <= 0) return;
        try {
            JSONObject typeObj = new JSONObject();
            typeObj.put("@type", entityType);
            if (url != null) typeObj.put("url", url);
            JSONObject ent = new JSONObject();
            ent.put("@type", "textEntity");
            ent.put("offset", offset);
            ent.put("length", length);
            ent.put("type", typeObj);
            entities.put(ent);
        } catch (Exception ignored) {}
    }
}
