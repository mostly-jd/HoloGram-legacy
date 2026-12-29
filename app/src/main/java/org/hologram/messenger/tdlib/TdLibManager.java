package org.hologram.messenger.tdlib;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import org.hologram.messenger.BuildConfig;
import org.hologram.messenger.model.BotKeyboard;
import org.hologram.messenger.model.ChatFolder;
import org.hologram.messenger.model.ChatItem;
import org.hologram.messenger.model.ChatSender;
import org.hologram.messenger.model.ForumTopicItem;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.model.Poll;
import org.hologram.messenger.model.Reaction;
import org.hologram.messenger.model.StickerAsset;
import org.hologram.messenger.model.UserProfile;
import org.hologram.messenger.net.ProxyManager;
import org.hologram.messenger.service.TelegramBackgroundService;
import org.hologram.messenger.ui.ThemeManager;
import org.hologram.messenger.util.AudioInfo;
import org.hologram.messenger.util.BitmapMemoryCache;
import org.hologram.messenger.util.ByteLruCache;
import org.hologram.messenger.util.MemoryBudget;
import org.hologram.messenger.util.RichPostText;
import org.hologram.messenger.util.TextFormatHelper;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.hologram.messenger.tdlib.MessageRequests.inputLocalFile;
import static org.hologram.messenger.tdlib.MessageRequests.messageRequest;
import static org.hologram.messenger.tdlib.MessageRequests.newMediaContent;

public final class TdLibManager implements ExteriaAuthBridge.Transport {

    private static final String TAG = "TdLibManager";
    private static final Charset UTF_8 = Charset.forName("UTF-8");
    private static final String AUTH_WAIT_PASSWORD = "authorizationStateWaitPassword";
    private static final String AUTH_READY = "authorizationStateReady";
    private static final String PASSWORD_REQUEST_PREFIX = "auth_password_";
    private static final String PROFILE_REQUEST_PREFIX = "user_profile_";
    private static final String ACTION_REQUEST_PREFIX = "app_action_";
    private static final String SENDER_REFRESH_PREFIX = "sender_refresh_";
    private static final long ACTION_TIMEOUT_MS = 45000L;
    private static final long UPLOAD_TIMEOUT_MS = 180000L;
    private static final String CHAT_LOAD_PREFIX = "chat_list_";
    private static final String FOLDER_DETAILS_PREFIX = "folder_details_";
    private static final String DOWNLOAD_PREFIX = "download_file_";
    private static final String HISTORY_PREFIX = "history_";
    private static final String TOPIC_HISTORY_PREFIX = "topic_history_";
    private static final int UNKNOWN_CHAT_LIST = Integer.MIN_VALUE;
    private static TdLibManager instance;

    public interface UserProfileListener {
        void onUserProfileLoaded(String requestTag, UserProfile profile);
        void onUserProfileDetailsLoaded(String requestTag, String bio, long personalChatId, MessageItem firstSong);
        void onUserProfileError(String requestTag, boolean detailsOnly);
    }

    public interface ActionReply {
        /** A null result means the request timed out or the current client was closed. */
        void onResult(String tag, JSONObject result);
    }

    public interface MediaPageReply {
        void onResult(String tag, List<MessageItem> messages, long next, JSONObject error);
    }

    private static final class PendingAction {
        final ActionReply reply;
        final Runnable timeout;
        final ActionReply applyResult;

        PendingAction(ActionReply reply, Runnable timeout, ActionReply applyResult) {
            this.reply = reply;
            this.timeout = timeout;
            this.applyResult = applyResult;
        }
    }

    private static final class ProfileRequest {
        final long userId;
        final UserProfileListener listener;
        boolean loadingDetails;

        ProfileRequest(long userId, UserProfileListener listener) {
            this.userId = userId;
            this.listener = listener;
        }
    }

    static {
        System.loadLibrary("tdjson");
        System.loadLibrary("tdjni");
    }

    private native long nativeCreateClient();
    private native void nativeSend(long clientPtr, byte[] request);
    private native byte[] nativeReceive(long clientPtr, double timeout);
    private native String nativeExecute(String request);
    private native void nativeDestroy(long clientPtr);

    private Context appContext;
    private volatile long clientPtr = 0;
    private volatile boolean running = false;
    private Thread receiveThread;
    private final Object clientLock = new Object();
    private volatile boolean resetting = false;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<UpdateListener> listeners = new CopyOnWriteArrayList<>();
    private final ConcurrentHashMap<Long, ChatItem> chatMap = new ConcurrentHashMap<>();
    private final Map<Long, List<ForumTopicItem>> forumTopics = new HashMap<>();
    private final Set<Long> supergroupsQueried = new HashSet<>();
    private final AtomicBoolean chatRefreshQueued = new AtomicBoolean();
    private List<ChatFolder> chatFolders = Collections.emptyList();
    private int mainListPosition;
    private final Set<Integer> loadingChatLists = new HashSet<>();
    private final Set<Integer> finishedChatLists = new HashSet<>();
    private final ByteLruCache<Long, String> userNames = stringCache();

    private final ByteLruCache<Integer, String> completedFilePaths = stringCache();
    private final ByteLruCache<String, MessageItem> messageCache = new ByteLruCache<String, MessageItem>(0L) {
        @Override protected long sizeOf(String key, MessageItem value) {
            return 256L + stringBytes(key) + stringBytes(value.text) + stringBytes(value.entitiesJson)
                    + stringBytes(value.senderName) + stringBytes(value.mediaFileName) + stringBytes(value.mediaMimeType)
                    + stringBytes(value.audioTitle) + stringBytes(value.audioArtist)
                    + stringBytes(value.mediaPhotoPath) + stringBytes(value.fullMediaPath)
                    + stringBytes(value.pollDescription) + stringBytes(value.richPostJson)
                    + (value.botKeyboard == null ? 0L : value.botKeyboard.memoryBytes());
        }
    };
    private final ByteLruCache<Long, Poll> polls = new ByteLruCache<Long, Poll>(128 * 1024L) {
        @Override protected long sizeOf(Long id, Poll poll) { return poll.memoryBytes(); }
    };
    private final ByteLruCache<Integer, DownloadRequest> requestedDownloads = new ByteLruCache<Integer, DownloadRequest>(16384L) {
        @Override protected long sizeOf(Integer key, DownloadRequest value) { return 80L; }
    };
    private final Set<String> inFlightMessageFetches = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private final Map<String, ProfileRequest> profileRequests = new HashMap<>();
    private long profileRequestSequence;
    private final Map<String, PendingAction> actionRequests = new HashMap<>();
    private final ByteLruCache<Long, StickerAsset> customEmoji = new ByteLruCache<Long, StickerAsset>(64 * 1024) {
        @Override protected long sizeOf(Long key, StickerAsset asset) { return 144 + stringBytes(asset.emoji); }
    };
    private final ByteLruCache<Long, Long> emojiNotFound = new ByteLruCache<Long, Long>(8192) {
        @Override protected long sizeOf(Long key, Long time) { return 64; }
    };
    private final Set<Long> emojiQueued = new HashSet<>();
    private final Set<Long> emojiInFlight = new HashSet<>();
    private final Runnable loadEmojiBatch = this::requestEmojiBatch;
    private final Set<Long> senderChanges = new HashSet<>();
    private final Set<Long> unconfirmedSenders = new HashSet<>();
    private long actionSequence;

    private volatile int privateDefaultMuteFor = 0;
    private volatile int groupDefaultMuteFor = 0;
    private volatile int channelDefaultMuteFor = 0;
    private volatile long privateDefaultSoundId = 1L;
    private volatile long groupDefaultSoundId = 1L;
    private volatile long channelDefaultSoundId = 1L;

    private volatile String currentAuthState = "authorizationStateWaitTdlibParameters";
    private volatile String passwordHint = "";
    private String pendingPasswordRequest;
    private long passwordRequestSequence;
    private volatile String qrAuthLink = "";
    private volatile boolean qrLoginRequested = false;
    private volatile String codeDeliveryText = "Enter the code sent by Telegram.";
    private volatile String connectionStateText = "Connecting...";
    private volatile String queuedPhoneNumber = null;
    private long proxyRevision = -1;
    private long proxyRequestId;
    private JSONObject activeProxy;
    private volatile String lastProxyPingStatus = "";

    private volatile long myUserId = 0;
    private String myFullName = "";
    private String myPhone = "";
    private volatile boolean myPremium = false;
    private volatile long myPremiumExpiration = 0L;
    private volatile long activeChatId = 0;
    private final ConcurrentHashMap<Long, String> userStatusTypes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Long> userStatusTimes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, String> userAvatarPaths = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Integer> userAvatarFileIds = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, Long> avatarFileUsers = new ConcurrentHashMap<>();
    private final Set<Long> userAvatarRequested = Collections.newSetFromMap(new ConcurrentHashMap<Long, Boolean>());
    private final ConcurrentHashMap<Integer, String> viewOnceFileKeys = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, ChatAction> chatActions = new ConcurrentHashMap<>();
    private final AtomicLong chatActionSequence = new AtomicLong();
    private final ConcurrentHashMap<Long, ReplyKeyboardState> replyKeyboards = new ConcurrentHashMap<>();
    private final Set<Long> replyKeyboardFetching = Collections.newSetFromMap(new ConcurrentHashMap<Long, Boolean>());
    private final ConcurrentHashMap<String, ViewOnceRecord> viewOnceRecords = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Long> lastTypingSent = new ConcurrentHashMap<>();

    private TdLibManager() { applyMemoryBudget(); }

    private static final class DownloadRequest {
        final int priority;
        final long time;

        DownloadRequest(int priority, long time) { this.priority = priority; this.time = time; }
    }

    private static final class ChatAction {
        final String text;
        final long senderUserId;
        final long updatedAt;

        ChatAction(String text, long senderUserId, long updatedAt) {
            this.text = text;
            this.senderUserId = senderUserId;
            this.updatedAt = updatedAt;
        }
    }

    private static final class ReplyKeyboardState {
        final BotKeyboard keyboard;
        final long messageId;

        ReplyKeyboardState(BotKeyboard keyboard, long messageId) {
            this.keyboard = keyboard;
            this.messageId = messageId;
        }
    }

    private static final class ViewOnceRecord {
        long chatId;
        long messageId;
        int fileId;
        int mediaType;
        String preservedPath;
        String mimeType;
        String fileName;
    }

    private static long stringBytes(String value) { return value == null ? 0L : 32L + value.length() * 2L; }

    private static <K> ByteLruCache<K, String> stringCache() {
        return new ByteLruCache<K, String>(0L) {
            @Override protected long sizeOf(K key, String value) { return 64L + stringBytes(value); }
        };
    }

    public void applyMemoryBudget() {
        long target = MemoryBudget.heapLimitBytes();
        messageCache.setLimit(Math.min(6 * MemoryBudget.MB, target / 16));
        completedFilePaths.setLimit(Math.min(MemoryBudget.MB, target / 128));
        userNames.setLimit(Math.min(MemoryBudget.MB, target / 64));
    }

    public void trimMemoryCaches() {
        messageCache.clear();
        completedFilePaths.clear();
        customEmoji.clear();
    }

    public static synchronized TdLibManager getInstance() {
        if (instance == null) instance = new TdLibManager();
        return instance;
    }

    public synchronized void init(Context context) {
        if (clientPtr != 0) return;
        this.appContext = context.getApplicationContext();

        try {
            JSONObject logReq = new JSONObject();
            logReq.put("@type", "setLogVerbosityLevel");
            logReq.put("new_verbosity_level", 1);
            nativeExecute(logReq.toString());
        } catch (Exception ignored) {}

        ExteriaAuthBridge.init(this);
        startNewClientInstance();
    }

    private synchronized void startNewClientInstance() {
        currentAuthState = "authorizationStateWaitTdlibParameters";
        connectionStateText = "Initializing TDLib...";
        passwordHint = "";
        qrAuthLink = "";
        proxyRevision = -1;
        activeProxy = null;
        clearChatLists();
        ExteriaAuthBridge.reset();

        clientPtr = nativeCreateClient();
        running = true;

        ProxyManager.getInstance().reapplyActiveProxyToTdLib();

        final long myPtr = clientPtr;
        receiveThread = new Thread(() -> receiveLoop(myPtr), "TDLib-Receive");
        receiveThread.start();
    }

    public synchronized void resetClient() {
        if (resetting) return;
        resetting = true;
        pendingPasswordRequest = null;
        profileRequests.clear();
        clearActions();
        qrAuthLink = "";
        ExteriaAuthBridge.reset();
        final long oldPtr;
        synchronized (clientLock) {
            running = false;
            oldPtr = clientPtr;
            clientPtr = 0;
        }
        final Thread oldThread = receiveThread;
        receiveThread = null;
        new Thread(() -> {
            boolean interrupted = false;
            while (oldThread != null && oldThread.isAlive()) {
                try { oldThread.join(); } catch (InterruptedException e) { interrupted = true; }
            }
            if (oldPtr != 0) nativeDestroy(oldPtr);
            synchronized (TdLibManager.this) {
                resetting = false;
                if (appContext != null) startNewClientInstance();
            }
            if (interrupted) Thread.currentThread().interrupt();
        }, "TDLib-Reset").start();
    }

    public void addListener(UpdateListener listener) {
        if (listener != null && !listeners.contains(listener)) listeners.add(listener);
    }

    public void removeListener(UpdateListener listener) {
        listeners.remove(listener);
    }

    public String getCurrentAuthState() { return currentAuthState; }
    public String getPasswordHint() { return passwordHint; }
    public String getQrAuthLink() { return qrAuthLink; }
    public boolean isQrLoginRequested() { return qrLoginRequested; }
    public String getCodeDeliveryText() { return codeDeliveryText; }

    public synchronized long getResendCodeDelay() {
        if (!"authorizationStateWaitCode".equals(currentAuthState)) return -1;
        return ExteriaAuthBridge.getResendRemainingMs();
    }

    public synchronized void resendAuthCode() {
        if (resetting || ExteriaAuthBridge.isPending() || getResendCodeDelay() != 0) return;
        ExteriaAuthBridge.resendCode();
    }

    public String getConnectionStateText() { return connectionStateText; }
    public String getLastProxyPingStatus() { return lastProxyPingStatus; }
    public synchronized boolean isAuthQueryInFlight() {
        return resetting || pendingPasswordRequest != null || ExteriaAuthBridge.isPending();
    }
    public long getMyUserId() { return myUserId; }
    public String getMyFullName() { return myFullName; }
    public String getMyPhone() { return myPhone; }
    public boolean isMyPremium() { return myPremium; }
    public long getMyPremiumExpiration() { return myPremiumExpiration; }
    public void setMyPremiumStatus(boolean premium) { myPremium = premium; }
    public String getKnownUserName(long userId) {
        String name = userNames.get(userId);
        return name == null ? "" : name;
    }

    /** Returns a cached local profile-photo path for the message sender, if available. */
    public String getSenderAvatarPath(MessageItem message) {
        if (message == null) return null;
        if (message.senderUserId > 0L) return userAvatarPaths.get(message.senderUserId);
        ChatItem chat = chatMap.get(message.senderId);
        if (chat == null) return null;
        if (chat.smallAvatarPath != null && !chat.smallAvatarPath.isEmpty()) return chat.smallAvatarPath;
        if (chat.smallAvatarId > 0) {
            String path = getCompletedFilePath(chat.smallAvatarId);
            if (path != null) chat.smallAvatarPath = path;
            return path;
        }
        return null;
    }

    /** Returns the avatar file id for a message sender; starts a background user lookup if needed. */
    public int getSenderAvatarFileId(MessageItem message) {
        if (message == null) return 0;
        if (message.senderUserId > 0L) {
            long uid = message.senderUserId;
            Integer cached = userAvatarFileIds.get(uid);
            if (cached != null) return cached;
            requestUserAvatarIfNeeded(uid);
            return 0;
        }
        ChatItem chat = chatMap.get(message.senderId);
        return chat == null ? 0 : chat.smallAvatarId;
    }

    private void requestUserAvatarIfNeeded(long uid) {
        if (uid <= 0L || userAvatarRequested.contains(uid) || userAvatarFileIds.containsKey(uid)) return;
        userAvatarRequested.add(uid);
        try {
            send(new JSONObject().put("@type", "getUser").put("user_id", uid)
                    .put("@extra", "avatar_user_" + uid));
        } catch (JSONException ignored) {
            userAvatarRequested.remove(uid);
        }
    }

    private void parseUserAvatar(long uid, JSONObject user) {
        if (uid <= 0L || user == null) return;
        JSONObject photo = user.optJSONObject("profile_photo");
        JSONObject avatar = photo == null ? null : photo.optJSONObject("small");
        if (avatar == null || avatar.optInt("id", 0) <= 0) avatar = photo == null ? null : photo.optJSONObject("big");
        if (avatar == null || avatar.optInt("id", 0) <= 0) {
            userAvatarFileIds.put(uid, 0);
            return;
        }
        int fileId = avatar.optInt("id", 0);
        JSONObject local = avatar.optJSONObject("local");
        String path = local != null && local.optBoolean("is_downloading_completed", false)
                ? local.optString("path", "") : null;
        userAvatarFileIds.put(uid, fileId);
        avatarFileUsers.put(fileId, uid);
        if (path != null && !path.isEmpty()) userAvatarPaths.put(uid, path);
        else downloadFile(fileId, 8);
    }

    private void notifySenderAvatarUpdated(long uid) {
        final long userId = uid;
        mainHandler.post(() -> {
            for (UpdateListener listener : listeners) listener.onSenderAvatarUpdated(userId);
        });
    }
    public void setActiveChatId(long chatId) { this.activeChatId = chatId; }
    public long getActiveChatId() { return activeChatId; }

    public synchronized List<ChatItem> getSortedChats(int listId) {
        List<ChatItem> list = new ArrayList<>();
        for (ChatItem chat : chatMap.values()) {
            if (chat.getOrder(listId) != 0) list.add(chat);
        }
        Collections.sort(list, (a, b) -> {
            int order = compareDescending(a.getOrder(listId), b.getOrder(listId));
            return order != 0 ? order : compareDescending(a.id, b.id);
        });
        return list;
    }

    public synchronized List<ChatItem> getKnownChats() {
        List<ChatItem> list = new ArrayList<>(chatMap.values());
        Collections.sort(list, (a, b) -> a.title.compareToIgnoreCase(b.title));
        return list;
    }

    private static int compareDescending(long left, long right) {
        return left == right ? 0 : (left > right ? -1 : 1);
    }

    public synchronized List<ChatFolder> getChatFolders() { return chatFolders; }
    public synchronized int getMainListPosition() { return mainListPosition; }
    public synchronized boolean isChatListLoading(int id) { return loadingChatLists.contains(id); }
    public synchronized boolean isChatListFinished(int id) { return finishedChatLists.contains(id); }

    private void clearChatLists() {
        chatMap.clear();
        chatFolders = Collections.emptyList();
        mainListPosition = 0;
        loadingChatLists.clear();
        finishedChatLists.clear();
        trimMemoryCaches();
        synchronized (this) { forumTopics.clear(); supergroupsQueried.clear(); }
        requestedDownloads.clear();
        inFlightMessageFetches.clear();
        userNames.clear();
        userStatusTypes.clear();
        userStatusTimes.clear();
        userAvatarPaths.clear();
        userAvatarFileIds.clear();
        avatarFileUsers.clear();
        userAvatarRequested.clear();
        viewOnceFileKeys.clear();
        chatActions.clear();
        replyKeyboards.clear();
        replyKeyboardFetching.clear();
        viewOnceRecords.clear();
        lastTypingSent.clear();
        myUserId = 0L;
        myFullName = "";
        myPhone = "";
        myPremium = false;
        myPremiumExpiration = 0L;
        notifyChatsUpdated();
    }

    public ChatItem getChat(long chatId) { return chatMap.get(chatId); }

    public MessageItem getCachedMessage(long chatId, long messageId) {
        return messageCache.get(chatId + "_" + messageId);
    }

    public String getCompletedFilePath(int fileId) {
        if (fileId <= 0) return null;
        String p = completedFilePaths.get(fileId);
        if (p == null || new File(p).isFile()) return p;
        completedFilePaths.remove(fileId);
        return null;
    }

    public boolean isChatMuted(ChatItem chat) {
        if (chat == null) return true;
        int effectiveMute;
        if (!chat.useDefaultMuteFor) {
            effectiveMute = chat.muteFor;
        } else if (chat.isChannel) {
            effectiveMute = channelDefaultMuteFor;
        } else if (chat.isGroup) {
            effectiveMute = groupDefaultMuteFor;
        } else {
            effectiveMute = privateDefaultMuteFor;
        }
        return effectiveMute > 0;
    }

    public boolean isChatSilent(ChatItem chat) {
        if (chat == null) return true;
        long effectiveSound;
        if (!chat.useDefaultSound) {
            effectiveSound = chat.soundId;
        } else if (chat.isChannel) {
            effectiveSound = channelDefaultSoundId;
        } else if (chat.isGroup) {
            effectiveSound = groupDefaultSoundId;
        } else {
            effectiveSound = privateDefaultSoundId;
        }
        return effectiveSound == 0L;
    }

    private void recomputeChatMuteState(ChatItem item) {
        if (item == null) return;
        item.isMuted = isChatMuted(item);
        item.isSilent = isChatSilent(item);
    }

    private void recomputeAllChatsMuteState() {
        for (ChatItem item : chatMap.values()) {
            recomputeChatMuteState(item);
        }
    }

    public void setChatMuted(long chatId, boolean mute) {
        try {
            JSONObject settings = new JSONObject();
            settings.put("@type", "chatNotificationSettings");
            settings.put("use_default_mute_for", false);
            settings.put("mute_for", mute ? Integer.MAX_VALUE : 0);
            settings.put("use_default_sound", false);
            settings.put("sound_id", mute ? 0 : 1);
            settings.put("use_default_show_preview", true);
            settings.put("show_preview", true);
            settings.put("use_default_mute_stories", true);
            settings.put("mute_stories", false);
            settings.put("use_default_story_sound", true);
            settings.put("story_sound_id", 0);
            settings.put("use_default_show_story_poster", true);
            settings.put("show_story_poster", true);
            settings.put("use_default_disable_pinned_message_notifications", true);
            settings.put("disable_pinned_message_notifications", false);
            settings.put("use_default_disable_mention_notifications", true);
            settings.put("disable_mention_notifications", false);

            JSONObject req = new JSONObject();
            req.put("@type", "setChatNotificationSettings");
            req.put("chat_id", chatId);
            req.put("notification_settings", settings);
            send(req);

            ChatItem item = chatMap.get(chatId);
            if (item != null) {
                item.useDefaultMuteFor = false;
                item.muteFor = mute ? Integer.MAX_VALUE : 0;
                item.useDefaultSound = false;
                item.soundId = mute ? 0L : 1L;
                recomputeChatMuteState(item);
                notifyChatsUpdated();
            }
        } catch (Exception ignored) {}
    }

    public void send(JSONObject req) {
        if (req == null) return;
        synchronized (clientLock) {
            // TDLib's C API takes NUL-terminated UTF-8, including for non-BMP characters.
            if (clientPtr != 0) nativeSend(clientPtr, (req.toString() + '\0').getBytes(UTF_8));
        }
    }

    @Override
    public void sendTdRequest(JSONObject request) { send(request); }

    @Override
    public void onAuthStateUpdated(String tdlibStateName, String extraHint) {
        if (tdlibStateName == null || tdlibStateName.length() == 0) return;
        currentAuthState = tdlibStateName;

        if ("authorizationStateWaitOtherDeviceConfirmation".equals(tdlibStateName)) {
            if (extraHint != null && extraHint.length() > 0) qrAuthLink = extraHint;
        } else if (AUTH_WAIT_PASSWORD.equals(tdlibStateName)) {
            qrLoginRequested = false;
            qrAuthLink = "";
            if (extraHint != null) passwordHint = extraHint;
        } else if ("authorizationStateWaitCode".equals(tdlibStateName)) {
            qrLoginRequested = false;
            qrAuthLink = "";
            if (extraHint != null && extraHint.length() > 0) {
                codeDeliveryText = AuthCodeDelivery.message(extraHint);
            }
        } else if (AUTH_READY.equals(tdlibStateName)) {
            qrLoginRequested = false;
            qrAuthLink = "";
            requestMe();
            loadScopeNotificationSettings();
            loadChats(ChatFolder.MAIN, 40);
        }

        final String stateSnap = currentAuthState;
        final String hintSnap = "authorizationStateWaitOtherDeviceConfirmation".equals(stateSnap)
                ? qrAuthLink
                : passwordHint;
        mainHandler.post(() -> {
            for (UpdateListener l : listeners) {
                l.onAuthorizationStateChanged(stateSnap, hintSnap);
            }
        });
    }

    @Override
    public void onAuthError(final int code, final String message) {
        mainHandler.post(() -> {
            for (UpdateListener l : listeners) {
                l.onError(code, message);
            }
        });
    }

    public synchronized void requestQrCodeAuthentication() {
        qrLoginRequested = true;
        queuedPhoneNumber = null;
        if (resetting || ExteriaAuthBridge.isPending()) return;
        if ("authorizationStateWaitOtherDeviceConfirmation".equals(currentAuthState)) {
            ExteriaAuthBridge.refreshQr();
            return;
        }
        if ("authorizationStateWaitPhoneNumber".equals(currentAuthState)) {
            ExteriaAuthBridge.startQr();
        }
    }

    public synchronized void switchToPhoneAuthentication() {
        qrLoginRequested = false;
        qrAuthLink = "";
        ExteriaAuthBridge.reset();
        if ("authorizationStateWaitOtherDeviceConfirmation".equals(currentAuthState)) {
            resetClient();
        }
    }

    public synchronized void sendPhoneNumber(String phone) {
        qrLoginRequested = false;
        if (resetting || ExteriaAuthBridge.isPending()) return;
        if ("authorizationStateWaitOtherDeviceConfirmation".equals(currentAuthState)) {
            queuedPhoneNumber = phone;
            resetClient();
            return;
        }
        if (!"authorizationStateWaitPhoneNumber".equals(currentAuthState)) {
            queuedPhoneNumber = phone;
            return;
        }
        queuedPhoneNumber = null;
        int st = ExteriaAuthBridge.submitPhone(phone);
        if (st != 0) onAuthError(400, "Invalid phone number or state (" + st + ")");
    }

    public synchronized void sendAuthCode(String code) {
        if (resetting || ExteriaAuthBridge.isPending()) return;
        int st = ExteriaAuthBridge.submitCode(code);
        if (st != 0) onAuthError(400, "Invalid code state (" + st + ")");
    }

    public synchronized void sendAuthPassword(String password) {
        if (resetting || pendingPasswordRequest != null) return;
        if (!AUTH_WAIT_PASSWORD.equals(currentAuthState) || clientPtr == 0) {
            onAuthError(400, "Telegram is no longer waiting for a password.");
            return;
        }
        if (password == null || password.length() == 0) {
            onAuthError(400, "Enter your two-step verification password.");
            return;
        }
        try {
            String extra = PASSWORD_REQUEST_PREFIX + (++passwordRequestSequence);
            JSONObject req = new JSONObject();
            req.put("@type", "checkAuthenticationPassword");
            req.put("password", password);
            req.put("@extra", extra);
            pendingPasswordRequest = extra;
            send(req);
        } catch (JSONException e) {
            onAuthError(500, "Could not submit the password.");
        }
    }

    public synchronized void registerNewUser(String firstName, String lastName) {
        if (resetting || ExteriaAuthBridge.isPending()) return;
        int st = ExteriaAuthBridge.submitSignup(firstName, lastName != null ? lastName : "");
        if (st != 0) onAuthError(400, "Invalid registration state (" + st + ")");
    }

    private void loadScopeNotificationSettings() {
        queryScopeSetting("notificationSettingsScopePrivateChats", "scope_private");
        queryScopeSetting("notificationSettingsScopeGroupChats", "scope_group");
        queryScopeSetting("notificationSettingsScopeChannelChats", "scope_channel");
    }

    private void queryScopeSetting(String scopeType, String extraTag) {
        try {
            JSONObject scope = new JSONObject();
            scope.put("@type", scopeType);
            JSONObject req = new JSONObject();
            req.put("@type", "getScopeNotificationSettings");
            req.put("scope", scope);
            req.put("@extra", extraTag);
            send(req);
        } catch (Exception ignored) {}
    }

    public void fetchChat(long chatId) {
        if (chatId == 0) return;
        try {
            JSONObject req = new JSONObject();
            req.put("@type", "getChat");
            req.put("chat_id", chatId);
            send(req);
        } catch (Exception ignored) {}
    }

    /** Loads profile fields for a user, or for the signed-in account when userId is 0. */
    public synchronized String requestUserProfile(long userId, UserProfileListener listener) {
        if (userId < 0 || listener == null || resetting || clientPtr == 0 || !AUTH_READY.equals(currentAuthState)) {
            return null;
        }
        try {
            String tag = PROFILE_REQUEST_PREFIX + (++profileRequestSequence);
            JSONObject req = new JSONObject();
            req.put("@type", userId == 0 ? "getMe" : "getUser");
            if (userId > 0) req.put("user_id", userId);
            req.put("@extra", tag);
            profileRequests.put(tag, new ProfileRequest(userId, listener));
            send(req);
            return tag;
        } catch (JSONException ignored) {
            return null;
        }
    }

    public synchronized void cancelUserProfileRequest(String tag) {
        profileRequests.remove(tag);
    }

    public synchronized String requestAction(JSONObject request, ActionReply reply) {
        return requestAction(request, reply, null);
    }

    private synchronized String requestAction(JSONObject request, ActionReply reply, ActionReply applyResult) {
        return requestAction(request, reply, applyResult, ACTION_TIMEOUT_MS);
    }

    private synchronized String requestAction(JSONObject request, ActionReply reply, ActionReply applyResult,
                                              long timeoutMs) {
        if (request == null || reply == null || resetting || clientPtr == 0 || !AUTH_READY.equals(currentAuthState)) {
            return null;
        }
        try {
            String tag = ACTION_REQUEST_PREFIX + (++actionSequence);
            request.put("@extra", tag);
            Runnable timeout = () -> finishAction(tag, null);
            actionRequests.put(tag, new PendingAction(reply, timeout, applyResult));
            mainHandler.postDelayed(timeout, timeoutMs);
            send(request);
            return tag;
        } catch (JSONException e) {
            return null;
        }
    }

    public synchronized void cancelAction(String tag) {
        PendingAction action = actionRequests.remove(tag);
        if (action != null) mainHandler.removeCallbacks(action.timeout);
    }

    private synchronized void finishAction(String tag, JSONObject result) {
        PendingAction action = actionRequests.remove(tag);
        if (action == null) return;
        mainHandler.removeCallbacks(action.timeout);
        if (action.applyResult != null) action.applyResult.onResult(tag, result);
        mainHandler.post(() -> action.reply.onResult(tag, result));
    }

    private void clearActions() {
        polls.clear();
        senderChanges.clear();
        unconfirmedSenders.clear();
        mainHandler.removeCallbacks(loadEmojiBatch);
        emojiQueued.clear();
        emojiInFlight.clear();
        emojiNotFound.clear();
        for (String tag : new ArrayList<>(actionRequests.keySet())) finishAction(tag, null);
    }

    public StickerAsset getCustomEmoji(long id) { return customEmoji.get(id); }

    public synchronized void loadCustomEmoji(long id) {
        if (id == 0L || !AUTH_READY.equals(currentAuthState) || customEmoji.get(id) != null
                || emojiInFlight.contains(id) || emojiQueued.size() >= 100) return;
        Long absent = emojiNotFound.get(id);
        if (absent != null && absent > SystemClock.uptimeMillis()) return;
        if (emojiQueued.add(id) && emojiQueued.size() == 1) mainHandler.postDelayed(loadEmojiBatch, 35L);
    }

    private synchronized void requestEmojiBatch() {
        if (emojiQueued.isEmpty()) return;
        Set<Long> ids = new HashSet<>(emojiQueued);
        emojiQueued.clear();
        emojiInFlight.addAll(ids);
        JSONArray raw = new JSONArray();
        for (Long id : ids) raw.put(id.toString());
        try {
            String tag = requestAction(new JSONObject().put("@type", "getCustomEmojiStickers")
                    .put("custom_emoji_ids", raw), (request, result) -> acceptEmojiBatch(ids, result));
            if (tag != null) return;
        } catch (JSONException ignored) {}
        acceptEmojiBatch(ids, null);
    }

    private synchronized void acceptEmojiBatch(Set<Long> ids, JSONObject result) {
        if (!AUTH_READY.equals(currentAuthState)) return;
        boolean changed = false;
        JSONArray entries = result == null ? null : result.optJSONArray("stickers");
        if (entries != null) for (int i = 0; i < entries.length(); i++) {
            StickerAsset asset = StickerAsset.fromJson(entries.optJSONObject(i));
            if (asset == null || !ids.contains(asset.customEmojiId)) continue;
            customEmoji.put(asset.customEmojiId, asset);
            changed = true;
        }
        emojiInFlight.removeAll(ids);
        long retryAt = SystemClock.uptimeMillis() + 30000L;
        for (Long id : ids) if (customEmoji.get(id) == null) emojiNotFound.put(id, retryAt);
        if (changed) mainHandler.post(() -> {
            for (UpdateListener listener : listeners) listener.onCustomEmojiUpdated();
        });
    }

    public String requestChatSenders(long chatId, ActionReply reply) {
        if (chatId == 0L) return null;
        try {
            return requestAction(new JSONObject().put("@type", "getChatAvailableMessageSenders").put("chat_id", chatId), reply);
        } catch (JSONException e) {
            return null;
        }
    }

    public synchronized boolean isChangingSender(long chatId) { return senderChanges.contains(chatId); }
    public synchronized boolean isSenderUnconfirmed(long chatId) { return unconfirmedSenders.contains(chatId); }

    public synchronized String setChatSender(long chatId, ChatSender sender, ActionReply reply) {
        if (chatId == 0L || sender == null || sender.needsPremium || !senderChanges.add(chatId)) return null;
        try {
            String request = requestAction(new JSONObject().put("@type", "setChatMessageSender")
                    .put("chat_id", chatId).put("message_sender_id", sender.toJson()), reply,
                    (tag, result) -> finishSenderChange(chatId, sender, result));
            if (request != null) return request;
        } catch (JSONException ignored) {}
        senderChanges.remove(chatId);
        return null;
    }

    private void finishSenderChange(long chatId, ChatSender sender, JSONObject result) {
        if (!senderChanges.remove(chatId)) return;
        ChatItem chat = chatMap.get(chatId);
        if (result != null && "ok".equals(result.optString("@type"))) {
            if (chat != null) chat.messageSender = sender;
            unconfirmedSenders.remove(chatId);
        } else if (result == null) {
            // A timeout doesn't prove the old sender is still selected.
            unconfirmedSenders.add(chatId);
            try {
                send(new JSONObject().put("@type", "getChat").put("chat_id", chatId)
                        .put("@extra", SENDER_REFRESH_PREFIX + chatId));
            } catch (JSONException ignored) {}
        }
        notifyChatsUpdated();
    }

    public String requestProfileMusic(long userId, int offset, int limit, ActionReply reply) {
        if (userId <= 0 || offset < 0 || limit <= 0) return null;
        try {
            return requestAction(new JSONObject().put("@type", "getUserProfileAudios").put("user_id", userId)
                    .put("offset", offset).put("limit", Math.min(100, limit)), reply);
        } catch (JSONException e) {
            return null;
        }
    }

    public ChatItem getPrivateChat(long userId) {
        ChatItem chat = chatMap.get(userId);
        return chat != null && chat.peerUserId == userId ? chat : null;
    }

    public String openPrivateChat(long userId, ActionReply reply) {
        if (userId <= 0) return null;
        try {
            return requestAction(new JSONObject().put("@type", "createPrivateChat").put("user_id", userId).put("force", false), reply,
                    (tag, result) -> { if (result != null && "chat".equals(result.optString("@type"))) parseAndStoreChat(result); });
        } catch (JSONException e) { return null; }
    }

    public String requestChatMedia(long chatId, String filter, long cursor, int offset, int limit, MediaPageReply reply) {
        if (chatId == 0) return null;
        try {
            JSONObject request = new JSONObject().put("@type", "searchChatMessages").put("chat_id", chatId)
                    .put("filter", new JSONObject().put("@type", "searchMessagesFilter" + filter))
                    .put("query", "").put("from_message_id", cursor).put("offset", offset).put("limit", limit);
            List<MessageItem> messages = new ArrayList<>();
            return requestAction(request, (tag, result) -> {
                boolean ok = result != null && "foundChatMessages".equals(result.optString("@type"));
                reply.onResult(tag, ok ? messages : null, ok ? result.optLong("next_from_message_id") : 0L, ok ? null : result);
            }, (tag, result) -> {
                JSONArray items = result == null ? null : result.optJSONArray("messages");
                if (items != null) for (int i = 0; i < items.length() && i < limit; i++) {
                    JSONObject entry = items.optJSONObject(i);
                    if (entry != null) messages.add(parseMessage(entry));
                }
            });
        } catch (JSONException e) { return null; }
    }

    public String setProfilePhoto(File file, ActionReply reply) {
        if (!isValidLocalFile(file)) return null;
        try {
            JSONObject photo = new JSONObject().put("@type", "inputChatPhotoStatic").put("photo", inputLocalFile(file));
            return requestAction(new JSONObject().put("@type", "setProfilePhoto").put("photo", photo)
                    .put("is_public", false), reply);
        } catch (JSONException e) {
            return null;
        }
    }

    public void fetchRepliedMessage(long chatId, long messageId) {
        if (chatId == 0 || messageId <= 0) return;
        String key = chatId + "_" + messageId;
        if (messageCache.get(key) != null || !inFlightMessageFetches.add(key)) return;
        try {
            JSONObject req = new JSONObject();
            req.put("@type", "getMessage");
            req.put("chat_id", chatId);
            req.put("message_id", messageId);
            req.put("@extra", "get_reply_" + key);
            send(req);
        } catch (Exception ignored) {
            inFlightMessageFetches.remove(key);
        }
    }

    public synchronized void loadChats(int listId, int limit) {
        if (!AUTH_READY.equals(currentAuthState) || clientPtr == 0 || resetting || listId < ChatFolder.ARCHIVE
                || finishedChatLists.contains(listId) || !loadingChatLists.add(listId)) return;
        try {
            JSONObject req = new JSONObject();
            req.put("@type", "loadChats");
            req.put("chat_list", chatListObject(listId));
            req.put("limit", limit);
            req.put("@extra", CHAT_LOAD_PREFIX + listId);
            send(req);
            notifyChatsUpdated();
        } catch (JSONException e) {
            loadingChatLists.remove(listId);
        }
    }

    private static JSONObject chatListObject(int id) throws JSONException {
        if (id == ChatFolder.MAIN) return new JSONObject().put("@type", "chatListMain");
        if (id == ChatFolder.ARCHIVE) return new JSONObject().put("@type", "chatListArchive");
        return new JSONObject().put("@type", "chatListFolder").put("chat_folder_id", id);
    }

    public void requestChatFolder(int folderId) {
        if (folderId <= 0) return;
        try {
            send(new JSONObject().put("@type", "getChatFolder").put("chat_folder_id", folderId)
                    .put("@extra", FOLDER_DETAILS_PREFIX + folderId));
        } catch (JSONException ignored) {}
    }

    public void saveChatFolder(int folderId, JSONObject folder) {
        try {
            JSONObject req = new JSONObject().put("@type", folderId > 0 ? "editChatFolder" : "createChatFolder")
                    .put("folder", folder);
            if (folderId > 0) req.put("chat_folder_id", folderId);
            send(req);
        } catch (JSONException ignored) {}
    }

    public void deleteChatFolder(int folderId) {
        if (folderId <= 0) return;
        try {
            send(new JSONObject().put("@type", "deleteChatFolder").put("chat_folder_id", folderId)
                    .put("leave_chat_ids", new JSONArray()));
        } catch (JSONException ignored) {}
    }

    public void getChatHistory(long chatId, long fromMessageId, int limit) {
        getChatHistory(chatId, fromMessageId, 0, limit);
    }

    public void getChatHistory(long chatId, long fromMessageId, int offset, int limit) {
        try {
            JSONObject req = new JSONObject();
            req.put("@type", "getChatHistory");
            req.put("chat_id", chatId);
            req.put("from_message_id", fromMessageId);
            req.put("offset", offset);
            req.put("limit", limit);
            req.put("only_local", false);
            req.put("@extra", HISTORY_PREFIX + chatId + "_" + fromMessageId);
            send(req);
        } catch (Exception ignored) {}
    }

    public void getTopicHistory(long chatId, int topicId, long fromMessageId, int offset, int limit) {
        if (chatId == 0L || topicId <= 0) return;
        try {
            JSONObject req = new JSONObject();
            req.put("@type", "getForumTopicHistory");
            req.put("chat_id", chatId);
            req.put("forum_topic_id", topicId);
            req.put("from_message_id", fromMessageId);
            req.put("offset", offset);
            req.put("limit", limit);
            req.put("@extra", TOPIC_HISTORY_PREFIX + chatId + "_" + topicId + "_" + fromMessageId);
            send(req);
        } catch (Exception ignored) {}
    }

    public synchronized List<ForumTopicItem> getCachedForumTopics(long chatId) {
        List<ForumTopicItem> cached = forumTopics.get(chatId);
        return cached == null ? Collections.<ForumTopicItem>emptyList() : new ArrayList<>(cached);
    }

    public void requestForumTopics(long chatId, boolean refresh) {
        if (chatId == 0L) return;
        if (!refresh) {
            List<ForumTopicItem> cached = forumTopics.get(chatId);
            if (cached != null && !cached.isEmpty()) {
                mainHandler.post(() -> {
                    for (UpdateListener listener : listeners) listener.onForumTopicsUpdated(chatId);
                });
                return;
            }
        }
        try {
            JSONObject req = new JSONObject().put("@type", "getForumTopics").put("chat_id", chatId)
                    .put("query", "").put("icon_custom_emoji_id", 0L).put("exclude_open", false)
                    .put("exclude_closed", false).put("offset_date", 0).put("offset_message_id", 0)
                    .put("offset_forum_topic_id", 0).put("limit", 100)
                    .put("@extra", "forum_topics_" + chatId);
            send(req);
        } catch (JSONException ignored) {}
    }

    public String createForumTopic(long chatId, String name, ActionReply reply) {
        if (chatId == 0L || name == null || name.trim().isEmpty()) return null;
        try {
            JSONObject req = new JSONObject().put("@type", "createForumTopic").put("chat_id", chatId)
                    .put("name", name.trim()).put("is_name_implicit", false)
                    .put("icon", new JSONObject().put("@type", "forumTopicIcon").put("color", 0x6FB9F0)
                            .put("custom_emoji_id", 0L));
            return requestAction(req, reply);
        } catch (JSONException e) { return null; }
    }

    public String searchChats(String query, boolean includePublic, ActionReply reply) {
        try {
            JSONObject req = new JSONObject().put("@type", includePublic ? "searchPublicChats" : "searchChatsOnServer")
                    .put("query", query);
            if (!includePublic) req.put("limit", 40);
            return requestAction(req, reply);
        } catch (JSONException e) { return null; }
    }

    public String searchMessages(String query, String offset, boolean publicPosts, ActionReply reply) {
        try {
            JSONObject req = new JSONObject().put("@type", publicPosts ? "searchPublicPosts" : "searchMessages")
                    .put("query", query).put("offset", offset).put("limit", 30);
            if (publicPosts) req.put("star_count", 0);
            return requestAction(req, reply);
        } catch (JSONException e) { return null; }
    }

    public String searchPreview(JSONObject message) {
        if (isEphemeralMessage(message)) return "[View-once message]";
        String preview = extractMessagePreview(message);
        return preview.length() <= 200 ? preview : preview.substring(0, 200) + "…";
    }

    public String openSavedMessages(ActionReply reply) {
        long self = myUserId;
        if (self > 0L) return createSavedChat(self, reply);
        try {
            return requestAction(new JSONObject().put("@type", "getMe"), (tag, result) -> {
                long ownId = result != null && "user".equals(result.optString("@type")) ? result.optLong("id") : 0;
                if (ownId <= 0L) {
                    reply.onResult(tag, result);
                    return;
                }
                String next = createSavedChat(ownId, (ignored, chat) -> reply.onResult(tag, chat));
                if (next == null) reply.onResult(tag, null);
            });
        } catch (JSONException e) { return null; }
    }

    private String createSavedChat(long self, ActionReply reply) {
        try {
            return requestAction(new JSONObject().put("@type", "createPrivateChat").put("user_id", self)
                    .put("force", true), reply, (tag, result) -> {
                if (result != null && "chat".equals(result.optString("@type")) && result.optLong("id") != 0L) {
                    parseAndStoreChat(result);
                }
            });
        } catch (JSONException e) { return null; }
    }

    public boolean isExportRestricted(MessageItem message) {
        if (ThemeManager.isBypassProtected()) return false;
        ChatItem chat = chatMap.get(message.chatId);
        return message.isEphemeral || (chat != null && chat.hasProtectedContent);
    }

    public boolean bypassProtected() {
        return ThemeManager.isBypassProtected();
    }

    public static boolean permitsMessageAction(JSONObject properties, String field) {
        if (ThemeManager.isBypassProtected()) {
            return properties != null && "messageProperties".equals(properties.optString("@type"))
                    && (properties.optBoolean(field)
                    || ("can_be_saved".equals(field) && properties.has("can_be_saved"))
                    || ("can_be_forwarded".equals(field) && properties.has("can_be_forwarded"))
                    || ("can_be_copied".equals(field) && properties.has("can_be_copied")));
        }
        return properties != null && "messageProperties".equals(properties.optString("@type"))
                && !properties.optBoolean("has_protected_content_by_other_user")
                && !properties.optBoolean("has_protected_content_by_current_user") && properties.optBoolean(field);
    }

    public String forwardMessage(MessageItem message, long destination, ActionReply reply) {
        if (destination == 0L || message.chatId == 0L || message.id <= 0L || isExportRestricted(message)) return null;
        return requestMessageProperties(message.chatId, message.id, (tag, properties) -> {
            if (!permitsMessageAction(properties, "can_be_forwarded") || isExportRestricted(message)) {
                reply.onResult(tag, null);
                return;
            }
            String forwarded = sendForward(message, destination, (ignored, result) -> reply.onResult(tag, result));
            if (forwarded == null) reply.onResult(tag, null);
        });
    }

    private synchronized String sendForward(MessageItem message, long destination, ActionReply reply) {
        if (senderChanges.contains(destination) || unconfirmedSenders.contains(destination)) return null;
        ChatItem sourceChat = chatMap.get(message.chatId);
        boolean copy = ThemeManager.isBypassProtected()
                && (message.isEphemeral || message.isViewOnce || (sourceChat != null && sourceChat.hasProtectedContent));
        try {
            return requestAction(new JSONObject().put("@type", "forwardMessages").put("chat_id", destination)
                    .put("from_chat_id", message.chatId).put("message_ids", new JSONArray().put(message.id))
                    .put("send_copy", copy).put("remove_caption", false), reply);
        } catch (JSONException e) { return null; }
    }

    private static boolean isEphemeralMessage(JSONObject message) {
        JSONObject content = message.optJSONObject("content");
        return (message.has("self_destruct_type") && !message.isNull("self_destruct_type"))
                || (content != null && content.optBoolean("is_secret"));
    }

    public boolean sendTextMessage(long chatId, String text, long replyToMessageId) {
        return sendFormattedMessage(chatId, TextFormatHelper.parseMarkdownForTdLib(text), replyToMessageId);
    }

    public boolean sendFormattedMessage(long chatId, TextFormatHelper.FormattedPayload text, long replyToMessageId) {
        return sendFormattedMessage(chatId, text, replyToMessageId, 0);
    }

    public boolean sendFormattedMessage(long chatId, TextFormatHelper.FormattedPayload text, long replyToMessageId,
                                        int forumTopicId) {
        try {
            JSONObject content = new JSONObject().put("@type", "inputMessageText").put("text", formattedText(text));
            return sendMessageRequest(chatId, content, replyToMessageId, forumTopicId);
        } catch (JSONException e) {
            return false;
        }
    }

    public boolean sendFormattedMessageInThread(long chatId, long threadId, TextFormatHelper.FormattedPayload text,
                                                long replyToMessageId) {
        try {
            JSONObject content = new JSONObject().put("@type", "inputMessageText").put("text", formattedText(text));
            return sendMessageRequest(chatId, content, replyToMessageId, 0, threadId);
        } catch (JSONException e) {
            return false;
        }
    }

    public boolean sendSticker(long chatId, int fileId, int width, int height, String emoji, long replyToMessageId) {
        return sendSticker(chatId, fileId, width, height, emoji, replyToMessageId, 0);
    }

    public boolean sendSticker(long chatId, int fileId, int width, int height, String emoji, long replyToMessageId,
                               int forumTopicId) {
        return sendStickerInternal(chatId, 0L, fileId, width, height, emoji, replyToMessageId, forumTopicId);
    }

    public boolean sendStickerInThread(long chatId, long threadId, int fileId, int width, int height, String emoji,
                                       long replyToMessageId) {
        return sendStickerInternal(chatId, threadId, fileId, width, height, emoji, replyToMessageId, 0);
    }

    private boolean sendStickerInternal(long chatId, long threadId, int fileId, int width, int height, String emoji,
                                        long replyToMessageId, int forumTopicId) {
        if (fileId <= 0) return false;
        try {
            JSONObject file = new JSONObject().put("@type", "inputFileId").put("id", fileId);
            JSONObject sticker = new JSONObject().put("@type", "inputSticker").put("sticker", file)
                    .put("width", Math.max(0, width)).put("height", Math.max(0, height));
            JSONObject content = new JSONObject().put("@type", "inputMessageSticker").put("sticker", sticker)
                    .put("emoji", emoji == null ? "" : emoji);
            return sendMessageRequest(chatId, content, replyToMessageId, forumTopicId, threadId);
        } catch (JSONException e) {
            return false;
        }
    }

    public String requestMessageProperties(long chatId, long messageId, ActionReply reply) {
        if (chatId == 0L || messageId <= 0L) return null;
        try {
            return requestAction(new JSONObject().put("@type", "getMessageProperties").put("chat_id", chatId)
                    .put("message_id", messageId), reply);
        } catch (JSONException e) {
            return null;
        }
    }

    public String requestMessageReadDate(long chatId, long messageId, ActionReply reply) {
        if (chatId == 0L || messageId <= 0L) return null;
        try {
            return requestAction(new JSONObject().put("@type", "getMessageReadDate").put("chat_id", chatId)
                    .put("message_id", messageId), reply);
        } catch (JSONException e) {
            return null;
        }
    }

    public String requestMessageThread(long chatId, long messageId, ActionReply reply) {
        if (chatId == 0L || messageId <= 0L) return null;
        try {
            return requestAction(new JSONObject().put("@type", "getMessageThread")
                    .put("chat_id", chatId).put("message_id", messageId), reply);
        } catch (JSONException e) { return null; }
    }

    /** Fetch comments/thread history; for a channel call with channel chat id and post message id. */
    public String requestMessageThreadHistory(long chatId, long messageId, long fromMessageId, int offset, int limit,
                                              MediaPageReply reply) {
        if (chatId == 0L || messageId <= 0L) return null;
        try {
            JSONObject request = new JSONObject().put("@type", "getMessageThreadHistory")
                    .put("chat_id", chatId).put("message_id", messageId)
                    .put("from_message_id", fromMessageId).put("offset", offset).put("limit", limit);
            final List<MessageItem> parsed = new ArrayList<>();
            return requestAction(request, (tag, result) -> {
                boolean ok = result != null && "messages".equals(result.optString("@type"));
                reply.onResult(tag, ok ? parsed : null, ok ? result.optLong("total_count", 0L) : 0L, ok ? null : result);
            }, (tag, result) -> {
                if (result != null && "messages".equals(result.optString("@type"))) {
                    parsed.addAll(parseMessageList(result));
                }
            });
        } catch (JSONException e) { return null; }
    }

    /** Send a comment into a discussion-group message thread (messageTopicThread). */
    public String sendThreadMessage(long chatId, long threadId, TextFormatHelper.FormattedPayload text,
                                    ActionReply reply) {
        return sendThreadMessage(chatId, threadId, 0L, text, reply);
    }

    public String sendThreadMessage(long chatId, long threadId, long replyToMessageId,
                                    TextFormatHelper.FormattedPayload text, ActionReply reply) {
        if (chatId == 0L || threadId <= 0L || text == null || text.text.trim().isEmpty()) return null;
        try {
            JSONObject request = new JSONObject().put("@type", "sendMessage").put("chat_id", chatId)
                    .put("topic_id", new JSONObject().put("@type", "messageTopicThread")
                            .put("message_thread_id", threadId))
                    .put("input_message_content", new JSONObject().put("@type", "inputMessageText")
                            .put("text", formattedText(text)));
            if (replyToMessageId > 0L) {
                request.put("reply_to", new JSONObject().put("@type", "inputMessageReplyToMessage")
                        .put("message_id", replyToMessageId));
            }
            return requestAction(request, reply, (tag, result) -> {
                if (result != null && "message".equals(result.optString("@type"))) {
                    notifySentMessage(parseMessage(result), 0L);
                }
            });
        } catch (JSONException e) { return null; }
    }

    /** Recent messages of a chat/channel (used by the channel profile overview). */
    public String requestChatHistory(long chatId, long fromMessageId, int offset, int limit, MediaPageReply reply) {
        if (chatId == 0L) return null;
        try {
            JSONObject request = new JSONObject().put("@type", "getChatHistory").put("chat_id", chatId)
                    .put("from_message_id", fromMessageId).put("offset", offset).put("limit", limit)
                    .put("only_local", false);
            final List<MessageItem> parsed = new ArrayList<>();
            return requestAction(request, (tag, result) -> {
                boolean ok = result != null && "messages".equals(result.optString("@type"));
                reply.onResult(tag, ok ? parsed : null, 0L, ok ? null : result);
            }, (tag, result) -> {
                if (result != null && "messages".equals(result.optString("@type"))) {
                    parsed.addAll(parseMessageList(result));
                }
            });
        } catch (JSONException e) { return null; }
    }

    /** Search text inside one chat or channel. Results are returned newest-first. */
    public String searchChatMessages(long chatId, String query, long fromMessageId, int offset, int limit,
                                     MediaPageReply reply) {
        if (chatId == 0L || query == null || query.trim().isEmpty()) return null;
        try {
            JSONObject request = new JSONObject().put("@type", "searchChatMessages").put("chat_id", chatId)
                    .put("topic_id", JSONObject.NULL).put("sender_id", JSONObject.NULL)
                    .put("query", query.trim()).put("from_message_id", fromMessageId)
                    .put("offset", offset).put("limit", limit)
                    .put("filter", new JSONObject().put("@type", "searchMessagesFilterEmpty"));
            final List<MessageItem> parsed = new ArrayList<>();
            final long[] next = {0L};
            return requestAction(request, (tag, result) -> {
                boolean ok = result != null && "foundChatMessages".equals(result.optString("@type"));
                reply.onResult(tag, ok ? parsed : null, ok ? next[0] : 0L, ok ? null : result);
            }, (tag, result) -> {
                if (result != null && "foundChatMessages".equals(result.optString("@type"))) {
                    parsed.addAll(parseMessageList(result));
                    next[0] = result.optLong("next_from_message_id", 0L);
                }
            });
        } catch (JSONException e) { return null; }
    }

    public String requestInlineQuery(long botUserId, long chatId, String query, String offset, ActionReply reply) {
        if (botUserId <= 0L || chatId == 0L || query == null) return null;
        try {
            JSONObject request = new JSONObject().put("@type", "getInlineQueryResults")
                    .put("bot_user_id", botUserId).put("chat_id", chatId)
                    .put("user_location", JSONObject.NULL)
                    .put("query", query).put("offset", offset == null ? "" : offset);
            return requestAction(request, reply);
        } catch (JSONException e) {
            return null;
        }
    }

    public String sendInlineResultInThread(long chatId, long threadId, long queryId, String resultId,
                                           long replyToMessageId, boolean hideViaBot, ActionReply reply) {
        if (chatId == 0L || threadId <= 0L || queryId == 0L || resultId == null || resultId.isEmpty()) return null;
        if (!canSubmitMessage(chatId)) return null;
        try {
            JSONObject request = new JSONObject().put("@type", "sendInlineQueryResultMessage")
                    .put("chat_id", chatId).put("options", JSONObject.NULL)
                    .put("query_id", String.valueOf(queryId)).put("result_id", resultId)
                    .put("hide_via_bot", hideViaBot)
                    .put("topic_id", MessageRequests.threadTopic(threadId));
            if (replyToMessageId > 0) {
                request.put("reply_to", new JSONObject().put("@type", "inputMessageReplyToMessage")
                        .put("message_id", replyToMessageId));
            }
            return requestAction(request, reply, (tag, result) -> {
                if (result != null && "message".equals(result.optString("@type"))) {
                    notifySentMessage(parseMessage(result), 0L);
                }
            });
        } catch (JSONException e) {
            return null;
        }
    }

    public String sendInlineResult(long chatId, long queryId, String resultId, long replyToMessageId,
                                   int forumTopicId, boolean hideViaBot, ActionReply reply) {
        if (chatId == 0L || queryId == 0L || resultId == null || resultId.isEmpty()) return null;
        if (!canSubmitMessage(chatId)) return null;
        try {
            JSONObject request = new JSONObject().put("@type", "sendInlineQueryResultMessage")
                    .put("chat_id", chatId).put("options", JSONObject.NULL)
                    .put("query_id", String.valueOf(queryId)).put("result_id", resultId)
                    .put("hide_via_bot", hideViaBot);
            if (forumTopicId > 0) request.put("topic_id", MessageRequests.topic(forumTopicId));
            if (replyToMessageId > 0) {
                request.put("reply_to", new JSONObject().put("@type", "inputMessageReplyToMessage")
                        .put("message_id", replyToMessageId));
            }
            return requestAction(request, reply, (tag, result) -> {
                if (result != null && "message".equals(result.optString("@type"))) {
                    notifySentMessage(parseMessage(result), 0L);
                }
            });
        } catch (JSONException e) {
            return null;
        }
    }

    public File preserveViewOnceFile(long chatId, long messageId, int fileId, String path) {
        if (path == null || path.isEmpty()) return null;
        File source = new File(path);
        if (!source.isFile()) return null;
        if (appContext == null) return source;
        File directory = new File(appContext.getFilesDir(), "viewonce");
        if (!directory.isDirectory() && !directory.mkdirs()) return source;
        File target = new File(directory, chatId + "_" + messageId + "_" + fileId + ".bin");
        if (target.isFile() && target.length() == source.length()) return target;
        try (FileInputStream in = new FileInputStream(source);
             FileOutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[32768];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            return target;
        } catch (IOException e) {
            return source;
        }
    }

    public void burnViewOnceLocal(long chatId, long messageId) {
        if (appContext == null) return;
        File directory = new File(appContext.getFilesDir(), "viewonce");
        File[] files = directory.listFiles();
        if (files == null) return;
        String prefix = chatId + "_" + messageId + "_";
        for (File file : files) {
            if (file.getName().startsWith(prefix)) file.delete();
        }
    }

    public String editMessage(MessageItem message, TextFormatHelper.FormattedPayload edit, ActionReply reply) {
        if (message == null || edit == null || message.chatId == 0L || message.id <= 0L
                || (!message.isTextMessage && !message.hasEditableCaption())) return null;
        try {
            JSONObject formatted = formattedText(edit);
            JSONObject request = new JSONObject().put("chat_id", message.chatId).put("message_id", message.id);
            if (message.isTextMessage) {
                if (edit.text.trim().isEmpty()) return null;
                request.put("@type", "editMessageText").put("input_message_content",
                        new JSONObject().put("@type", "inputMessageText").put("text", formatted));
            } else {
                request.put("@type", "editMessageCaption").put("caption", formatted)
                        .put("show_caption_above_media", message.captionAboveMedia);
            }
            return requestAction(request, reply, (tag, result) -> {
                if (result != null && "message".equals(result.optString("@type"))) notifyMessageEdited(parseMessage(result));
            });
        } catch (JSONException e) {
            return null;
        }
    }

    public boolean sendMediaMessage(long chatId, int mediaType, File file, String caption, long replyToMessageId) {
        return sendMediaMessage(chatId, mediaType, file, caption, replyToMessageId, 0);
    }

    public boolean sendMediaMessage(long chatId, int mediaType, File file, String caption, long replyToMessageId,
                                    int forumTopicId) {
        return sendMediaMessageInternal(chatId, 0L, mediaType, file, caption, replyToMessageId, forumTopicId);
    }

    public boolean sendMediaMessageInThread(long chatId, long threadId, int mediaType, File file, String caption,
                                            long replyToMessageId) {
        return sendMediaMessageInternal(chatId, threadId, mediaType, file, caption, replyToMessageId, 0);
    }

    private boolean sendMediaMessageInternal(long chatId, long threadId, int mediaType, File file, String caption,
                                             long replyToMessageId, int forumTopicId) {
        if (!isValidLocalFile(file)) return false;
        try {
            JSONObject content;
            switch (mediaType) {
                case MessageItem.MEDIA_PHOTO:
                    content = newMediaContent("Photo", "photo", file, new JSONObject());
                    break;
                case MessageItem.MEDIA_VIDEO:
                    content = newMediaContent("Video", "video", file, new JSONObject());
                    break;
                case MessageItem.MEDIA_DOCUMENT:
                    content = newMediaContent("Document", "document", file,
                            new JSONObject().put("disable_content_type_detection", true));
                    break;
                default:
                    return false;
            }
            content.put("caption", buildFormattedTextJson(caption));
            return sendMessageRequest(chatId, content, replyToMessageId, forumTopicId, threadId);
        } catch (JSONException e) {
            return false;
        }
    }

    /** Sends up to 10 photos as one Telegram album; the caption is attached to the first item. */
    public String sendMediaAlbum(long chatId, List<File> files, String caption, long replyToMessageId,
                                 int forumTopicId, ActionReply reply) {
        return sendMediaAlbumInternal(chatId, 0L, files, caption, replyToMessageId, forumTopicId, reply);
    }

    public String sendMediaAlbumInThread(long chatId, long threadId, List<File> files, String caption,
                                         long replyToMessageId, ActionReply reply) {
        return sendMediaAlbumInternal(chatId, threadId, files, caption, replyToMessageId, 0, reply);
    }

    private String sendMediaAlbumInternal(long chatId, long threadId, List<File> files, String caption,
                                          long replyToMessageId, int forumTopicId, ActionReply reply) {
        if (files == null || files.isEmpty() || files.size() > 10 || !canSubmitMessage(chatId)) return null;
        try {
            JSONArray contents = new JSONArray();
            for (int i = 0; i < files.size(); i++) {
                File file = files.get(i);
                if (!isValidLocalFile(file)) return null;
                JSONObject content = newMediaContent("Photo", "photo", file, new JSONObject());
                String itemCaption = i == 0 && caption != null ? caption : "";
                content.put("caption", formattedText(TextFormatHelper.parseMarkdownForTdLib(itemCaption)));
                content.put("show_caption_above_media", false);
                content.put("self_destruct_type", JSONObject.NULL);
                content.put("has_spoiler", false);
                contents.put(content);
            }
            JSONObject request = new JSONObject().put("@type", "sendMessageAlbum")
                    .put("chat_id", chatId).put("input_message_contents", contents);
            if (threadId > 0L) request.put("topic_id", MessageRequests.threadTopic(threadId));
            else if (forumTopicId > 0) request.put("topic_id", MessageRequests.topic(forumTopicId));
            if (replyToMessageId > 0) {
                request.put("reply_to", new JSONObject().put("@type", "inputMessageReplyToMessage")
                        .put("message_id", replyToMessageId));
            }
            return requestAction(request, reply, (tag, result) -> {
                JSONArray messages = result == null ? null : result.optJSONArray("messages");
                if (messages != null) {
                    for (int i = 0; i < messages.length(); i++) {
                        JSONObject item = messages.optJSONObject(i);
                        if (item != null) notifySentMessage(parseMessage(item), 0L);
                    }
                }
            }, UPLOAD_TIMEOUT_MS);
        } catch (JSONException e) {
            return null;
        }
    }

    public String sendRecording(long chatId, File file, int duration, int side, boolean video, long replyToMessageId,
                                ActionReply reply) {
        return sendRecording(chatId, file, duration, side, video, replyToMessageId, 0, reply);
    }

    public String sendRecordingInThread(long chatId, long threadId, File file, int duration, int side, boolean video,
                                        long replyToMessageId, ActionReply reply) {
        if (!isValidLocalFile(file) || duration <= 0 || duration > (video ? 60 : 600)
                || (video && (side <= 0 || side > 640))) return null;
        try {
            return submitMessage(chatId, MessageRequests.recording(file, duration, side, video), replyToMessageId,
                    0, threadId, reply, UPLOAD_TIMEOUT_MS);
        } catch (JSONException e) { return null; }
    }

    public String sendRecording(long chatId, File file, int duration, int side, boolean video, long replyToMessageId,
                                int forumTopicId, ActionReply reply) {
        if (!isValidLocalFile(file) || duration <= 0 || duration > (video ? 60 : 600)
                || (video && (side <= 0 || side > 640))) return null;
        try {
            return submitMessage(chatId, MessageRequests.recording(file, duration, side, video), replyToMessageId,
                    forumTopicId, reply, UPLOAD_TIMEOUT_MS);
        } catch (JSONException e) {
            return null;
        }
    }

    public String resendMessage(MessageItem message, ActionReply reply) {
        if (message.chatId == 0L || message.id <= 0L || !message.canRetrySend) return null;
        try {
            return requestAction(new JSONObject().put("@type", "resendMessages").put("chat_id", message.chatId)
                    .put("message_ids", new JSONArray().put(message.id)), reply, (tag, result) -> {
                        JSONArray messages = result == null ? null : result.optJSONArray("messages");
                        JSONObject pending = messages == null ? null : messages.optJSONObject(0);
                        if (pending != null) notifySentMessage(parseMessage(pending), message.id);
                    });
        } catch (JSONException e) { return null; }
    }

    public String sendPoll(long chatId, String question, List<String> options, boolean anonymous, boolean multiple,
                           int correct, String explanation, long replyToMessageId, ActionReply reply) {
        return sendPoll(chatId, question, options, anonymous, multiple, correct, explanation, replyToMessageId, 0, reply);
    }

    public String sendPoll(long chatId, String question, List<String> options, boolean anonymous, boolean multiple,
                           int correct, String explanation, long replyToMessageId, int forumTopicId, ActionReply reply) {
        try {
            return submitMessage(chatId, Poll.input(question, options, anonymous, multiple, correct, explanation),
                    replyToMessageId, forumTopicId, reply);
        } catch (JSONException | IllegalArgumentException e) { return null; }
    }

    public String sendPollInThread(long chatId, long threadId, String question, List<String> options, boolean anonymous,
                                   boolean multiple, int correct, String explanation, long replyToMessageId,
                                   ActionReply reply) {
        try {
            return submitMessage(chatId, Poll.input(question, options, anonymous, multiple, correct, explanation),
                    replyToMessageId, 0, threadId, reply, ACTION_TIMEOUT_MS);
        } catch (JSONException | IllegalArgumentException e) { return null; }
    }

    public String sendRichPost(long chatId, JSONObject content, long replyToMessageId, ActionReply reply) {
        return sendRichPost(chatId, content, replyToMessageId, 0, reply);
    }

    public String sendRichPost(long chatId, JSONObject content, long replyToMessageId, int forumTopicId, ActionReply reply) {
        try { return submitMessage(chatId, content, replyToMessageId, forumTopicId, reply); }
        catch (JSONException e) { return null; }
    }

    public String sendRichPostInThread(long chatId, long threadId, JSONObject content, long replyToMessageId,
                                       ActionReply reply) {
        try { return submitMessage(chatId, content, replyToMessageId, 0, threadId, reply, ACTION_TIMEOUT_MS); }
        catch (JSONException e) { return null; }
    }

    public String requestFullRichPost(long chatId, long messageId, ActionReply reply) {
        try {
            return requestAction(new JSONObject().put("@type", "getFullRichMessage").put("chat_id", chatId)
                    .put("message_id", messageId), reply);
        } catch (JSONException e) { return null; }
    }

    /** Maps embedded media to the same viewers and file plumbing used by chat messages. */
    public MessageItem richPostMedia(JSONObject block, String media, String field, long chatId, long messageId, boolean canSave) {
        try {
            JSONObject content = new JSONObject().put("@type", "message" + media).put(field, block.optJSONObject(field));
            MessageItem entry = parseMessage(new JSONObject().put("chat_id", chatId).put("content", content)
                    .put("can_be_saved", canSave));
            entry.id = messageId;
            return entry;
        } catch (JSONException e) { return null; }
    }

    public Poll getLatestPoll(Poll snapshot) {
        Poll latest = snapshot.id == 0L ? null : polls.get(snapshot.id);
        return latest == null ? snapshot : latest;
    }

    public String changePoll(MessageItem message, int[] choices, ActionReply reply) {
        if (message.chatId == 0L || message.id <= 0L || message.poll == null || message.isSending || message.sendFailed) return null;
        try {
            JSONObject request = new JSONObject().put("chat_id", message.chatId).put("message_id", message.id);
            if (choices == null) request.put("@type", "stopPoll");
            else {
                JSONArray ids = new JSONArray();
                for (int index : choices) ids.put(index);
                request.put("@type", "setPollAnswer").put("option_ids", ids);
            }
            return requestAction(request, reply, (tag, result) -> {
                if (result != null && "ok".equals(result.optString("@type"))) fetchEditedMessage(message.chatId, message.id);
            });
        } catch (JSONException e) { return null; }
    }

    public String sendBotCallback(long chatId, long messageId, String data, String password, ActionReply reply) {
        if (chatId == 0L || messageId <= 0L || data == null) return null;
        try {
            JSONObject payload = new JSONObject();
            if (password == null) {
                payload.put("@type", "callbackQueryPayloadData").put("data", data);
            } else {
                payload.put("@type", "callbackQueryPayloadDataWithPassword")
                        .put("data", data).put("password", password);
            }
            return requestAction(new JSONObject().put("@type", "getCallbackQueryAnswer")
                    .put("chat_id", chatId).put("message_id", messageId).put("payload", payload), reply);
        } catch (JSONException e) { return null; }
    }

    private void fetchEditedMessage(long chatId, long messageId) {
        try {
            send(new JSONObject().put("@type", "getMessage").put("chat_id", chatId).put("message_id", messageId)
                    .put("@extra", "edited_message"));
        } catch (JSONException ignored) {}
    }

    public boolean sendAudioMessage(long chatId, File file, AudioInfo info, String caption, long replyToMessageId) {
        return sendAudioMessage(chatId, file, info, caption, replyToMessageId, 0);
    }

    public boolean sendAudioMessage(long chatId, File file, AudioInfo info, String caption, long replyToMessageId,
                                    int forumTopicId) {
        return sendAudioMessageInternal(chatId, 0L, file, info, caption, replyToMessageId, forumTopicId);
    }

    public boolean sendAudioMessageInThread(long chatId, long threadId, File file, AudioInfo info, String caption,
                                            long replyToMessageId) {
        return sendAudioMessageInternal(chatId, threadId, file, info, caption, replyToMessageId, 0);
    }

    private boolean sendAudioMessageInternal(long chatId, long threadId, File file, AudioInfo info, String caption,
                                             long replyToMessageId, int forumTopicId) {
        if (info == null || !isValidLocalFile(file)) return false;
        try {
            JSONObject audio = new JSONObject().put("duration", info.duration)
                    .put("title", info.title).put("performer", info.artist);
            JSONObject content = newMediaContent("Audio", "audio", file, audio);
            content.put("caption", buildFormattedTextJson(caption));
            return sendMessageRequest(chatId, content, replyToMessageId, forumTopicId, threadId);
        } catch (JSONException e) {
            return false;
        }
    }

    private synchronized boolean sendMessageRequest(long chatId, JSONObject content, long replyToMessageId) throws JSONException {
        return sendMessageRequest(chatId, content, replyToMessageId, 0, 0L);
    }

    private synchronized boolean sendMessageRequest(long chatId, JSONObject content, long replyToMessageId,
                                                    int forumTopicId) throws JSONException {
        return sendMessageRequest(chatId, content, replyToMessageId, forumTopicId, 0L);
    }

    private synchronized boolean sendMessageRequest(long chatId, JSONObject content, long replyToMessageId,
                                                    int forumTopicId, long threadId) throws JSONException {
        if (!canSubmitMessage(chatId)) return false;
        JSONObject request = messageRequest(chatId, content, replyToMessageId, forumTopicId);
        if (threadId > 0L) request.put("topic_id", MessageRequests.threadTopic(threadId));
        send(request.put("@extra", "send_message"));
        return true;
    }

    private synchronized String submitMessage(long chatId, JSONObject content, long replyToMessageId, ActionReply reply)
            throws JSONException {
        return submitMessage(chatId, content, replyToMessageId, 0, reply);
    }

    private synchronized String submitMessage(long chatId, JSONObject content, long replyToMessageId,
                                              int forumTopicId, ActionReply reply) throws JSONException {
        return submitMessage(chatId, content, replyToMessageId, forumTopicId, reply, ACTION_TIMEOUT_MS);
    }

    private synchronized String submitMessage(long chatId, JSONObject content, long replyToMessageId,
                                              int forumTopicId, ActionReply reply, long timeoutMs) throws JSONException {
        return submitMessage(chatId, content, replyToMessageId, forumTopicId, 0L, reply, timeoutMs);
    }

    private synchronized String submitMessage(long chatId, JSONObject content, long replyToMessageId,
                                              int forumTopicId, long threadId, ActionReply reply, long timeoutMs) throws JSONException {
        if (!canSubmitMessage(chatId)) return null;
        JSONObject request = messageRequest(chatId, content, replyToMessageId, forumTopicId);
        if (threadId > 0L) request.put("topic_id", MessageRequests.threadTopic(threadId));
        return requestAction(request, reply, (tag, result) -> {
            if (result != null && "message".equals(result.optString("@type"))) notifySentMessage(parseMessage(result), 0L);
        }, timeoutMs);
    }

    private boolean canSubmitMessage(long chatId) {
        return chatId != 0 && clientPtr != 0 && !resetting && AUTH_READY.equals(currentAuthState)
                && !senderChanges.contains(chatId) && !unconfirmedSenders.contains(chatId);
    }

    private static boolean isValidLocalFile(File file) {
        return file != null && file.isFile() && file.canRead() && file.length() > 0;
    }

    private static JSONObject buildFormattedTextJson(String rawCaption) throws JSONException {
        return formattedText(TextFormatHelper.parseMarkdownForTdLib(rawCaption));
    }

    private static JSONObject formattedText(TextFormatHelper.FormattedPayload payload) throws JSONException {
        JSONObject formattedCaption = new JSONObject();
        formattedCaption.put("@type", "formattedText");
        formattedCaption.put("text", payload.text);
        if (payload.entities.length() > 0) formattedCaption.put("entities", payload.entities);
        return formattedCaption;
    }

    public void deleteMessage(long chatId, long messageId) {
        try {
            JSONArray ids = new JSONArray();
            ids.put(messageId);
            JSONObject req = new JSONObject();
            req.put("@type", "deleteMessages");
            req.put("chat_id", chatId);
            req.put("message_ids", ids);
            req.put("revoke", true);
            send(req);
        } catch (Exception ignored) {}
    }

    public void markMessagesRead(long chatId, long messageId) {
        try {
            JSONArray ids = new JSONArray();
            ids.put(messageId);
            JSONObject req = new JSONObject();
            req.put("@type", "viewMessages");
            req.put("chat_id", chatId);
            req.put("message_ids", ids);
            req.put("force_read", true);
            send(req);
        } catch (Exception ignored) {}
    }

    public void sendTypingAction(long chatId, int forumTopicId) {
        if (chatId == 0L || clientPtr == 0L || resetting || !AUTH_READY.equals(currentAuthState)) return;
        long now = SystemClock.uptimeMillis();
        Long previous = lastTypingSent.get(chatId);
        if (previous != null && now - previous < 2200L) return;
        lastTypingSent.put(chatId, now);
        try {
            JSONObject action = new JSONObject().put("@type", "chatActionTyping");
            JSONObject req = new JSONObject().put("@type", "sendChatAction").put("chat_id", chatId)
                    .put("action", action);
            if (forumTopicId > 0) req.put("topic_id", MessageRequests.topic(forumTopicId));
            send(req);
        } catch (JSONException ignored) {}
    }

    public void sendTypingActionInThread(long chatId, long threadId) {
        if (chatId == 0L || threadId <= 0L || clientPtr == 0L || resetting
                || !AUTH_READY.equals(currentAuthState)) return;
        try {
            send(new JSONObject().put("@type", "sendChatAction").put("chat_id", chatId)
                    .put("topic_id", MessageRequests.threadTopic(threadId))
                    .put("action", new JSONObject().put("@type", "chatActionTyping")));
        } catch (JSONException ignored) {}
    }

    public void openMessageContent(long chatId, long messageId) {
        if (chatId == 0 || messageId <= 0) return;
        try {
            send(new JSONObject().put("@type", "openMessageContent").put("chat_id", chatId).put("message_id", messageId));
        } catch (JSONException ignored) {}
    }

    public void searchPublicChat(String username) {
        try {
            JSONObject req = new JSONObject();
            req.put("@type", "searchPublicChat");
            req.put("@extra", "open_public_chat");
            req.put("username", username.replace("@", "").trim());
            send(req);
        } catch (Exception ignored) {}
    }

    public synchronized void configureProxy(long revision, org.hologram.messenger.model.ProxyConfig config) {
        if (clientPtr == 0L || revision < proxyRevision) return;
        if (revision == proxyRevision && (activeProxy != null || config == null)) return;
        proxyRevision = revision;
        long request = ++proxyRequestId;
        activeProxy = null;
        try {
            if (config == null) {
                lastProxyPingStatus = "";
                send(new JSONObject().put("@type", "disableProxy"));
                return;
            }
            if (!config.isValid()) return;
            JSONObject type = new JSONObject();
            if (config.type == org.hologram.messenger.model.ProxyConfig.TYPE_MTPROTO) {
                type.put("@type", "proxyTypeMtproto").put("secret", config.secret);
            } else {
                type.put("@type", "proxyTypeSocks5").put("username", config.username == null ? "" : config.username)
                        .put("password", config.password == null ? "" : config.password);
            }
            JSONObject proxy = new JSONObject().put("@type", "proxy").put("server", config.server)
                    .put("port", config.port).put("type", type);
            lastProxyPingStatus = "Connecting to proxy…";
            send(new JSONObject().put("@type", "addProxy").put("proxy", proxy).put("enable", true)
                    .put("@extra", "route_proxy_" + request));
        } catch (JSONException ignored) {}
    }

    public void downloadFile(int fileId) {
        downloadFile(fileId, 16);
    }

    public synchronized void downloadFile(int fileId, int priority) {
        if (fileId <= 0 || clientPtr == 0 || !AUTH_READY.equals(currentAuthState)) return;
        String cachedPath = getCompletedFilePath(fileId);
        if (cachedPath != null) {
            notifyDownloaded(fileId, cachedPath);
            return;
        }
        long now = SystemClock.uptimeMillis();
        DownloadRequest previous = requestedDownloads.get(fileId);
        if (previous != null && previous.priority >= priority && now - previous.time < 30000L) return;
        try {
            JSONObject req = new JSONObject();
            req.put("@type", "downloadFile");
            req.put("file_id", fileId);
            req.put("priority", priority);
            req.put("offset", 0);
            req.put("limit", 0);
            req.put("synchronous", false);
            req.put("@extra", DOWNLOAD_PREFIX + fileId);
            requestedDownloads.put(fileId, new DownloadRequest(priority, now));
            send(req);
        } catch (JSONException ignored) {}
    }

    public void optimizeStorage() {
        try {
            JSONObject req = new JSONObject();
            req.put("@type", "optimizeStorage");
            req.put("size", 20 * 1024 * 1024);
            req.put("ttl", 86400 * 3);
            req.put("count", 500);
            req.put("immunity_delay", 3600);
            send(req);
        } catch (Exception ignored) {}
    }

    public synchronized void logOut() {
        try {
            qrLoginRequested = false;
            qrAuthLink = "";
            pendingPasswordRequest = null;
            profileRequests.clear();
            clearActions();
            ExteriaAuthBridge.reset();
            JSONObject req = new JSONObject();
            req.put("@type", "logOut");
            send(req);
        } catch (Exception ignored) {}
    }

    private void sendTdlibParameters() {
        try {
            ProxyManager.getInstance().reapplyActiveProxyToTdLib();

            File dbDir = new File(appContext.getFilesDir(), "tdlib_db");
            File filesDir = new File(appContext.getFilesDir(), "tdlib_files");
            if (!dbDir.exists()) dbDir.mkdirs();
            if (!filesDir.exists()) filesDir.mkdirs();

            String lang = Locale.getDefault().getLanguage();
            if (lang == null || lang.length() == 0) lang = "en";

            String model = (Build.MODEL != null && Build.MODEL.trim().length() > 0) ? Build.MODEL.trim() : "GT-I9100";
            String sysVer = (Build.VERSION.RELEASE != null && Build.VERSION.RELEASE.trim().length() > 0)
                    ? "Android " + Build.VERSION.RELEASE.trim()
                    : "Android 4.1.2";

            JSONObject req = new JSONObject();
            req.put("@type", "setTdlibParameters");
            req.put("use_test_dc", false);
            req.put("database_directory", dbDir.getAbsolutePath());
            req.put("files_directory", filesDir.getAbsolutePath());
            req.put("database_encryption_key", "");
            req.put("use_file_database", true);
            req.put("use_chat_info_database", true);
            req.put("use_message_database", true);
            req.put("use_secret_chats", false);
            req.put("api_id", BuildConfig.TG_API_ID);
            req.put("api_hash", BuildConfig.TG_API_HASH);
            req.put("system_language_code", lang);
            req.put("device_model", model);
            req.put("system_version", sysVer);
            req.put("application_version", BuildConfig.VERSION_NAME);
            req.put("enable_storage_optimizer", true);
            req.put("ignore_file_names", false);
            req.put("@extra", "tdlib_parameters");
            send(req);
        } catch (Exception e) {
            Log.e(TAG, "sendTdlibParameters failed", e);
        }
    }

    private void receiveLoop(long myPtr) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
        long nextMemoryCheck = 0L;
        while (running && clientPtr == myPtr && myPtr != 0) {
            byte[] raw = nativeReceive(myPtr, 5.0);
            long now = SystemClock.uptimeMillis();
            if (now >= nextMemoryCheck) {
                nextMemoryCheck = now + 3000L;
                if (MemoryBudget.isOverRamTarget()) {
                    BitmapMemoryCache.getInstance().clear();
                    trimMemoryCaches();
                }
            }
            if (raw == null) continue;
            try {
                JSONObject obj = new JSONObject(new String(raw, UTF_8));
                synchronized (this) {
                    if (!running || clientPtr != myPtr) break;
                    handleIncomingJson(obj);
                }
            } catch (Exception e) {
                Log.w(TAG, "JSON parse error: " + e.getMessage());
            }
        }
    }

    private void handleAuthorizationState(JSONObject authState) {
        if (authState == null) return;
        String nextState = authState.optString("@type", "");
        if (nextState.length() == 0) return;
        if (!AUTH_READY.equals(nextState)) profileRequests.clear();
        if ("authorizationStateLoggingOut".equals(nextState) || "authorizationStateClosed".equals(nextState)) {
            clearActions();
            clearChatLists();
        }
        boolean wasWaitingForPassword = AUTH_WAIT_PASSWORD.equals(currentAuthState);
        if (AUTH_WAIT_PASSWORD.equals(nextState)) {
            String hint = authState.optString("password_hint", "");
            if (!wasWaitingForPassword) {
                // TDLib has finished the code/QR step. Retire its bridge request and QR timer.
                ExteriaAuthBridge.reset();
                onAuthStateUpdated(nextState, hint);
            } else if (pendingPasswordRequest == null && !hint.equals(passwordHint)) {
                onAuthStateUpdated(nextState, hint);
            }
            return;
        }

        if (wasWaitingForPassword) {
            pendingPasswordRequest = null;
            passwordHint = "";
        }
        if ("authorizationStateWaitTdlibParameters".equals(nextState)) {
            currentAuthState = nextState;
            sendTdlibParameters();
            notifyAuthUi(nextState, "");
        } else if ("authorizationStateWaitPhoneNumber".equals(nextState)) {
            currentAuthState = nextState;
            qrAuthLink = "";
            ProxyManager.getInstance().reapplyActiveProxyToTdLib();
            if (qrLoginRequested) {
                ExteriaAuthBridge.startQr();
            } else if (queuedPhoneNumber != null) {
                String p = queuedPhoneNumber;
                queuedPhoneNumber = null;
                ExteriaAuthBridge.submitPhone(p);
            }
            notifyAuthUi(nextState, "");
        } else if (wasWaitingForPassword || "authorizationStateLoggingOut".equals(nextState)
                || "authorizationStateClosing".equals(nextState) || "authorizationStateClosed".equals(nextState)) {
            onAuthStateUpdated(nextState, "");
        } else {
            ExteriaAuthBridge.onTdlibAuthState(authState);
        }
    }

    private void handleIncomingJson(JSONObject obj) {
        String type = obj.optString("@type", "");
        String extra = obj.optString("@extra", "");

        if (extra.startsWith(CHAT_LOAD_PREFIX) && ("ok".equals(type) || "error".equals(type))) {
            int listId = parseListId(extra, CHAT_LOAD_PREFIX);
            if (loadingChatLists.remove(listId)) {
                int code = obj.optInt("code");
                if (code == 404) finishedChatLists.add(listId);
                else if ("error".equals(type)) onAuthError(code, obj.optString("message", "Could not load chats"));
                notifyChatsUpdated();
            }
        } else if (extra.startsWith(FOLDER_DETAILS_PREFIX)) {
            int folderId = parseListId(extra, FOLDER_DETAILS_PREFIX);
            JSONObject folder = "chatFolder".equals(type) ? obj : null;
            mainHandler.post(() -> {
                for (UpdateListener l : listeners) l.onChatFolderDetails(folderId, folder);
            });
        } else if (extra.startsWith(ACTION_REQUEST_PREFIX)) {
            finishAction(extra, obj);
        } else if (extra.startsWith(PROFILE_REQUEST_PREFIX)) {
            handleUserProfileResponse(type, extra, obj);
        } else if (extra.startsWith(TOPIC_HISTORY_PREFIX)) {
            handleTopicHistoryResponse(type, extra.substring(TOPIC_HISTORY_PREFIX.length()), obj);
        } else if (extra.startsWith("forum_topics_")) {
            handleForumTopicsResponse(obj.optLong("chat_id", parseLongSafe(extra.substring("forum_topics_".length()))), obj);
        } else if (extra.startsWith(HISTORY_PREFIX)) {
            handleHistoryResponse(type, extra.substring(HISTORY_PREFIX.length()), obj);
        } else if (extra.startsWith("reply_keyboard_")) {
            long cid = parseLongSafe(extra.substring("reply_keyboard_".length()));
            if ("messages".equals(type)) {
                JSONArray entries = obj.optJSONArray("messages");
                JSONObject latest = entries != null && entries.length() > 0 ? entries.optJSONObject(0) : null;
                handleReplyKeyboardMessage(cid, latest);
            } else {
                replyKeyboardFetching.remove(cid);
            }
        } else if ("updateAuthorizationState".equals(type)) {
            handleAuthorizationState(obj.optJSONObject("authorization_state"));
        } else if ("updateChatFolders".equals(type)) {
            updateChatFolders(obj);
        } else if ("updateChatMessageSender".equals(type)) {
            long chatId = obj.optLong("chat_id");
            ChatItem chat = chatMap.get(chatId);
            if (chat != null) {
                chat.messageSender = ChatSender.fromJson(obj.optJSONObject("message_sender_id"), false);
                if (chat.messageSender != null) unconfirmedSenders.remove(chatId);
                notifyChatsUpdated();
            }
        } else if (extra.startsWith("route_proxy_")) {
            if (!extra.equals("route_proxy_" + proxyRequestId)) return;
            if ("addedProxy".equals(type) && obj.optBoolean("is_enabled")) activeProxy = obj.optJSONObject("proxy");
            if (activeProxy != null) {
                try {
                    send(new JSONObject().put("@type", "pingProxy").put("proxy", activeProxy)
                            .put("@extra", "ping_route_" + proxyRequestId));
                } catch (JSONException ignored) {}
            } else publishProxyStatus("Telegram rejected the proxy configuration");
        } else if (extra.startsWith("ping_route_")) {
            if (!extra.equals("ping_route_" + proxyRequestId)) return;
            double sec = "seconds".equals(type) ? obj.optDouble("seconds", -1) : -1;
            publishProxyStatus(sec >= 0 ? "Proxy ping: " + Math.round(sec * 1000.0) + " ms" : "Proxy unreachable");
        } else if ("updateConnectionState".equals(type)) {
            JSONObject state = obj.optJSONObject("state");
            if (state != null) {
                String st = state.optString("@type", "");
                if ("connectionStateReady".equals(st)) connectionStateText = "Connected";
                else if ("connectionStateConnectingToProxy".equals(st)) connectionStateText = "Connecting to Proxy...";
                else if ("connectionStateUpdating".equals(st)) connectionStateText = "Updating...";
                else if ("connectionStateWaitingForNetwork".equals(st)) connectionStateText = "Waiting for network...";
                else connectionStateText = "Connecting...";
                final String snap = connectionStateText;
                mainHandler.post(() -> {
                    for (UpdateListener l : listeners) {
                        l.onConnectionStateChanged(snap);
                    }
                });
            }
        } else if ("updateFile".equals(type) || "file".equals(type)) {
            JSONObject fileObj = "updateFile".equals(type) ? obj.optJSONObject("file") : obj;
            if (fileObj != null) handleFileObjectUpdate(fileObj);
        } else if ("scopeNotificationSettings".equals(type)) {
            applyScopeNotificationSettings(extra, obj);
        } else if ("updateScopeNotificationSettings".equals(type)) {
            JSONObject scope = obj.optJSONObject("scope");
            JSONObject settings = obj.optJSONObject("notification_settings");
            if (scope != null && settings != null) {
                String sType = scope.optString("@type", "");
                if ("notificationSettingsScopePrivateChats".equals(sType)) applyScopeNotificationSettings("scope_private", settings);
                else if ("notificationSettingsScopeGroupChats".equals(sType)) applyScopeNotificationSettings("scope_group", settings);
                else if ("notificationSettingsScopeChannelChats".equals(sType)) applyScopeNotificationSettings("scope_channel", settings);
            }
        } else if ("updateChatNotificationSettings".equals(type)) {
            long cid = obj.optLong("chat_id");
            ChatItem item = chatMap.get(cid);
            JSONObject notif = obj.optJSONObject("notification_settings");
            if (item != null && notif != null) {
                parseChatNotificationSettings(item, notif);
                notifyChatsUpdated();
            }
        } else if ("updateUser".equals(type)) {
            JSONObject user = obj.optJSONObject("user");
            if (user != null) {
                long uid = user.optLong("id");
                String fn = user.optString("first_name", "");
                String ln = user.optString("last_name", "");
                String full = (fn + " " + ln).trim();
                userNames.put(uid, full);
                parseUserAvatar(uid, user);
                JSONObject userType = user.optJSONObject("type");
                if (userType != null && "userTypeBot".equals(userType.optString("@type", ""))) botUsers.put(uid, Boolean.TRUE);
                applyUserStatus(uid, user.optJSONObject("status"));
                if (uid == myUserId) {
                    myFullName = full;
                    myPhone = user.optString("phone_number", "");
                    myPremium = user.optBoolean("is_premium", myPremium);
                    if (user.has("premium_expiration_date")) {
                        myPremiumExpiration = user.optLong("premium_expiration_date", myPremiumExpiration);
                    }
                }
            }
        } else if ("updateUserStatus".equals(type)) {
            long uid = obj.optLong("user_id");
            applyUserStatus(uid, obj.optJSONObject("status"));
        } else if ("updateChatAction".equals(type)) {
            applyChatAction(obj.optLong("chat_id", 0L), obj.optJSONObject("action"));
        } else if ("updateChatActionBar".equals(type)) {
            notifyChatsUpdated();
        } else if ("user".equals(type) && extra.startsWith("avatar_user_")) {
            long uid = obj.optLong("id", parseLongSafe(extra.substring("avatar_user_".length())));
            if (uid > 0L) {
                userAvatarRequested.remove(uid);
                parseUserAvatar(uid, obj);
                notifySenderAvatarUpdated(uid);
            }
        } else if ("user".equals(type) && extra.startsWith("user_status_")) {
            long uid = obj.optLong("id", parseLongSafe(extra.substring("user_status_".length())));
            JSONObject ut = obj.optJSONObject("type");
            if (ut != null && "userTypeBot".equals(ut.optString("@type", ""))) botUsers.put(uid, Boolean.TRUE);
            applyUserStatus(uid, obj.optJSONObject("status"));
        } else if ("user".equals(type) && "getMe".equals(extra)) {
            myUserId = obj.optLong("id");
            String fn = obj.optString("first_name", "");
            String ln = obj.optString("last_name", "");
            myFullName = (fn + " " + ln).trim();
            myPhone = obj.optString("phone_number", "");
            myPremium = obj.optBoolean("is_premium", false);
            myPremiumExpiration = obj.optLong("premium_expiration_date", 0L);
            userNames.put(myUserId, myFullName);
        } else if ("updateNewChat".equals(type)) {
            JSONObject chat = obj.optJSONObject("chat");
            if (chat != null) {
                parseAndStoreChat(chat);
                notifyChatsUpdated();
            }
        } else if ("chat".equals(type)) {
            parseAndStoreChat(obj);
            if (extra.startsWith(SENDER_REFRESH_PREFIX)) {
                ChatItem chat = chatMap.get(obj.optLong("id"));
                if (chat != null && chat.messageSender != null) unconfirmedSenders.remove(chat.id);
            }
            if ("open_public_chat".equals(extra)) {
                ChatItem found = chatMap.get(obj.optLong("id"));
                if (found != null) mainHandler.post(() -> {
                    for (UpdateListener listener : listeners) listener.onPublicChatFound(found);
                });
            }
            notifyChatsUpdated();
        } else if ("updateChatViewAsTopics".equals(type)) {
            long cid = obj.optLong("chat_id");
            ChatItem item = chatMap.get(cid);
            if (item != null) {
                item.viewAsTopics = obj.optBoolean("view_as_topics", item.viewAsTopics);
                if (item.viewAsTopics) item.isForum = true;
                notifyChatsUpdated();
            }
        } else if ("supergroup".equals(type)) {
            long sid = obj.optLong("id", 0L);
            boolean forum = obj.optBoolean("is_forum", false);
            for (ChatItem item : chatMap.values()) {
                if (item.supergroupId == sid && sid != 0L) item.isForum = forum;
            }
            notifyChatsUpdated();
        } else if ("updateSupergroup".equals(type)) {
            JSONObject supergroup = obj.optJSONObject("supergroup");
            if (supergroup != null) {
                long sid = supergroup.optLong("id");
                for (ChatItem item : chatMap.values()) {
                    if (item.supergroupId == sid && sid != 0L) item.isForum = supergroup.optBoolean("is_forum", item.isForum);
                }
                notifyChatsUpdated();
            }
        } else if ("updateForumTopicInfo".equals(type)) {
            JSONObject info = obj.optJSONObject("info");
            if (info != null) {
                long cid = info.optLong("chat_id");
                int tid = info.optInt("forum_topic_id", 0);
                List<ForumTopicItem> list = forumTopics.get(cid);
                if (list != null && tid > 0) {
                    for (ForumTopicItem topic : list) {
                        if (topic.id == tid) {
                            topic.name = info.optString("name", topic.name);
                            topic.closed = info.optBoolean("is_closed", topic.closed);
                            break;
                        }
                    }
                    mainHandler.post(() -> {
                        for (UpdateListener listener : listeners) listener.onForumTopicsUpdated(cid);
                    });
                }
            }
        } else if ("updateChatTitle".equals(type)) {
            long cid = obj.optLong("chat_id");
            ChatItem item = chatMap.get(cid);
            if (item != null) {
                item.title = obj.optString("title", item.title);
                notifyChatsUpdated();
            }
        } else if ("updateChatPhoto".equals(type)) {
            ChatItem chat = chatMap.get(obj.optLong("chat_id"));
            if (chat != null) {
                setChatThumbnail(chat, obj.optJSONObject("photo"));
                notifyChatsUpdated();
            }
        } else if ("updateChatHasProtectedContent".equals(type)) {
            ChatItem chat = chatMap.get(obj.optLong("chat_id"));
            if (chat != null) chat.hasProtectedContent = obj.optBoolean("has_protected_content");
        } else if ("updateChatLastMessage".equals(type)) {
            long cid = obj.optLong("chat_id");
            ChatItem item = chatMap.get(cid);
            if (item != null) {
                JSONObject lastMsg = obj.optJSONObject("last_message");
                item.lastMessage = lastMsg == null ? "" : extractMessagePreview(lastMsg);
                item.lastMessageDate = lastMsg == null ? 0 : lastMsg.optLong("date", 0);
                updateOrderFromPositions(item, obj.optJSONArray("positions"));
                notifyChatsUpdated();
            }
        } else if ("updateChatDraftMessage".equals(type)) {
            ChatItem item = chatMap.get(obj.optLong("chat_id"));
            if (item != null) {
                updateOrderFromPositions(item, obj.optJSONArray("positions"));
                notifyChatsUpdated();
            }
        } else if ("updateChatPosition".equals(type)) {
            long cid = obj.optLong("chat_id");
            ChatItem item = chatMap.get(cid);
            JSONObject pos = obj.optJSONObject("position");
            if (item != null && pos != null) {
                setChatPosition(item, pos);
                notifyChatsUpdated();
            }
        } else if ("updateChatRemovedFromList".equals(type)) {
            ChatItem item = chatMap.get(obj.optLong("chat_id"));
            int listId = chatListId(obj.optJSONObject("chat_list"));
            if (item != null && listId != UNKNOWN_CHAT_LIST) {
                item.setOrder(listId, 0L);
                notifyChatsUpdated();
            }
        } else if ("updateChatReadInbox".equals(type)) {
            long cid = obj.optLong("chat_id");
            ChatItem item = chatMap.get(cid);
            if (item != null) {
                item.unreadCount = obj.optInt("unread_count", 0);
                notifyChatsUpdated();
            }
        } else if ("updateChatReadOutbox".equals(type)) {
            long cid = obj.optLong("chat_id");
            long lastRead = obj.optLong("last_read_outbox_message_id", 0L);
            ChatItem item = chatMap.get(cid);
            if (item != null) {
                item.lastReadOutboxMessageId = lastRead;
                mainHandler.post(() -> {
                    for (UpdateListener l : listeners) l.onMessagesRead(cid, lastRead);
                });
            }
        } else if ("updateNewMessage".equals(type)) {
            JSONObject msgObj = obj.optJSONObject("message");
            if (msgObj != null) {
                final MessageItem m = parseMessage(msgObj);
                if (m.chatId != 0L) {
                    ChatAction pending = chatActions.get(m.chatId);
                    if (pending != null) {
                        chatActions.remove(m.chatId);
                        notifyChatActionUpdated(m.chatId);
                    }
                    updateReplyKeyboardFromMessage(m.chatId, msgObj);
                }
                mainHandler.post(() -> {
                    for (UpdateListener l : listeners) {
                        l.onNewMessage(m);
                    }
                });
                if (!m.isOutgoing && m.chatId != activeChatId && appContext != null) {
                    ChatItem chat = chatMap.get(m.chatId);
                    if (chat == null) {
                        fetchChat(m.chatId);
                    } else if (!isChatMuted(chat)) {
                        String title = (chat.title != null && chat.title.length() > 0) ? chat.title : "Telegram";
                        TelegramBackgroundService.showIncomingNotification(
                                appContext, m.chatId, title, m.getPreviewSummary(), isChatSilent(chat));
                    }
                }
            }
        } else if ("updateMessageSendSucceeded".equals(type) || "updateMessageSendFailed".equals(type)) {
            JSONObject msg = obj.optJSONObject("message");
            if (msg != null) {
                MessageItem sent = parseMessage(msg);
                notifySentMessage(sent, obj.optLong("old_message_id", 0));
                if ("updateMessageSendFailed".equals(type) && sent.chatId == activeChatId) {
                    JSONObject error = obj.optJSONObject("error");
                    if (error != null) {
                        int code = error.optInt("code");
                        onAuthError(code, code == 406 ? "Unable to send the message"
                                : error.optString("message", "Unable to send the message"));
                    }
                }
            }
        } else if ("updatePoll".equals(type)) {
            Poll poll = Poll.fromJson(obj.optJSONObject("poll"));
            if (poll != null && poll.id != 0L) {
                polls.put(poll.id, poll);
                mainHandler.post(() -> {
                    for (UpdateListener listener : listeners) listener.onPollUpdated(poll);
                });
            }
        } else if ("updateMessageContent".equals(type)) {
            long cid = obj.optLong("chat_id");
            long mid = obj.optLong("message_id");
            JSONObject newContent = obj.optJSONObject("new_content");
            if (newContent != null && mid > 0L && cid != 0L) {
                boolean active = cid == activeChatId;
                MessageItem cached = messageCache.get(cid + "_" + mid);
                if (cached != null) {
                    try {
                        JSONObject synth = new JSONObject();
                        synth.put("id", mid);
                        synth.put("chat_id", cid);
                        synth.put("date", cached.date);
                        synth.put("is_outgoing", cached.isOutgoing);
                        synth.put("edit_date", cached.editDate);
                        synth.put("reply_to_message_id", cached.replyToMessageId);
                        synth.put("content", newContent);
                        MessageItem updated = parseMessage(synth);
                        updated.senderId = cached.senderId;
                        updated.senderUserId = cached.senderUserId;
                        updated.senderName = cached.senderName;
                        updated.mediaAlbumId = cached.mediaAlbumId;
                        updated.commentCount = cached.commentCount;
                        updated.reactions.clear();
                        updated.reactions.addAll(cached.reactions);
                        updated.isSending = cached.isSending;
                        updated.sendFailed = cached.sendFailed;
                        updated.canRetrySend = cached.canRetrySend;
                        updated.canSaveMedia &= cached.canSaveMedia;
                        updated.isEphemeral |= cached.isEphemeral;
                        updated.botKeyboard = cached.botKeyboard;
                        updated.editDate = cached.editDate;
                        messageCache.put(cid + "_" + mid, updated);
                        if (active) notifyMessageEdited(updated);
                    } catch (Exception ignored) {}
                } else if (active) {
                    // The visible history window may outlive an entry in the memory cache.
                    fetchEditedMessage(cid, mid);
                }
            }
        } else if ("updateMessageInteractionInfo".equals(type)) {
            long cid = obj.optLong("chat_id");
            long mid = obj.optLong("message_id");
            JSONObject interaction = obj.optJSONObject("interaction_info");
            MessageItem cached = messageCache.get(cid + "_" + mid);
            if (cached != null) {
                applyInteractionInfo(cached, interaction);
                if (cid == activeChatId) notifyMessageEdited(cached);
            } else if (cid == activeChatId) {
                fetchEditedMessage(cid, mid);
            }
        } else if ("updateMessageReactions".equals(type)) {
            long cid = obj.optLong("chat_id");
            long mid = obj.optLong("message_id");
            MessageItem cached = messageCache.get(cid + "_" + mid);
            if (cached != null) {
                parseReactionList(cached, obj.optJSONArray("reactions"));
                if (cid == activeChatId) notifyMessageEdited(cached);
            } else if (cid == activeChatId) {
                fetchEditedMessage(cid, mid);
            }
        } else if ("updateMessageEdited".equals(type)) {
            long cid = obj.optLong("chat_id");
            long mid = obj.optLong("message_id");
            if (mid <= 0L || cid == 0L) return;
            boolean active = cid == activeChatId;
            MessageItem cached = messageCache.get(cid + "_" + mid);
            if (cached != null) {
                cached.editDate = obj.optLong("edit_date", cached.editDate);
                if (obj.has("reply_markup")) {
                    cached.botKeyboard = BotKeyboard.fromJson(obj.optJSONObject("reply_markup"));
                }
                if (active) notifyMessageEdited(cached);
            } else if (active) {
                fetchEditedMessage(cid, mid);
            }
        } else if ("updateDeleteMessages".equals(type)) {
            long cid = obj.optLong("chat_id");
            boolean isPermanent = obj.optBoolean("is_permanent", true);
            JSONArray idsArr = obj.optJSONArray("message_ids");
            if (isPermanent && idsArr != null && idsArr.length() > 0) {
                final long[] ids = new long[idsArr.length()];
                for (int i = 0; i < idsArr.length(); i++) {
                    ids[i] = idsArr.optLong(i);
                    messageCache.remove(cid + "_" + ids[i]);
                }
                final long chatSnap = cid;
                mainHandler.post(() -> {
                    for (UpdateListener l : listeners) {
                        l.onMessagesDeleted(chatSnap, ids);
                    }
                });
            }
        } else if ("message".equals(type) && "send_message".equals(extra)) {
            notifySentMessage(parseMessage(obj), 0L);
        } else if ("message".equals(type) && "edited_message".equals(extra)) {
            notifyMessageEdited(parseMessage(obj));
        } else if ("message".equals(type) && extra.startsWith("get_reply_")) {
            String key = extra.substring("get_reply_".length());
            inFlightMessageFetches.remove(key);
            final MessageItem fetched = parseMessage(obj);
            mainHandler.post(() -> {
                for (UpdateListener l : listeners) {
                    l.onMessageFetched(fetched);
                }
            });
        } else if ("error".equals(type)) {
            if ("edited_message".equals(extra)) return;
            final int code = obj.optInt("code", 0);
            final String msg = obj.optString("message", "Unknown error");
            if (extra.startsWith(DOWNLOAD_PREFIX)) {
                int fileId = parseListId(extra, DOWNLOAD_PREFIX);
                DownloadRequest request = requestedDownloads.get(fileId);
                if (request != null && request.priority >= 16) {
                    requestedDownloads.remove(fileId);
                    mainHandler.post(() -> {
                        for (UpdateListener listener : listeners) listener.onFileDownloadFailed(fileId);
                    });
                    onAuthError(code, msg);
                }
                return;
            }
            if (extra.startsWith("get_reply_")) {
                inFlightMessageFetches.remove(extra.substring("get_reply_".length()));
                return;
            }
            if (extra.startsWith(PASSWORD_REQUEST_PREFIX)) {
                if (extra.equals(pendingPasswordRequest)) {
                    pendingPasswordRequest = null;
                    onAuthError(code, msg);
                }
            } else if (extra.startsWith("exteria_")) {
                ExteriaAuthBridge.onTdlibRpcError(extra, code, msg);
            } else {
                onAuthError(code, msg);
            }
        }
    }

    private void publishProxyStatus(String status) {
        lastProxyPingStatus = status;
        mainHandler.post(() -> {
            for (UpdateListener listener : listeners) listener.onConnectionStateChanged(connectionStateText + " (" + status + ")");
        });
    }

    private void notifyMessageEdited(MessageItem message) {
        mainHandler.post(() -> {
            for (UpdateListener listener : listeners) listener.onMessageEdited(message);
        });
    }

    private void handleTopicHistoryResponse(String type, String tag, JSONObject result) {
        int first = tag.indexOf('_');
        int second = first < 0 ? -1 : tag.indexOf('_', first + 1);
        long chatId = first < 0 ? 0L : parseLongSafe(tag.substring(0, first));
        int topicId = first < 0 || second < 0 ? 0 : (int) parseLongSafe(tag.substring(first + 1, second));
        long cursor = second < 0 ? 0L : parseLongSafe(tag.substring(second + 1));
        if ("error".equals(type)) {
            mainHandler.post(() -> {
                for (UpdateListener listener : listeners) listener.onTopicHistoryLoadFailed(chatId, topicId, cursor);
            });
            return;
        }
        if (!"messages".equals(type)) return;
        List<MessageItem> parsed = parseMessageList(result);
        mainHandler.post(() -> {
            for (UpdateListener listener : listeners) listener.onTopicHistoryPage(chatId, topicId, cursor, parsed);
        });
    }

    private void handleForumTopicsResponse(long chatId, JSONObject result) {
        if (chatId == 0L || result == null) return;
        JSONArray raw = result.optJSONArray("topics");
        List<ForumTopicItem> topics = new ArrayList<>();
        if (raw != null) for (int i = 0; i < raw.length(); i++) {
            JSONObject entry = raw.optJSONObject(i);
            if (entry == null) continue;
            JSONObject last = entry.optJSONObject("last_message");
            String preview = last == null ? "" : extractMessagePreview(last);
            ForumTopicItem topic = ForumTopicItem.fromJson(entry, preview);
            if (topic != null) topics.add(topic);
        }
        Collections.sort(topics, (left, right) -> {
            if (left.pinned != right.pinned) return left.pinned ? -1 : 1;
            return compareDescending(left.order, right.order);
        });
        synchronized (this) { forumTopics.put(chatId, Collections.unmodifiableList(topics)); }
        mainHandler.post(() -> {
            for (UpdateListener listener : listeners) listener.onForumTopicsUpdated(chatId);
        });
    }

    private List<MessageItem> parseMessageList(JSONObject result) {
        List<MessageItem> parsed = new ArrayList<>();
        JSONArray entries = result == null ? null : result.optJSONArray("messages");
        if (entries != null) {
            for (int i = entries.length() - 1; i >= 0; i--) {
                JSONObject message = entries.optJSONObject(i);
                if (message != null) parsed.add(parseMessage(message));
            }
        }
        return parsed;
    }

    private void handleHistoryResponse(String type, String tag, JSONObject result) {
        int separator = tag.indexOf('_');
        long chatId = parseLongSafe(separator < 0 ? tag : tag.substring(0, separator));
        long cursor = separator < 0 ? 0L : parseLongSafe(tag.substring(separator + 1));
        if ("error".equals(type)) {
            mainHandler.post(() -> {
                for (UpdateListener listener : listeners) listener.onHistoryLoadFailed(chatId, cursor);
            });
            return;
        }
        if (!"messages".equals(type)) return;
        List<MessageItem> parsed = parseMessageList(result);
        mainHandler.post(() -> {
            for (UpdateListener listener : listeners) listener.onHistoryPage(chatId, cursor, parsed);
        });
    }

    private void notifySentMessage(MessageItem message, long oldId) {
        boolean replaced = oldId != 0 && oldId != message.id;
        if (replaced) messageCache.remove(message.chatId + "_" + oldId);
        mainHandler.post(() -> {
            for (UpdateListener listener : listeners) {
                if (replaced) listener.onMessagesDeleted(message.chatId, new long[]{oldId});
                listener.onNewMessage(message);
            }
        });
    }

    private void handleUserProfileResponse(String type, String tag, JSONObject obj) {
        ProfileRequest request = profileRequests.get(tag);
        if (request == null) return;

        if (!request.loadingDetails && "user".equals(type)) {
            long userId = obj.optLong("id", 0L);
            if (userId > 0 && (request.userId == 0 || request.userId == userId)) {
                UserProfile profile = parseUserProfile(obj);
                mainHandler.post(() -> request.listener.onUserProfileLoaded(tag, profile));
                if (!profile.canLoadDetails) {
                    profileRequests.remove(tag);
                    return;
                }
                request.loadingDetails = true;
                try {
                    JSONObject req = new JSONObject();
                    req.put("@type", "getUserFullInfo");
                    req.put("user_id", userId);
                    req.put("@extra", tag);
                    send(req);
                    return;
                } catch (JSONException ignored) {}
            }
        } else if (request.loadingDetails && "userFullInfo".equals(type)) {
            profileRequests.remove(tag);
            Object value = obj.opt("bio");
            String bio = value instanceof JSONObject ? ((JSONObject) value).optString("text", "")
                    : (value instanceof String ? (String) value : "");
            long channelId = obj.optLong("personal_chat_id", 0L);
            MessageItem firstSong = profileSong(obj.optJSONObject("first_profile_audio"));
            mainHandler.post(() -> request.listener.onUserProfileDetailsLoaded(tag, bio, channelId, firstSong));
            return;
        }

        profileRequests.remove(tag);
        mainHandler.post(() -> request.listener.onUserProfileError(tag, request.loadingDetails));
    }

    private static UserProfile parseUserProfile(JSONObject user) {
        JSONObject usernames = user.optJSONObject("usernames");
        String editable = usernames == null ? user.optString("username", "") : usernames.optString("editable_username", "");
        String username = editable;
        JSONArray active = usernames == null ? null : usernames.optJSONArray("active_usernames");
        if (active != null) {
            for (int i = 0; i < active.length(); i++) {
                Object candidate = active.opt(i);
                if (candidate instanceof String && ((String) candidate).length() > 0) {
                    username = (String) candidate;
                    break;
                }
            }
        }

        JSONObject photo = user.optJSONObject("profile_photo");
        // This is read only by the profile request. Chat rows never request `big`.
        JSONObject avatar = photo == null ? null : photo.optJSONObject("big");
        if (avatar == null || avatar.optInt("id") <= 0) avatar = photo == null ? null : photo.optJSONObject("small");
        JSONObject local = avatar == null ? null : avatar.optJSONObject("local");
        String photoPath = local != null && local.optBoolean("is_downloading_completed", false)
                ? local.optString("path", "") : "";
        int photoFileId = avatar != null && (local == null || local.optBoolean("can_be_downloaded", true)
                || local.optBoolean("is_downloading_active", false)) ? avatar.optInt("id", 0) : 0;
        JSONObject userType = user.optJSONObject("type");
        boolean deleted = userType != null && "userTypeDeleted".equals(userType.optString("@type", ""));
        boolean bot = userType != null && "userTypeBot".equals(userType.optString("@type", ""));
        JSONObject status = user.optJSONObject("status");
        return new UserProfile(user.optLong("id"), user.optString("first_name", ""), user.optString("last_name", ""),
                username, editable, user.optString("phone_number", ""), photoPath, photoFileId,
                deleted, !deleted && user.optBoolean("have_access", true), bot,
                status == null ? "" : status.optString("@type"), status == null ? 0 : status.optLong("was_online"));
    }

    private void handleFileObjectUpdate(JSONObject fileObj) {
        final int fileId = fileObj.optInt("id", 0);
        if (fileId <= 0) return;
        JSONObject local = fileObj.optJSONObject("local");
        if (local == null) return;

        final int downloadedSize = local.optInt("downloaded_size", 0);
        final int expectedSize = fileObj.optInt("expected_size", fileObj.optInt("size", 0));
        boolean completed = local.optBoolean("is_downloading_completed", false);
        final String path = local.optString("path", "");

        if (completed && path.length() > 0) {
            completedFilePaths.put(fileId, path);
            requestedDownloads.remove(fileId);
            Long avatarUser = avatarFileUsers.get(fileId);
            if (avatarUser != null) {
                userAvatarPaths.put(avatarUser, path);
                notifySenderAvatarUpdated(avatarUser);
            }
            onViewOnceDownloaded(fileId, path);
            notifyDownloaded(fileId, path);
        } else if (local.optBoolean("is_downloading_active", false)) {
            DownloadRequest requested = requestedDownloads.get(fileId);
            if (requested == null || requested.priority < 16) return;
            mainHandler.post(() -> {
                for (UpdateListener l : listeners) {
                    l.onFileDownloadProgress(fileId, downloadedSize, expectedSize);
                }
            });
        }
    }

    private void notifyDownloaded(int fileId, String path) {
        mainHandler.post(() -> {
            for (UpdateListener listener : listeners) listener.onFileDownloaded(fileId, path);
        });
    }

    private void applyScopeNotificationSettings(String tag, JSONObject settings) {
        if (settings == null) return;
        int muteFor = settings.optInt("mute_for", 0);
        long soundId = settings.optLong("sound_id", 1L);
        if ("scope_private".equals(tag)) {
            privateDefaultMuteFor = muteFor;
            privateDefaultSoundId = soundId;
        } else if ("scope_group".equals(tag)) {
            groupDefaultMuteFor = muteFor;
            groupDefaultSoundId = soundId;
        } else if ("scope_channel".equals(tag)) {
            channelDefaultMuteFor = muteFor;
            channelDefaultSoundId = soundId;
        }
        recomputeAllChatsMuteState();
        notifyChatsUpdated();
    }

    private void notifyAuthUi(final String state, final String hint) {
        mainHandler.post(() -> {
            for (UpdateListener l : listeners) {
                l.onAuthorizationStateChanged(state, hint);
            }
        });
    }

    private void applyUserStatus(long userId, JSONObject status) {
        if (userId <= 0L) return;
        String type = status == null ? "" : status.optString("@type", "");
        long wasOnline = status == null ? 0L : status.optLong("was_online", 0L);
        userStatusTypes.put(userId, type);
        userStatusTimes.put(userId, wasOnline);
        for (ChatItem item : chatMap.values()) {
            if (item.peerUserId == userId) {
                item.peerStatus = type;
                item.peerWasOnline = wasOnline;
            }
        }
        final long uid = userId;
        mainHandler.post(() -> {
            for (UpdateListener l : listeners) l.onUserStatusUpdated(uid);
        });
    }

    public void requestUserStatus(long userId) {
        if (userId <= 0L || clientPtr == 0 || resetting) return;
        try {
            send(new JSONObject().put("@type", "getUser").put("user_id", userId)
                    .put("@extra", "user_status_" + userId));
        } catch (JSONException ignored) {}
    }

    public String getUserStatusType(long userId) {
        String type = userStatusTypes.get(userId);
        return type == null ? "" : type;
    }

    public long getUserWasOnline(long userId) {
        Long time = userStatusTimes.get(userId);
        return time == null ? 0L : time;
    }

    public String getChatPeerStatus(long chatId) {
        ChatItem chat = chatMap.get(chatId);
        if (chat == null || chat.peerUserId <= 0L) return "";
        String type = userStatusTypes.get(chat.peerUserId);
        if (type == null || type.isEmpty()) type = chat.peerStatus;
        return type == null ? "" : type;
    }

    public long getChatPeerWasOnline(long chatId) {
        ChatItem chat = chatMap.get(chatId);
        if (chat == null || chat.peerUserId <= 0L) return 0L;
        Long time = userStatusTimes.get(chat.peerUserId);
        return time != null ? time : chat.peerWasOnline;
    }

    public boolean isUserOnline(long userId) {
        if (userId <= 0L) return false;
        String type = userStatusTypes.get(userId);
        return "userStatusOnline".equals(type);
    }

    public boolean isChatPeerOnline(long chatId) {
        ChatItem chat = chatMap.get(chatId);
        return chat != null && chat.peerUserId > 0L && isUserOnline(chat.peerUserId);
    }

    /** Human-readable presence line matching Telegram's wording ("online", "last seen 5 minutes ago"). */
    public String formatPresence(long userId, long fallbackWasOnline, boolean isBot, boolean isSelf,
                                 boolean isChannel, boolean isGroup) {
        if (isSelf) return "";
        if (isBot) return "bot";
        if (isChannel) return "";
        String type = userStatusTypes.get(userId);
        long wasOnline = fallbackWasOnline;
        Long cached = userStatusTimes.get(userId);
        if (cached != null && cached > 0L) wasOnline = cached;
        if (type == null) type = "";
        if ("userStatusOnline".equals(type)) return "online";
        if ("userStatusRecently".equals(type)) return "last seen recently";
        if ("userStatusLastWeek".equals(type)) return "last seen within a week";
        if ("userStatusLastMonth".equals(type)) return "last seen within a month";
        if ("userStatusOffline".equals(type) && wasOnline > 0L) {
            long diff = System.currentTimeMillis() / 1000L - wasOnline;
            if (diff < 0) diff = 0;
            if (diff < 60) return "last seen just now";
            if (diff < 3600) {
                long minutes = diff / 60;
                return "last seen " + minutes + (minutes == 1 ? " minute ago" : " minutes ago");
            }
            if (diff < 86400) {
                long hours = diff / 3600;
                return "last seen " + hours + (hours == 1 ? " hour ago" : " hours ago");
            }
            long days = diff / 86400;
            if (days == 1) return "last seen yesterday";
            if (days < 7) return "last seen " + days + " days ago";
            if (days < 30) return "last seen " + (days / 7) + (days / 7 == 1 ? " week ago" : " weeks ago");
            return "last seen a long time ago";
        }
        return "";
    }

    public String getChatPresenceText(long chatId) {
        ChatItem chat = chatMap.get(chatId);
        if (chat == null) return "";
        if (chat.isChannel || chat.isGroup) return "";
        if (chat.peerUserId <= 0L) return "";
        boolean self = chat.peerUserId == myUserId;
        boolean bot = isBotUserId(chat.peerUserId);
        return formatPresence(chat.peerUserId, chat.peerWasOnline, bot, self, false, false);
    }

    private final ConcurrentHashMap<Long, Boolean> botUsers = new ConcurrentHashMap<>();

    private boolean isBotUserId(long userId) {
        Boolean bot = botUsers.get(userId);
        return bot != null && bot;
    }

    public void applyChatAction(long chatId, JSONObject action) {
        if (chatId == 0L) return;
        if (action == null) {
            chatActions.remove(chatId);
            notifyChatActionUpdated(chatId);
            return;
        }
        String kind = action.optString("@type", "");
        if (kind.isEmpty() || "chatActionCancel".equals(kind) || "chatActionChoosingSticker".equals(kind)) {
            chatActions.remove(chatId);
            notifyChatActionUpdated(chatId);
            return;
        }
        long sender = action.optLong("sender_user_id", 0L);
        String text;
        if ("chatActionTyping".equals(kind)) text = "typing...";
        else if ("chatActionRecordingVoiceNote".equals(kind)) text = "recording voice...";
        else if ("chatActionRecordingVideoNote".equals(kind)) text = "recording round video...";
        else if ("chatActionRecordingVideo".equals(kind)) text = "recording video...";
        else if ("chatActionUploadingPhoto".equals(kind)) text = uploadingText("sending photo", action.optInt("progress", 0));
        else if ("chatActionUploadingVideo".equals(kind)) text = uploadingText("sending video", action.optInt("progress", 0));
        else if ("chatActionUploadingVideoNote".equals(kind)) text = uploadingText("sending round video", action.optInt("progress", 0));
        else if ("chatActionUploadingVoiceNote".equals(kind)) text = uploadingText("sending voice message", action.optInt("progress", 0));
        else if ("chatActionUploadingDocument".equals(kind)) text = uploadingText("sending file", action.optInt("progress", 0));
        else if ("chatActionChoosingLocation".equals(kind)) text = "choosing location...";
        else if ("chatActionChoosingContact".equals(kind)) text = "choosing contact...";
        else if ("chatActionStartPlayingGame".equals(kind)) text = "playing a game...";
        else if ("chatActionRecordingVideo".equals(kind)) text = "recording video...";
        else text = "typing...";
        final long seq = chatActionSequence.incrementAndGet();
        final long chat = chatId;
        chatActions.put(chat, new ChatAction(text, sender, seq));
        notifyChatActionUpdated(chat);
        mainHandler.postDelayed(() -> {
            ChatAction current = chatActions.get(chat);
            if (current != null && current.updatedAt == seq) {
                chatActions.remove(chat);
                notifyChatActionUpdated(chat);
            }
        }, 6500L);
    }

    private static String uploadingText(String base, int progress) {
        int clamped = Math.max(0, Math.min(100, progress));
        return clamped > 0 ? base + " " + clamped + "%" : base + "...";
    }

    public String getChatActionText(long chatId) {
        ChatAction action = chatActions.get(chatId);
        return action == null ? "" : action.text;
    }

    private void notifyChatActionUpdated(long chatId) {
        final long chat = chatId;
        mainHandler.post(() -> {
            for (UpdateListener l : listeners) l.onChatActionUpdated(chat);
        });
    }

    public synchronized BotKeyboard getReplyKeyboard(long chatId) {
        ReplyKeyboardState state = replyKeyboards.get(chatId);
        return state == null ? null : state.keyboard;
    }

    public synchronized long getReplyKeyboardMessageId(long chatId) {
        ReplyKeyboardState state = replyKeyboards.get(chatId);
        return state == null ? 0L : state.messageId;
    }

    public synchronized void setReplyKeyboard(long chatId, BotKeyboard keyboard, long messageId) {
        if (chatId == 0L) return;
        if (keyboard == null) {
            if (replyKeyboards.remove(chatId) != null) notifyReplyKeyboardUpdated(chatId);
            return;
        }
        ReplyKeyboardState state = new ReplyKeyboardState(keyboard, messageId);
        replyKeyboards.put(chatId, state);
        notifyReplyKeyboardUpdated(chatId);
    }

    public void clearReplyKeyboard(long chatId) {
        setReplyKeyboard(chatId, null, 0L);
    }

    private void notifyReplyKeyboardUpdated(long chatId) {
        final long chat = chatId;
        mainHandler.post(() -> {
            for (UpdateListener l : listeners) l.onReplyKeyboardUpdated(chat);
        });
    }

    public void requestReplyKeyboard(long chatId) {
        if (chatId == 0L || !replyKeyboardFetching.add(chatId)) return;
        try {
            send(new JSONObject().put("@type", "getChatHistory").put("chat_id", chatId)
                    .put("from_message_id", 0L).put("offset", 0).put("limit", 1)
                    .put("only_local", false).put("@extra", "reply_keyboard_" + chatId));
        } catch (JSONException ignored) {
            replyKeyboardFetching.remove(chatId);
        }
    }

    private void handleReplyKeyboardMessage(long chatId, JSONObject message) {
        replyKeyboardFetching.remove(chatId);
        if (message == null) return;
        updateReplyKeyboardFromMessage(chatId, message);
    }

    private void updateReplyKeyboardFromMessage(long chatId, JSONObject message) {
        if (message == null || chatId == 0L) return;
        if (message.optBoolean("is_outgoing", false)) return;
        JSONObject markup = message.optJSONObject("reply_markup");
        String markupType = markup == null ? "" : markup.optString("@type", "");
        long messageId = message.optLong("id", 0L);
        if ("replyMarkupRemoveKeyboard".equals(markupType)) {
            setReplyKeyboard(chatId, null, 0L);
            return;
        }
        if ("replyMarkupShowKeyboard".equals(markupType)) {
            BotKeyboard keyboard = BotKeyboard.parseReplyKeyboard(markup);
            if (keyboard != null) setReplyKeyboard(chatId, keyboard, messageId);
        } else if (markup == null || "replyMarkupInlineKeyboard".equals(markupType)) {
            // A newer bot message without a reply keyboard dismisses a stale custom keyboard only if it
            // is a non-persistent keyboard. Persistent keyboards are carried over by TDLib.
            ReplyKeyboardState current = replyKeyboards.get(chatId);
            if (current != null && !current.keyboard.persistent) {
                setReplyKeyboard(chatId, null, 0L);
            }
        }
    }

    private void rememberViewOnce(MessageItem m) {
        if (m == null || m.chatId == 0L || m.id <= 0L) return;
        String key = m.chatId + "_" + m.id;
        ViewOnceRecord record = viewOnceRecords.get(key);
        if (record == null) {
            record = new ViewOnceRecord();
            record.chatId = m.chatId;
            record.messageId = m.id;
            record.fileId = m.fullMediaFileId;
            record.mediaType = m.mediaType;
            record.mimeType = m.mediaMimeType;
            record.fileName = m.mediaFileName;
            viewOnceRecords.put(key, record);
        } else if (record.fileId <= 0 && m.fullMediaFileId > 0) {
            record.fileId = m.fullMediaFileId;
        }
        if (m.fullMediaFileId > 0) viewOnceFileKeys.put(m.fullMediaFileId, key);
        if (m.mediaFileId > 0) viewOnceFileKeys.put(m.mediaFileId, key);
        if (m.fullMediaPath != null && !m.fullMediaPath.isEmpty()) {
            File preserved = preserveViewOnceFile(m.chatId, m.id, m.fullMediaFileId, m.fullMediaPath);
            if (preserved != null) {
                record.preservedPath = preserved.getAbsolutePath();
                m.canSaveMedia = true;
            }
        }
        if (ThemeManager.isBypassProtected()) m.canSaveMedia = true;
    }

    private String findPreservedViewOnce(long chatId, long messageId) {
        ViewOnceRecord record = viewOnceRecords.get(chatId + "_" + messageId);
        if (record != null && record.preservedPath != null) {
            File file = new File(record.preservedPath);
            if (file.isFile() && file.length() > 0) return record.preservedPath;
        }
        if (appContext == null) return null;
        File directory = new File(appContext.getFilesDir(), "viewonce");
        File[] files = directory.listFiles();
        if (files == null) return null;
        String prefix = chatId + "_" + messageId + "_";
        for (File file : files) {
            if (file.getName().startsWith(prefix) && file.length() > 0) return file.getAbsolutePath();
        }
        return null;
    }

    private void onViewOnceDownloaded(int fileId, String path) {
        String key = viewOnceFileKeys.get(fileId);
        if (key == null) return;
        ViewOnceRecord record = viewOnceRecords.get(key);
        if (record == null) return;
        File preserved = preserveViewOnceFile(record.chatId, record.messageId, fileId, path);
        if (preserved != null) {
            record.preservedPath = preserved.getAbsolutePath();
            notifyPreservedViewOnce(key);
        }
    }

    private void notifyPreservedViewOnce(String key) {
        int separator = key.indexOf('_');
        if (separator <= 0) return;
        long chatId = parseLongSafe(key.substring(0, separator));
        long messageId = parseLongSafe(key.substring(separator + 1));
        MessageItem cached = messageCache.get(key);
        if (cached != null) {
            cached.canSaveMedia = true;
            cached.isExpired = false;
            cached.fullMediaPath = findPreservedViewOnce(chatId, messageId);
            notifyMessageEdited(cached);
        }
    }

    public int getPreservedViewOnceCount() {
        return viewOnceRecords.size();
    }

    public String getPreservedViewOncePath(long chatId, long messageId) {
        return findPreservedViewOnce(chatId, messageId);
    }

    public boolean hasPreservedViewOnce(long chatId, long messageId) {
        return findPreservedViewOnce(chatId, messageId) != null;
    }

    /** Resolves an @username (or t.me link) to a public chat, reusing the private chat cache. */
    public String resolveUsername(String username, ActionReply reply) {
        if (username == null) return null;
        String name = username.trim();
        if (name.startsWith("@")) name = name.substring(1);
        if (name.startsWith("https://t.me/")) name = name.substring("https://t.me/".length());
        if (name.startsWith("t.me/")) name = name.substring("t.me/".length());
        if (name.isEmpty()) return null;
        try {
            return requestAction(new JSONObject().put("@type", "searchPublicChat").put("username", name), reply,
                    (tag, result) -> {
                        if (result != null && "chat".equals(result.optString("@type"))) parseAndStoreChat(result);
                    });
        } catch (JSONException e) { return null; }
    }

    public String copyProtectedMessage(long sourceChatId, long messageId, long destination, ActionReply reply) {
        MessageItem message = messageCache.get(sourceChatId + "_" + messageId);
        if (message == null) return null;
        return forwardProtected(message, destination, reply);
    }

    private synchronized String forwardProtected(MessageItem message, long destination, ActionReply reply) {
        if (senderChanges.contains(destination) || unconfirmedSenders.contains(destination)) return null;
        try {
            return requestAction(new JSONObject().put("@type", "forwardMessages").put("chat_id", destination)
                    .put("from_chat_id", message.chatId).put("message_ids", new JSONArray().put(message.id))
                    .put("send_copy", true).put("remove_caption", false), reply);
        } catch (JSONException e) { return null; }
    }

    private void requestMe() {
        try {
            JSONObject req = new JSONObject();
            req.put("@type", "getMe");
            req.put("@extra", "getMe");
            send(req);
        } catch (Exception ignored) {}
    }

    private void parseAndStoreChat(JSONObject chat) {
        long id = chat.optLong("id");
        ChatItem item = chatMap.get(id);
        if (item == null) {
            item = new ChatItem(id);
            chatMap.put(id, item);
        }
        item.title = chat.optString("title", "Chat");
        item.unreadCount = chat.optInt("unread_count", 0);
        item.hasProtectedContent = chat.optBoolean("has_protected_content", item.hasProtectedContent);
        item.viewAsTopics = chat.optBoolean("view_as_topics", item.viewAsTopics);
        item.lastReadOutboxMessageId = chat.optLong("last_read_outbox_message_id", item.lastReadOutboxMessageId);
        item.isForum |= item.viewAsTopics;
        if (chat.has("photo")) setChatThumbnail(item, chat.optJSONObject("photo"));
        if (chat.has("message_sender_id")) {
            item.messageSender = ChatSender.fromJson(chat.optJSONObject("message_sender_id"), false);
        }

        JSONObject chatType = chat.optJSONObject("type");
        if (chatType != null) {
            String ct = chatType.optString("@type", "");
            item.peerUserId = ("chatTypePrivate".equals(ct) || "chatTypeSecret".equals(ct))
                    ? chatType.optLong("user_id", 0L) : 0L;
            if (item.peerUserId > 0L) {
                String cachedStatus = userStatusTypes.get(item.peerUserId);
                if (cachedStatus != null) {
                    item.peerStatus = cachedStatus;
                    Long t = userStatusTimes.get(item.peerUserId);
                    item.peerWasOnline = t == null ? 0L : t;
                } else if (item.peerStatus == null || item.peerStatus.isEmpty()) {
                    requestUserStatus(item.peerUserId);
                }
            }
            item.isChannel = "chatTypeSupergroup".equals(ct) && chatType.optBoolean("is_channel", false);
            item.isGroup = "chatTypeBasicGroup".equals(ct) || ("chatTypeSupergroup".equals(ct) && !item.isChannel);
            item.supergroupId = "chatTypeSupergroup".equals(ct) ? chatType.optLong("supergroup_id", 0L) : 0L;
            if (item.supergroupId != 0L && !item.isChannel && !supergroupsQueried.contains(item.supergroupId)) {
                supergroupsQueried.add(item.supergroupId);
                try {
                    send(new JSONObject().put("@type", "getSupergroup").put("supergroup_id", item.supergroupId));
                } catch (JSONException ignored) {}
            }
        }

        JSONObject notif = chat.optJSONObject("notification_settings");
        if (notif != null) {
            parseChatNotificationSettings(item, notif);
        } else {
            recomputeChatMuteState(item);
        }

        JSONObject lastMsg = chat.optJSONObject("last_message");
        if (lastMsg != null) {
            item.lastMessage = extractMessagePreview(lastMsg);
            item.lastMessageDate = lastMsg.optLong("date", 0);
        }

        updateOrderFromPositions(item, chat.optJSONArray("positions"));
    }

    private static void setChatThumbnail(ChatItem chat, JSONObject photo) {
        JSONObject small = photo == null ? null : photo.optJSONObject("small");
        JSONObject local = small == null ? null : small.optJSONObject("local");
        chat.smallAvatarId = small == null ? 0 : small.optInt("id");
        chat.smallAvatarPath = local != null && local.optBoolean("is_downloading_completed")
                ? local.optString("path", null) : null;
    }

    private void parseChatNotificationSettings(ChatItem item, JSONObject notif) {
        item.useDefaultMuteFor = notif.optBoolean("use_default_mute_for", true);
        item.muteFor = notif.optInt("mute_for", 0);
        item.useDefaultSound = notif.optBoolean("use_default_sound", true);
        item.soundId = notif.optLong("sound_id", -1L);
        recomputeChatMuteState(item);
    }

    private void updateOrderFromPositions(ChatItem item, JSONArray positions) {
        if (positions == null) return;
        item.clearOrders();
        for (int i = 0; i < positions.length(); i++) {
            JSONObject pos = positions.optJSONObject(i);
            if (pos != null) setChatPosition(item, pos);
        }
    }

    private static void setChatPosition(ChatItem item, JSONObject position) {
        int id = chatListId(position.optJSONObject("list"));
        if (id != UNKNOWN_CHAT_LIST) item.setOrder(id, parseLongSafe(position.optString("order", "0")));
    }

    private static int chatListId(JSONObject list) {
        if (list != null) {
            String type = list.optString("@type");
            if ("chatListMain".equals(type)) return ChatFolder.MAIN;
            if ("chatListArchive".equals(type)) return ChatFolder.ARCHIVE;
            if ("chatListFolder".equals(type)) {
                int id = list.optInt("chat_folder_id");
                if (id > 0) return id;
            }
        }
        return UNKNOWN_CHAT_LIST;
    }

    private static int parseListId(String tag, String prefix) {
        try { return Integer.parseInt(tag.substring(prefix.length())); }
        catch (NumberFormatException e) { return UNKNOWN_CHAT_LIST; }
    }

    private void updateChatFolders(JSONObject update) {
        List<ChatFolder> folders = new ArrayList<>();
        JSONArray values = update.optJSONArray("chat_folders");
        if (values != null) {
            for (int i = 0; i < values.length(); i++) {
                JSONObject info = values.optJSONObject(i);
                if (info == null || info.optInt("id") <= 0) continue;
                JSONObject name = info.optJSONObject("name");
                JSONObject text = name == null ? null : name.optJSONObject("text");
                String title = text != null ? text.optString("text", "")
                        : (name == null ? info.optString("name", "") : name.optString("text", ""));
                if (title.length() != 0) folders.add(new ChatFolder(info.optInt("id"), title));
            }
        }
        for (ChatFolder previous : chatFolders) {
            boolean exists = false;
            for (ChatFolder folder : folders) if (folder.id == previous.id) { exists = true; break; }
            if (!exists) {
                finishedChatLists.remove(previous.id);
                loadingChatLists.remove(previous.id);
                for (ChatItem chat : chatMap.values()) chat.setOrder(previous.id, 0L);
            }
        }
        chatFolders = Collections.unmodifiableList(folders);
        mainListPosition = Math.max(0, Math.min(folders.size(), update.optInt("main_chat_list_position")));
        notifyChatsUpdated();
    }

    private String resolveFileObj(JSONObject fileObj, MessageItem m, boolean isPreview) {
        if (fileObj == null) return null;
        int fid = fileObj.optInt("id", 0);
        if (fid <= 0) return null;
        if (isPreview) m.mediaFileId = fid;
        else m.fullMediaFileId = fid;

        String memPath = getCompletedFilePath(fid);
        if (memPath != null) return memPath;

        JSONObject local = fileObj.optJSONObject("local");
        if (local != null && local.optBoolean("is_downloading_completed", false)) {
            String lp = local.optString("path", null);
            if (lp != null && lp.length() > 0 && new File(lp).exists()) {
                completedFilePaths.put(fid, lp);
                return lp;
            }
        }

        return null;
    }

    private MessageItem parseMessage(JSONObject msgObj) {
        long id = msgObj.optLong("id");
        long chatId = msgObj.optLong("chat_id");
        MessageItem m = new MessageItem(id, chatId);
        m.mediaAlbumId = msgObj.optLong("media_album_id", 0L);
        JSONObject interactionInfo = msgObj.optJSONObject("interaction_info");
        applyInteractionInfo(m, interactionInfo);
        m.date = msgObj.optLong("date", 0);
        m.editDate = msgObj.optLong("edit_date", 0);
        m.isOutgoing = msgObj.optBoolean("is_outgoing", false);
        JSONObject sending = msgObj.optJSONObject("sending_state");
        if (sending != null) {
            String state = sending.optString("@type");
            m.isSending = "messageSendingStatePending".equals(state);
            m.sendFailed = "messageSendingStateFailed".equals(state);
            m.canRetrySend = m.sendFailed && sending.optBoolean("can_retry") && sending.optDouble("retry_after", 0) <= 0;
        }
        m.isEphemeral = isEphemeralMessage(msgObj);
        m.isViewOnce = m.isEphemeral;
        if (msgObj.has("self_destruct_type") && !msgObj.isNull("self_destruct_type")) m.isViewOnce = true;
        JSONObject contentProbe = msgObj.optJSONObject("content");
        if (contentProbe != null && contentProbe.optBoolean("is_secret")) m.isViewOnce = true;
        if (contentProbe != null) {
            String probeType = contentProbe.optString("@type", "");
            if ("messageExpiredPhoto".equals(probeType) || "messageExpiredVideo".equals(probeType)
                    || "messageExpiredVideoNote".equals(probeType) || "messageExpiredVoiceNote".equals(probeType)) {
                m.isExpired = true;
            }
        }
        m.canSaveMedia = (msgObj.optBoolean("can_be_saved", true) || ThemeManager.isBypassProtected())
                && !isExportRestricted(m);
        m.botKeyboard = BotKeyboard.fromJson(msgObj.optJSONObject("reply_markup"));
        ChatItem chatForRead = chatMap.get(chatId);
        if (m.isOutgoing && chatForRead != null && chatForRead.lastReadOutboxMessageId > 0
                && id <= chatForRead.lastReadOutboxMessageId) m.isRead = true;

        JSONObject replyTo = msgObj.optJSONObject("reply_to");
        if (replyTo != null) m.replyToMessageId = replyTo.optLong("message_id", 0);
        if (m.replyToMessageId <= 0) m.replyToMessageId = msgObj.optLong("reply_to_message_id", 0);

        JSONObject topic = msgObj.optJSONObject("topic_id");
        if (topic != null) {
            String topicType = topic.optString("@type", "");
            if ("messageTopicForum".equals(topicType)) m.forumTopicId = topic.optInt("forum_topic_id", 0);
            else if ("messageTopicThread".equals(topicType)) m.messageThreadId = StickerAsset.longId(topic, "message_thread_id");
        }

        JSONObject sender = msgObj.optJSONObject("sender_id");
        if (sender != null) {
            String sType = sender.optString("@type", "");
            if ("messageSenderUser".equals(sType) || sender.has("user_id")) {
                long uid = sender.optLong("user_id", 0);
                m.senderId = uid;
                m.senderUserId = uid;
                String cachedName = userNames.get(uid);
                m.senderName = cachedName != null ? cachedName : "";
            } else if ("messageSenderChat".equals(sType)) {
                long scid = sender.optLong("chat_id", 0);
                m.senderId = scid;
                ChatItem sc = chatMap.get(scid);
                m.senderName = (sc != null && sc.title != null) ? sc.title : "";
            }
        }

        JSONObject content = msgObj.optJSONObject("content");
        if (content != null) {
            String cType = content.optString("@type", "");
            m.captionAboveMedia = content.optBoolean("show_caption_above_media", false);
            if ("messageText".equals(cType)) {
                m.mediaType = MessageItem.MEDIA_NONE;
                m.isTextMessage = true;
                extractFormattedText(content.optJSONObject("text"), m);
            } else if ("messageRichMessage".equals(cType)) {
                JSONObject post = content.optJSONObject("message");
                if (post != null) {
                    m.isRichPost = true;
                    String raw = post.toString();
                    if (raw.length() <= 8192) m.richPostJson = raw;
                    m.text = RichPostText.summary(post);
                }
            } else if ("messagePoll".equals(cType)) {
                m.poll = Poll.fromJson(content.optJSONObject("poll"));
                JSONObject description = content.optJSONObject("description");
                m.pollDescription = description == null ? "" : description.optString("text");
                if (m.poll != null) {
                    m.text = m.poll.question;
                    if (m.poll.id != 0L) polls.put(m.poll.id, m.poll);
                }
            } else if ("messagePhoto".equals(cType)) {
                m.mediaType = MessageItem.MEDIA_PHOTO;
                if (content.optBoolean("is_secret", false)) m.isViewOnce = true;
                extractFormattedText(content.optJSONObject("caption"), m);
                JSONObject photo = content.optJSONObject("photo");
                if (photo != null) {
                    JSONArray sizes = photo.optJSONArray("sizes");
                    if (sizes != null && sizes.length() > 0) {
                        JSONObject previewSz = pickPhotoSize(sizes, true);
                        JSONObject fullSz = pickPhotoSize(sizes, false);
                        if (previewSz != null) {
                            m.mediaPhotoPath = resolveFileObj(previewSz.optJSONObject("photo"), m, true);
                        }
                        if (fullSz != null) {
                            m.fullMediaPath = resolveFileObj(fullSz.optJSONObject("photo"), m, false);
                            if (m.fullMediaPath == null && m.fullMediaFileId == m.mediaFileId) {
                                m.fullMediaPath = m.mediaPhotoPath;
                            }
                        }
                    }
                }
                if (m.isViewOnce) rememberViewOnce(m);
            } else if ("messageVideo".equals(cType)) {
                m.mediaType = MessageItem.MEDIA_VIDEO;
                if (content.optBoolean("is_secret", false)) m.isViewOnce = true;
                extractFormattedText(content.optJSONObject("caption"), m);
                JSONObject video = content.optJSONObject("video");
                if (video != null) {
                    m.mediaDuration = video.optInt("duration", 0);
                    m.mediaFileName = video.optString("file_name", "video.mp4");
                    m.mediaMimeType = video.optString("mime_type", "video/mp4");
                    JSONObject thumb = video.optJSONObject("thumbnail");
                    if (thumb != null) m.mediaPhotoPath = resolveFileObj(thumb.optJSONObject("file"), m, true);
                    m.fullMediaPath = resolveFileObj(video.optJSONObject("video"), m, false);
                }
                if (m.isViewOnce) rememberViewOnce(m);
            } else if ("messageVideoNote".equals(cType)) {
                m.mediaType = MessageItem.MEDIA_VIDEO_NOTE;
                m.mediaMimeType = "video/mp4";
                m.mediaFileName = "video-note-" + id + ".mp4";
                boolean secret = content.optBoolean("is_secret", false);
                if (secret) m.isViewOnce = true;
                boolean allowSecret = !secret || ThemeManager.isBypassProtected();
                m.canSaveMedia &= allowSecret;
                JSONObject note = content.optJSONObject("video_note");
                if (note != null) {
                    m.mediaDuration = note.optInt("duration", 0);
                    parseSpeechResult(note.optJSONObject("speech_recognition_result"), m);
                    JSONObject thumb = note.optJSONObject("thumbnail");
                    if (thumb != null && allowSecret) {
                        m.mediaPhotoPath = resolveFileObj(thumb.optJSONObject("file"), m, true);
                    }
                    m.fullMediaPath = resolveFileObj(note.optJSONObject("video"), m, false);
                }
                if (m.isViewOnce) rememberViewOnce(m);
            } else if ("messageExpiredPhoto".equals(cType)) {
                m.mediaType = MessageItem.MEDIA_PHOTO;
                m.isExpired = true;
                m.isViewOnce = true;
                m.mediaFileName = "view-once-photo-" + id + ".jpg";
                m.fullMediaPath = findPreservedViewOnce(chatId, id);
                m.text = "[View-once photo]";
            } else if ("messageExpiredVideo".equals(cType)) {
                m.mediaType = MessageItem.MEDIA_VIDEO;
                m.isExpired = true;
                m.isViewOnce = true;
                m.mediaMimeType = "video/mp4";
                m.mediaFileName = "view-once-video-" + id + ".mp4";
                m.fullMediaPath = findPreservedViewOnce(chatId, id);
                m.text = "[View-once video]";
            } else if ("messageExpiredVideoNote".equals(cType)) {
                m.mediaType = MessageItem.MEDIA_VIDEO_NOTE;
                m.isExpired = true;
                m.isViewOnce = true;
                m.mediaMimeType = "video/mp4";
                m.mediaFileName = "view-once-note-" + id + ".mp4";
                m.fullMediaPath = findPreservedViewOnce(chatId, id);
                m.text = "[View-once round video]";
            } else if ("messageExpiredVoiceNote".equals(cType)) {
                m.mediaType = MessageItem.MEDIA_VOICE;
                m.isExpired = true;
                m.isViewOnce = true;
                m.mediaMimeType = "audio/ogg";
                m.mediaFileName = "view-once-voice-" + id + ".ogg";
                m.fullMediaPath = findPreservedViewOnce(chatId, id);
                m.text = "[View-once voice message]";
            } else if ("messageAnimation".equals(cType)) {
                m.mediaType = MessageItem.MEDIA_ANIMATION;
                extractFormattedText(content.optJSONObject("caption"), m);
                JSONObject anim = content.optJSONObject("animation");
                if (anim != null) {
                    m.mediaDuration = anim.optInt("duration", 0);
                    m.mediaFileName = anim.optString("file_name", "animation.mp4");
                    m.mediaMimeType = anim.optString("mime_type", "video/mp4");
                    JSONObject thumb = anim.optJSONObject("thumbnail");
                    if (thumb != null) m.mediaPhotoPath = resolveFileObj(thumb.optJSONObject("file"), m, true);
                    m.fullMediaPath = resolveFileObj(anim.optJSONObject("animation"), m, false);
                }
            } else if ("messageSticker".equals(cType)) {
                m.mediaType = MessageItem.MEDIA_STICKER;
                JSONObject sticker = content.optJSONObject("sticker");
                if (sticker != null) {
                    m.sticker = StickerAsset.fromJson(sticker);
                    m.text = sticker.optString("emoji", "");
                    m.stickerWidth = sticker.optInt("width");
                    m.stickerHeight = sticker.optInt("height");
                    JSONObject fmt = sticker.optJSONObject("format");
                    String fmtType = fmt != null ? fmt.optString("@type", "") : "";
                    JSONObject thumb = sticker.optJSONObject("thumbnail");
                    if ("stickerFormatWebp".equals(fmtType)) {
                        JSONObject image = sticker.optJSONObject("sticker");
                        m.fullMediaPath = resolveFileObj(image, m, false);
                        JSONObject thumbFormat = thumb == null ? null : thumb.optJSONObject("format");
                        String thumbType = thumbFormat == null ? "" : thumbFormat.optString("@type");
                        JSONObject thumbFile = thumb == null ? null : thumb.optJSONObject("file");
                        boolean legacyThumb = thumbFile != null && Build.VERSION.SDK_INT < 18
                                && ("thumbnailFormatJpeg".equals(thumbType) || "thumbnailFormatPng".equals(thumbType));
                        m.mediaPhotoPath = resolveFileObj(legacyThumb ? thumbFile : image, m, true);
                    } else {
                        m.fullMediaPath = resolveFileObj(sticker.optJSONObject("sticker"), m, false);
                        if (thumb != null) m.mediaPhotoPath = resolveFileObj(thumb.optJSONObject("file"), m, true);
                    }
                }
            } else if ("messageDocument".equals(cType)) {
                m.mediaType = MessageItem.MEDIA_DOCUMENT;
                extractFormattedText(content.optJSONObject("caption"), m);
                JSONObject doc = content.optJSONObject("document");
                if (doc != null) {
                    m.mediaFileName = doc.optString("file_name", "Document");
                    m.mediaMimeType = doc.optString("mime_type", "application/octet-stream");
                    JSONObject thumb = doc.optJSONObject("thumbnail");
                    if (thumb != null) m.mediaPhotoPath = resolveFileObj(thumb.optJSONObject("file"), m, true);
                    m.fullMediaPath = resolveFileObj(doc.optJSONObject("document"), m, false);
                }
            } else if ("messageAudio".equals(cType)) {
                m.mediaType = MessageItem.MEDIA_AUDIO;
                extractFormattedText(content.optJSONObject("caption"), m);
                parseAudio(content.optJSONObject("audio"), m);
            } else if ("messageVoiceNote".equals(cType)) {
                m.mediaType = MessageItem.MEDIA_VOICE;
                extractFormattedText(content.optJSONObject("caption"), m);
                JSONObject voice = content.optJSONObject("voice_note");
                if (voice != null) {
                    m.mediaDuration = voice.optInt("duration", 0);
                    parseSpeechResult(voice.optJSONObject("speech_recognition_result"), m);
                    m.mediaMimeType = voice.optString("mime_type", "audio/ogg");
                    m.mediaFileName = "voice-" + id + ("audio/ogg".equals(m.mediaMimeType) ? ".ogg" : "");
                    m.fullMediaPath = resolveFileObj(voice.optJSONObject("voice"), m, false);
                }
            } else {
                m.text = extractMessagePreview(msgObj);
            }
        }

        if (id > 0 && chatId != 0) messageCache.put(chatId + "_" + id, m);
        return m;
    }

    /** Uses the audio file ID to distinguish profile tracks without a chat message. */
    public MessageItem profileSong(JSONObject audio) {
        if (audio == null) return null;
        JSONObject file = audio.optJSONObject("audio");
        int fileId = file == null ? 0 : file.optInt("id");
        if (fileId <= 0) return null;
        MessageItem song = new MessageItem(fileId, 0L);
        song.mediaType = MessageItem.MEDIA_AUDIO;
        parseAudio(audio, song);
        return song;
    }

    private void parseAudio(JSONObject audio, MessageItem message) {
        if (audio == null) return;
        message.audioTitle = audio.optString("title", "");
        message.audioArtist = audio.optString("performer", "");
        message.mediaDuration = audio.optInt("duration");
        message.mediaFileName = audio.optString("file_name", "");
        message.mediaMimeType = audio.optString("mime_type", "audio/mpeg");
        JSONObject cover = audio.optJSONObject("album_cover_thumbnail");
        if (cover != null) message.mediaPhotoPath = resolveFileObj(cover.optJSONObject("file"), message, true);
        message.fullMediaPath = resolveFileObj(audio.optJSONObject("audio"), message, false);
    }

    private static void parseSpeechResult(JSONObject result, MessageItem message) {
        if (result == null) return;
        String type = result.optString("@type", "");
        if ("speechRecognitionResultText".equals(type)) {
            message.transcript = result.optString("text", "");
            message.transcriptPending = false;
            message.transcriptError = null;
        } else if ("speechRecognitionResultPending".equals(type)) {
            message.transcriptPending = true;
            message.transcript = result.optString("partial_text", "");
        } else if ("speechRecognitionResultError".equals(type)) {
            message.transcriptPending = false;
            JSONObject error = result.optJSONObject("error");
            message.transcriptError = error == null ? "Transcription failed."
                    : error.optString("message", "Transcription failed.");
        }
    }

    /** Starts Telegram speech recognition for a voice/video note (Premium feature). */
    public String recognizeSpeech(long chatId, long messageId, ActionReply reply) {
        if (chatId == 0L || messageId <= 0L) return null;
        try {
            return requestAction(new JSONObject().put("@type", "recognizeSpeech")
                    .put("chat_id", chatId).put("message_id", messageId), reply);
        } catch (JSONException e) { return null; }
    }

    private static void applyInteractionInfo(MessageItem message, JSONObject interaction) {
        if (message == null) return;
        message.commentCount = 0;
        message.reactions.clear();
        if (interaction == null) return;
        JSONObject replyInfo = interaction.optJSONObject("reply_info");
        if (replyInfo != null) message.commentCount = Math.max(0, replyInfo.optInt("reply_count", 0));
        JSONObject reactions = interaction.optJSONObject("reactions");
        if (reactions != null) parseReactionList(message, reactions.optJSONArray("reactions"));
    }

    private static void parseReactionList(MessageItem message, JSONArray list) {
        message.reactions.clear();
        if (list == null) return;
        for (int i = 0; i < list.length(); i++) {
            JSONObject raw = list.optJSONObject(i);
            if (raw == null) continue;
            JSONObject type = raw.optJSONObject("type");
            String kind = type == null ? "" : type.optString("@type", "");
            String emoji = "";
            long customId = 0L;
            boolean paid = false;
            if ("reactionTypeEmoji".equals(kind)) emoji = type.optString("emoji", "");
            else if ("reactionTypeCustomEmoji".equals(kind)) customId = type.optLong("custom_emoji_id", 0L);
            else if ("reactionTypePaid".equals(kind)) paid = true;
            int count = Math.max(1, raw.optInt("total_count", 0));
            message.reactions.add(new Reaction(emoji, customId, count, raw.optBoolean("is_chosen", false), paid));
        }
    }

    private static JSONObject reactionTypeJson(Reaction reaction) throws JSONException {
        if (reaction.customEmojiId != 0L) {
            return new JSONObject().put("@type", "reactionTypeCustomEmoji")
                    .put("custom_emoji_id", reaction.customEmojiId);
        }
        return new JSONObject().put("@type", "reactionTypeEmoji").put("emoji", reaction.emoji);
    }

    public String setMessageReaction(long chatId, long messageId, Reaction reaction, ActionReply reply) {
        if (chatId == 0L || messageId <= 0L || reaction == null) return null;
        try {
            JSONObject type = reactionTypeJson(reaction);
            JSONObject request;
            if (reaction.chosen) {
                request = new JSONObject().put("@type", "removeMessageReaction")
                        .put("chat_id", chatId).put("message_id", messageId).put("reaction_type", type);
            } else {
                request = new JSONObject().put("@type", "setMessageReactions")
                        .put("chat_id", chatId).put("message_id", messageId)
                        .put("reaction_types", new JSONArray().put(type)).put("is_big", false);
            }
            return requestAction(request, reply);
        } catch (JSONException e) { return null; }
    }

    public String requestAvailableReactions(long chatId, long messageId, ActionReply reply) {
        if (chatId == 0L || messageId <= 0L) return null;
        try {
            return requestAction(new JSONObject().put("@type", "getMessageAvailableReactions")
                    .put("chat_id", chatId).put("message_id", messageId).put("row_size", 20), reply);
        } catch (JSONException e) { return null; }
    }

    private static void extractFormattedText(JSONObject textObj, MessageItem out) {
        if (textObj == null) {
            out.text = "";
            out.entitiesJson = null;
            return;
        }
        out.text = textObj.optString("text", "");
        JSONArray entities = textObj.optJSONArray("entities");
        out.entitiesJson = (entities != null && entities.length() > 0) ? entities.toString() : null;
    }

    private static JSONObject pickPhotoSize(JSONArray sizes, boolean forPreview) {
        if (sizes == null || sizes.length() == 0) return null;
        if (forPreview) {
            JSONObject fallback = null;
            for (int i = 0; i < sizes.length(); i++) {
                JSONObject sz = sizes.optJSONObject(i);
                if (sz == null) continue;
                String t = sz.optString("type", "");
                if ("m".equals(t) || "x".equals(t)) return sz;
                if (!"i".equals(t)) fallback = sz;
            }
            return fallback != null ? fallback : sizes.optJSONObject(sizes.length() - 1);
        } else {
            JSONObject best = null;
            for (int i = sizes.length() - 1; i >= 0; i--) {
                JSONObject sz = sizes.optJSONObject(i);
                if (sz == null) continue;
                String t = sz.optString("type", "");
                if ("y".equals(t) || "x".equals(t) || "w".equals(t)) return sz;
                if (best == null && !"i".equals(t)) best = sz;
            }
            return best != null ? best : sizes.optJSONObject(sizes.length() - 1);
        }
    }

    private String extractMessagePreview(JSONObject msgObj) {
        JSONObject content = msgObj.optJSONObject("content");
        if (content == null) return "";
        String cType = content.optString("@type", "");
        if ("messageText".equals(cType)) {
            JSONObject textObj = content.optJSONObject("text");
            return textObj != null ? textObj.optString("text", "") : "";
        } else if ("messageRichMessage".equals(cType)) {
            String summary = RichPostText.summary(content.optJSONObject("message"));
            return summary.isEmpty() ? "[Rich post]" : summary;
        } else if ("messagePoll".equals(cType)) {
            JSONObject poll = content.optJSONObject("poll");
            JSONObject question = poll == null ? null : poll.optJSONObject("question");
            return question == null ? "[Poll]" : "[Poll] " + question.optString("text");
        } else if ("messagePhoto".equals(cType)) {
            JSONObject cap = content.optJSONObject("caption");
            String capText = cap != null ? cap.optString("text", "") : "";
            return capText.length() > 0 ? "[Photo] " + capText : "[Photo]";
        } else if ("messageVideo".equals(cType)) {
            JSONObject cap = content.optJSONObject("caption");
            String capText = cap != null ? cap.optString("text", "") : "";
            return capText.length() > 0 ? "[Video] " + capText : "[Video]";
        } else if ("messageVideoNote".equals(cType)) {
            return "[Round video]";
        } else if ("messageAudio".equals(cType)) {
            JSONObject audio = content.optJSONObject("audio");
            if (audio == null) return "[Song]";
            String title = audio.optString("title", "");
            return "[Song] " + (title.isEmpty() ? audio.optString("file_name", "") : title);
        } else if ("messageVoiceNote".equals(cType)) {
            return "[Voice message]";
        } else if ("messageSticker".equals(cType)) {
            JSONObject sticker = content.optJSONObject("sticker");
            String emoji = sticker != null ? sticker.optString("emoji", "") : "";
            return emoji.length() > 0 ? emoji + " [Sticker]" : "[Sticker]";
        } else if ("messageDocument".equals(cType)) {
            JSONObject doc = content.optJSONObject("document");
            String fn = doc != null ? doc.optString("file_name", "File") : "File";
            return "[File: " + fn + "]";
        } else if ("messageAnimation".equals(cType)) {
            return "[GIF]";
        }
        return "[Unsupported message]";
    }

    private void notifyChatsUpdated() {
        if (!chatRefreshQueued.compareAndSet(false, true)) return;
        mainHandler.postDelayed(() -> {
            chatRefreshQueued.set(false);
            for (UpdateListener l : listeners) {
                l.onChatsUpdated();
            }
        }, 40);
    }

    private static long parseLongSafe(String val) {
        try { return Long.parseLong(val); } catch (Exception e) { return 0L; }
    }
}
