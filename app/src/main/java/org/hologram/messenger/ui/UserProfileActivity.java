package org.hologram.messenger.ui;

import android.app.ActionBar;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.text.InputType;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.hologram.messenger.R;
import org.hologram.messenger.model.ChatItem;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.model.UserProfile;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.tdlib.UpdateListener;
import org.hologram.messenger.util.BitmapMemoryCache;
import org.hologram.messenger.util.CircularThumbnail;
import org.hologram.messenger.util.MediaExport;
import org.hologram.messenger.util.ProfilePhoto;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class UserProfileActivity extends Activity implements TdLibManager.UserProfileListener, UpdateListener {

    public static final long MY_PROFILE = 0L;
    private static final String EXTRA_USER_ID = "user_id";
    private static final long PROFILE_TIMEOUT_MS = 20000L;
    private static final int AVATAR_SIZE = 160;
    private static final int REQ_PROFILE_PHOTO = 201;
    private static final int MUSIC_PAGE_SIZE = 20;
    private static final String[] MEDIA_FILTERS = {"PhotoAndVideo", "Document", "Url", "Audio"};
    private static final int[] MEDIA_TABS = {R.string.profile_tab_media, R.string.profile_tab_files,
            R.string.profile_tab_links, R.string.profile_tab_music};

    private long userId;
    private long privateChatId, refreshedAt;
    private String requestTag;
    private String musicTag;
    private String changeTag;
    private String chatTag, sharedTag;
    private int sharedTab = -1;
    private boolean showingProfile;
    private boolean preparingPhoto;
    private boolean visible;
    private boolean destroyed;
    private UserProfile profile;
    private String bio;
    private long personalChatId;
    private MessageItem firstSong;
    private int photoFileId;
    private String fullPhotoPath;
    private ImageView photoView;
    private TextView nameView;
    private TextView usernameView;
    private TextView phoneView;
    private TextView bioView;
    private TextView statusView;
    private TextView initials, presence;
    private View info, highlights, actions, shared;
    private LinearLayout tabs, sharedItems;
    private Button messageButton, muteButton, shareButton;
    private View retryButton;
    private TextView channelButton;
    private TextView songButton;
    private TextView musicButton;
    private Button editButton;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable loadTimeout = () -> showLoadError(showingProfile);

    public static Intent newIntent(Context context, long userId) {
        return new Intent(context, UserProfileActivity.class).putExtra(EXTRA_USER_ID, userId);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.applyTheme(this);
        super.onCreate(savedInstanceState);
        userId = getIntent().getLongExtra(EXTRA_USER_ID, -1L);
        if (userId < 0L) {
            finish();
            return;
        }
        setContentView(R.layout.activity_user_profile);
        setTitle(userId == MY_PROFILE ? R.string.title_my_profile : R.string.title_user_profile);

        ActionBar ab = getActionBar();
        if (ab != null) ab.setDisplayHomeAsUpEnabled(true);

        photoView = (ImageView) findViewById(R.id.iv_profile_photo);
        photoView.setOnClickListener(v -> openPhoto());
        initials = (TextView) findViewById(R.id.profile_initials);
        initials.setBackgroundDrawable(HoloViews.shape(this,
                ThemeManager.getAvatarColor(this, userId == MY_PROFILE ? TdLibManager.getInstance().getMyUserId() : userId), 2, 0));
        presence = (TextView) findViewById(R.id.profile_presence);
        boolean dark = ThemeManager.isHoloDark();
        boolean late = ThemeManager.isLateHolo();
        int[] heroColors;
        if (late) {
            int base = ThemeManager.getAvatarColor(this, userId == MY_PROFILE ? TdLibManager.getInstance().getMyUserId() : userId);
            heroColors = new int[]{base, 0xff2a2a2a};
        } else {
            heroColors = dark ? new int[]{0xff163748, 0xff081419} : new int[]{0xff206787, 0xff173f56};
        }
        findViewById(R.id.profile_hero).setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, heroColors));
        nameView = (TextView) findViewById(R.id.tv_profile_name);
        usernameView = (TextView) findViewById(R.id.tv_profile_username);
        phoneView = (TextView) findViewById(R.id.tv_profile_phone);
        bioView = (TextView) findViewById(R.id.tv_profile_bio);
        statusView = (TextView) findViewById(R.id.tv_profile_status);
        retryButton = findViewById(R.id.btn_retry_profile);
        retryButton.setOnClickListener(v -> loadProfile());
        channelButton = (TextView) findViewById(R.id.btn_profile_channel);
        songButton = (TextView) findViewById(R.id.btn_profile_song);
        musicButton = (TextView) findViewById(R.id.btn_profile_music);
        editButton = (Button) findViewById(R.id.btn_edit_profile);
        messageButton = (Button) findViewById(R.id.profile_message);
        muteButton = (Button) findViewById(R.id.profile_mute);
        shareButton = (Button) findViewById(R.id.profile_share);
        info = findViewById(R.id.profile_info);
        highlights = findViewById(R.id.profile_highlights);
        actions = findViewById(R.id.profile_actions);
        shared = findViewById(R.id.profile_shared);
        tabs = (LinearLayout) findViewById(R.id.profile_tabs);
        sharedItems = (LinearLayout) findViewById(R.id.profile_shared_items);
        int accent = ThemeManager.getAccentColor(this);
        usernameView.setTextColor(accent);
        for (TextView item : new TextView[]{channelButton, songButton, musicButton}) item.setTextColor(accent);
        setIcon(messageButton, android.R.drawable.ic_menu_send);
        setIcon(shareButton, android.R.drawable.ic_menu_share);
        setIcon(editButton, android.R.drawable.ic_menu_edit);
        messageButton.setOnClickListener(v -> withPrivateChat(() -> openChat(privateChatId, nameView.getText().toString(), 0L)));
        muteButton.setOnClickListener(v -> withPrivateChat(() -> {
            TdLibManager manager = TdLibManager.getInstance();
            manager.setChatMuted(privateChatId, !manager.isChatMuted(manager.getChat(privateChatId)));
            updateActions();
        }));
        shareButton.setOnClickListener(v -> shareLink());
        channelButton.setOnClickListener(v -> openPersonalChannel());
        songButton.setOnClickListener(v -> playSong(firstSong));
        musicButton.setOnClickListener(v -> loadMusic(0));
        editButton.setOnClickListener(v -> showEditMenu());
        for (int i = 0; i < MEDIA_TABS.length; i++) {
            int index = i;
            TextView tab = sharedLabel(getText(MEDIA_TABS[i]));
            tab.setGravity(Gravity.CENTER);
            tab.setTextSize(13);
            tabs.addView(tab, new LinearLayout.LayoutParams(0, -2, 1f));
            tab.setOnClickListener(v -> selectSharedTab(index));
        }
        setProfileField(usernameView, "");
        setProfileField(phoneView, "");
        setProfileField(bioView, "");
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (isFinishing()) return;
        visible = true;
        TdLibManager.getInstance().addListener(this);
        if (profile == null || refreshedAt == 0L || SystemClock.elapsedRealtime() - refreshedAt > 60000L) loadProfile();
    }

    @Override
    protected void onPause() {
        visible = false;
        TdLibManager manager = TdLibManager.getInstance();
        manager.removeListener(this);
        manager.cancelAction(musicTag);
        musicTag = null;
        manager.cancelAction(chatTag);
        chatTag = null;
        if (sharedTag != null) {
            manager.cancelAction(sharedTag);
            sharedTag = null;
            sharedTab = -1;
            sharedItems.setVisibility(View.GONE);
        }
        cancelLoad();
        super.onPause();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        TdLibManager.getInstance().cancelAction(changeTag);
        super.onDestroy();
    }

    private void loadProfile() {
        cancelLoad();
        showingProfile = profile != null;
        if (!showingProfile) showStatus(getString(R.string.profile_loading));
        retryButton.setVisibility(View.GONE);
        updateEditButton();

        TdLibManager manager = TdLibManager.getInstance();
        requestTag = manager.requestUserProfile(userId, this);
        if (requestTag == null && !"authorizationStateWaitTdlibParameters".equals(manager.getCurrentAuthState())) {
            showLoadError(showingProfile);
        } else {
            handler.postDelayed(loadTimeout, PROFILE_TIMEOUT_MS);
        }
    }

    private void cancelLoad() {
        handler.removeCallbacks(loadTimeout);
        if (requestTag != null) {
            TdLibManager.getInstance().cancelUserProfileRequest(requestTag);
            requestTag = null;
        }
    }

    private void showLoadError(boolean detailsOnly) {
        cancelLoad();
        showStatus(getString(detailsOnly ? R.string.profile_bio_unavailable : R.string.profile_unavailable));
        retryButton.setVisibility(View.VISIBLE);
    }

    private static void showText(TextView view, String text) {
        view.setText(text);
        view.setVisibility(text.length() > 0 ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onUserProfileLoaded(String tag, UserProfile profile) {
        if (!tag.equals(requestTag)) return;
        this.profile = profile;
        showingProfile = true;
        String name = profile.deleted ? getString(R.string.profile_deleted) : profile.name;
        showText(nameView, name.length() > 0 ? name : getString(R.string.profile_no_name));
        initials.setText(initials(profile.firstName, profile.lastName));
        showText(presence, presence(profile));
        setProfileField(usernameView, profile.username.length() > 0 ? "@" + profile.username : "");
        String phone = profile.phoneNumber;
        if (phone.length() > 0 && !phone.startsWith("+")) phone = "+" + phone;
        setProfileField(phoneView, phone);

        photoFileId = profile.photoFileId;
        fullPhotoPath = profile.photoPath.isEmpty() ? null : profile.photoPath;
        photoView.setClickable(photoFileId > 0 || fullPhotoPath != null);
        if (fullPhotoPath != null) {
            showPhoto(fullPhotoPath);
        } else {
            photoView.setTag(null);
            photoView.setImageDrawable(null);
            photoView.setVisibility(View.GONE);
            initials.setVisibility(View.VISIBLE);
            if (photoFileId > 0) TdLibManager.getInstance().downloadFile(photoFileId);
        }
        showStatus(profile.canLoadDetails && bio == null ? getString(R.string.profile_loading_bio) : "");
        ChatItem known = TdLibManager.getInstance().getPrivateChat(profile.id);
        if (known != null) privateChatId = known.id;
        updateActions();
        updateEditButton();
        if (!profile.canLoadDetails) { refreshedAt = SystemClock.elapsedRealtime(); cancelLoad(); }
    }

    @Override
    public void onUserProfileDetailsLoaded(String tag, String bio, long personalChatId, MessageItem firstSong) {
        if (!tag.equals(requestTag)) return;
        this.bio = bio;
        this.personalChatId = personalChatId;
        this.firstSong = firstSong;
        setProfileField(bioView, bio);
        refreshedAt = SystemClock.elapsedRealtime();
        showStatus("");
        cancelLoad();
        updateChannelButton();
        if (personalChatId != 0L && TdLibManager.getInstance().getChat(personalChatId) == null) {
            TdLibManager.getInstance().fetchChat(personalChatId);
        }
        if (firstSong != null) songButton.setText(getString(R.string.play_song, firstSong.getAudioTitle()));
        songButton.setVisibility(firstSong == null ? View.GONE : View.VISIBLE);
        musicButton.setVisibility(firstSong == null ? View.GONE : View.VISIBLE);
        musicButton.setEnabled(musicTag == null);
        highlights.setVisibility(firstSong != null || personalChatId != 0L ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onUserProfileError(String tag, boolean detailsOnly) {
        if (tag.equals(requestTag)) showLoadError(detailsOnly);
    }

    private void showPhoto(String path) {
        if (path == null || path.isEmpty()) return;
        BitmapMemoryCache.AsyncLoader.load(photoView, path, AVATAR_SIZE, AVATAR_SIZE,
                new BitmapMemoryCache.AsyncLoader.Callback() {
                    @Override public void onLoaded(Bitmap bitmap) {
                        if (destroyed) return;
                        if (bitmap != null) {
                            photoView.setScaleType(ImageView.ScaleType.CENTER_CROP);
                            photoView.setVisibility(View.VISIBLE);
                            initials.setVisibility(View.GONE);
                        } else {
                            photoView.setVisibility(View.GONE);
                            initials.setVisibility(View.VISIBLE);
                        }
                    }
                });
    }

    private void openPhoto() {
        if (photoFileId <= 0 && fullPhotoPath == null) return;
        startActivity(new Intent(this, MediaViewerActivity.class)
                .putExtra(MediaViewerActivity.EXTRA_MEDIA_TYPE, MessageItem.MEDIA_PHOTO)
                .putExtra(MediaViewerActivity.EXTRA_FULL_FILE_ID, photoFileId)
                .putExtra(MediaViewerActivity.EXTRA_FULL_PATH, fullPhotoPath)
                .putExtra(MediaViewerActivity.EXTRA_FILE_NAME, "profile-photo.jpg"));
    }

    private void updateChannelButton() {
        if (personalChatId == 0L) {
            channelButton.setVisibility(View.GONE);
            return;
        }
        ChatItem channel = TdLibManager.getInstance().getChat(personalChatId);
        if (channel == null || channel.title.isEmpty()) channelButton.setText(R.string.profile_channel);
        else channelButton.setText(getString(R.string.profile_channel_title, channel.title));
        channelButton.setVisibility(View.VISIBLE);
    }

    private void openPersonalChannel() {
        if (personalChatId == 0L) return;
        ChatItem channel = TdLibManager.getInstance().getChat(personalChatId);
        openChat(personalChatId, channel == null ? getString(R.string.profile_channel) : channel.title, 0L);
    }

    private void setProfileField(TextView value, String text) {
        value.setText(text);
        ((View) value.getParent()).setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        info.setVisibility(usernameView.length() + phoneView.length() + bioView.length() > 0 ? View.VISIBLE : View.GONE);
    }

    private static String initials(String first, String last) {
        StringBuilder letters = new StringBuilder(4);
        if (!first.isEmpty()) letters.appendCodePoint(first.codePointAt(0));
        if (!last.isEmpty()) letters.appendCodePoint(last.codePointAt(0));
        return letters.length() == 0 ? "?" : letters.toString().toUpperCase(Locale.getDefault());
    }

    private String presence(UserProfile p) {
        if (isSelf()) return getString(R.string.title_my_profile);
        if (p.bot) return getString(R.string.profile_bot);
        if (p.deleted) return "";
        switch (p.presence) {
            case "userStatusOnline": return getString(R.string.profile_online);
            case "userStatusRecently": return getString(R.string.profile_seen_recently);
            case "userStatusLastWeek": return getString(R.string.profile_seen_week);
            case "userStatusLastMonth": return getString(R.string.profile_seen_month);
            case "userStatusOffline":
                if (p.lastSeen > 0) return getString(R.string.profile_seen_date, DateUtils.getRelativeTimeSpanString(this, p.lastSeen * 1000L));
        }
        return getString(R.string.profile_seen_unknown);
    }

    private boolean isSelf() {
        return userId == MY_PROFILE || (profile != null && profile.id == TdLibManager.getInstance().getMyUserId());
    }

    private void setIcon(Button button, int resource) {
        int accent = ThemeManager.getAccentColor(this);
        Drawable icon = getResources().getDrawable(resource).mutate();
        icon.setColorFilter(accent, PorterDuff.Mode.SRC_IN);
        int size = HoloViews.dp(this, 21);
        icon.setBounds(0, 0, size, size);
        button.setCompoundDrawables(null, icon, null, null);
        button.setTextColor(accent);
    }

    private void updateActions() {
        boolean peer = profile != null && !profile.deleted && !isSelf();
        boolean share = profile != null && !profile.username.isEmpty();
        actions.setVisibility(peer || share || (profile != null && !profile.deleted && isSelf()) ? View.VISIBLE : View.GONE);
        messageButton.setVisibility(peer ? View.VISIBLE : View.GONE);
        muteButton.setVisibility(peer ? View.VISIBLE : View.GONE);
        messageButton.setEnabled(chatTag == null);
        muteButton.setEnabled(chatTag == null);
        shareButton.setVisibility(share ? View.VISIBLE : View.GONE);
        TdLibManager manager = TdLibManager.getInstance();
        boolean muted = manager.isChatMuted(manager.getChat(privateChatId));
        muteButton.setText(muted ? R.string.profile_unmute : R.string.profile_mute);
        setIcon(muteButton, muted ? android.R.drawable.ic_lock_silent_mode_off : android.R.drawable.ic_lock_silent_mode);
        shared.setVisibility(peer ? View.VISIBLE : View.GONE);
    }

    private void shareLink() {
        if (profile == null || profile.username.isEmpty()) return;
        startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "https://t.me/" + profile.username), getText(R.string.profile_share)));
    }

    private void openChat(long id, String title, long focus) {
        startActivity(new Intent(this, ChatActivity.class).putExtra(ChatActivity.EXTRA_CHAT_ID, id)
                .putExtra(ChatActivity.EXTRA_CHAT_TITLE, title).putExtra(ChatActivity.EXTRA_FOCUS_MESSAGE_ID, focus));
    }

    private void withPrivateChat(Runnable action) {
        if (profile == null || profile.deleted || chatTag != null) return;
        if (privateChatId != 0L) { action.run(); return; }
        chatTag = TdLibManager.getInstance().openPrivateChat(profile.id, (tag, result) -> {
            if (!tag.equals(chatTag)) return;
            chatTag = null;
            if (!visible) return;
            if (result != null && "chat".equals(result.optString("@type"))) privateChatId = result.optLong("id");
            updateActions();
            if (privateChatId != 0L) action.run();
            else Toast.makeText(this, actionError(result, R.string.profile_chat_unavailable), Toast.LENGTH_SHORT).show();
        });
        updateActions();
        if (chatTag == null) Toast.makeText(this, R.string.profile_chat_unavailable, Toast.LENGTH_SHORT).show();
    }

    private TextView sharedLabel(CharSequence value) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(15);
        text.setMinHeight(HoloViews.dp(this, 42));
        text.setGravity(Gravity.CENTER_VERTICAL);
        text.setMaxLines(2);
        text.setEllipsize(TextUtils.TruncateAt.END);
        HoloViews.selectable(text);
        return text;
    }

    private void selectSharedTab(int tab) {
        withPrivateChat(() -> {
            sharedTab = tab;
            for (int i = 0; i < tabs.getChildCount(); i++) {
                TextView label = (TextView) tabs.getChildAt(i);
                HoloViews.selectable(label);
                if (i == tab) label.setBackground(HoloViews.shape(this, 0x2433b5e5, 3, ThemeManager.getAccentColor(this)));
                label.setTextColor(i == tab ? ThemeManager.getAccentColor(this) : ThemeManager.getSecondaryTextColor(this));
            }
            loadShared(0L);
        });
    }

    private void loadShared(long cursor) {
        TdLibManager manager = TdLibManager.getInstance();
        manager.cancelAction(sharedTag);
        int tab = sharedTab;
        sharedItems.removeAllViews();
        sharedItems.setVisibility(View.VISIBLE);
        TextView status = sharedLabel(getText(R.string.profile_shared_loading));
        sharedItems.addView(status);
        sharedTag = manager.requestChatMedia(privateChatId, MEDIA_FILTERS[tab], cursor, 0, 16, (tag, messages, next, error) -> {
            if (!tag.equals(sharedTag) || !visible) return;
            sharedTag = null;
            if (messages == null || messages.isEmpty()) {
                status.setText(messages == null ? actionError(error, R.string.profile_shared_failed) : getText(R.string.profile_shared_empty));
                return;
            }
            sharedItems.removeAllViews();
            for (MessageItem message : messages) {
                String label = message.mediaType == MessageItem.MEDIA_AUDIO ? message.getAudioTitle() : message.getPreviewSummary();
                TextView row = sharedLabel(label);
                row.setOnClickListener(v -> {
                    if (message.mediaType == MessageItem.MEDIA_AUDIO) startActivity(MusicPlayerActivity.forQueue(this, message, messages));
                    else if (tab != 2 && MediaExport.hasOriginal(message)) startActivity(MediaViewerActivity.forMedia(this, message));
                    else openChat(privateChatId, nameView.getText().toString(), message.id);
                });
                sharedItems.addView(row);
            }
            if (next > 0L && next != cursor) {
                TextView more = sharedLabel(getText(R.string.profile_shared_more));
                more.setTextColor(ThemeManager.getAccentColor(this));
                more.setOnClickListener(v -> loadShared(next));
                sharedItems.addView(more);
            }
        });
        if (sharedTag == null) status.setText(R.string.profile_shared_failed);
    }

    private void playSong(MessageItem song) {
        if (song != null) startActivity(MusicPlayerActivity.forSong(this, song));
    }

    private void loadMusic(final int offset) {
        if (profile == null || profile.id <= 0 || musicTag != null) return;
        long owner = profile.id;
        musicTag = TdLibManager.getInstance().requestProfileMusic(owner, offset, MUSIC_PAGE_SIZE, (tag, result) -> {
            if (!tag.equals(musicTag)) return;
            musicTag = null;
            musicButton.setEnabled(true);
            if (!visible || profile == null || profile.id != owner) return;
            if (result == null || !"audios".equals(result.optString("@type"))) {
                Toast.makeText(this, actionError(result, R.string.profile_music_load_failed), Toast.LENGTH_SHORT).show();
                return;
            }
            showMusicPage(result, offset);
        });
        if (musicTag != null) musicButton.setEnabled(false);
        else Toast.makeText(this, R.string.profile_music_load_failed, Toast.LENGTH_SHORT).show();
    }

    private void showMusicPage(JSONObject result, int offset) {
        JSONArray entries = result.optJSONArray("audios");
        int count = entries == null ? 0 : entries.length();
        List<MessageItem> songs = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            MessageItem song = TdLibManager.getInstance().profileSong(entries.optJSONObject(i));
            if (song == null) continue;
            songs.add(song);
            String artist = song.audioArtist;
            labels.add(song.getAudioTitle() + (artist == null || artist.isEmpty() ? "" : "\n" + artist));
        }
        AlertDialog.Builder page = new AlertDialog.Builder(this).setTitle(R.string.profile_music)
                .setNegativeButton(android.R.string.cancel, null);
        if (songs.isEmpty()) page.setMessage(R.string.profile_music_empty);
        else page.setItems(labels.toArray(new String[0]), (dialog, which) -> startActivity(MusicPlayerActivity.forQueue(this, songs.get(which), songs)));
        if (offset > 0) page.setNeutralButton(R.string.profile_music_previous,
                (dialog, which) -> loadMusic(Math.max(0, offset - MUSIC_PAGE_SIZE)));
        int nextOffset = offset + count;
        if (count > 0 && (nextOffset < result.optInt("total_count", nextOffset)
                || (!result.has("total_count") && count == MUSIC_PAGE_SIZE))) {
            page.setPositiveButton(R.string.profile_music_more, (dialog, which) -> loadMusic(nextOffset));
        }
        page.show();
    }

    private void showStatus(String value) {
        showText(statusView, preparingPhoto || changeTag != null ? getString(R.string.profile_change_saving) : value);
    }

    private void updateEditButton() {
        editButton.setVisibility(isSelf() && profile != null && !profile.deleted ? View.VISIBLE : View.GONE);
        editButton.setEnabled(!preparingPhoto && changeTag == null);
    }

    private void showEditMenu() {
        if (!isSelf() || profile == null || preparingPhoto || changeTag != null) return;
        String[] actions = {getString(R.string.profile_edit_name), getString(R.string.profile_edit_username),
                getString(R.string.profile_edit_bio), getString(R.string.profile_edit_photo)};
        new AlertDialog.Builder(this).setTitle(R.string.profile_edit).setItems(actions, (dialog, which) -> {
            if (profile == null) return;
            if (which == 0) editName();
            else if (which == 1) editField(R.string.profile_edit_username, R.string.profile_username_hint,
                    profile.editableUsername, "setUsername", "username");
            else if (which == 2) {
                if (bio == null) Toast.makeText(this, R.string.profile_bio_unavailable, Toast.LENGTH_SHORT).show();
                else editField(R.string.profile_edit_bio, R.string.profile_bio_hint, bio, "setBio", "bio");
            } else pickProfilePhoto();
        }).show();
    }

    private EditText field(int hint, String text, int inputType) {
        EditText edit = new EditText(this);
        edit.setHint(hint);
        edit.setSingleLine(true);
        edit.setInputType(inputType);
        edit.setText(text);
        edit.setSelection(edit.length());
        return edit;
    }

    private void editName() {
        int inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS;
        EditText first = field(R.string.profile_first_name, profile.firstName, inputType);
        EditText last = field(R.string.profile_last_name, profile.lastName, inputType);
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.addView(first);
        fields.addView(last);
        AlertDialog editor = editableDialog(R.string.profile_edit_name, fields);
        editor.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            String a = first.getText().toString().trim();
            String b = last.getText().toString().trim();
            if (a.isEmpty() || a.codePointCount(0, a.length()) > 64 || b.codePointCount(0, b.length()) > 64) {
                first.setError(getString(R.string.profile_name_invalid));
                return;
            }
            if (submitChange("setName", "first_name", a, "last_name", b)) editor.dismiss();
        });
    }

    private void editField(int title, int hint, String original, String method, String key) {
        EditText input = field(hint, original, InputType.TYPE_CLASS_TEXT);
        AlertDialog editor = editableDialog(title, input);
        editor.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = input.getText().toString().trim();
            if ("username".equals(key) && value.startsWith("@")) value = value.substring(1);
            if (value.equals(original) || submitChange(method, key, value)) editor.dismiss();
        });
    }

    private AlertDialog editableDialog(int title, View fields) {
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title).setView(fields)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok, null).create();
        dialog.show();
        return dialog;
    }

    private boolean submitChange(String method, String... fields) {
        if (changeTag != null || !isSelf()) return false;
        try {
            JSONObject request = new JSONObject().put("@type", method);
            for (int i = 0; i < fields.length; i += 2) request.put(fields[i], fields[i + 1]);
            changeTag = TdLibManager.getInstance().requestAction(request, this::onProfileChanged);
        } catch (JSONException ignored) {}
        return showChangeStart();
    }

    private boolean showChangeStart() {
        updateEditButton();
        showStatus(changeTag == null ? getString(R.string.profile_change_failed) : "");
        return changeTag != null;
    }

    private void onProfileChanged(String tag, JSONObject result) {
        if (!tag.equals(changeTag) || destroyed) return;
        changeTag = null;
        if (!visible) return;
        updateEditButton();
        if (result != null && "ok".equals(result.optString("@type"))) {
            Toast.makeText(this, R.string.profile_change_saved, Toast.LENGTH_SHORT).show();
            loadProfile();
        } else {
            showStatus(actionError(result, R.string.profile_change_failed));
        }
    }

    private String actionError(JSONObject result, int fallback) {
        if (result != null && "error".equals(result.optString("@type")) && result.optInt("code") != 406) {
            return result.optString("message", getString(fallback));
        }
        return getString(fallback);
    }

    private void pickProfilePhoto() {
        Intent pick = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(pick, REQ_PROFILE_PHOTO);
        } catch (ActivityNotFoundException e) {
            try {
                startActivityForResult(new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI),
                        REQ_PROFILE_PHOTO);
            } catch (ActivityNotFoundException ignored) {
                Toast.makeText(this, R.string.attachment_no_picker, Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PROFILE_PHOTO || resultCode != RESULT_OK || data == null || !isSelf()
                || preparingPhoto || changeTag != null) return;
        Uri uri = data.getData();
        ClipData selection = data.getClipData();
        if (uri == null && selection != null && selection.getItemCount() > 0) uri = selection.getItemAt(0).getUri();
        if (uri == null) return;
        Uri selected = uri;
        Context app = getApplicationContext();
        preparingPhoto = true;
        updateEditButton();
        showStatus("");
        new Thread(() -> {
            File photo = null;
            try { photo = ProfilePhoto.prepare(app, selected); }
            catch (IOException | RuntimeException | OutOfMemoryError ignored) {}
            File ready = photo;
            runOnUiThread(() -> {
                if (destroyed || isFinishing()) {
                    if (ready != null) ready.delete();
                    return;
                }
                preparingPhoto = false;
                if (ready == null) {
                    updateEditButton();
                    showStatus(getString(R.string.profile_photo_invalid));
                    return;
                }
                changeTag = TdLibManager.getInstance().setProfilePhoto(ready, this::onProfileChanged);
                if (!showChangeStart()) ready.delete();
            });
        }, "ProfilePhoto").start();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override public void onAuthorizationStateChanged(String stateType, String extraHint) { loadProfile(); }
    @Override public void onFileDownloaded(int fileId, String localPath) {
        if (fileId == photoFileId) {
            fullPhotoPath = localPath;
            showPhoto(localPath);
        }
    }
    @Override public void onConnectionStateChanged(String stateText) {}
    @Override public void onChatsUpdated() {
        if (personalChatId != 0L) updateChannelButton();
        if (privateChatId != 0L && profile != null) updateActions();
    }
    @Override public void onNewMessage(MessageItem message) {}
    @Override public void onHistoryLoaded(long chatId, List<MessageItem> messages) {}
    @Override public void onFileDownloadProgress(int fileId, int downloadedSize, int expectedSize) {}
    @Override public void onMessageFetched(MessageItem message) {}
    @Override public void onMessagesDeleted(long chatId, long[] messageIds) {}
    @Override public void onError(int code, String message) {}
}
