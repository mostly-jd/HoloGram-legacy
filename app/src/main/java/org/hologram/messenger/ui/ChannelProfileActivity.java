package org.hologram.messenger.ui;

import android.app.ActionBar;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.hologram.messenger.R;
import org.hologram.messenger.model.ChatItem;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.tdlib.UpdateListener;
import org.hologram.messenger.util.BitmapMemoryCache;
import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Overview/profile for a channel (or supergroup): avatar, username, description, members, links and recent posts. */
public class ChannelProfileActivity extends Activity implements UpdateListener {
    public static final String EXTRA_CHAT_ID = "chat_id";
    private long chatId;
    private ChatItem chat;
    private long supergroupId;
    private String username = "";
    private String description = "";
    private String inviteLink = "";
    private int memberCount = 0;
    private long linkedChatId = 0L;
    private int avatarFileId = 0;
    private boolean isAdmin, isCreator, isMember, discussionJoined;
    private boolean canManageChat, canChangeInfo, canPinMessages, canInviteUsers, canRestrictMembers;
    private boolean canPostMessages, canEditMessages, canDeleteMessages, canPromoteMembers;
    private boolean canHideMembers, canToggleAntiSpam;
    private String discussionTitle = "";
    private static final int MENU_SEARCH = 1;
    private static final int MENU_MANAGE = 2;

    private TextView titleView;
    private TextView usernameView;
    private TextView membersView;
    private TextView descriptionView;
    private TextView discussionButton;
    private TextView managementButton;
    private Button muteButton;
    private Button shareButton;
    private ImageView avatar;
    private TextView initials;
    private LinearLayout postsContainer;
    private final List<MessageItem> posts = new ArrayList<>();

    public static Intent intent(android.content.Context context, long chatId) {
        return new Intent(context, ChannelProfileActivity.class).putExtra(EXTRA_CHAT_ID, chatId);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.applyTheme(this);
        super.onCreate(savedInstanceState);
        chatId = getIntent().getLongExtra(EXTRA_CHAT_ID, 0L);
        chat = TdLibManager.getInstance().getChat(chatId);
        if (chat == null) {
            Toast.makeText(this, "Chat not found", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        supergroupId = chat.supergroupId;
        ActionBar ab = getActionBar();
        if (ab != null) {
            ab.setDisplayHomeAsUpEnabled(true);
            ab.setTitle(chat.isChannel ? "Channel info" : "Chat info");
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(ThemeManager.getContentBackgroundColor(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = HoloViews.dp(this, 16);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int avatarSize = HoloViews.dp(this, 74);
        FrameLayout avatarBox = new FrameLayout(this);
        avatarBox.setBackground(HoloViews.shape(this, ThemeManager.getAvatarColor(this, chatId), 3, 0));
        initials = new TextView(this);
        initials.setGravity(Gravity.CENTER);
        initials.setTextSize(28);
        initials.setTextColor(0xffffffff);
        String title = chat.title == null ? "" : chat.title;
        initials.setText(title.isEmpty() ? "?" : title.substring(0, title.offsetByCodePoints(0, 1)).toUpperCase(Locale.getDefault()));
        avatarBox.addView(initials, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        avatar = new ImageView(this);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatarBox.addView(avatar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        header.addView(avatarBox, new LinearLayout.LayoutParams(avatarSize, avatarSize));

        LinearLayout headerTexts = new LinearLayout(this);
        headerTexts.setOrientation(LinearLayout.VERTICAL);
        titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextSize(22);
        titleView.setTextColor(ThemeManager.getPrimaryTextColor(this));
        titleView.setTypeface(null, android.graphics.Typeface.BOLD);
        headerTexts.addView(titleView);
        usernameView = new TextView(this);
        usernameView.setTextSize(14);
        usernameView.setTextColor(ThemeManager.getAccentColor(this));
        headerTexts.addView(usernameView);
        membersView = new TextView(this);
        membersView.setTextSize(13);
        membersView.setTextColor(ThemeManager.getSecondaryTextColor(this));
        headerTexts.addView(membersView);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textLp.leftMargin = HoloViews.dp(this, 14);
        header.addView(headerTexts, textLp);
        root.addView(header);

        // Actions
        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setPadding(0, HoloViews.dp(this, 8), 0, 0);
        muteButton = new Button(this);
        muteButton.setTextColor(ThemeManager.getAccentColor(this));
        muteButton.setOnClickListener(v -> toggleMute());
        actionRow.addView(muteButton, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        shareButton = new Button(this);
        shareButton.setText("Share");
        shareButton.setTextColor(ThemeManager.getAccentColor(this));
        shareButton.setOnClickListener(v -> shareChannel());
        actionRow.addView(shareButton, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(actionRow);

        // Description
        root.addView(sectionTitle("ABOUT"));
        descriptionView = new TextView(this);
        descriptionView.setTextSize(15);
        descriptionView.setTextColor(ThemeManager.getPrimaryTextColor(this));
        descriptionView.setText("Loading channel details...");
        root.addView(descriptionView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        discussionButton = new TextView(this);
        discussionButton.setTextSize(15);
        discussionButton.setTextColor(ThemeManager.getAccentColor(this));
        discussionButton.setPadding(0, HoloViews.dp(this, 10), 0, HoloViews.dp(this, 10));
        HoloViews.selectable(discussionButton);
        discussionButton.setVisibility(View.GONE);
        discussionButton.setOnClickListener(v -> onDiscussionClicked());
        root.addView(discussionButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        managementButton = new TextView(this);
        managementButton.setText("Channel management ›");
        managementButton.setTextSize(15);
        managementButton.setTextColor(ThemeManager.getAccentColor(this));
        managementButton.setPadding(0, 0, 0, HoloViews.dp(this, 10));
        HoloViews.selectable(managementButton);
        managementButton.setVisibility(View.GONE);
        managementButton.setOnClickListener(v ->
                startActivity(ChannelManagementActivity.intent(this, chatId, supergroupId)));
        root.addView(managementButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(sectionTitle("RECENT POSTS"));
        postsContainer = new LinearLayout(this);
        postsContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(postsContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(scroll);
        updateHeader();
        loadAvatar();
        loadDetails();
        loadPosts();
    }

    private TextView sectionTitle(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(13);
        view.setTypeface(null, android.graphics.Typeface.BOLD);
        view.setTextColor(ThemeManager.getAccentColor(this));
        view.setPadding(0, HoloViews.dp(this, 16), 0, HoloViews.dp(this, 4));
        return view;
    }

    private void updateHeader() {
        String title = chat.title == null ? "" : chat.title;
        titleView.setText(title);
        usernameView.setText(username.isEmpty() ? "" : "@" + username);
        usernameView.setVisibility(username.isEmpty() ? View.GONE : View.VISIBLE);
        String members = memberCount > 0
                ? (chat.isChannel ? String.format(Locale.US, "%,d subscribers", memberCount)
                : String.format(Locale.US, "%,d members", memberCount))
                : "";
        membersView.setText(members);
        membersView.setVisibility(members.isEmpty() ? View.GONE : View.VISIBLE);
        boolean muted = TdLibManager.getInstance().isChatMuted(chat);
        muteButton.setText(muted ? "Unmute" : "Mute");
        descriptionView.setText(description == null || description.trim().isEmpty()
                ? "No description." : description);
        discussionButton.setVisibility(linkedChatId > 0L ? View.VISIBLE : View.GONE);
        if (linkedChatId > 0L) {
            discussionButton.setText(discussionJoined ? "Open discussion group ›" : "Join discussion group ›");
        }
        managementButton.setVisibility(isAdmin || isCreator ? View.VISIBLE : View.GONE);
        invalidateOptionsMenu();
    }

    private void onDiscussionClicked() {
        if (linkedChatId == 0L) return;
        if (discussionJoined) {
            openDiscussion();
            return;
        }
        try {
            TdLibManager.getInstance().requestAction(new JSONObject().put("@type", "joinChat")
                    .put("chat_id", linkedChatId), (tag, result) -> {
                if (isFinishing() || result == null) return;
                String type = result.optString("@type");
                if ("chatJoinResultSuccess".equals(type)) {
                    discussionJoined = true;
                    Toast.makeText(this, "Joined discussion group.", Toast.LENGTH_SHORT).show();
                    TdLibManager.getInstance().fetchChat(linkedChatId);
                    updateHeader();
                    openDiscussion();
                } else if ("chatJoinResultRequestSent".equals(type)) {
                    Toast.makeText(this, "Join request sent.", Toast.LENGTH_SHORT).show();
                } else if ("error".equals(type)) {
                    Toast.makeText(this, result.optString("message", "Could not join discussion group."),
                            Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "Could not join discussion group automatically.", Toast.LENGTH_SHORT).show();
                }
            });
        } catch (Exception e) {
            Toast.makeText(this, "Could not join discussion group.", Toast.LENGTH_SHORT).show();
        }
    }

    private void openDiscussion() {
        if (linkedChatId == 0L) return;
        String name = discussionTitle.isEmpty() ? "Discussion" : discussionTitle;
        startActivity(new Intent(this, ChatActivity.class)
                .putExtra(ChatActivity.EXTRA_CHAT_ID, linkedChatId)
                .putExtra(ChatActivity.EXTRA_CHAT_TITLE, name));
    }

    @Override
    public boolean onCreateOptionsMenu(android.view.Menu menu) {
        menu.add(0, MENU_SEARCH, 0, "Search in channel")
                .setIcon(android.R.drawable.ic_menu_search)
                .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_NEVER);
        if (isAdmin || isCreator) {
            menu.add(0, MENU_MANAGE, 1, "Channel management")
                    .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_NEVER);
        }
        return true;
    }

    private void loadAvatar() {
        String path = chat.smallAvatarPath;
        avatarFileId = chat.smallAvatarId;
        if (path == null && avatarFileId > 0) {
            path = TdLibManager.getInstance().getCompletedFilePath(avatarFileId);
            if (path == null) TdLibManager.getInstance().downloadFile(avatarFileId, 8);
        }
        if (path != null && !path.isEmpty()) {
            BitmapMemoryCache.AsyncLoader.load(avatar, path, 192, 192,
                    new BitmapMemoryCache.AsyncLoader.Callback() {
                        @Override public void onLoaded(Bitmap bitmap) {
                            if (bitmap != null) {
                                avatar.setVisibility(View.VISIBLE);
                                initials.setVisibility(View.GONE);
                            }
                        }
                    });
        }
    }

    private void loadDetails() {
        if (supergroupId == 0L) {
            descriptionView.setText(description = "No description.");
            return;
        }
        TdLibManager manager = TdLibManager.getInstance();
        try {
            manager.requestAction(new JSONObject().put("@type", "getSupergroup")
                    .put("supergroup_id", supergroupId), (tag, result) -> {
                if (isFinishing() || result == null) return;
                username = parseUsername(result.optJSONObject("usernames"));
                memberCount = Math.max(memberCount, result.optInt("member_count", 0));
                parseMembership(result.optJSONObject("status"));
                updateHeader();
            });
            manager.requestAction(new JSONObject().put("@type", "getSupergroupFullInfo")
                    .put("supergroup_id", supergroupId), (tag, result) -> {
                if (isFinishing() || result == null) return;
                description = result.optString("description", "");
                memberCount = Math.max(memberCount, result.optInt("member_count", 0));
                linkedChatId = result.optLong("linked_chat_id", 0L);
                canHideMembers = result.optBoolean("can_hide_members", false);
                canToggleAntiSpam = result.optBoolean("can_toggle_aggressive_anti_spam", false);
                JSONObject link = result.optJSONObject("invite_link");
                if (link != null) inviteLink = link.optString("invite_link", "");
                updateHeader();
                if (linkedChatId > 0L) checkDiscussionMembership(linkedChatId);
            });
        } catch (Exception ignored) {}
    }

    private void parseMembership(JSONObject status) {
        isAdmin = isCreator = isMember = false;
        if (status == null) return;
        String type = status.optString("@type", "");
        isCreator = "chatMemberStatusCreator".equals(type);
        isAdmin = isCreator || "chatMemberStatusAdministrator".equals(type);
        isMember = isCreator || "chatMemberStatusMember".equals(type)
                || "chatMemberStatusAdministrator".equals(type)
                || ("chatMemberStatusRestricted".equals(type) && status.optBoolean("is_member", false));
        if (isAdmin) {
            JSONObject rights = isCreator ? null : status.optJSONObject("rights");
            canManageChat = isCreator || (rights != null && rights.optBoolean("can_manage_chat", false));
            canChangeInfo = isCreator || (rights != null && rights.optBoolean("can_change_info", false));
            canPinMessages = isCreator || (rights != null && rights.optBoolean("can_pin_messages", false));
            canInviteUsers = isCreator || (rights != null && rights.optBoolean("can_invite_users", false));
            canRestrictMembers = isCreator || (rights != null && rights.optBoolean("can_restrict_members", false));
            canPostMessages = isCreator || (rights != null && rights.optBoolean("can_post_messages", false));
            canEditMessages = isCreator || (rights != null && rights.optBoolean("can_edit_messages", false));
            canDeleteMessages = isCreator || (rights != null && rights.optBoolean("can_delete_messages", false));
            canPromoteMembers = isCreator || (rights != null && rights.optBoolean("can_promote_members", false));
        }
    }

    private void checkDiscussionMembership(long discussionChatId) {
        TdLibManager manager = TdLibManager.getInstance();
        try {
            manager.requestAction(new JSONObject().put("@type", "getChat")
                    .put("chat_id", discussionChatId), (tag, result) -> {
                if (isFinishing() || result == null) return;
                discussionTitle = result.optString("title", "Discussion");
                JSONObject type = result.optJSONObject("type");
                long sgId = type == null ? 0L : type.optLong("supergroup_id", 0L);
                if (sgId == 0L) {
                    discussionJoined = true;
                    updateHeader();
                    return;
                }
                try {
                    manager.requestAction(new JSONObject().put("@type", "getSupergroup")
                            .put("supergroup_id", sgId), (tag2, info) -> {
                        if (isFinishing()) return;
                        if (info == null) {
                            discussionJoined = false;
                        } else {
                            JSONObject status = info.optJSONObject("status");
                            String st = status == null ? "" : status.optString("@type", "");
                            discussionJoined = "chatMemberStatusMember".equals(st)
                                    || "chatMemberStatusAdministrator".equals(st)
                                    || "chatMemberStatusCreator".equals(st)
                                    || ("chatMemberStatusRestricted".equals(st) && status.optBoolean("is_member", false));
                        }
                        updateHeader();
                    });
                } catch (Exception ignored) {}
            });
        } catch (Exception ignored) {}
    }

    private static String parseUsername(JSONObject usernames) {
        if (usernames == null) return "";
        String editable = usernames.optString("editable_username", "");
        if (!editable.isEmpty()) return editable;
        JSONArray active = usernames.optJSONArray("active_usernames");
        if (active != null) {
            for (int i = 0; i < active.length(); i++) {
                String name = active.optString(i, "");
                if (!name.isEmpty()) return name;
            }
        }
        return "";
    }

    private void loadPosts() {
        postsContainer.removeAllViews();
        TextView loading = new TextView(this);
        loading.setText("Loading recent posts...");
        loading.setTextColor(ThemeManager.getSecondaryTextColor(this));
        postsContainer.addView(loading);
        String tag = TdLibManager.getInstance().requestChatHistory(chatId, 0L, 0, 20,
                (t, messages, next, error) -> {
                    if (isFinishing()) return;
                    postsContainer.removeAllViews();
                    if (messages == null) {
                        TextView failed = new TextView(this);
                        failed.setText("Could not load channel posts.");
                        failed.setTextColor(ThemeManager.getSecondaryTextColor(this));
                        postsContainer.addView(failed);
                        return;
                    }
                    posts.clear();
                    posts.addAll(messages);
                    if (posts.isEmpty()) {
                        TextView empty = new TextView(this);
                        empty.setText("No posts yet.");
                        empty.setTextColor(ThemeManager.getSecondaryTextColor(this));
                        postsContainer.addView(empty);
                        return;
                    }
                    SimpleDateFormat format = new SimpleDateFormat("MMM d, HH:mm", Locale.getDefault());
                    for (final MessageItem post : posts) {
                        LinearLayout row = new LinearLayout(this);
                        row.setOrientation(LinearLayout.VERTICAL);
                        row.setPadding(0, HoloViews.dp(this, 8), 0, HoloViews.dp(this, 8));
                        HoloViews.selectable(row);
                        TextView text = new TextView(this);
                        String summary = post.getPreviewSummary();
                        if (summary == null || summary.trim().isEmpty()) summary = "[Post]";
                        text.setText(summary);
                        text.setTextSize(15);
                        text.setTextColor(ThemeManager.getPrimaryTextColor(this));
                        text.setMaxLines(3);
                        text.setEllipsize(TextUtils.TruncateAt.END);
                        row.addView(text);
                        TextView date = new TextView(this);
                        date.setText(post.date > 0 ? format.format(new Date(post.date * 1000L)) : "");
                        date.setTextSize(11);
                        date.setTextColor(ThemeManager.getSecondaryTextColor(this));
                        row.addView(date);
                        row.setOnClickListener(v -> startActivity(new Intent(this, ChatActivity.class)
                                .putExtra(ChatActivity.EXTRA_CHAT_ID, chatId)
                                .putExtra(ChatActivity.EXTRA_CHAT_TITLE, chat.title)
                                .putExtra(ChatActivity.EXTRA_FOCUS_MESSAGE_ID, post.id)));
                        postsContainer.addView(row, new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    }
                });
        if (tag == null) {
            postsContainer.removeAllViews();
            TextView failed = new TextView(this);
            failed.setText("Could not load channel posts.");
            failed.setTextColor(ThemeManager.getSecondaryTextColor(this));
            postsContainer.addView(failed);
        }
    }

    private void toggleMute() {
        boolean next = !TdLibManager.getInstance().isChatMuted(chat);
        TdLibManager.getInstance().setChatMuted(chatId, next);
        chat = TdLibManager.getInstance().getChat(chatId);
        updateHeader();
    }

    private void shareChannel() {
        String link = !username.isEmpty() ? "https://t.me/" + username : inviteLink;
        String text = chat.title + (link.isEmpty() ? "" : "\n" + link);
        startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, text), "Share channel"));
    }

    @Override
    protected void onResume() {
        super.onResume();
        TdLibManager.getInstance().addListener(this);
        chat = TdLibManager.getInstance().getChat(chatId);
        if (chat != null) updateHeader();
    }

    @Override
    protected void onPause() {
        TdLibManager.getInstance().removeListener(this);
        super.onPause();
    }

    @Override
    public boolean onOptionsItemSelected(android.view.MenuItem item) {
        int id = item.getItemId();
        if (id == android.R.id.home) {
            finish();
            return true;
        } else if (id == MENU_SEARCH) {
            startActivity(ChatSearchActivity.intent(this, chatId, chat == null ? null : chat.title));
            return true;
        } else if (id == MENU_MANAGE) {
            startActivity(ChannelManagementActivity.intent(this, chatId, supergroupId));
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override public void onChatsUpdated() {
        ChatItem fresh = TdLibManager.getInstance().getChat(chatId);
        if (fresh != null) { chat = fresh; updateHeader(); }
    }
    @Override public void onFileDownloaded(int fileId, String localPath) {
        if (fileId == avatarFileId) {
            BitmapMemoryCache.AsyncLoader.load(avatar, localPath, 192, 192,
                    new BitmapMemoryCache.AsyncLoader.Callback() {
                        @Override public void onLoaded(Bitmap bitmap) {
                            if (bitmap != null) {
                                avatar.setVisibility(View.VISIBLE);
                                initials.setVisibility(View.GONE);
                            }
                        }
                    });
        }
    }
    @Override public void onConnectionStateChanged(String stateText) {}
    @Override public void onFileDownloadProgress(int fileId, int downloadedSize, int expectedSize) {}
    @Override public void onNewMessage(MessageItem message) {}
    @Override public void onHistoryLoaded(long chatId, List<MessageItem> messages) {}
}
