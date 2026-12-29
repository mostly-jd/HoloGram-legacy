package org.hologram.messenger.ui;

import android.app.ActionBar;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.ContextMenu;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.hologram.messenger.R;
import org.hologram.messenger.adapter.MessageAdapter;
import org.hologram.messenger.adapter.TopicAdapter;
import org.hologram.messenger.model.BotKeyboard;
import org.hologram.messenger.model.ChatItem;
import org.hologram.messenger.model.ChatSender;
import org.hologram.messenger.model.ForumTopicItem;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.model.Poll;
import org.hologram.messenger.model.Reaction;
import org.hologram.messenger.model.StickerAsset;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.tdlib.UpdateListener;
import org.hologram.messenger.util.AttachmentFile;
import org.hologram.messenger.util.AudioInfo;
import org.hologram.messenger.util.BitmapMemoryCache;
import org.hologram.messenger.util.MemoryBudget;
import org.hologram.messenger.util.MediaExport;
import org.hologram.messenger.util.SettingsStore;
import org.hologram.messenger.util.TextFormatHelper;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ChatActivity extends Activity implements UpdateListener, MessageAdapter.MessageActionListener {

    public static final String EXTRA_CHAT_ID = "chat_id";
    public static final String EXTRA_CHAT_TITLE = "chat_title";
    public static final String EXTRA_FOCUS_MESSAGE_ID = "focus_message_id";
    public static final String EXTRA_COMMENTS_CHANNEL_ID = "comments_channel_id";
    public static final String EXTRA_COMMENTS_POST_ID = "comments_post_id";
    public static final String EXTRA_COMMENTS_PREVIEW = "comments_preview";

    public static Intent commentsIntent(Context context, long channelChatId, long postMessageId, String preview) {
        return new Intent(context, ChatActivity.class)
                .putExtra(EXTRA_COMMENTS_CHANNEL_ID, channelChatId)
                .putExtra(EXTRA_COMMENTS_POST_ID, postMessageId)
                .putExtra(EXTRA_COMMENTS_PREVIEW, preview);
    }
    private static final int REQ_PICK_PHOTO = 101;
    private static final int REQ_PICK_VIDEO = 102;
    private static final int REQ_PICK_FILE = 103;
    private static final int REQ_RECORD_MESSAGE = 104;
    private static final int REQ_PICK_SONG = 105;
    private static final int REQ_STICKER = 106;
    private static final int REQ_PICK_MULTI_PHOTO = 107;
    private static final int INITIAL_HISTORY_LIMIT = 60;
    private static final int OLDER_HISTORY_BATCH = 100;
    private static final int HISTORY_PREFETCH_DISTANCE = 8;

    private static final int CTX_REPLY = 1;
    private static final int CTX_COPY = 2;
    private static final int CTX_OPEN_MEDIA = 3;
    private static final int CTX_DELETE = 4;
    private static final int CTX_VIEW_SENDER_PROFILE = 5;
    private static final int CTX_EDIT = 6;
    private static final int CTX_SAVE = 7;
    private static final int CTX_FORWARD = 8;
    private static final int CTX_RESEND = 9;
    private static final int CTX_POLL_RETRACT = 10;
    private static final int CTX_POLL_CLOSE = 11;
    private static final int CTX_TOPIC_REPLY = 12;
    private static final int CTX_BURN = 13;
    private static final int CTX_COMMENTS = 14;
    private static final int CTX_TRANSCRIBE = 15;
    private static final int CTX_REACT = 16;
    private static final Pattern INLINE_PATTERN = Pattern.compile("(?:^|\\s)@([A-Za-z0-9_]{3,})(?:\\s+([\\s\\S]*))?$");

    private long chatId;
    private String chatTitle;
    private boolean commentsMode;
    private long commentsChannelId;
    private long commentsPostId;
    private String commentsPreview = "";
    private long commentsThreadId;
    private int commentsCount;
    private boolean commentsHistoryEnded;
    private boolean commentsHistoryLoading;
    private String commentsHistoryTag;
    private String commentsThreadResolveTag;
    private ListView lvMessages;
    private ListView lvTopics;
    private ListView lvInlineResults;
    private LinearLayout llReplyKeyboard;
    private InlineResultsAdapter inlineAdapter;
    private final List<InlineEntry> inlineEntries = new ArrayList<>();
    private final Map<String, Long> inlineBotIds = new HashMap<>();
    private String inlineRequestTag;
    private String inlineBotUsername = "";
    private String inlineQueryText = "";
    private String inlineNextOffset = "";
    private long inlineQueryId = 0L;
    private boolean inlineLoading;
    private final Handler inlineHandler = new Handler(Looper.getMainLooper());
    private final Runnable inlineDebounce = new Runnable() {
        @Override public void run() { runInlineQuery(false); }
    };
    private final Handler headerHandler = new Handler(Looper.getMainLooper());
    private final Runnable headerTick = new Runnable() {
        @Override public void run() {
            updateChatHeader();
            if (resumed) headerHandler.postDelayed(this, 30000L);
        }
    };
    private ImageView headerAvatar;
    private TextView headerAvatarInitial;
    private String loadedHeaderAvatarPath;
    private TextView headerTitle;
    private TextView headerStatus;
    private TopicAdapter topicAdapter;
    private MessageAdapter adapter;
    private EditText etMessage;
    private ImageButton btnAttach;
    private ImageButton btnSend;
    private TextView tvReplyBanner;
    private LinearLayout llFormatBar;
    private View viewComposerDivider;
    private LinearLayout llComposer;
    private int activeTopicId;
    private boolean showingTopics;
    private boolean topicHistoryEnded;
    private long topicHistoryCursor = -1L;
    private long replyToMessageId = 0;
    private long pendingJumpMessageId = 0;
    private int pendingJumpPages = 0;
    private long historyCursor = -1L;
    private long focusMessageId;
    private boolean olderHistoryEnded;
    private boolean showingOlderWindow;
    private boolean destroyed;
    private boolean resumed;
    private boolean preparingAttachment;
    private boolean refreshAfterRecording;
    private String senderChoicesTag;
    private String editLookupTag;
    private String forwardLookupTag;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.applyTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_chat);

        chatId = getIntent().getLongExtra(EXTRA_CHAT_ID, 0L);
        chatTitle = getIntent().getStringExtra(EXTRA_CHAT_TITLE);
        focusMessageId = getIntent().getLongExtra(EXTRA_FOCUS_MESSAGE_ID, 0L);
        commentsChannelId = getIntent().getLongExtra(EXTRA_COMMENTS_CHANNEL_ID, 0L);
        commentsPostId = getIntent().getLongExtra(EXTRA_COMMENTS_POST_ID, 0L);
        commentsMode = commentsChannelId != 0L && commentsPostId > 0L;
        commentsPreview = getIntent().getStringExtra(EXTRA_COMMENTS_PREVIEW);
        if (commentsPreview == null) commentsPreview = "";
        if (commentsMode) {
            chatId = 0L;
            chatTitle = "Comments";
            focusMessageId = 0L;
        }

        ActionBar ab = getActionBar();
        if (ab != null) {
            ab.setDisplayHomeAsUpEnabled(true);
            ab.setTitle(commentsMode ? "Comments" : (chatTitle != null ? chatTitle : "Chat"));
            setupChatHeader(ab);
        }

        View root = findViewById(R.id.root_chat);
        root.setBackgroundColor(ThemeManager.getContentBackgroundColor(this));

        lvMessages = (ListView) findViewById(R.id.lv_messages);
        lvMessages.setCacheColorHint(ThemeManager.getCacheColorHint(this));
        adapter = new MessageAdapter(this);
        adapter.setActionListener(this);
        lvMessages.setAdapter(adapter);
        registerForContextMenu(lvMessages);

        lvInlineResults = (ListView) findViewById(R.id.lv_inline_results);
        inlineAdapter = new InlineResultsAdapter();
        lvInlineResults.setAdapter(inlineAdapter);
        lvInlineResults.setOnItemClickListener((parent, view, position, id) -> onInlineEntryClicked(inlineEntries.get(position)));
        lvInlineResults.setBackgroundColor(ThemeManager.getSurfaceColor(this));

        llReplyKeyboard = (LinearLayout) findViewById(R.id.ll_reply_keyboard);

        lvTopics = (ListView) findViewById(R.id.lv_topics);
        lvTopics.setCacheColorHint(ThemeManager.getCacheColorHint(this));
        topicAdapter = new TopicAdapter(this);
        lvTopics.setAdapter(topicAdapter);
        lvTopics.setOnItemClickListener((parent, view, position, id) -> openTopic(topicAdapter.getItem(position)));
        registerForContextMenu(lvTopics);

        etMessage = (EditText) findViewById(R.id.et_message);
        tvReplyBanner = (TextView) findViewById(R.id.tv_reply_banner);
        llFormatBar = (LinearLayout) findViewById(R.id.ll_format_bar);
        viewComposerDivider = findViewById(R.id.view_composer_divider);
        llComposer = (LinearLayout) findViewById(R.id.ll_composer);

        tvReplyBanner.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                replyToMessageId = 0;
                tvReplyBanner.setVisibility(View.GONE);
            }
        });

        Button btnFormat = (Button) findViewById(R.id.btn_format);
        btnFormat.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                llFormatBar.setVisibility(llFormatBar.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            }
        });

        setupFormatButton(R.id.btn_fmt_bold, "**");
        setupFormatButton(R.id.btn_fmt_italic, "__");
        setupFormatButton(R.id.btn_fmt_strike, "~~");
        setupFormatButton(R.id.btn_fmt_code, "`");
        setupFormatButton(R.id.btn_fmt_spoiler, "||");

        btnSend = (ImageButton) findViewById(R.id.btn_send);
        btnSend.setOnClickListener(v -> sendCurrentText());
        etMessage.setOnKeyListener((v, keyCode, event) -> {
            if (SettingsStore.sendOnEnter() && keyCode == android.view.KeyEvent.KEYCODE_ENTER
                    && event.getAction() == android.view.KeyEvent.ACTION_DOWN && !event.isShiftPressed()) {
                sendCurrentText();
                return true;
            }
            return false;
        });

        btnAttach = (ImageButton) findViewById(R.id.btn_attach);
        styleAccentControls();
        btnAttach.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAttachmentChooser();
            }
        });

        etMessage.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (!resumed) return;
                TdLibManager manager = TdLibManager.getInstance();
                if (s.length() > 0) {
                    if (commentsMode) manager.sendTypingActionInThread(chatId, commentsThreadId);
                    else manager.sendTypingAction(chatId, activeTopicId);
                }
                inlineHandler.removeCallbacks(inlineDebounce);
                inlineHandler.postDelayed(inlineDebounce, 350L);
            }
        });

        lvMessages.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int scrollState) {
                if (view.getFirstVisiblePosition() <= HISTORY_PREFETCH_DISTANCE) maybeLoadOlder();
            }

            @Override
            public void onScroll(AbsListView view, int firstVisibleItem, int visibleItemCount, int totalItemCount) {
                if (firstVisibleItem <= HISTORY_PREFETCH_DISTANCE) maybeLoadOlder();
            }
        });
    }

    private void maybeLoadOlder() {
        if (destroyed || showingTopics || adapter.getCount() == 0) return;
        if (commentsMode) {
            if (!commentsHistoryEnded && !commentsHistoryLoading) loadOlder(OLDER_HISTORY_BATCH);
        } else if (activeTopicId > 0) {
            if (!topicHistoryEnded && topicHistoryCursor < 0) loadOlder(OLDER_HISTORY_BATCH);
        } else if (!olderHistoryEnded && historyCursor < 0) {
            loadOlder(OLDER_HISTORY_BATCH);
        }
    }

    private void styleAccentControls() {
        int accent = ThemeManager.getAccentColor(this);
        int surface = ThemeManager.getSurfaceColor(this);
        tvReplyBanner.setTextColor(accent);
        tvReplyBanner.setBackgroundColor(surface);
        viewComposerDivider.setBackgroundColor(accent);
        llFormatBar.setBackgroundColor(surface);
        llReplyKeyboard.setBackgroundColor(surface);
        etMessage.setHintTextColor(ThemeManager.getSecondaryTextColor(this));
        etMessage.setTextColor(ThemeManager.getPrimaryTextColor(this));
        int[] formatButtons = {R.id.btn_format, R.id.btn_fmt_bold, R.id.btn_fmt_italic,
                R.id.btn_fmt_strike, R.id.btn_fmt_code, R.id.btn_fmt_spoiler};
        for (int id : formatButtons) {
            View button = findViewById(id);
            if (button instanceof TextView) ((TextView) button).setTextColor(accent);
        }
        lvMessages.setBackgroundColor(ThemeManager.getContentBackgroundColor(this));
        lvMessages.setCacheColorHint(ThemeManager.getCacheColorHint(this));
        lvTopics.setCacheColorHint(ThemeManager.getCacheColorHint(this));
    }

    private void setupChatHeader(ActionBar ab) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int box = dp(36);
        android.widget.FrameLayout avatarBox = new android.widget.FrameLayout(this);
        avatarBox.setBackgroundDrawable(HoloViews.shape(this, ThemeManager.getAvatarColor(this, chatId), 2, 0));
        headerAvatarInitial = new TextView(this);
        headerAvatarInitial.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        headerAvatarInitial.setGravity(Gravity.CENTER);
        headerAvatarInitial.setTextColor(0xffffffff);
        headerAvatarInitial.setTextSize(15);
        avatarBox.addView(headerAvatarInitial);
        headerAvatar = new ImageView(this);
        headerAvatar.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        headerAvatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        headerAvatar.setVisibility(View.GONE);
        avatarBox.addView(headerAvatar);
        header.addView(avatarBox, new LinearLayout.LayoutParams(box, box));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        headerTitle = new TextView(this);
        headerTitle.setTextColor(0xffffffff);
        headerTitle.setTextSize(17);
        headerTitle.setSingleLine(true);
        headerTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        headerTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        headerStatus = new TextView(this);
        headerStatus.setTextColor(0xffc8d6dc);
        headerStatus.setTextSize(12);
        headerStatus.setSingleLine(true);
        headerStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(headerTitle);
        texts.addView(headerStatus);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textParams.leftMargin = dp(10);
        header.addView(texts, textParams);
        header.setOnClickListener(v -> openChatProfile());
        ab.setCustomView(header, new ActionBar.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        ab.setDisplayShowCustomEnabled(true);
        ab.setDisplayShowTitleEnabled(false);
    }

    private void updateChatHeader() {
        if (headerTitle == null || destroyed) return;
        if (commentsMode) {
            String title = commentsCount > 0 ? "Comments (" + commentsCount + ")" : "Comments";
            headerTitle.setText(title);
            headerAvatarInitial.setText("C");
            headerAvatarInitial.setVisibility(View.VISIBLE);
            headerAvatar.setVisibility(View.GONE);
            headerAvatar.setTag(null);
            loadedHeaderAvatarPath = null;
            if (commentsPreview != null && !commentsPreview.isEmpty()) {
                headerStatus.setText(commentsPreview.replace('\n', ' '));
                headerStatus.setVisibility(View.VISIBLE);
            } else {
                headerStatus.setVisibility(View.GONE);
            }
            ActionBar bar = getActionBar();
            if (bar != null) bar.setTitle(title);
            return;
        }
        TdLibManager manager = TdLibManager.getInstance();
        ChatItem chat = manager.getChat(chatId);
        String base = (chat != null && chat.title != null && !chat.title.isEmpty()) ? chat.title
                : (chatTitle != null && !chatTitle.isEmpty() ? chatTitle : getString(R.string.app_name));
        String title = base;
        if (!showingTopics && activeTopicId > 0) title = base + " / " + activeTopicName(activeTopicId);
        headerTitle.setText(title);
        String initial = title.length() > 0 ? title.substring(0, title.offsetByCodePoints(0, 1)).toUpperCase(Locale.getDefault()) : "?";
        headerAvatarInitial.setText(initial);

        String path = chat == null ? null : chat.smallAvatarPath;
        if (path == null && chat != null && chat.smallAvatarId > 0) {
            path = manager.getCompletedFilePath(chat.smallAvatarId);
            if (path == null) manager.downloadFile(chat.smallAvatarId, 8);
        }
        if (path == null || path.isEmpty()) {
            loadedHeaderAvatarPath = null;
            headerAvatar.setTag(null);
            headerAvatar.setImageDrawable(null);
            headerAvatar.setVisibility(View.GONE);
            headerAvatarInitial.setVisibility(View.VISIBLE);
        } else if (!path.equals(loadedHeaderAvatarPath)) {
            loadedHeaderAvatarPath = path;
            BitmapMemoryCache.AsyncLoader.load(headerAvatar, path, 128, 128,
                    new BitmapMemoryCache.AsyncLoader.Callback() {
                        @Override public void onLoaded(android.graphics.Bitmap bitmap) {
                            if (destroyed) return;
                            headerAvatar.setVisibility(bitmap != null ? View.VISIBLE : View.GONE);
                            headerAvatarInitial.setVisibility(bitmap != null ? View.GONE : View.VISIBLE);
                        }
                    });
        }

        String status = "";
        boolean accent = false;
        String activity = manager.getChatActionText(chatId);
        if (activity != null && !activity.isEmpty()) {
            status = activity;
            accent = true;
        } else if (chat != null && !chat.isChannel && !chat.isGroup) {
            status = manager.getChatPresenceText(chatId);
            if ("online".equals(status)) accent = true;
        }
        headerStatus.setText(status);
        headerStatus.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);
        headerStatus.setTextColor(accent ? ThemeManager.getAccentColor(this) : 0xffc8d6dc);
    }

    private void renderReplyKeyboard() {
        if (llReplyKeyboard == null) return;
        BotKeyboard keyboard = TdLibManager.getInstance().getReplyKeyboard(chatId);
        llReplyKeyboard.removeAllViews();
        if (keyboard == null || !keyboard.isReplyKeyboard || keyboard.rows.isEmpty()) {
            llReplyKeyboard.setVisibility(View.GONE);
            return;
        }
        int accent = ThemeManager.getAccentColor(this);
        int fill = (accent & 0x00FFFFFF) | 0x22000000;
        int stroke = (accent & 0x00FFFFFF) | 0x88000000;
        if (keyboard.placeholder != null && !keyboard.placeholder.isEmpty()) etMessage.setHint(keyboard.placeholder);
        for (int r = 0; r < keyboard.rows.size(); r++) {
            List<BotKeyboard.Button> buttons = keyboard.rows.get(r);
            if (buttons.isEmpty()) continue;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setWeightSum(buttons.size());
            for (int c = 0; c < buttons.size(); c++) {
                final BotKeyboard.Button button = buttons.get(c);
                TextView view = new TextView(this);
                view.setText(button.text);
                view.setTextSize(14);
                view.setTextColor(accent);
                view.setGravity(Gravity.CENTER);
                view.setSingleLine(true);
                view.setEllipsize(android.text.TextUtils.TruncateAt.END);
                view.setPadding(dp(6), dp(9), dp(6), dp(9));
                view.setBackgroundDrawable(HoloViews.shape(this, fill, 4, stroke));
                view.setOnClickListener(v -> handleReplyButton(button, keyboard));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                params.setMargins(dp(2), dp(2), dp(2), dp(2));
                row.addView(view, params);
            }
            llReplyKeyboard.addView(row);
        }
        llReplyKeyboard.setVisibility(View.VISIBLE);
    }

    private void handleReplyButton(BotKeyboard.Button button, BotKeyboard keyboard) {
        if (button == null) return;
        if (button.type == BotKeyboard.TYPE_TEXT) {
            if (sendTextPayload(TextFormatHelper.parseMarkdownForTdLib(button.text), replyToMessageId)) {
                if (keyboard.oneTime) TdLibManager.getInstance().clearReplyKeyboard(chatId);
                replyToMessageId = 0L;
                tvReplyBanner.setVisibility(View.GONE);
            } else {
                Toast.makeText(this, R.string.chat_send_unavailable, Toast.LENGTH_SHORT).show();
            }
        } else if (button.type == BotKeyboard.TYPE_URL || button.type == BotKeyboard.TYPE_WEB_APP) {
            openExternalLink(button.data);
        } else if (button.type == BotKeyboard.TYPE_USER && button.userId > 0L) {
            startActivity(UserProfileActivity.newIntent(this, button.userId));
        } else if (button.type == BotKeyboard.TYPE_COPY) {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("Telegram", button.data));
                Toast.makeText(this, R.string.message_copied, Toast.LENGTH_SHORT).show();
            }
        } else {
            Toast.makeText(this, button.text, Toast.LENGTH_SHORT).show();
        }
    }

    private void hideInlineResults() {
        inlineHandler.removeCallbacks(inlineDebounce);
        if (inlineRequestTag != null) {
            TdLibManager.getInstance().cancelAction(inlineRequestTag);
            inlineRequestTag = null;
        }
        inlineEntries.clear();
        inlineNextOffset = "";
        inlineQueryId = 0L;
        inlineLoading = false;
        if (inlineAdapter != null) inlineAdapter.notifyDataSetChanged();
        if (lvInlineResults != null) lvInlineResults.setVisibility(View.GONE);
    }

    private void showInlineStatus(String message) {
        inlineEntries.clear();
        InlineEntry entry = new InlineEntry();
        entry.kind = 1;
        entry.title = message;
        inlineEntries.add(entry);
        if (inlineAdapter != null) inlineAdapter.notifyDataSetChanged();
        if (lvInlineResults != null) lvInlineResults.setVisibility(View.VISIBLE);
    }

    private void runInlineQuery(boolean append) {
        if (!resumed || etMessage == null) return;
        String text = etMessage.getText().toString();
        Matcher matcher = INLINE_PATTERN.matcher(text);
        if (!matcher.find()) {
            hideInlineResults();
            return;
        }
        final String username = matcher.group(1).toLowerCase(Locale.US);
        final String query = matcher.group(2) == null ? "" : matcher.group(2);
        if (append && (inlineNextOffset == null || inlineNextOffset.isEmpty() || inlineQueryId == 0L)) return;
        if (!append && username.equals(inlineBotUsername) && query.equals(inlineQueryText)
                && lvInlineResults.getVisibility() == View.VISIBLE && !inlineEntries.isEmpty() && !inlineLoading) return;
        inlineBotUsername = username;
        inlineQueryText = query;
        Long cachedBot = inlineBotIds.get(username);
        if (cachedBot == null) {
            showInlineStatus("Resolving @" + username + "...");
            TdLibManager.getInstance().resolveUsername(username, (tag, result) -> {
                if (!resumed || !username.equals(inlineBotUsername)) return;
                JSONObject type = result == null ? null : result.optJSONObject("type");
                long uid = type == null ? 0L : StickerAsset.longId(type, "user_id");
                if (result == null || uid <= 0L) {
                    showInlineStatus("No inline bot @" + username);
                    return;
                }
                inlineBotIds.put(username, uid);
                runInlineQuery(false);
            });
            return;
        }
        if (inlineRequestTag != null) {
            TdLibManager.getInstance().cancelAction(inlineRequestTag);
            inlineRequestTag = null;
        }
        if (!append) {
            inlineQueryId = 0L;
            inlineNextOffset = "";
        }
        inlineLoading = true;
        final String offset = append ? inlineNextOffset : "";
        if (append) {
            lvInlineResults.setVisibility(View.VISIBLE);
        } else {
            showInlineStatus("Searching inline results...");
        }
        final long botId = cachedBot;
        inlineRequestTag = TdLibManager.getInstance().requestInlineQuery(botId, chatId, query, offset, (tag, result) -> {
            if (!tag.equals(inlineRequestTag) || !resumed) return;
            inlineRequestTag = null;
            inlineLoading = false;
            if (result == null || !"inlineQueryResults".equals(result.optString("@type"))) {
                showInlineStatus(result != null && "error".equals(result.optString("@type"))
                        ? result.optString("message", "Inline query failed") : "Inline query failed");
                return;
            }
            long qid = StickerAsset.longId(result, "inline_query_id");
            if (qid != 0L) inlineQueryId = qid;
            inlineNextOffset = result.optString("next_offset", "");
            JSONArray results = result.optJSONArray("results");
            if (!append) inlineEntries.clear();
            if (results != null) {
                for (int i = 0; i < results.length(); i++) {
                    JSONObject item = results.optJSONObject(i);
                    InlineEntry entry = parseInlineResult(item);
                    if (entry != null) inlineEntries.add(entry);
                }
            }
            if (inlineEntries.isEmpty()) {
                showInlineStatus("No inline results");
                return;
            }
            if (inlineNextOffset != null && !inlineNextOffset.isEmpty()) {
                InlineEntry more = new InlineEntry();
                more.kind = 2;
                more.title = "Load more results";
                inlineEntries.add(more);
            }
            inlineAdapter.notifyDataSetChanged();
            lvInlineResults.setVisibility(View.VISIBLE);
        });
        if (inlineRequestTag == null) {
            inlineLoading = false;
            showInlineStatus("Inline query unavailable");
        }
    }

    private InlineEntry parseInlineResult(JSONObject item) {
        if (item == null) return null;
        String id = item.optString("id", "");
        String type = item.optString("@type", "");
        if (id.isEmpty()) return null;
        String title = item.optString("title", "");
        String description = item.optString("description", "");
        if (title.isEmpty()) {
            if ("inlineQueryResultAudio".equals(type)) {
                JSONObject audio = item.optJSONObject("audio");
                title = audio == null ? "Audio" : audio.optString("title", "Audio");
                String performer = audio == null ? "" : audio.optString("performer", "");
                if (!performer.isEmpty()) description = performer + (description.isEmpty() ? "" : " · " + description);
            } else if ("inlineQueryResultVoiceNote".equals(type)) {
                title = "Voice note";
            } else if ("inlineQueryResultSticker".equals(type)) {
                JSONObject sticker = item.optJSONObject("sticker");
                title = sticker == null || sticker.optString("emoji").isEmpty() ? "Sticker" : sticker.optString("emoji") + " Sticker";
            } else if ("inlineQueryResultContact".equals(type)) {
                JSONObject contact = item.optJSONObject("contact");
                if (contact != null) {
                    title = (contact.optString("first_name") + " " + contact.optString("last_name")).trim();
                    description = contact.optString("phone_number", description);
                }
            } else if ("inlineQueryResultLocation".equals(type)) {
                title = "Location";
            } else if ("inlineQueryResultVenue".equals(type)) {
                JSONObject venue = item.optJSONObject("venue");
                title = venue == null ? "Venue" : venue.optString("title", "Venue");
                description = venue == null ? description : venue.optString("address", description);
            } else if ("inlineQueryResultGame".equals(type)) {
                JSONObject game = item.optJSONObject("game");
                title = game == null ? "Game" : game.optString("title", "Game");
            } else {
                title = type.startsWith("inlineQueryResult") ? type.substring("inlineQueryResult".length()) : "Result";
            }
        }
        InlineEntry entry = new InlineEntry();
        entry.kind = 0;
        entry.id = id;
        entry.title = title;
        entry.subtitle = description;
        return entry;
    }

    private void onInlineEntryClicked(InlineEntry entry) {
        if (entry == null) return;
        if (entry.kind == 2) {
            runInlineQuery(true);
            return;
        }
        if (entry.kind != 0 || entry.id.isEmpty() || inlineQueryId == 0L) return;
        final long queryId = inlineQueryId;
        final String resultId = entry.id;
        String tag = commentsMode
                ? TdLibManager.getInstance().sendInlineResultInThread(chatId, commentsThreadId, queryId, resultId,
                        replyToMessageId, false, (requestTag, result) -> {
                            if (!resumed) return;
                            if (result != null && "message".equals(result.optString("@type"))) {
                                etMessage.setText("");
                                hideInlineResults();
                                replyToMessageId = 0L;
                                tvReplyBanner.setVisibility(View.GONE);
                            } else {
                                Toast.makeText(this, actionError(result, R.string.chat_send_unavailable), Toast.LENGTH_SHORT).show();
                            }
                        })
                : TdLibManager.getInstance().sendInlineResult(chatId, queryId, resultId, replyToMessageId,
                        activeTopicId, false, (requestTag, result) -> {
                            if (!resumed) return;
                            if (result != null && "message".equals(result.optString("@type"))) {
                                etMessage.setText("");
                                hideInlineResults();
                                replyToMessageId = 0L;
                                tvReplyBanner.setVisibility(View.GONE);
                            } else {
                                Toast.makeText(this, actionError(result, R.string.chat_send_unavailable), Toast.LENGTH_SHORT).show();
                            }
                        });
        if (tag == null) Toast.makeText(this, R.string.chat_send_unavailable, Toast.LENGTH_SHORT).show();
    }

    private static final class InlineEntry {
        int kind;
        String id = "";
        String title = "";
        String subtitle = "";
    }

    private final class InlineResultsAdapter extends BaseAdapter {
        @Override public int getCount() { return inlineEntries.size(); }
        @Override public InlineEntry getItem(int position) { return inlineEntries.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) {
                convertView = getLayoutInflater().inflate(android.R.layout.simple_list_item_2, parent, false);
            }
            InlineEntry entry = getItem(position);
            TextView title = (TextView) convertView.findViewById(android.R.id.text1);
            TextView subtitle = (TextView) convertView.findViewById(android.R.id.text2);
            title.setText(entry.title);
            if (entry.kind == 1) {
                title.setGravity(Gravity.CENTER);
                title.setTextColor(ThemeManager.getSecondaryTextColor(ChatActivity.this));
                subtitle.setVisibility(View.GONE);
            } else {
                title.setGravity(Gravity.LEFT);
                title.setTextColor(entry.kind == 2 ? ThemeManager.getAccentColor(ChatActivity.this)
                        : ThemeManager.getPrimaryTextColor(ChatActivity.this));
                subtitle.setText(entry.subtitle == null ? "" : entry.subtitle);
                subtitle.setTextColor(ThemeManager.getSecondaryTextColor(ChatActivity.this));
                subtitle.setVisibility(entry.subtitle == null || entry.subtitle.isEmpty() ? View.GONE : View.VISIBLE);
            }
            convertView.setBackgroundColor(ThemeManager.getSurfaceColor(ChatActivity.this));
            return convertView;
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void loadOlder(int count) {
        if (commentsMode) {
            if (commentsHistoryEnded || commentsHistoryLoading) return;
            MessageItem oldest = adapter.getItem(0);
            if (oldest == null || oldest.id <= 0) return;
            loadCommentsHistory(oldest.id, count);
            return;
        }
        if (activeTopicId > 0) {
            if (topicHistoryCursor >= 0 || topicHistoryEnded) return;
            MessageItem oldest = adapter.getItem(0);
            if (oldest == null || oldest.id <= 0) return;
            topicHistoryCursor = oldest.id;
            TdLibManager.getInstance().getTopicHistory(chatId, activeTopicId, topicHistoryCursor, 0, count);
            return;
        }
        if (historyCursor >= 0 || olderHistoryEnded) return;
        MessageItem oldest = adapter.getItem(0);
        if (oldest == null || oldest.id <= 0) return;
        historyCursor = oldest.id;
        TdLibManager.getInstance().getChatHistory(chatId, historyCursor, count);
    }

    private void loadLatest() {
        focusMessageId = 0L;
        pendingJumpMessageId = 0L;
        if (commentsMode) {
            commentsHistoryEnded = false;
            if (commentsHistoryTag != null) {
                TdLibManager.getInstance().cancelAction(commentsHistoryTag);
                commentsHistoryTag = null;
            }
            commentsHistoryLoading = false;
            loadCommentsHistory(0L, INITIAL_HISTORY_LIMIT);
            return;
        }
        if (activeTopicId > 0) {
            topicHistoryCursor = 0L;
            topicHistoryEnded = false;
            TdLibManager.getInstance().getTopicHistory(chatId, activeTopicId, 0, 0, INITIAL_HISTORY_LIMIT);
            return;
        }
        historyCursor = 0L;
        TdLibManager.getInstance().getChatHistory(chatId, 0, INITIAL_HISTORY_LIMIT);
    }

    private void showTopicList(boolean forceRefresh) {
        ChatItem chat = TdLibManager.getInstance().getChat(chatId);
        if (chat == null || !chat.isForum || showingTopics) return;
        showingTopics = true;
        activeTopicId = 0;
        replyToMessageId = 0L;
        tvReplyBanner.setVisibility(View.GONE);
        lvMessages.setVisibility(View.GONE);
        lvTopics.setVisibility(View.VISIBLE);
        llComposer.setVisibility(View.GONE);
        llFormatBar.setVisibility(View.GONE);
        viewComposerDivider.setVisibility(View.GONE);
        topicAdapter.setTopics(TdLibManager.getInstance().getCachedForumTopics(chatId));
        TdLibManager.getInstance().requestForumTopics(chatId, forceRefresh);
        ActionBar bar = getActionBar();
        if (bar != null) bar.setTitle(chat.title == null || chat.title.isEmpty() ? getString(R.string.chat_topics) : chat.title);
        refreshSendControls();
        invalidateOptionsMenu();
    }

    private void openTopic(ForumTopicItem topic) {
        if (topic == null) return;
        showingTopics = false;
        activeTopicId = topic.id;
        topicHistoryCursor = 0L;
        topicHistoryEnded = false;
        adapter.setMessages(null);
        lvTopics.setVisibility(View.GONE);
        lvMessages.setVisibility(View.VISIBLE);
        llComposer.setVisibility(View.VISIBLE);
        viewComposerDivider.setVisibility(View.VISIBLE);
        ActionBar bar = getActionBar();
        if (bar != null) {
            ChatItem chat = TdLibManager.getInstance().getChat(chatId);
            String base = chat != null && chat.title != null ? chat.title : chatTitle;
            bar.setTitle((base == null ? "" : base) + " / " + topic.name);
        }
        TdLibManager.getInstance().getTopicHistory(chatId, activeTopicId, 0, 0, INITIAL_HISTORY_LIMIT);
        refreshSendControls();
        invalidateOptionsMenu();
    }

    private void leaveTopic() {
        activeTopicId = 0;
        topicHistoryCursor = -1L;
        topicHistoryEnded = false;
        adapter.setMessages(null);
        showTopicList(false);
    }

    private void closeTopicList() {
        if (showingTopics) {
            showingTopics = false;
            finish();
        } else {
            finish();
        }
    }

    private void showCreateTopicDialog() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(R.string.topic_name);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(R.string.topic_new)
                .setView(input).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) { input.setError(getString(R.string.topic_name_required)); return; }
            String started = TdLibManager.getInstance().createForumTopic(chatId, name, (tag, result) -> {
                if (destroyed) return;
                if (result != null && "forumTopicInfo".equals(result.optString("@type"))) {
                    if (dialog.isShowing()) dialog.dismiss();
                    TdLibManager.getInstance().requestForumTopics(chatId, true);
                } else if (dialog.isShowing()) {
                    input.setError(getString(R.string.topic_create_failed));
                }
            });
            if (started == null) input.setError(getString(R.string.topic_create_failed));
        });
    }

    private void setupFormatButton(int viewId, final String marker) {
        Button btn = (Button) findViewById(viewId);
        if (btn == null) return;
        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Editable ed = etMessage.getText();
                int start = Math.max(0, etMessage.getSelectionStart());
                int end = Math.max(0, etMessage.getSelectionEnd());
                if (start > end) {
                    int tmp = start;
                    start = end;
                    end = tmp;
                }
                if (start == end) {
                    ed.insert(start, marker + marker);
                    etMessage.setSelection(start + marker.length());
                } else {
                    String selected = ed.subSequence(start, end).toString();
                    ed.replace(start, end, marker + selected + marker);
                    etMessage.setSelection(end + marker.length() * 2);
                }
            }
        });
    }

    private boolean sendTextPayload(TextFormatHelper.FormattedPayload txt, long replyId) {
        if (commentsMode) {
            if (commentsThreadId == 0L) return false;
            String tag = TdLibManager.getInstance().sendThreadMessage(chatId, commentsThreadId, replyId, txt,
                    (requestTag, result) -> {
                        if (!destroyed && result != null && "error".equals(result.optString("@type"))) {
                            Toast.makeText(ChatActivity.this,
                                    result.optString("message", getString(R.string.chat_send_unavailable)),
                                    Toast.LENGTH_SHORT).show();
                        }
                    });
            return tag != null;
        }
        return TdLibManager.getInstance().sendFormattedMessage(chatId, txt, replyId, activeTopicId);
    }

    private void sendCurrentText() {
        TextFormatHelper.FormattedPayload txt = TextFormatHelper.composerText(etMessage.getText());
        if (txt.text.trim().isEmpty()) return;
        if (!sendTextPayload(txt, replyToMessageId)) {
            Toast.makeText(ChatActivity.this, R.string.chat_send_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        etMessage.setText("");
        hideInlineResults();
        replyToMessageId = 0;
        tvReplyBanner.setVisibility(View.GONE);
    }

    private void showAttachmentChooser() {
        String[] options = {getString(R.string.attachment_photos_multi), getString(R.string.attachment_photo),
                getString(R.string.attachment_video),
                getString(R.string.record_telescope), getString(R.string.record_voice_action),
                getString(R.string.attachment_song), getString(R.string.attachment_file), getString(R.string.poll_create),
                getString(R.string.rich_post_compose)};
        new AlertDialog.Builder(this).setTitle(R.string.attachment_title).setItems(options, (dialog, which) -> {
            if (which == 0) startActivityForResult(new Intent(this, ImagePickerActivity.class), REQ_PICK_MULTI_PHOTO);
            else if (which == 1) pickAttachment("image/*", REQ_PICK_PHOTO);
            else if (which == 2) pickAttachment("video/*", REQ_PICK_VIDEO);
            else if (which == 3 || which == 4) startActivityForResult(new Intent(this, RecordingActivity.class)
                    .putExtra(RecordingActivity.EXTRA_VIDEO, which == 3)
                    .putExtra(RecordingActivity.EXTRA_CHAT_ID, chatId)
                    .putExtra(RecordingActivity.EXTRA_REPLY_ID, replyToMessageId)
                    .putExtra(RecordingActivity.EXTRA_TOPIC_ID, activeTopicId)
                    .putExtra(RecordingActivity.EXTRA_THREAD_ID, commentsMode ? commentsThreadId : 0L), REQ_RECORD_MESSAGE);
            else if (which == 5) pickAttachment("audio/*", REQ_PICK_SONG);
            else if (which == 6) pickAttachment("*/*", REQ_PICK_FILE);
            else if (which == 7) {
                ChatItem chat = TdLibManager.getInstance().getChat(chatId);
                long reply = replyToMessageId;
                PollComposer.show(this, chatId, reply, activeTopicId, commentsMode ? commentsThreadId : 0L,
                        chat != null && chat.isChannel, () -> clearReply(reply));
            } else {
                long reply = replyToMessageId;
                String original = etMessage.getText().toString();
                String html = original.trim().startsWith("<") ? original : "";
                RichPostActivity.compose(this, chatId, reply, activeTopicId, commentsMode ? commentsThreadId : 0L,
                        html, () -> {
                    clearReply(reply);
                    if (!html.isEmpty() && original.contentEquals(etMessage.getText())) etMessage.setText("");
                });
            }
        }).show();
    }

    private void pickAttachment(String mimeType, int requestCode) {
        Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
        pick.setType(mimeType);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(pick, requestCode);
            return;
        } catch (ActivityNotFoundException e) {
            // Some older Gallery apps only implement ACTION_PICK.
            if (requestCode != REQ_PICK_FILE) {
                Uri collection = requestCode == REQ_PICK_PHOTO
                        ? MediaStore.Images.Media.EXTERNAL_CONTENT_URI : (requestCode == REQ_PICK_SONG
                        ? MediaStore.Audio.Media.EXTERNAL_CONTENT_URI : MediaStore.Video.Media.EXTERNAL_CONTENT_URI);
                try {
                    startActivityForResult(new Intent(Intent.ACTION_PICK, collection), requestCode);
                    return;
                } catch (ActivityNotFoundException ignored) {}
            }
        }
        Toast.makeText(this, R.string.attachment_no_picker, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        TdLibManager manager = TdLibManager.getInstance();
        manager.addListener(this);
        if (commentsMode) {
            adapter.setWindowLimit(MemoryBudget.messageWindowSize(), false);
            adapter.notifyDataSetChanged();
            updateChatHeader();
            if (commentsThreadId != 0L) {
                manager.setActiveChatId(chatId);
                if (manager.getChat(chatId) == null) manager.fetchChat(chatId);
                updateChatHeader();
                if (adapter.getCount() == 0 && !commentsHistoryEnded) loadLatest();
            } else {
                resolveCommentsThread();
            }
            refreshSendControls();
            invalidateOptionsMenu();
            return;
        }
        manager.setActiveChatId(chatId);
        adapter.setWindowLimit(MemoryBudget.messageWindowSize(), showingOlderWindow);
        adapter.notifyDataSetChanged();
        if (manager.getChat(chatId) == null) manager.fetchChat(chatId);
        ChatItem chat = manager.getChat(chatId);
        if (chat != null && chat.peerUserId > 0L) manager.requestUserStatus(chat.peerUserId);
        manager.requestReplyKeyboard(chatId);
        updateChatHeader();
        renderReplyKeyboard();
        headerHandler.removeCallbacks(headerTick);
        headerHandler.postDelayed(headerTick, 30000L);
        if (chat != null && chat.isForum && !showingTopics && activeTopicId == 0) {
            showTopicList(false);
        } else if (refreshAfterRecording) {
            refreshAfterRecording = false;
            loadLatest();
        } else if (focusMessageId > 0L) {
            if (activeTopicId > 0) {
                topicHistoryCursor = focusMessageId;
                manager.getTopicHistory(chatId, activeTopicId, focusMessageId, -10, INITIAL_HISTORY_LIMIT);
            } else {
                historyCursor = focusMessageId;
                manager.getChatHistory(chatId, focusMessageId, -10, INITIAL_HISTORY_LIMIT);
            }
        } else if (adapter.getCount() == 0 && !olderHistoryEnded && !showingTopics) {
            loadLatest();
        }
        refreshSendControls();
        invalidateOptionsMenu();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        headerHandler.removeCallbacks(headerTick);
        inlineHandler.removeCallbacks(inlineDebounce);
        TdLibManager manager = TdLibManager.getInstance();
        if (inlineRequestTag != null) {
            manager.cancelAction(inlineRequestTag);
            inlineRequestTag = null;
        }
        if (commentsHistoryTag != null) {
            manager.cancelAction(commentsHistoryTag);
            commentsHistoryTag = null;
            commentsHistoryLoading = false;
        }
        if (commentsThreadResolveTag != null) {
            manager.cancelAction(commentsThreadResolveTag);
            commentsThreadResolveTag = null;
        }
        historyCursor = -1L;
        pendingJumpMessageId = 0L;
        manager.cancelAction(senderChoicesTag);
        manager.cancelAction(editLookupTag);
        manager.cancelAction(forwardLookupTag);
        senderChoicesTag = null;
        editLookupTag = null;
        forwardLookupTag = null;
        manager.setActiveChatId(0);
        manager.removeListener(this);
    }

    private void resolveCommentsThread() {
        if (commentsThreadResolveTag != null) return;
        commentsThreadResolveTag = TdLibManager.getInstance().requestMessageThread(
                commentsChannelId, commentsPostId, (tag, result) -> {
                    if (!tag.equals(commentsThreadResolveTag)) return;
                    commentsThreadResolveTag = null;
                    if (destroyed || isFinishing()) return;
                    if (result == null || !"messageThreadInfo".equals(result.optString("@type"))) {
                        Toast.makeText(this, result != null && "error".equals(result.optString("@type"))
                                ? result.optString("message", "Comments are unavailable for this post.")
                                : "Comments are unavailable for this post.", Toast.LENGTH_SHORT).show();
                        finish();
                        return;
                    }
                    long linked = result.optLong("chat_id", 0L);
                    long thread = result.optLong("message_thread_id", 0L);
                    JSONObject replyInfo = result.optJSONObject("reply_info");
                    commentsCount = replyInfo == null ? 0 : replyInfo.optInt("reply_count", 0);
                    if (linked == 0L || thread == 0L) {
                        Toast.makeText(this, "Comments are unavailable for this post.", Toast.LENGTH_SHORT).show();
                        finish();
                        return;
                    }
                    chatId = linked;
                    commentsThreadId = thread;
                    TdLibManager manager = TdLibManager.getInstance();
                    if (resumed) manager.setActiveChatId(chatId);
                    manager.fetchChat(chatId);
                    adapter.setMessages(null);
                    updateChatHeader();
                    refreshSendControls();
                    loadLatest();
                });
        if (commentsThreadResolveTag == null) {
            Toast.makeText(this, "Comments are unavailable for this post.", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    private void loadCommentsHistory(final long fromMessageId, int limit) {
        if (commentsThreadId == 0L || commentsHistoryLoading) return;
        commentsHistoryLoading = true;
        final boolean initial = fromMessageId == 0L;
        commentsHistoryTag = TdLibManager.getInstance().requestMessageThreadHistory(
                commentsChannelId, commentsPostId, fromMessageId, 0, limit,
                (tag, messages, next, error) -> {
                    if (!tag.equals(commentsHistoryTag) || destroyed) return;
                    commentsHistoryTag = null;
                    commentsHistoryLoading = false;
                    if (messages == null) {
                        if (initial) {
                            Toast.makeText(this, error != null && "error".equals(error.optString("@type"))
                                    ? error.optString("message", "Could not load comments.")
                                    : "Could not load comments.", Toast.LENGTH_SHORT).show();
                            commentsHistoryEnded = true;
                        }
                        return;
                    }
                    if (initial) {
                        commentsHistoryEnded = messages.isEmpty();
                        adapter.setMessages(messages);
                        if (!messages.isEmpty()) {
                            lvMessages.setSelection(adapter.getCount() - 1);
                            TdLibManager.getInstance().markMessagesRead(chatId, messages.get(messages.size() - 1).id);
                        }
                    } else {
                        MessageItem anchor = adapter.getItem(Math.max(0, lvMessages.getFirstVisiblePosition()));
                        View child = lvMessages.getChildAt(0);
                        int offset = child == null ? 0 : child.getTop() - lvMessages.getPaddingTop();
                        adapter.prependMessages(messages);
                        MessageItem oldest = adapter.getItem(0);
                        commentsHistoryEnded = oldest == null || messages.isEmpty() || oldest.id == fromMessageId;
                        if (anchor != null) {
                            int newPosition = adapter.findPositionById(anchor.id);
                            if (newPosition >= 0) lvMessages.setSelectionFromTop(newPosition, offset);
                        }
                    }
                });
        if (commentsHistoryTag == null) {
            commentsHistoryLoading = false;
            if (initial) Toast.makeText(this, "Could not load comments.", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        super.onDestroy();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.chat_menu, menu);
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        TdLibManager manager = TdLibManager.getInstance();
        ChatItem chat = manager.getChat(chatId);
        MenuItem profileItem = menu.findItem(R.id.action_chat_profile);
        if (profileItem != null) profileItem.setVisible(chat != null && chat.peerUserId > 0);
        MenuItem topicsItem = menu.findItem(R.id.action_chat_topics);
        if (topicsItem != null) topicsItem.setVisible(chat != null && chat.isForum && !showingTopics);
        MenuItem newTopicItem = menu.findItem(R.id.action_topic_new);
        if (newTopicItem != null) newTopicItem.setVisible(chat != null && chat.isForum && showingTopics);
        MenuItem senderItem = menu.findItem(R.id.action_send_as);
        if (senderItem != null) {
            senderItem.setVisible(chat != null && (chat.isChannel || chat.isGroup));
            senderItem.setEnabled(!preparingAttachment && senderChoicesTag == null && !manager.isChangingSender(chatId));
        }
        if (commentsMode) {
            if (topicsItem != null) topicsItem.setVisible(false);
            if (newTopicItem != null) newTopicItem.setVisible(false);
            if (senderItem != null) senderItem.setVisible(false);
        }
        MenuItem muteItem = menu.findItem(R.id.action_toggle_mute);
        if (muteItem != null) {
            boolean muted = TdLibManager.getInstance().isChatMuted(chat);
            muteItem.setTitle(muted ? "Unmute Notifications" : "Mute Notifications");
        }
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == android.R.id.home) {
            if (showingTopics) {
                closeTopicList();
                return true;
            }
            if (activeTopicId > 0) {
                leaveTopic();
                return true;
            }
            finish();
            return true;
        } else if (id == R.id.action_chat_topics) {
            showTopicList(true);
            return true;
        } else if (id == R.id.action_topic_new) {
            showCreateTopicDialog();
            return true;
        } else if (id == R.id.action_chat_profile) {
            openChatProfile();
            return true;
        } else if (id == R.id.action_chat_search) {
            startActivity(ChatSearchActivity.intent(this, chatId, currentChatTitle()));
            return true;
        } else if (id == R.id.action_music_player) {
            startActivity(new Intent(this, MusicPlayerActivity.class));
            return true;
        } else if (id == R.id.action_sticker_picker) {
            startActivityForResult(new Intent(this, StickerPickerActivity.class), REQ_STICKER);
            return true;
        } else if (id == R.id.action_send_as) {
            requestSenderChoices();
            return true;
        } else if (id == R.id.action_latest_messages) {
            loadLatest();
            return true;
        } else if (id == R.id.action_toggle_mute) {
            ChatItem chat = TdLibManager.getInstance().getChat(chatId);
            boolean nextMute = !TdLibManager.getInstance().isChatMuted(chat);
            TdLibManager.getInstance().setChatMuted(chatId, nextMute);
            Toast.makeText(this, nextMute ? "Chat muted" : "Chat unmuted", Toast.LENGTH_SHORT).show();
            invalidateOptionsMenu();
            return true;
        } else if (id == R.id.action_chat_proxy) {
            startActivity(new Intent(this, ProxySettingsActivity.class));
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private String currentChatTitle() {
        ChatItem chat = TdLibManager.getInstance().getChat(chatId);
        if (chat != null && chat.title != null && !chat.title.isEmpty()) return chat.title;
        return chatTitle == null ? "Chat" : chatTitle;
    }

    private void openChatProfile() {
        ChatItem chat = TdLibManager.getInstance().getChat(chatId);
        if (chat == null) return;
        if (chat.isChannel || chat.supergroupId != 0L) {
            startActivity(ChannelProfileActivity.intent(this, chatId));
        } else if (chat.peerUserId > 0L) {
            startActivity(UserProfileActivity.newIntent(this, chat.peerUserId));
        }
    }

    private void transcribeVoiceMessage(final MessageItem msg) {
        if (msg == null || msg.id <= 0L) return;
        TdLibManager manager = TdLibManager.getInstance();
        if (!manager.isMyPremium()) {
            Toast.makeText(this, "Voice message transcription requires Telegram Premium.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (msg.transcriptPending) {
            Toast.makeText(this, "Transcription is already in progress…", Toast.LENGTH_SHORT).show();
            return;
        }
        manager.requestMessageProperties(msg.chatId, msg.id, (tag, props) -> {
            if (!resumed || isFinishing()) return;
            if (props != null && "messageProperties".equals(props.optString("@type"))
                    && !props.optBoolean("can_recognize_speech", false)) {
                Toast.makeText(this, "Telegram cannot transcribe this message.", Toast.LENGTH_SHORT).show();
                return;
            }
            msg.transcriptPending = true;
            msg.transcriptError = null;
            adapter.notifyDataSetChanged();
            String request = manager.recognizeSpeech(msg.chatId, msg.id, (t, result) -> {
                if (isFinishing()) return;
                if (result != null && "ok".equals(result.optString("@type"))) {
                    Toast.makeText(this, "Transcribing voice message…", Toast.LENGTH_SHORT).show();
                } else {
                    msg.transcriptPending = false;
                    msg.transcriptError = result == null ? "Telegram did not answer."
                            : result.optString("message", "Transcription failed.");
                    adapter.notifyDataSetChanged();
                    Toast.makeText(this, msg.transcriptError, Toast.LENGTH_SHORT).show();
                }
            });
            if (request == null) {
                msg.transcriptPending = false;
                Toast.makeText(this, "Could not start transcription.", Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override
    public void onCommentsClicked(MessageItem msg) {
        if (msg == null || msg.id <= 0L) return;
        startActivity(ChatActivity.commentsIntent(this, chatId, msg.id, msg.getPreviewSummary()));
    }

    @Override
    public void onReactionClicked(final MessageItem msg, final Reaction reaction) {
        if (msg == null || reaction == null || msg.id <= 0L || !SettingsStore.reactionsEnabled()) return;
        TdLibManager manager = TdLibManager.getInstance();
        String tag = manager.setMessageReaction(msg.chatId, msg.id, reaction, (requestTag, result) -> {
            if (destroyed || result == null) return;
            if (!"ok".equals(result.optString("@type"))) {
                Toast.makeText(this, result.optString("message", "Could not update reaction."),
                        Toast.LENGTH_SHORT).show();
            }
        });
        if (tag == null) Toast.makeText(this, "Could not update reaction.", Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onAddReactionClicked(final MessageItem msg) {
        if (msg == null || msg.id <= 0L || !SettingsStore.reactionsEnabled()) return;
        if (!SettingsStore.reactionsEnabled()) return;
        String tag = TdLibManager.getInstance().requestAvailableReactions(msg.chatId, msg.id, (requestTag, result) -> {
            if (destroyed || isFinishing()) return;
            if (result == null || !"availableReactions".equals(result.optString("@type"))) {
                Toast.makeText(this, result == null ? "Telegram did not answer."
                        : result.optString("message", "Could not load reactions."), Toast.LENGTH_SHORT).show();
                return;
            }
            final java.util.LinkedHashMap<String, Reaction> options = new java.util.LinkedHashMap<>();
            final java.util.List<String> premiumKeys = new java.util.ArrayList<>();
            java.util.Set<String> chosenKeys = new java.util.HashSet<>();
            for (Reaction existing : msg.reactions) if (existing.chosen) chosenKeys.add(existing.key());
            collectReactions(result.optJSONArray("top_reactions"), options, premiumKeys);
            collectReactions(result.optJSONArray("recent_reactions"), options, premiumKeys);
            collectReactions(result.optJSONArray("popular_reactions"), options, premiumKeys);
            if (options.isEmpty()) {
                Toast.makeText(this, "No reactions available for this message.", Toast.LENGTH_SHORT).show();
                return;
            }
            final java.util.List<Reaction> list = new java.util.ArrayList<>(options.values());
            String[] labels = new String[list.size()];
            for (int i = 0; i < list.size(); i++) {
                Reaction r = list.get(i);
                labels[i] = r.label() + (premiumKeys.contains(r.key()) ? "  (Premium)" : "")
                        + (chosenKeys.contains(r.key()) ? "  ✓" : "");
            }
            new AlertDialog.Builder(this).setTitle("React").setItems(labels, (dialog, which) -> {
                Reaction selected = list.get(which);
                if (premiumKeys.contains(selected.key()) && !TdLibManager.getInstance().isMyPremium()) {
                    Toast.makeText(this, "Telegram Premium is required for this reaction.", Toast.LENGTH_SHORT).show();
                    return;
                }
                boolean remove = chosenKeys.contains(selected.key());
                Reaction toSend = new Reaction(selected.emoji, selected.customEmojiId, selected.count, remove, selected.paid);
                onReactionClicked(msg, toSend);
            }).setNegativeButton(android.R.string.cancel, null).show();
        });
        if (tag == null) Toast.makeText(this, "Could not load reactions.", Toast.LENGTH_SHORT).show();
    }

    private static void collectReactions(JSONArray array, java.util.Map<String, Reaction> out,
                                         java.util.List<String> premiumKeys) {
        if (array == null) return;
        for (int i = 0; i < array.length(); i++) {
            JSONObject entry = array.optJSONObject(i);
            if (entry == null) continue;
            JSONObject type = entry.optJSONObject("type");
            if (type == null) continue;
            String kind = type.optString("@type", "");
            String emoji = "";
            long customId = 0L;
            boolean paid = false;
            if ("reactionTypeEmoji".equals(kind)) emoji = type.optString("emoji", "");
            else if ("reactionTypeCustomEmoji".equals(kind)) customId = type.optLong("custom_emoji_id", 0L);
            else if ("reactionTypePaid".equals(kind)) paid = true;
            else continue;
            Reaction r = new Reaction(emoji, customId, 1, false, paid);
            if (!out.containsKey(r.key())) out.put(r.key(), r);
            if (entry.optBoolean("needs_premium", false) && !premiumKeys.contains(r.key())) premiumKeys.add(r.key());
        }
    }

    @Override
    public void onSenderAvatarUpdated(long userId) {
        adapter.notifyDataSetChanged();
    }

    private void refreshSendControls() {
        TdLibManager manager = TdLibManager.getInstance();
        boolean changing = manager.isChangingSender(chatId);
        boolean unconfirmed = manager.isSenderUnconfirmed(chatId);
        boolean blocked = changing || unconfirmed;
        btnSend.setEnabled(!blocked);
        btnAttach.setEnabled(!blocked && !preparingAttachment);
        ActionBar bar = getActionBar();
        if (commentsMode) {
            if (bar != null) bar.setTitle(commentsCount > 0 ? "Comments (" + commentsCount + ")" : "Comments");
        } else if (bar != null) {
            ChatItem chat = manager.getChat(chatId);
            if (chat != null && !chat.title.isEmpty()) {
                String suffix = activeTopicId > 0 ? " / " + activeTopicName(activeTopicId) : "";
                bar.setTitle(chat.title + suffix);
            }
            ChatSender current = chat == null ? null : chat.messageSender;
            if (changing) bar.setSubtitle(R.string.chat_sender_changing);
            else if (unconfirmed) bar.setSubtitle(R.string.chat_sender_unconfirmed);
            else if (current != null && current.isChat) bar.setSubtitle(getString(R.string.chat_sending_as, senderLabel(current)));
            else bar.setSubtitle(null);
        }
        if (bar != null) {
            if (commentsMode) {
                if (changing) bar.setSubtitle(R.string.chat_sender_changing);
                else bar.setSubtitle(null);
            }
        }
        updateChatHeader();
    }

    private String senderLabel(ChatSender sender) {
        if (!sender.isChat) return getString(R.string.chat_sender_me);
        ChatItem identity = TdLibManager.getInstance().getChat(sender.id);
        return identity != null && !identity.title.isEmpty() ? identity.title
                : getString(R.string.chat_sender_id, sender.id);
    }

    private String activeTopicName(int topicId) {
        for (ForumTopicItem topic : TdLibManager.getInstance().getCachedForumTopics(chatId)) {
            if (topic.id == topicId) return topic.name;
        }
        return "";
    }

    private void requestSenderChoices() {
        if (senderChoicesTag != null || preparingAttachment) return;
        senderChoicesTag = TdLibManager.getInstance().requestChatSenders(chatId, (tag, result) -> {
            if (!tag.equals(senderChoicesTag)) return;
            senderChoicesTag = null;
            if (!resumed || isFinishing()) return;
            invalidateOptionsMenu();
            if (result == null || !"chatMessageSenders".equals(result.optString("@type"))) {
                Toast.makeText(this, actionError(result, R.string.chat_sender_load_failed), Toast.LENGTH_SHORT).show();
                return;
            }
            showSenderChoices(result.optJSONArray("senders"));
        });
        invalidateOptionsMenu();
        if (senderChoicesTag == null) Toast.makeText(this, R.string.chat_sender_load_failed, Toast.LENGTH_SHORT).show();
    }

    private void showSenderChoices(JSONArray senders) {
        TdLibManager manager = TdLibManager.getInstance();
        ChatItem chat = manager.getChat(chatId);
        ChatSender active = chat == null ? null : chat.messageSender;
        int activeRow = -1;
        List<ChatSender> choices = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        if (senders != null) for (int i = 0; i < senders.length(); i++) {
            JSONObject candidate = senders.optJSONObject(i);
            if (candidate == null) continue;
            ChatSender sender = ChatSender.fromJson(candidate.optJSONObject("sender"), candidate.optBoolean("needs_premium"));
            if (sender == null) continue;
            if (!manager.isSenderUnconfirmed(chatId) && (sender.sameIdentity(active)
                    || (active == null && !sender.isChat))) activeRow = choices.size();
            choices.add(sender);
            String label = senderLabel(sender);
            labels.add(sender.needsPremium ? getString(R.string.chat_sender_premium_label, label) : label);
        }
        if (choices.isEmpty()) {
            Toast.makeText(this, R.string.chat_sender_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle(R.string.chat_send_as)
                .setSingleChoiceItems(labels.toArray(new String[0]), activeRow, (dialog, which) -> {
                    ChatSender next = choices.get(which);
                    if (next.needsPremium) {
                        Toast.makeText(this, R.string.chat_sender_premium, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    dialog.dismiss();
                    if (!next.sameIdentity(active) || manager.isSenderUnconfirmed(chatId)) selectSender(next);
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private void selectSender(ChatSender sender) {
        String started = TdLibManager.getInstance().setChatSender(chatId, sender, (tag, result) -> {
            if (!resumed || isFinishing()) return;
            refreshSendControls();
            invalidateOptionsMenu();
            if (result == null || !"ok".equals(result.optString("@type"))) {
                Toast.makeText(this, actionError(result, R.string.chat_sender_change_failed), Toast.LENGTH_SHORT).show();
            }
        });
        refreshSendControls();
        invalidateOptionsMenu();
        if (started == null) Toast.makeText(this, R.string.chat_sender_change_failed, Toast.LENGTH_SHORT).show();
    }

    private String actionError(JSONObject result, int fallback) {
        if (result != null && "error".equals(result.optString("@type")) && result.optInt("code") != 406) {
            return result.optString("message", getString(fallback));
        }
        return getString(fallback);
    }

    @Override
    public void onCreateContextMenu(ContextMenu menu, View v, ContextMenu.ContextMenuInfo menuInfo) {
        super.onCreateContextMenu(menu, v, menuInfo);
        AdapterView.AdapterContextMenuInfo info = (AdapterView.AdapterContextMenuInfo) menuInfo;
        MessageItem msg = (info != null) ? adapter.getItem(adapter.findPositionById(info.id)) : null;
        menu.setHeaderTitle("Message Actions");
        menu.add(0, CTX_REPLY, 0, "Reply");
        if (msg != null && msg.forumTopicId > 0) {
            menu.add(0, CTX_TOPIC_REPLY, 0, "Reply in topic: " + activeTopicName(msg.forumTopicId));
        }
        boolean unrestricted = msg != null && msg.id > 0L && !TdLibManager.getInstance().isExportRestricted(msg);
        if (unrestricted && !msg.text.isEmpty()) menu.add(0, CTX_COPY, 1, R.string.message_copy_text);
        if (msg != null && (msg.mediaType != MessageItem.MEDIA_NONE || msg.isRichPost)) {
            if (msg.isRichPost) menu.add(0, CTX_OPEN_MEDIA, 2, R.string.rich_post_open);
            else menu.add(0, CTX_OPEN_MEDIA, 2, "Open Media Fullscreen");
        }
        if (msg != null && msg.id > 0L && msg.commentCount > 0) {
            menu.add(0, CTX_COMMENTS, 2, "Comments (" + msg.commentCount + ")");
        }
        if (msg != null && msg.id > 0L && (msg.mediaType == MessageItem.MEDIA_VOICE
                || msg.mediaType == MessageItem.MEDIA_VIDEO_NOTE)) {
            menu.add(0, CTX_TRANSCRIBE, 2, "Transcribe voice message");
        }
        if (msg != null && msg.id > 0L && SettingsStore.reactionsEnabled()
                && !msg.isSending && !msg.sendFailed) {
            menu.add(0, CTX_REACT, 2, "React…");
        }
        if (msg != null && msg.senderUserId > 0L) {
            menu.add(0, CTX_VIEW_SENDER_PROFILE, 3, R.string.action_view_sender_profile);
        }
        if (canCheckEdit(msg)) menu.add(0, CTX_EDIT, 4, msg.isTextMessage ? R.string.message_edit : R.string.caption_edit);
        if (unrestricted && MediaExport.hasOriginal(msg) && msg.canSaveMedia) menu.add(0, CTX_SAVE, 5, R.string.save_to_downloads);
        if (unrestricted && !msg.isSending && !msg.sendFailed) menu.add(0, CTX_FORWARD, 6, R.string.message_forward);
        if (msg != null && msg.canRetrySend) menu.add(0, CTX_RESEND, 7, R.string.message_retry_send);
        if (msg != null && msg.poll != null && !msg.isSending && !msg.sendFailed && !adapter.isPollPending(msg.id)) {
            Poll poll = TdLibManager.getInstance().getLatestPoll(msg.poll);
            if (poll.voted && poll.canVote()) menu.add(0, CTX_POLL_RETRACT, 7, R.string.poll_retract);
            ChatItem chat = TdLibManager.getInstance().getChat(chatId);
            if (!poll.closed && (msg.isOutgoing || (chat != null && chat.isChannel))) {
                menu.add(0, CTX_POLL_CLOSE, 7, R.string.poll_close);
            }
        }
        if (msg != null && msg.id > 0L && (msg.isViewOnce || msg.isExpired || ThemeManager.isBypassProtected())) {
            menu.add(0, CTX_BURN, 8, "Burn message (delete local copy & message)");
        }
        menu.add(0, CTX_DELETE, 9, "Delete Message");
    }

    @Override
    public boolean onContextItemSelected(MenuItem item) {
        AdapterView.AdapterContextMenuInfo info = (AdapterView.AdapterContextMenuInfo) item.getMenuInfo();
        if (info == null) return super.onContextItemSelected(item);
        MessageItem msg = adapter.getItem(adapter.findPositionById(info.id));
        if (msg == null) return super.onContextItemSelected(item);

        int itemId = item.getItemId();
        if (itemId == CTX_TOPIC_REPLY && msg.forumTopicId > 0) {
            activeTopicId = msg.forumTopicId;
            topicHistoryCursor = 0L;
            topicHistoryEnded = false;
            showingTopics = false;
            lvTopics.setVisibility(View.GONE);
            lvMessages.setVisibility(View.VISIBLE);
            llComposer.setVisibility(View.VISIBLE);
            viewComposerDivider.setVisibility(View.VISIBLE);
            adapter.setMessages(null);
            TdLibManager.getInstance().getTopicHistory(chatId, activeTopicId, 0, 0, INITIAL_HISTORY_LIMIT);
            refreshSendControls();
            return true;
        } else if (itemId == CTX_REPLY) {
            replyToMessageId = msg.id;
            tvReplyBanner.setText("Replying to: " + msg.getPreviewSummary() + "  (tap to cancel)");
            tvReplyBanner.setVisibility(View.VISIBLE);
            return true;
        } else if (itemId == CTX_COPY) {
            copyMessageText(msg);
            return true;
        } else if (itemId == CTX_FORWARD) {
            checkForwardRights(msg);
            return true;
        } else if (itemId == CTX_RESEND) {
            String request = TdLibManager.getInstance().resendMessage(msg, (tag, result) -> {
                JSONArray sent = result == null ? null : result.optJSONArray("messages");
                if (resumed && (sent == null || sent.optJSONObject(0) == null)) {
                    Toast.makeText(this, actionError(result, R.string.attachment_send_failed), Toast.LENGTH_SHORT).show();
                }
            });
            if (request == null) Toast.makeText(this, R.string.attachment_send_failed, Toast.LENGTH_SHORT).show();
            return true;
        } else if (itemId == CTX_POLL_RETRACT) {
            submitPollChange(msg, new int[0]);
            return true;
        } else if (itemId == CTX_POLL_CLOSE) {
            TdLibManager manager = TdLibManager.getInstance();
            String request = manager.requestMessageProperties(chatId, msg.id, (tag, result) -> {
                if (!resumed) return;
                if (result == null || !result.optBoolean("can_be_edited")) {
                    Toast.makeText(this, R.string.poll_action_failed, Toast.LENGTH_SHORT).show();
                    return;
                }
                new AlertDialog.Builder(this).setMessage(R.string.poll_close_confirm)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.poll_close, (dialog, which) -> submitPollChange(msg, null)).show();
            });
            if (request == null) Toast.makeText(this, R.string.poll_action_failed, Toast.LENGTH_SHORT).show();
            return true;
        } else if (itemId == CTX_OPEN_MEDIA) {
            onMediaClicked(msg);
            return true;
        } else if (itemId == CTX_COMMENTS) {
            onCommentsClicked(msg);
            return true;
        } else if (itemId == CTX_TRANSCRIBE) {
            transcribeVoiceMessage(msg);
            return true;
        } else if (itemId == CTX_REACT) {
            onAddReactionClicked(msg);
            return true;
        } else if (itemId == CTX_VIEW_SENDER_PROFILE && msg.senderUserId > 0L) {
            startActivity(UserProfileActivity.newIntent(this, msg.senderUserId));
            return true;
        } else if (itemId == CTX_EDIT && canCheckEdit(msg)) {
            checkEditRights(msg);
            return true;
        } else if (itemId == CTX_SAVE) {
            MediaExport.save(this, msg);
            return true;
        } else if (itemId == CTX_BURN) {
            TdLibManager manager = TdLibManager.getInstance();
            manager.burnViewOnceLocal(chatId, msg.id);
            manager.deleteMessage(chatId, msg.id);
            adapter.removeMessages(new long[]{msg.id});
            Toast.makeText(this, "Message burned", Toast.LENGTH_SHORT).show();
            return true;
        } else if (itemId == CTX_DELETE) {
            TdLibManager.getInstance().deleteMessage(chatId, msg.id);
            return true;
        }
        return super.onContextItemSelected(item);
    }

    private void clearReply(long reply) {
        if (replyToMessageId != reply) return;
        replyToMessageId = 0;
        tvReplyBanner.setVisibility(View.GONE);
    }

    @Override public void onPollOption(long messageId, int optionId) {
        MessageItem message = adapter.getMessage(messageId);
        if (message == null || message.poll == null || adapter.isPollPending(messageId)) return;
        Poll poll = TdLibManager.getInstance().getLatestPoll(message.poll);
        if (!poll.canVote()) return;
        if (!poll.multiple) {
            if (optionId >= 0) submitPollChange(message, new int[]{optionId});
            return;
        }
        int total = poll.options.size();
        String[] labels = new String[total];
        boolean[] checked = new boolean[total];
        for (int i = 0; i < total; i++) {
            Poll.Option option = poll.options.get(i);
            labels[i] = option.text;
            checked[i] = option.chosen || option.id == optionId;
        }
        AlertDialog chooser = new AlertDialog.Builder(this).setTitle(poll.question)
                .setMultiChoiceItems(labels, checked, (dialog, index, value) -> checked[index] = value)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.poll_vote, null).create();
        chooser.show();
        chooser.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int[] choices = new int[total];
            int count = 0;
            for (int i = 0; i < total; i++) if (checked[i]) choices[count++] = poll.options.get(i).id;
            if (count == 0) {
                Toast.makeText(this, R.string.poll_pick_option, Toast.LENGTH_SHORT).show();
                return;
            }
            choices = java.util.Arrays.copyOf(choices, count);
            java.util.Arrays.sort(choices);
            submitPollChange(message, choices);
            chooser.dismiss();
        });
    }

    @Override
    public void onBotButton(MessageItem msg, BotKeyboard.Button button) {
        if (msg == null || button == null || adapter.isBotActionPending(msg.id)) return;
        if (button.type == BotKeyboard.TYPE_URL) {
            openExternalLink(button.data);
            return;
        } else if (button.type == BotKeyboard.TYPE_USER) {
            if (button.userId > 0L) startActivity(UserProfileActivity.newIntent(this, button.userId));
            return;
        } else if (button.type == BotKeyboard.TYPE_COPY) {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("Telegram", button.data));
                Toast.makeText(this, R.string.message_copied, Toast.LENGTH_SHORT).show();
            }
            return;
        } else if (button.type == BotKeyboard.TYPE_WEB_APP) {
            openExternalLink(button.data);
            return;
        } else if (button.type == BotKeyboard.TYPE_CALLBACK_WITH_PASSWORD) {
            showBotPasswordPrompt(msg, button);
            return;
        } else if (button.type != BotKeyboard.TYPE_CALLBACK) {
            return;
        }
        submitBotCallback(msg, button.data, null);
    }

    private void showBotPasswordPrompt(MessageItem msg, BotKeyboard.Button button) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(button.text)
                .setMessage(R.string.bot_action_password)
                .setView(input)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, which) -> {
                    String password = input.getText().toString();
                    if (!password.isEmpty()) submitBotCallback(msg, button.data, password);
                }).create();
        dialog.show();
    }

    private void submitBotCallback(MessageItem message, String data, String password) {
        if (adapter.isBotActionPending(message.id)) return;
        String request = TdLibManager.getInstance().sendBotCallback(message.chatId, message.id, data, password,
                (tag, result) -> {
                    if (destroyed) return;
                    adapter.setBotActionPending(message.id, false);
                    if (!resumed || isFinishing()) return;
                    if (result != null && "callbackQueryAnswer".equals(result.optString("@type"))) {
                        String text = result.optString("text", "");
                        String url = result.optString("url", "");
                        if (!text.isEmpty()) {
                            if (result.optBoolean("show_alert", false)) {
                                new AlertDialog.Builder(this).setMessage(text)
                                        .setPositiveButton(android.R.string.ok, null).show();
                            } else {
                                Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
                            }
                        }
                        if (!url.isEmpty()) openExternalLink(url);
                    } else if (result != null && "error".equals(result.optString("@type"))
                            && result.optInt("code") == 502) {
                        // TDLib reports 502 when the bot doesn't answer in time; the press was still sent.
                    } else if (result == null || !"ok".equals(result.optString("@type"))) {
                        Toast.makeText(this, actionError(result, R.string.bot_action_failed), Toast.LENGTH_SHORT).show();
                    }
                });
        if (request != null) adapter.setBotActionPending(message.id, true);
        else Toast.makeText(this, R.string.bot_action_failed, Toast.LENGTH_SHORT).show();
    }

    private void openExternalLink(String url) {
        if (url == null || url.trim().isEmpty()) return;
        String target = url.trim();
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(target)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.rich_post_link_unavailable, Toast.LENGTH_SHORT).show();
        }
    }

    private void submitPollChange(MessageItem message, int[] choices) {
        if (adapter.isPollPending(message.id)) return;
        String request = TdLibManager.getInstance().changePoll(message, choices, (tag, result) -> {
            if (destroyed) return;
            adapter.setPollPending(message.id, false);
            if (resumed && (result == null || !"ok".equals(result.optString("@type")))) {
                Toast.makeText(this, actionError(result, R.string.poll_action_failed), Toast.LENGTH_SHORT).show();
            }
        });
        if (request != null) adapter.setPollPending(message.id, true);
        else Toast.makeText(this, R.string.poll_action_failed, Toast.LENGTH_SHORT).show();
    }

    private void copyMessageText(MessageItem message) {
        TdLibManager manager = TdLibManager.getInstance();
        if (manager.isExportRestricted(message)) return;
        String request = manager.requestMessageProperties(message.chatId, message.id, (tag, result) -> {
            if (!resumed || isFinishing()) return;
            if (!TdLibManager.permitsMessageAction(result, "can_be_copied") || manager.isExportRestricted(message)) {
                Toast.makeText(this, R.string.message_copy_unavailable, Toast.LENGTH_SHORT).show();
                return;
            }
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("Telegram", message.text));
                Toast.makeText(this, R.string.message_copied, Toast.LENGTH_SHORT).show();
            }
        });
        if (request == null) Toast.makeText(this, R.string.message_copy_unavailable, Toast.LENGTH_SHORT).show();
    }

    private void checkForwardRights(MessageItem message) {
        TdLibManager manager = TdLibManager.getInstance();
        if (forwardLookupTag != null || manager.isExportRestricted(message)) return;
        forwardLookupTag = manager.requestMessageProperties(message.chatId, message.id, (tag, result) -> {
            if (!tag.equals(forwardLookupTag)) return;
            forwardLookupTag = null;
            if (!resumed || isFinishing()) return;
            if (TdLibManager.permitsMessageAction(result, "can_be_forwarded") && !manager.isExportRestricted(message)) {
                showForwardTargets(message);
            } else Toast.makeText(this, R.string.message_forward_unavailable, Toast.LENGTH_SHORT).show();
        });
        if (forwardLookupTag == null) Toast.makeText(this, R.string.message_forward_unavailable, Toast.LENGTH_SHORT).show();
    }

    private void showForwardTargets(MessageItem message) {
        TdLibManager manager = TdLibManager.getInstance();
        List<ChatItem> destinations = new ArrayList<>();
        List<String> names = new ArrayList<>();
        names.add(getString(R.string.saved_messages));
        long self = manager.getMyUserId();
        for (ChatItem chat : manager.getKnownChats()) {
            if (chat.title.isEmpty() || (self > 0L && chat.peerUserId == self)) continue;
            destinations.add(chat);
            names.add(chat.title);
        }
        new AlertDialog.Builder(this).setTitle(R.string.forward_to_chat)
                .setItems(names.toArray(new String[0]), (dialog, index) -> {
                    if (index > 0) {
                        sendForward(message, destinations.get(index - 1).id);
                        return;
                    }
                    String request = manager.openSavedMessages((tag, result) -> {
                        if (!resumed || isFinishing()) return;
                        long saved = result != null && "chat".equals(result.optString("@type")) ? result.optLong("id") : 0L;
                        if (saved != 0L) sendForward(message, saved);
                        else Toast.makeText(this, R.string.saved_messages_unavailable, Toast.LENGTH_SHORT).show();
                    });
                    if (request == null) Toast.makeText(this, R.string.saved_messages_unavailable, Toast.LENGTH_SHORT).show();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private void sendForward(MessageItem message, long chat) {
        String request = TdLibManager.getInstance().forwardMessage(message, chat, (tag, result) -> {
            if (!resumed || isFinishing()) return;
            JSONArray messages = result == null ? null : result.optJSONArray("messages");
            if (messages != null && messages.optJSONObject(0) != null) {
                Toast.makeText(this, R.string.message_forwarded, Toast.LENGTH_SHORT).show();
            } else Toast.makeText(this, actionError(result, R.string.message_forward_unavailable), Toast.LENGTH_SHORT).show();
        });
        if (request == null) Toast.makeText(this, R.string.message_forward_unavailable, Toast.LENGTH_SHORT).show();
    }

    private boolean canCheckEdit(MessageItem message) {
        if (message == null || message.id <= 0L || message.isSending || message.sendFailed
                || (!message.isTextMessage && !message.hasEditableCaption())) return false;
        ChatItem chat = TdLibManager.getInstance().getChat(chatId);
        return message.isOutgoing || (chat != null && chat.isChannel);
    }

    private void checkEditRights(MessageItem message) {
        if (editLookupTag != null) return;
        editLookupTag = TdLibManager.getInstance().requestMessageProperties(chatId, message.id, (tag, result) -> {
            if (!tag.equals(editLookupTag)) return;
            editLookupTag = null;
            if (!resumed || isFinishing()) return;
            if (result == null || !"messageProperties".equals(result.optString("@type")) || !result.optBoolean("can_be_edited")) {
                Toast.makeText(this, actionError(result, R.string.message_edit_denied), Toast.LENGTH_SHORT).show();
                return;
            }
            MessageItem current = adapter.getItem(adapter.findPositionById(message.id));
            if (canCheckEdit(current)) showMessageEditor(current);
        });
        if (editLookupTag == null) Toast.makeText(this, R.string.message_edit_denied, Toast.LENGTH_SHORT).show();
    }

    private void showMessageEditor(MessageItem message) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setGravity(Gravity.TOP);
        input.setMinLines(3);
        input.setMaxLines(8);
        input.setText(TextFormatHelper.prepareEditorText(this, message.text, message.entitiesJson));
        input.setSelection(input.length());
        AlertDialog editor = new AlertDialog.Builder(this).setTitle(message.isTextMessage ? R.string.message_edit : R.string.caption_edit)
                .setView(input).setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok, null).create();
        editor.show();
        Button save = editor.getButton(DialogInterface.BUTTON_POSITIVE);
        save.setOnClickListener(v -> {
            if (message.text.equals(input.getText().toString())) {
                editor.dismiss();
                return;
            }
            TextFormatHelper.FormattedPayload edit = TextFormatHelper.readEditorText(input.getText(), message.entitiesJson != null);
            if (message.isTextMessage && edit.text.trim().isEmpty()) {
                input.setError(getString(R.string.message_edit_empty));
                return;
            }
            String started = TdLibManager.getInstance().editMessage(message, edit, (tag, result) -> {
                if (destroyed || !editor.isShowing() || isFinishing()) return;
                if (result != null && "message".equals(result.optString("@type"))) editor.dismiss();
                else {
                    save.setEnabled(true);
                    input.setEnabled(true);
                    input.setError(actionError(result, R.string.message_edit_failed));
                }
            });
            if (started != null) {
                save.setEnabled(false);
                input.setEnabled(false);
            } else input.setError(getString(R.string.message_edit_failed));
        });
    }

    @Override
    public void onMediaClicked(MessageItem msg) {
        if (msg == null) return;
        if (msg.isRichPost) {
            startActivity(RichPostActivity.forPost(this, msg));
            return;
        }
        if (msg.isViewOnce || msg.isExpired) {
            TdLibManager manager = TdLibManager.getInstance();
            if (msg.fullMediaPath == null || !new File(msg.fullMediaPath).isFile()) {
                String preserved = manager.getPreservedViewOncePath(msg.chatId, msg.id);
                if (preserved != null) msg.fullMediaPath = preserved;
            }
            if (msg.mediaType == MessageItem.MEDIA_PHOTO && (msg.mediaPhotoPath == null || !new File(msg.mediaPhotoPath).isFile())
                    && msg.fullMediaPath != null && new File(msg.fullMediaPath).isFile()) {
                msg.mediaPhotoPath = msg.fullMediaPath;
            }
        }
        if (msg.mediaType == MessageItem.MEDIA_AUDIO || msg.mediaType == MessageItem.MEDIA_VOICE) {
            startActivity(MusicPlayerActivity.forSong(this, msg));
            return;
        }
        List<MessageItem> album = adapter.getAlbumForMessage(msg);
        if (album != null) {
            int index = album.indexOf(msg);
            if (index < 0) index = 0;
            startActivity(MediaViewerActivity.forAlbum(this, album, index));
            return;
        }
        startActivity(MediaViewerActivity.forMedia(this, msg));
    }

    @Override
    public void onReplyQuoteClicked(long targetMsgId) {
        if (targetMsgId <= 0) return;
        int pos = adapter.findPositionById(targetMsgId);
        if (pos >= 0) {
            jumpAndHighlightPosition(pos, targetMsgId);
        } else if (adapter.getCount() > 0 && !olderHistoryEnded) {
            pendingJumpMessageId = targetMsgId;
            pendingJumpPages = 0;
            loadOlder(OLDER_HISTORY_BATCH);
        }
    }

    private void jumpAndHighlightPosition(int pos, final long msgId) {
        lvMessages.setSelection(pos);
        adapter.setHighlightedMessageId(msgId);
        lvMessages.postDelayed(new Runnable() {
            @Override
            public void run() {
                adapter.setHighlightedMessageId(0L);
            }
        }, 1100L);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK) return;
        if (requestCode == REQ_RECORD_MESSAGE) {
            refreshAfterRecording = true;
            replyToMessageId = 0L;
            tvReplyBanner.setVisibility(View.GONE);
            return;
        }
        if (data == null) return;
        if (requestCode == REQ_STICKER) {
            acceptSticker(data);
            return;
        }
        if (requestCode == REQ_PICK_MULTI_PHOTO) {
            ArrayList<String> selected = data.getStringArrayListExtra(ImagePickerActivity.EXTRA_PATHS);
            if (selected != null && !selected.isEmpty()) preparePhotoAlbum(selected);
            return;
        }
        Uri uri = data.getData();
        ClipData selection = data.getClipData();
        if (uri == null && selection != null && selection.getItemCount() > 0) {
            uri = selection.getItemAt(0).getUri();
        }
        if (uri == null) return;
        switch (requestCode) {
            case REQ_PICK_PHOTO:
                prepareAttachment(uri, MessageItem.MEDIA_PHOTO, ".jpg");
                break;
            case REQ_PICK_VIDEO:
                prepareAttachment(uri, MessageItem.MEDIA_VIDEO, ".mp4");
                break;
            case REQ_PICK_SONG:
                prepareAttachment(uri, MessageItem.MEDIA_AUDIO, ".mp3");
                break;
            case REQ_PICK_FILE:
                prepareAttachment(uri, MessageItem.MEDIA_DOCUMENT, ".bin");
                break;
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        MediaExport.onPermissionResult(this, request, results);
    }

    private void acceptSticker(Intent data) {
        long customEmoji = data.getLongExtra(StickerPickerActivity.EMOJI_ID, 0L);
        String glyph = data.getStringExtra(StickerPickerActivity.FALLBACK);
        if (customEmoji != 0L) {
            int end = TextFormatHelper.insertCustomEmoji(etMessage.getText(), etMessage.getSelectionStart(),
                    etMessage.getSelectionEnd(), customEmoji, glyph);
            etMessage.setSelection(end);
            return;
        }
        int id = data.getIntExtra(StickerPickerActivity.FILE_ID, 0);
        int width = data.getIntExtra(StickerPickerActivity.WIDTH, 0);
        int height = data.getIntExtra(StickerPickerActivity.HEIGHT, 0);
        boolean sent = commentsMode
                ? TdLibManager.getInstance().sendStickerInThread(chatId, commentsThreadId, id, width, height, glyph, replyToMessageId)
                : TdLibManager.getInstance().sendSticker(chatId, id, width, height, glyph, replyToMessageId, activeTopicId);
        if (sent) {
            replyToMessageId = 0L;
            tvReplyBanner.setVisibility(View.GONE);
        } else Toast.makeText(this, R.string.chat_send_unavailable, Toast.LENGTH_SHORT).show();
    }

    private void prepareAttachment(Uri uri, int mediaType, String extension) {
        String draft = etMessage.getText().toString();
        long replyId = replyToMessageId;
        int topicId = activeTopicId;
        long threadId = commentsMode ? commentsThreadId : 0L;
        long targetChatId = chatId;
        Context context = getApplicationContext();
        preparingAttachment = true;
        refreshSendControls();
        invalidateOptionsMenu();
        new Thread(() -> {
            AttachmentFile attachment = null;
            int error = 0;
            try {
                attachment = AttachmentFile.open(context, uri, extension);
                TdLibManager manager = TdLibManager.getInstance();
                if (mediaType == MessageItem.MEDIA_AUDIO) {
                    AudioInfo info = AudioInfo.read(attachment.file);
                    if (info == null) error = R.string.song_unreadable;
                    else {
                        boolean sent = threadId > 0L
                                ? manager.sendAudioMessageInThread(targetChatId, threadId, attachment.file, info,
                                        draft.trim(), replyId)
                                : manager.sendAudioMessage(targetChatId, attachment.file, info, draft.trim(), replyId, topicId);
                        if (!sent) error = R.string.attachment_send_failed;
                    }
                } else {
                    boolean sent = threadId > 0L
                            ? manager.sendMediaMessageInThread(targetChatId, threadId, mediaType, attachment.file,
                                    draft.trim(), replyId)
                            : manager.sendMediaMessage(targetChatId, mediaType, attachment.file, draft.trim(), replyId, topicId);
                    if (!sent) error = R.string.attachment_send_failed;
                }
            } catch (IOException | RuntimeException e) {
                error = R.string.attachment_unreadable;
            }
            if (error != 0 && attachment != null) attachment.discard();
            int result = error;
            runOnUiThread(() -> {
                if (result != 0) Toast.makeText(context, result, Toast.LENGTH_SHORT).show();
                if (destroyed || isFinishing()) return;
                preparingAttachment = false;
                refreshSendControls();
                invalidateOptionsMenu();
                if (result != 0) return;
                if (draft.contentEquals(etMessage.getText())) {
                    etMessage.setText("");
                }
                if (replyId == replyToMessageId) {
                    replyToMessageId = 0;
                    tvReplyBanner.setVisibility(View.GONE);
                }
            });
        }, "PrepareAttachment").start();
    }

    private void preparePhotoAlbum(List<String> selectedPaths) {
        String draft = etMessage.getText().toString();
        long replyId = replyToMessageId;
        int topicId = activeTopicId;
        long threadId = commentsMode ? commentsThreadId : 0L;
        long targetChatId = chatId;
        Context context = getApplicationContext();
        preparingAttachment = true;
        refreshSendControls();
        invalidateOptionsMenu();
        new Thread(() -> {
            List<AttachmentFile> staged = new ArrayList<>();
            boolean started = false;
            int error = 0;
            try {
                List<File> files = new ArrayList<>();
                for (String path : selectedPaths) {
                    File source = new File(path);
                    if (!source.isFile() || !source.canRead() || source.length() <= 0) continue;
                    AttachmentFile attachment = AttachmentFile.open(context, Uri.fromFile(source), ".jpg");
                    staged.add(attachment);
                    files.add(attachment.file);
                    if (files.size() >= 10) break;
                }
                if (files.isEmpty()) {
                    error = R.string.attachment_unreadable;
                } else {
                    TdLibManager manager = TdLibManager.getInstance();
                    String request;
                    if (files.size() == 1) {
                        boolean sent = threadId > 0L
                                ? manager.sendMediaMessageInThread(targetChatId, threadId, MessageItem.MEDIA_PHOTO,
                                        files.get(0), draft.trim(), replyId)
                                : manager.sendMediaMessage(targetChatId, MessageItem.MEDIA_PHOTO, files.get(0),
                                        draft.trim(), replyId, topicId);
                        request = sent ? "ok" : null;
                    } else {
                        TdLibManager.ActionReply albumReply = (tag, result) -> {
                            if (destroyed || isFinishing()) return;
                            if (result != null && "error".equals(result.optString("@type"))) {
                                Toast.makeText(ChatActivity.this,
                                        actionError(result, R.string.attachment_send_failed),
                                        Toast.LENGTH_SHORT).show();
                            }
                        };
                        request = threadId > 0L
                                ? manager.sendMediaAlbumInThread(targetChatId, threadId, files, draft.trim(), replyId, albumReply)
                                : manager.sendMediaAlbum(targetChatId, files, draft.trim(), replyId, topicId, albumReply);
                    }
                    if (request == null) error = R.string.attachment_send_failed;
                    else started = true;
                }
            } catch (IOException | RuntimeException e) {
                error = R.string.attachment_unreadable;
            }
            if (!started) {
                for (AttachmentFile attachment : staged) attachment.discard();
            }
            final int result = error;
            runOnUiThread(() -> {
                if (result != 0) Toast.makeText(context, result, Toast.LENGTH_SHORT).show();
                if (destroyed || isFinishing()) return;
                preparingAttachment = false;
                refreshSendControls();
                invalidateOptionsMenu();
                if (result != 0) return;
                if (draft.contentEquals(etMessage.getText())) etMessage.setText("");
                if (replyId == replyToMessageId) {
                    replyToMessageId = 0;
                    tvReplyBanner.setVisibility(View.GONE);
                }
            });
        }, "PreparePhotoAlbum").start();
    }

    @Override public void onAuthorizationStateChanged(String stateType, String extraHint) {}
    @Override public void onConnectionStateChanged(String stateText) {}
    @Override public void onChatsUpdated() {
        if (commentsMode) {
            updateChatHeader();
            refreshSendControls();
            invalidateOptionsMenu();
            return;
        }
        ChatItem chat = TdLibManager.getInstance().getChat(chatId);
        if (chat != null && chat.isForum && !showingTopics && activeTopicId == 0 && adapter.getCount() == 0) {
            showTopicList(false);
        }
        updateChatHeader();
        renderReplyKeyboard();
        refreshSendControls();
        invalidateOptionsMenu();
    }
    @Override public void onCustomEmojiUpdated() { adapter.refreshCustomEmoji(); }
    @Override public void onPollUpdated(Poll poll) { adapter.onPollUpdated(poll.id); }
    @Override public void onUserStatusUpdated(long userId) {
        ChatItem chat = TdLibManager.getInstance().getChat(chatId);
        if (chat != null && chat.peerUserId == userId) updateChatHeader();
    }
    @Override public void onChatActionUpdated(long updatedChatId) {
        if (updatedChatId == chatId) updateChatHeader();
    }
    @Override public void onReplyKeyboardUpdated(long updatedChatId) {
        if (updatedChatId == chatId) renderReplyKeyboard();
    }
    @Override public void onMessagesRead(long updatedChatId, long lastReadOutboxMessageId) {
        if (updatedChatId == chatId) adapter.markReadUpTo(lastReadOutboxMessageId);
    }

    @Override
    public void onForumTopicsUpdated(long updatedChatId) {
        if (updatedChatId != chatId || destroyed) return;
        topicAdapter.setTopics(TdLibManager.getInstance().getCachedForumTopics(chatId));
    }

    @Override
    public void onMessageEdited(MessageItem message) {
        if (message.chatId == chatId) adapter.replaceEditedMessage(message);
    }

    @Override
    public void onNewMessage(MessageItem message) {
        if (message == null) return;
        if (commentsMode) {
            if (message.chatId != chatId) return;
            boolean belongs = message.messageThreadId == commentsThreadId
                    || message.replyToMessageId == commentsThreadId || message.isOutgoing;
            if (!belongs) return;
            if (adapter.findPositionById(message.id) >= 0) {
                adapter.replaceEditedMessage(message);
                return;
            }
            boolean atBottom = lvMessages.getLastVisiblePosition() >= adapter.getCount() - 2;
            adapter.appendMessage(message);
            if (!message.isOutgoing) {
                commentsCount++;
                updateChatHeader();
            }
            if (atBottom) {
                lvMessages.setSelection(adapter.getCount() - 1);
                if (!message.isOutgoing) TdLibManager.getInstance().markMessagesRead(chatId, message.id);
            }
            return;
        }
        if (message.chatId == chatId) {
            if (message.forumTopicId > 0) {
                if (showingTopics) {
                    TdLibManager.getInstance().requestForumTopics(chatId, true);
                    return;
                }
                if (message.forumTopicId != activeTopicId) return;
            } else if (activeTopicId > 0) {
                return;
            }
            if (showingTopics) return;
            if (showingOlderWindow && adapter.findPositionById(message.id) < 0) return;
            boolean atBottom = lvMessages.getLastVisiblePosition() >= adapter.getCount() - 2;
            adapter.appendMessage(message);
            if (atBottom && !showingOlderWindow) {
                lvMessages.setSelection(adapter.getCount() - 1);
                if (!message.isOutgoing) TdLibManager.getInstance().markMessagesRead(chatId, message.id);
            }
        }
    }

    @Override public void onHistoryLoaded(long loadedChatId, List<MessageItem> messages) {}

    @Override
    public void onTopicHistoryPage(long loadedChatId, int topicId, long cursor, List<MessageItem> messages) {
        if (loadedChatId != chatId || topicId != activeTopicId || topicHistoryCursor != cursor) return;
        if (cursor == 0L) {
            topicHistoryEnded = messages.isEmpty();
            adapter.setMessages(messages);
            if (!messages.isEmpty()) {
                lvMessages.setSelection(adapter.getCount() - 1);
                TdLibManager.getInstance().markMessagesRead(chatId, messages.get(messages.size() - 1).id);
            }
        } else {
            MessageItem anchor = adapter.getItem(lvMessages.getFirstVisiblePosition());
            View child = lvMessages.getChildAt(0);
            int offset = child == null ? 0 : child.getTop() - lvMessages.getPaddingTop();
            adapter.prependMessages(messages);
            MessageItem oldest = adapter.getItem(0);
            topicHistoryEnded = oldest == null || oldest.id == cursor || messages.isEmpty();
            // Keep the scroll position while older messages prepend; load in larger batches for S4/S800 devices.
            if (anchor != null) {
                int newPosition = adapter.findPositionById(anchor.id);
                if (newPosition >= 0) lvMessages.setSelectionFromTop(newPosition, offset);
            }
        }
        topicHistoryCursor = -1L;
        if (cursor != 0L && lvMessages.getFirstVisiblePosition() <= HISTORY_PREFETCH_DISTANCE && !topicHistoryEnded) {
            loadOlder(OLDER_HISTORY_BATCH);
        }
    }

    @Override
    public void onTopicHistoryLoadFailed(long loadedChatId, int topicId, long cursor) {
        if (loadedChatId != chatId || topicId != activeTopicId) return;
        topicHistoryCursor = -1L;
        Toast.makeText(this, R.string.history_load_failed, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onHistoryPage(long loadedChatId, long cursor, List<MessageItem> messages) {
        if (loadedChatId != chatId || historyCursor != cursor) return;
        if (showingTopics) return;
        if (cursor > 0L && cursor == focusMessageId) {
            focusMessageId = 0L;
            historyCursor = -1L;
            showingOlderWindow = true;
            olderHistoryEnded = messages.isEmpty();
            adapter.setMessages(messages);
            int position = adapter.findPositionById(cursor);
            if (position >= 0) jumpAndHighlightPosition(position, cursor);
            else {
                Toast.makeText(this, R.string.search_message_unavailable, Toast.LENGTH_SHORT).show();
                if (messages.isEmpty()) loadLatest();
            }
            return;
        }
        if (cursor == 0) {
            showingOlderWindow = false;
            olderHistoryEnded = messages.isEmpty();
            adapter.setMessages(messages);
            if (!messages.isEmpty()) {
                lvMessages.setSelection(adapter.getCount() - 1);
                TdLibManager.getInstance().markMessagesRead(chatId, messages.get(messages.size() - 1).id);
            }
        } else {
            MessageItem anchor = adapter.getItem(lvMessages.getFirstVisiblePosition());
            View child = lvMessages.getChildAt(0);
            int offset = child == null ? 0 : child.getTop() - lvMessages.getPaddingTop();
            showingOlderWindow |= adapter.prependMessages(messages);
            MessageItem oldest = adapter.getItem(0);
            olderHistoryEnded = oldest == null || oldest.id == cursor || messages.isEmpty();
            if (anchor != null && pendingJumpMessageId == 0L) {
                int newPosition = adapter.findPositionById(anchor.id);
                if (newPosition >= 0) lvMessages.setSelectionFromTop(newPosition, offset);
            }
        }
        historyCursor = -1L;
        if (cursor == 0 && messages.size() > 0 && messages.size() < 10) loadOlder(OLDER_HISTORY_BATCH);
        if (pendingJumpMessageId == 0 && lvMessages.getFirstVisiblePosition() <= HISTORY_PREFETCH_DISTANCE
                && !olderHistoryEnded) {
            loadOlder(OLDER_HISTORY_BATCH);
        }
        if (pendingJumpMessageId > 0L) {
            int foundPos = adapter.findPositionById(pendingJumpMessageId);
            if (foundPos >= 0) {
                long target = pendingJumpMessageId;
                pendingJumpMessageId = 0L;
                jumpAndHighlightPosition(foundPos, target);
            } else if (!olderHistoryEnded && pendingJumpPages < 8) {
                pendingJumpPages++;
                loadOlder(OLDER_HISTORY_BATCH);
            } else {
                pendingJumpMessageId = 0L;
                Toast.makeText(this, "Original message not in recent history", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    public void onFileDownloaded(int fileId, String localPath) {
        boolean changed = false;
        for (int i = lvMessages.getFirstVisiblePosition(); i <= lvMessages.getLastVisiblePosition(); i++) {
            MessageItem item = adapter.getItem(i);
            if (item == null) continue;
            List<MessageItem> album = adapter.getAlbumForMessage(item);
            List<MessageItem> candidates = album != null ? album : java.util.Collections.singletonList(item);
            for (MessageItem entry : candidates) {
                if (entry.mediaFileId == fileId && !localPath.equals(entry.mediaPhotoPath)) {
                    entry.mediaPhotoPath = localPath;
                    changed = true;
                }
                if (entry.fullMediaFileId == fileId && !localPath.equals(entry.fullMediaPath)) {
                    entry.fullMediaPath = localPath;
                    changed = true;
                }
                if (entry.isViewOnce || entry.isExpired) {
                    String preserved = TdLibManager.getInstance().getPreservedViewOncePath(entry.chatId, entry.id);
                    if (preserved != null && !preserved.equals(entry.fullMediaPath)) {
                        entry.fullMediaPath = preserved;
                        changed = true;
                    }
                }
            }
        }
        ChatItem chat = TdLibManager.getInstance().getChat(chatId);
        if (chat != null && chat.smallAvatarId == fileId) updateChatHeader();
        if (changed) adapter.notifyDataSetChanged();
    }

    @Override
    public void onFileDownloadProgress(int fileId, int downloadedSize, int expectedSize) {}

    @Override
    public void onMessageFetched(MessageItem message) {
        if (message != null && message.chatId == chatId) {
            adapter.showReplyPreview(message);
        }
    }

    @Override
    public void onMessagesDeleted(long deletedChatId, long[] messageIds) {
        if (deletedChatId == chatId) {
            adapter.removeMessages(messageIds);
            if (commentsMode) return;
            ChatItem chat = TdLibManager.getInstance().getChat(chatId);
            if (chat != null && chat.isForum && showingTopics) TdLibManager.getInstance().requestForumTopics(chatId, true);
        }
    }

    @Override
    public void onError(int code, String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    @Override public void onHistoryLoadFailed(long loadedChatId, long cursor) {
        if (loadedChatId != chatId || historyCursor != cursor) return;
        if (cursor > 0L && cursor == focusMessageId) {
            Toast.makeText(this, R.string.search_message_unavailable, Toast.LENGTH_SHORT).show();
            loadLatest();
            return;
        }
        historyCursor = -1L;
        pendingJumpMessageId = 0L;
        Toast.makeText(this, R.string.history_load_failed, Toast.LENGTH_SHORT).show();
    }
}
