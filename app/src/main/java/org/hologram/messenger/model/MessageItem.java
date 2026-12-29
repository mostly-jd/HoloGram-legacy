package org.hologram.messenger.model;

public class MessageItem {
    public static final int MEDIA_NONE = 0;
    public static final int MEDIA_PHOTO = 1;
    public static final int MEDIA_VIDEO = 2;
    public static final int MEDIA_ANIMATION = 3;
    public static final int MEDIA_STICKER = 4;
    public static final int MEDIA_DOCUMENT = 5;
    public static final int MEDIA_VOICE = 6;
    public static final int MEDIA_VIDEO_NOTE = 7;
    public static final int MEDIA_AUDIO = 8;

    public long id;
    public long chatId;
    public long mediaAlbumId;
    public int commentCount;
    public long senderId;
    public long senderUserId;
    public String senderName;
    public String text;
    public String entitiesJson;
    public long date;
    public long editDate;
    public boolean isOutgoing;
    public boolean isTextMessage;
    public long replyToMessageId;
    public int forumTopicId;
    public long messageThreadId;

    public int mediaType = MEDIA_NONE;
    public String mediaPhotoPath;
    public int mediaFileId;
    public String fullMediaPath;
    public int fullMediaFileId;
    public String mediaFileName;
    public String audioTitle;
    public String audioArtist;
    public String mediaMimeType;
    public int mediaDuration;
    public String transcript;
    public boolean transcriptPending;
    public String transcriptError;
    public int stickerWidth;
    public int stickerHeight;
    public StickerAsset sticker;
    public boolean isSending;
    public boolean sendFailed;
    public boolean canRetrySend;
    public boolean canSaveMedia = true;
    public boolean isEphemeral;
    public boolean isViewOnce;
    public boolean isExpired;
    public boolean isRead;
    public long readDate;
    public String localCopyPath;
    public boolean captionAboveMedia;
    public Poll poll;
    public String pollDescription;
    public boolean isRichPost;
    public String richPostJson;
    public BotKeyboard botKeyboard;
    public final java.util.List<Reaction> reactions = new java.util.ArrayList<>();

    public MessageItem(long id, long chatId) {
        this.id = id;
        this.chatId = chatId;
        this.senderName = "";
        this.text = "";
    }

    public String getPreviewSummary() {
        String cleanText = (text != null) ? text.trim() : "";
        if (poll != null) {
            return "[Poll] " + poll.question;
        } else if (isRichPost && cleanText.isEmpty()) {
            return "[Rich post]";
        } else if (mediaType == MEDIA_PHOTO) {
            return cleanText.length() > 0 ? "[Photo] " + cleanText : "[Photo]";
        } else if (mediaType == MEDIA_VIDEO) {
            String dur = formatDuration(mediaDuration);
            String prefix = dur.length() > 0 ? "[Video " + dur + "]" : "[Video]";
            return cleanText.length() > 0 ? prefix + " " + cleanText : prefix;
        } else if (mediaType == MEDIA_VIDEO_NOTE) {
            return "[Round video]";
        } else if (mediaType == MEDIA_AUDIO) {
            return "[Song] " + getAudioTitle();
        } else if (mediaType == MEDIA_ANIMATION) {
            return cleanText.length() > 0 ? "[GIF] " + cleanText : "[GIF]";
        } else if (mediaType == MEDIA_STICKER) {
            return cleanText.length() > 0 ? cleanText + " [Sticker]" : "[Sticker]";
        } else if (mediaType == MEDIA_DOCUMENT) {
            String fn = (mediaFileName != null && mediaFileName.length() > 0) ? mediaFileName : "File";
            return cleanText.length() > 0 ? "[File: " + fn + "] " + cleanText : "[File: " + fn + "]";
        } else if (mediaType == MEDIA_VOICE) {
            String dur = formatDuration(mediaDuration);
            return dur.length() > 0 ? "[Voice " + dur + "]" : "[Voice message]";
        }
        return cleanText;
    }

    public String getAudioTitle() {
        if (audioTitle != null && !audioTitle.isEmpty()) return audioTitle;
        if (mediaType == MEDIA_VOICE) return "Voice message";
        return mediaFileName == null || mediaFileName.isEmpty() ? "Song" : mediaFileName;
    }

    public boolean hasEditableCaption() {
        return mediaType == MEDIA_PHOTO || mediaType == MEDIA_VIDEO || mediaType == MEDIA_ANIMATION
                || mediaType == MEDIA_DOCUMENT || mediaType == MEDIA_AUDIO || mediaType == MEDIA_VOICE;
    }

    public static String formatDuration(int sec) {
        if (sec <= 0) return "";
        int m = sec / 60;
        int s = sec % 60;
        return m + ":" + (s < 10 ? "0" + s : String.valueOf(s));
    }
}
