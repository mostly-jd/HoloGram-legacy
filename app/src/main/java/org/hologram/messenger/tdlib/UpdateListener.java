package org.hologram.messenger.tdlib;

import org.hologram.messenger.model.ChatItem;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.model.Poll;
import org.json.JSONObject;

public interface UpdateListener {
    default void onAuthorizationStateChanged(String stateType, String extraHint) {}
    default void onConnectionStateChanged(String stateText) {}
    default void onChatsUpdated() {}
    default void onNewMessage(MessageItem message) {}
    default void onHistoryLoaded(long chatId, java.util.List<MessageItem> messages) {}
    default void onFileDownloaded(int fileId, String localPath) {}
    default void onFileDownloadProgress(int fileId, int downloadedSize, int expectedSize) {}
    default void onFileDownloadFailed(int fileId) {}
    default void onMessageFetched(MessageItem message) {}
    default void onMessagesDeleted(long chatId, long[] messageIds) {}
    default void onError(int code, String message) {}

    default void onChatFolderDetails(int folderId, JSONObject folder) {}
    default void onPublicChatFound(ChatItem chat) {}
    default void onMessageEdited(MessageItem message) {}
    default void onPollUpdated(Poll poll) {}
    default void onCustomEmojiUpdated() {}
    default void onHistoryPage(long chatId, long fromMessageId, java.util.List<MessageItem> messages) {
        onHistoryLoaded(chatId, messages);
    }
    default void onHistoryLoadFailed(long chatId, long fromMessageId) {}
    default void onForumTopicsUpdated(long chatId) {}
    default void onTopicHistoryPage(long chatId, int topicId, long fromMessageId, java.util.List<MessageItem> messages) {}
    default void onTopicHistoryLoadFailed(long chatId, int topicId, long fromMessageId) {}
    default void onUserStatusUpdated(long userId) {}
    default void onMessagesRead(long chatId, long lastReadOutboxMessageId) {}
    default void onInlineQueryResults(String tag, JSONObject result) {}
    default void onChatActionUpdated(long chatId) {}
    default void onReplyKeyboardUpdated(long chatId) {}
    default void onSenderAvatarUpdated(long userId) {}
}
