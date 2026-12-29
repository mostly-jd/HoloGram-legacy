package org.hologram.messenger.ui;

import android.app.ActionBar;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.BackgroundColorSpan;
import android.text.style.ClickableSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.SubscriptSpan;
import android.text.style.SuperscriptSpan;
import android.text.style.TypefaceSpan;
import android.text.style.UnderlineSpan;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.hologram.messenger.R;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.util.RichHtml;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

/** Renders Telegram rich-message data into Holo views without embedding a browser. */
public final class RichPostActivity extends Activity {
    private static final String CHAT = "post_chat";
    private static final String MESSAGE = "post_message";
    private static final String PROTECTED = "post_protected";
    private static final int MAX_BLOCKS = 350;
    private final Map<String, View> anchors = new HashMap<>();
    private ScrollView scroll;
    private LinearLayout body;
    private long chatId, messageId;
    private boolean canSave;
    private String request;
    private int accent, primary, muted, blocksLeft;

    static Intent forPost(Context context, MessageItem post) {
        return new Intent(context, RichPostActivity.class).putExtra(CHAT, post.chatId).putExtra(MESSAGE, post.id)
                .putExtra(PROTECTED, !post.canSaveMedia || TdLibManager.getInstance().isExportRestricted(post));
    }

    static void compose(Activity context, long chatId, long replyId, String draft, Runnable sent) {
        compose(context, chatId, replyId, 0, draft, sent);
    }

    static void compose(Activity context, long chatId, long replyId, int topicId, String draft, Runnable sent) {
        compose(context, chatId, replyId, topicId, 0L, draft, sent);
    }

    static void compose(Activity context, long chatId, long replyId, int topicId, long threadId, String draft, Runnable sent) {
        EditText source = new EditText(context);
        source.setTypeface(Typeface.MONOSPACE);
        source.setGravity(Gravity.TOP);
        source.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        source.setMinLines(6);
        source.setMaxLines(12);
        source.setHint(R.string.rich_post_hint);
        source.setFilters(new InputFilter[]{new InputFilter.LengthFilter(RichHtml.MAX_SOURCE)});
        source.setText(draft);
        AlertDialog dialog = new AlertDialog.Builder(context).setTitle(R.string.rich_post_compose).setView(source)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.record_send, null).create();
        dialog.show();
        Button send = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        send.setOnClickListener(v -> {
            String html = source.getText().toString();
            send.setEnabled(false);
            new Thread(() -> {
                JSONObject content = null;
                try { content = RichHtml.inputMessage(html); } catch (JSONException | IllegalArgumentException ignored) {}
                JSONObject parsed = content;
                context.runOnUiThread(() -> {
                    if (!dialog.isShowing() || context.isFinishing()) return;
                    if (parsed == null) {
                        source.setError(context.getText(R.string.rich_post_invalid));
                        send.setEnabled(true);
                        return;
                    }
                    String tag = threadId > 0L
                            ? TdLibManager.getInstance().sendRichPostInThread(chatId, threadId, parsed, replyId, (request, result) -> {
                                if (context.isFinishing()) return;
                                if (result != null && "message".equals(result.optString("@type"))) {
                                    sent.run();
                                    dialog.dismiss();
                                } else if (dialog.isShowing()) {
                                    send.setEnabled(true);
                                    source.setError(result != null && result.optInt("code") != 406
                                            ? result.optString("message", context.getString(R.string.rich_post_send_failed))
                                            : context.getString(R.string.rich_post_send_failed));
                                }
                            })
                            : TdLibManager.getInstance().sendRichPost(chatId, parsed, replyId, topicId, (request, result) -> {
                                if (context.isFinishing()) return;
                                if (result != null && "message".equals(result.optString("@type"))) {
                                    sent.run();
                                    dialog.dismiss();
                                } else if (dialog.isShowing()) {
                                    send.setEnabled(true);
                                    source.setError(result != null && result.optInt("code") != 406
                                            ? result.optString("message", context.getString(R.string.rich_post_send_failed))
                                            : context.getString(R.string.rich_post_send_failed));
                                }
                            });
                    if (tag == null) {
                        send.setEnabled(true);
                        source.setError(context.getText(R.string.rich_post_send_failed));
                    }
                });
            }, "HtmlPostImport").start();
        });
    }

    @Override protected void onCreate(Bundle state) {
        ThemeManager.applyTheme(this);
        super.onCreate(state);
        ActionBar bar = getActionBar();
        if (bar != null) bar.setDisplayHomeAsUpEnabled(true);
        chatId = getIntent().getLongExtra(CHAT, 0L);
        messageId = getIntent().getLongExtra(MESSAGE, 0L);
        accent = ThemeManager.getAccentColor(this);
        primary = ThemeManager.getPrimaryTextColor(this);
        muted = ThemeManager.getSecondaryTextColor(this);
        TdLibManager manager = TdLibManager.getInstance();
        MessageItem cached = manager.getCachedMessage(chatId, messageId);
        canSave = !getIntent().getBooleanExtra(PROTECTED, false) && (cached == null || !manager.isExportRestricted(cached));
        if (!canSave) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        scroll = new ScrollView(this);
        body = column();
        body.setPadding(dp(16), dp(14), dp(16), dp(20));
        scroll.addView(body);
        setContentView(scroll);

        if (cached != null && cached.richPostJson != null) {
            try {
                JSONObject preview = new JSONObject(cached.richPostJson);
                render(preview);
                if (preview.optBoolean("is_full", true)) return;
            } catch (JSONException ignored) {}
        }
        TextView loading = line(body, getText(R.string.rich_post_loading), 14, muted);
        request = manager.requestFullRichPost(chatId, messageId, (tag, result) -> {
            if (!tag.equals(request) || isFinishing()) return;
            request = null;
            if (result != null && "richMessage".equals(result.optString("@type"))) render(result);
            else loading.setText(R.string.rich_post_unavailable);
        });
        if (request == null) loading.setText(R.string.rich_post_unavailable);
    }

    private void render(JSONObject post) {
        body.removeAllViews();
        anchors.clear();
        blocksLeft = MAX_BLOCKS;
        body.setGravity(post.optBoolean("is_rtl") ? Gravity.RIGHT : Gravity.LEFT);
        addBlocks(body, post.optJSONArray("blocks"), 0);
        if (body.getChildCount() == 0) line(body, getText(R.string.rich_post_unavailable), 14, muted);
    }

    private void addBlocks(LinearLayout parent, JSONArray blocks, int depth) {
        if (blocks == null || depth > 12) return;
        for (int i = 0; i < blocks.length() && blocksLeft > 0; i++) addBlock(parent, blocks.optJSONObject(i), depth);
    }

    private void addBlock(LinearLayout parent, JSONObject block, int depth) {
        if (block == null || depth > 12 || --blocksLeft < 0) return;
        String kind = block.optString("@type");
        switch (kind) {
            case "pageBlockTitle": heading(parent, block, "title", 26); break;
            case "pageBlockSubtitle": heading(parent, block, "subtitle", 19); break;
            case "pageBlockHeader": heading(parent, block, "header", 22); break;
            case "pageBlockSubheader": heading(parent, block, "subheader", 18); break;
            case "pageBlockSectionHeading": heading(parent, block, "text", 28 - 2 * Math.max(1, Math.min(6, block.optInt("size", 1)))); break;
            case "pageBlockAnchor":
                View anchor = new View(this);
                parent.addView(anchor, new LinearLayout.LayoutParams(1, 1));
                anchors.put(block.optString("name"), anchor);
                break;
            case "pageBlockDivider":
                View divider = new View(this);
                int accentColor = accent;
                divider.setBackgroundColor((accentColor & 0x00ffffff) | 0x66000000);
                LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(-1, dp(1));
                space.setMargins(0, dp(10), 0, dp(10));
                parent.addView(divider, space);
                break;
            case "pageBlockPreformatted": {
                TextView code = text(rich(block.optJSONObject("text")), 14, primary);
                code.setTypeface(Typeface.MONOSPACE);
                code.setPadding(dp(10), dp(8), dp(10), dp(8));
                HorizontalScrollView rail = new HorizontalScrollView(this);
                rail.setBackground(HoloViews.shape(this, 0x1533b5e5, 2, 0));
                rail.addView(code);
                parent.addView(rail);
                break;
            }
            case "pageBlockBlockQuote": case "pageBlockPullQuote": case "pageBlockExpandableBlockQuote": case "pageBlockDetails": {
                LinearLayout content = column();
                content.setPadding(dp(10), 0, dp(6), 0);
                content.setBackground(HoloViews.shape(this, 0x1533b5e5, 2, 0));
                if ("pageBlockDetails".equals(kind) || "pageBlockExpandableBlockQuote".equals(kind)) {
                    CharSequence header = rich(block.optJSONObject("header"));
                    if (header.length() == 0) header = getText(R.string.rich_post_quote);
                    boolean open = block.optBoolean("is_open");
                    TextView toggle = line(parent, disclosure(header, open), 15, accent);
                    HoloViews.selectable(toggle);
                    content.setVisibility(open ? View.VISIBLE : View.GONE);
                    CharSequence title = header;
                    toggle.setOnClickListener(v -> {
                        boolean show = content.getVisibility() != View.VISIBLE;
                        content.setVisibility(show ? View.VISIBLE : View.GONE);
                        toggle.setText(disclosure(title, show));
                    });
                }
                parent.addView(content);
                addBlocks(content, block.optJSONArray("blocks"), depth + 1);
                addRich(content, block.optJSONObject("text"), 16, primary);
                addRich(content, block.optJSONObject("credit"), 13, muted);
                break;
            }
            case "pageBlockList": {
                JSONArray entries = block.optJSONArray("items");
                if (entries == null) break;
                for (int i = 0; i < entries.length() && blocksLeft > 0; i++) {
                    JSONObject item = entries.optJSONObject(i);
                    if (item == null) continue;
                    blocksLeft--;
                    LinearLayout row = new LinearLayout(this);
                    String label = item.optString("label", "");
                    if (item.optBoolean("has_checkbox")) label = item.optBoolean("is_checked") ? "☑" : "☐";
                    TextView bullet = text(label.isEmpty() ? "•" : label, 16, accent);
                    bullet.setPadding(0, dp(4), dp(10), 0);
                    row.addView(bullet);
                    LinearLayout entry = column();
                    row.addView(entry, new LinearLayout.LayoutParams(0, -2, 1));
                    addBlocks(entry, item.optJSONArray("blocks"), depth + 1);
                    parent.addView(row);
                }
                break;
            }
            case "pageBlockTable": table(parent, block); break;
            case "pageBlockPhoto": media(parent, block, "Photo", "photo", R.string.attachment_photo); break;
            case "pageBlockVideo": media(parent, block, "Video", "video", R.string.attachment_video); break;
            case "pageBlockAnimation": media(parent, block, "Animation", "animation", R.string.rich_post_animation); break;
            case "pageBlockAudio": media(parent, block, "Audio", "audio", R.string.attachment_song); break;
            case "pageBlockVoiceNote": media(parent, block, "VoiceNote", "voice_note", R.string.record_voice); break;
            case "pageBlockDocument": media(parent, block, "Document", "document", R.string.attachment_file); break;
            case "pageBlockCover": addBlock(parent, block.optJSONObject("cover"), depth + 1); break;
            case "pageBlockCollage": case "pageBlockSlideshow": case "pageBlockEmbeddedPost":
                addBlocks(parent, block.optJSONArray("blocks"), depth + 1);
                caption(parent, block);
                break;
            case "pageBlockEmbedded":
                String url = RichHtml.allowedUrl(block.optString("url"));
                if (!url.isEmpty()) {
                    TextView link = line(parent, url, 14, accent);
                    HoloViews.selectable(link);
                    link.setOnClickListener(v -> openLink(url));
                }
                caption(parent, block);
                break;
            default:
                addRich(parent, block.optJSONObject("text"), 16, primary);
                addRich(parent, block.optJSONObject("footer"), 14, muted);
                addRich(parent, block.optJSONObject("author"), 14, muted);
                addRich(parent, block.optJSONObject("kicker"), 14, accent);
                if ("pageBlockMathematicalExpression".equals(kind)) line(parent, block.optString("expression"), 15, primary);
        }
    }

    private void table(LinearLayout parent, JSONObject block) {
        addRich(parent, block.optJSONObject("caption"), 14, muted);
        JSONArray rows = block.optJSONArray("cells");
        if (rows == null) return;
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(24);
        int[] rowspan = new int[24];
        for (int r = 0; r < rows.length() && blocksLeft > 0; r++) {
            JSONArray row = rows.optJSONArray(r);
            if (row == null) continue;
            int c = 0;
            for (int i = 0; i < row.length() && blocksLeft > 0; i++) {
                JSONObject cell = row.optJSONObject(i);
                if (cell == null) continue;
                while (c < rowspan.length && rowspan[c] > r) c++;
                if (c >= rowspan.length) break;
                blocksLeft--;
                int width = Math.min(rowspan.length - c, Math.max(1, cell.optInt("colspan")));
                int height = Math.min(rows.length() - r, Math.max(1, cell.optInt("rowspan")));
                for (int col = c; col < c + width; col++) rowspan[col] = r + height;
                TextView text = text(rich(cell.optJSONObject("text")), 14, primary);
                text.setPadding(dp(8), dp(6), dp(8), dp(6));
                text.setMaxWidth(dp(260));
                if (cell.optBoolean("is_header")) text.setTypeface(null, Typeface.BOLD);
                text.setBackground(HoloViews.shape(this, cell.optBoolean("is_header") ? 0x2233b5e5 : 0,
                        0, block.optBoolean("is_bordered") ? 0x4033b5e5 : 0));
                grid.addView(text, new GridLayout.LayoutParams(GridLayout.spec(r, height, GridLayout.FILL), GridLayout.spec(c, width, GridLayout.FILL)));
                c += width;
            }
        }
        HorizontalScrollView table = new HorizontalScrollView(this);
        table.addView(grid);
        parent.addView(table);
    }

    private void media(LinearLayout parent, JSONObject block, String kind, String field, int label) {
        TextView tile = line(parent, getText(label), 15, accent);
        tile.setMinHeight(dp(44));
        tile.setGravity(Gravity.CENTER_VERTICAL);
        HoloViews.selectable(tile);
        tile.setOnClickListener(v -> {
            MessageItem media = TdLibManager.getInstance().richPostMedia(block, kind, field, chatId, messageId, canSave);
            if (media == null || (media.fullMediaFileId <= 0 && media.fullMediaPath == null)) return;
            startActivity(media.mediaType == MessageItem.MEDIA_AUDIO || media.mediaType == MessageItem.MEDIA_VOICE
                    ? MusicPlayerActivity.forSong(this, media) : MediaViewerActivity.forMedia(this, media));
        });
        caption(parent, block);
    }

    private void caption(LinearLayout parent, JSONObject block) {
        JSONObject caption = block.optJSONObject("caption");
        if (caption != null) {
            addRich(parent, caption.optJSONObject("text"), 14, primary);
            addRich(parent, caption.optJSONObject("credit"), 13, muted);
        }
    }

    private CharSequence rich(JSONObject node) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        inline(out, node, 0);
        return out;
    }

    private void inline(SpannableStringBuilder out, JSONObject node, int depth) {
        if (node == null || depth > 20 || out.length() > 65536) return;
        String kind = node.optString("@type");
        if ("richTextPlain".equals(kind)) { out.append(node.optString("text")); return; }
        if ("richTextCustomEmoji".equals(kind)) { out.append(node.optString("alternative_text", "✦")); return; }
        if ("richTextMathematicalExpression".equals(kind)) { out.append(node.optString("expression")); return; }
        if ("richTexts".equals(kind)) {
            JSONArray texts = node.optJSONArray("texts");
            if (texts != null) for (int i = 0; i < texts.length(); i++) inline(out, texts.optJSONObject(i), depth + 1);
            return;
        }
        int start = out.length();
        inline(out, node.optJSONObject("text"), depth + 1);
        if (start == out.length()) return;
        Object span = null;
        switch (kind) {
            case "richTextBold": span = new StyleSpan(Typeface.BOLD); break;
            case "richTextItalic": span = new StyleSpan(Typeface.ITALIC); break;
            case "richTextUnderline": span = new UnderlineSpan(); break;
            case "richTextStrikethrough": span = new StrikethroughSpan(); break;
            case "richTextFixed": span = new TypefaceSpan("monospace"); break;
            case "richTextSubscript": span = new SubscriptSpan(); break;
            case "richTextSuperscript": span = new SuperscriptSpan(); break;
            case "richTextMarked": span = new BackgroundColorSpan(0x6633b5e5); break;
            case "richTextSpoiler":
                span = new ClickableSpan() {
                    private boolean revealed;
                    @Override public void onClick(View view) { revealed = true; view.invalidate(); }
                    @Override public void updateDrawState(TextPaint paint) {
                        if (!revealed) { paint.bgColor = muted; paint.setColor(muted); }
                    }
                };
                break;
            case "richTextEmailAddress": span = link("mailto:" + node.optString("email_address")); break;
            case "richTextPhoneNumber": span = link("tel:" + node.optString("phone_number")); break;
            case "richTextMention": span = link("https://t.me/" + node.optString("username")); break;
            case "richTextUrl": case "richTextReferenceLink": span = link(node.optString("url")); break;
            case "richTextAnchorLink": span = link(node.optString("url", "").isEmpty() ? "#" + node.optString("anchor_name") : node.optString("url")); break;
        }
        if (span != null) out.setSpan(span, start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private ClickableSpan link(String raw) {
        String url = RichHtml.allowedUrl(raw);
        if (url.isEmpty()) return null;
        return new ClickableSpan() { @Override public void onClick(View view) { openLink(url); } };
    }

    private void openLink(String url) {
        if (url.startsWith("#")) {
            View anchor = anchors.get(url.substring(1));
            if (anchor != null) anchor.requestRectangleOnScreen(new android.graphics.Rect(0, 0, 1, dp(48)));
            return;
        }
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (ActivityNotFoundException e) { Toast.makeText(this, R.string.rich_post_link_unavailable, Toast.LENGTH_SHORT).show(); }
    }

    private static CharSequence disclosure(CharSequence label, boolean open) { return (open ? "▾  " : "▸  ") + label; }
    private int dp(int size) { return HoloViews.dp(this, size); }
    private LinearLayout column() { LinearLayout layout = new LinearLayout(this); layout.setOrientation(LinearLayout.VERTICAL); return layout; }

    private TextView text(CharSequence value, int size, int color) {
        TextView view = new TextView(this);
        view.setTextColor(color);
        view.setLinkTextColor(accent);
        view.setTextSize(size);
        view.setText(value);
        if (value instanceof Spanned && ((Spanned) value).getSpans(0, value.length(), ClickableSpan.class).length > 0) {
            view.setMovementMethod(LinkMovementMethod.getInstance());
        }
        return view;
    }

    private TextView line(LinearLayout parent, CharSequence value, int size, int color) {
        TextView view = text(value, size, color);
        view.setPadding(0, dp(4), 0, dp(5));
        parent.addView(view, new LinearLayout.LayoutParams(-1, -2));
        return view;
    }

    private void addRich(LinearLayout parent, JSONObject json, int size, int color) {
        CharSequence value = rich(json);
        if (value.length() > 0) line(parent, value, size, color);
    }

    private void heading(LinearLayout parent, JSONObject json, String field, int size) {
        line(parent, rich(json.optJSONObject(field)), size, primary).setTypeface(null, Typeface.BOLD);
    }

    @Override public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() != android.R.id.home) return super.onOptionsItemSelected(item);
        finish();
        return true;
    }

    @Override protected void onDestroy() {
        TdLibManager.getInstance().cancelAction(request);
        request = null;
        super.onDestroy();
    }
}
