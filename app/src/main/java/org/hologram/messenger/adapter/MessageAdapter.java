package org.hologram.messenger.adapter;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.text.method.LinkMovementMethod;
import android.util.LongSparseArray;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.hologram.messenger.R;
import org.hologram.messenger.model.BotKeyboard;
import org.hologram.messenger.model.ChatItem;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.model.Poll;
import org.hologram.messenger.model.Reaction;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.ui.ThemeManager;
import org.hologram.messenger.util.BitmapMemoryCache;
import org.hologram.messenger.util.CircularThumbnail;
import org.hologram.messenger.util.SettingsStore;
import org.hologram.messenger.util.StickerArtwork;
import org.hologram.messenger.util.TextFormatHelper;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class MessageAdapter extends BaseAdapter {

    public interface MessageActionListener {
        void onMediaClicked(MessageItem msg);
        void onReplyQuoteClicked(long replyToMessageId);
        void onPollOption(long messageId, int option);
        void onBotButton(MessageItem msg, BotKeyboard.Button button);
        void onCommentsClicked(MessageItem msg);
        void onReactionClicked(MessageItem msg, Reaction reaction);
        void onAddReactionClicked(MessageItem msg);
    }

    private static final int TYPE_IN = 0;
    private static final int TYPE_OUT = 1;

    private final LayoutInflater inflater;
    private final List<MessageItem> messages = new ArrayList<>();
    private final List<List<MessageItem>> rows = new ArrayList<>();
    private final LongSparseArray<Integer> indexById = new LongSparseArray<>();
    private final HashMap<Long, Integer> rowByMessageId = new HashMap<>();
    private final Set<Long> pendingPolls = new HashSet<>();
    private final Set<Long> pendingBotActions = new HashSet<>();
    private final LruCache<Long, MessageItem> replyPreviews = new LruCache<>(16);
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm", Locale.getDefault());
    private final Date reusableDate = new Date();
    private MessageActionListener actionListener;
    private long highlightedMessageId = 0L;
    private int windowLimit = 600;
    private int windowStart;
    private int emojiRevision;

    public MessageAdapter(Context context) {
        this.inflater = LayoutInflater.from(context);
    }

    private boolean isSameAlbum(MessageItem first, MessageItem second) {
        return first != null && second != null && first.mediaAlbumId != 0L
                && first.mediaAlbumId == second.mediaAlbumId
                && first.chatId == second.chatId && first.isOutgoing == second.isOutgoing
                && first.senderId == second.senderId && first.senderUserId == second.senderUserId;
    }

    private void rebuildRows() {
        rows.clear();
        rowByMessageId.clear();
        boolean groupAlbums = SettingsStore.premiumClientPack();
        List<MessageItem> current = null;
        for (MessageItem message : messages) {
            if (groupAlbums && current != null && isSameAlbum(current.get(0), message) && current.size() < 10) {
                current.add(message);
            } else {
                current = new ArrayList<>(1);
                current.add(message);
                rows.add(current);
            }
        }
        for (int r = 0; r < rows.size(); r++) {
            for (MessageItem item : rows.get(r)) rowByMessageId.put(item.id, r);
        }
    }

    public MessageItem getMessage(long id) {
        Integer index = indexById.get(id);
        if (index == null) return null;
        int messageIndex = index - windowStart;
        if (messageIndex < 0 || messageIndex >= messages.size()) return null;
        return messages.get(messageIndex);
    }

    public List<MessageItem> getAlbumForMessage(MessageItem message) {
        if (message == null) return null;
        Integer rowIndex = rowByMessageId.get(message.id);
        if (rowIndex == null || rowIndex < 0 || rowIndex >= rows.size()) return null;
        List<MessageItem> row = rows.get(rowIndex);
        return row.size() > 1 ? new ArrayList<>(row) : null;
    }

    public void refreshCustomEmoji() {
        emojiRevision++;
        notifyDataSetChanged();
    }

    public void onPollUpdated(long pollId) {
        for (MessageItem message : messages) if (message.poll != null && message.poll.id == pollId) {
            notifyDataSetChanged();
            break;
        }
    }

    public boolean isPollPending(long messageId) { return pendingPolls.contains(messageId); }

    public void setPollPending(long messageId, boolean pending) {
        if (pending ? pendingPolls.add(messageId) : pendingPolls.remove(messageId)) notifyDataSetChanged();
    }

    public boolean isBotActionPending(long messageId) { return pendingBotActions.contains(messageId); }

    public void setBotActionPending(long messageId, boolean pending) {
        if (pending ? pendingBotActions.add(messageId) : pendingBotActions.remove(messageId)) notifyDataSetChanged();
    }

    public void setActionListener(MessageActionListener listener) {
        this.actionListener = listener;
    }

    public void markReadUpTo(long lastReadMessageId) {
        if (lastReadMessageId <= 0L) return;
        boolean changed = false;
        for (MessageItem message : messages) {
            if (message.isOutgoing && message.id > 0 && message.id <= lastReadMessageId && !message.isRead) {
                message.isRead = true;
                changed = true;
            }
        }
        if (changed) notifyDataSetChanged();
    }

    private boolean isGroupedWith(int firstRow, int secondRow) {
        if (firstRow < 0 || secondRow < 0 || firstRow >= rows.size() || secondRow >= rows.size()) return false;
        MessageItem a = rows.get(firstRow).get(0);
        MessageItem b = rows.get(secondRow).get(0);
        if (a.isOutgoing != b.isOutgoing) return false;
        if (a.senderId != b.senderId || a.senderUserId != b.senderUserId) return false;
        if (!a.isOutgoing && !TextUtils.equals(a.senderName, b.senderName)) return false;
        if (a.mediaAlbumId != 0L || b.mediaAlbumId != 0L) return false;
        long diff = b.date - a.date;
        return diff >= 0 && diff <= 300L;
    }

    public void setHighlightedMessageId(long msgId) {
        this.highlightedMessageId = msgId;
        notifyDataSetChanged();
    }

    public int findPositionById(long msgId) {
        Integer row = rowByMessageId.get(msgId);
        return row == null ? -1 : row;
    }

    public void setMessages(List<MessageItem> list) {
        messages.clear();
        indexById.clear();
        windowStart = 0;
        replyPreviews.evictAll();
        if (list != null) {
            for (MessageItem m : list) {
                if (indexById.get(m.id) == null) {
                    indexById.put(m.id, messages.size());
                    messages.add(m);
                }
            }
        }
        trimWindow(false);
        rebuildRows();
        notifyDataSetChanged();
    }

    public void appendMessage(MessageItem msg) {
        Integer existingIndex = indexById.get(msg.id);
        int messageIndex = existingIndex == null ? -1 : existingIndex - windowStart;
        if (messageIndex >= 0 && messageIndex < messages.size()) {
            messages.set(messageIndex, msg);
        } else {
            indexById.put(msg.id, windowStart + messages.size());
            messages.add(msg);
            trimWindow(false);
        }
        rebuildRows();
        notifyDataSetChanged();
    }

    /** Returns whether newer rows were dropped to keep the older page in view. */
    public boolean prependMessages(List<MessageItem> older) {
        if (older == null || older.isEmpty()) return false;
        List<MessageItem> fresh = new ArrayList<>();
        for (MessageItem m : older) {
            if (indexById.get(m.id) == null) {
                fresh.add(m);
                indexById.put(m.id, 0); // Reserve the ID to de-duplicate this page.
            }
        }
        if (fresh.isEmpty()) return false;
        windowStart -= fresh.size();
        for (int i = 0; i < fresh.size(); i++) indexById.put(fresh.get(i).id, windowStart + i);
        messages.addAll(0, fresh);
        boolean trimmed = trimWindow(true);
        rebuildRows();
        notifyDataSetChanged();
        return trimmed;
    }

    public void setWindowLimit(int limit, boolean keepOldest) {
        windowLimit = limit;
        if (trimWindow(keepOldest)) {
            rebuildRows();
            notifyDataSetChanged();
        }
    }

    private boolean trimWindow(boolean keepOldest) {
        int excess = messages.size() - windowLimit;
        if (excess <= 0) return false;
        int from = keepOldest ? windowLimit : 0;
        List<MessageItem> removed = messages.subList(from, from + excess);
        for (MessageItem msg : removed) indexById.remove(msg.id);
        removed.clear();
        if (!keepOldest) windowStart += excess;
        return true;
    }

    public void removeMessages(long[] ids) {
        if (ids == null || ids.length == 0) return;
        boolean changed = false;
        for (long id : ids) {
            if (replyPreviews.remove(id) != null) changed = true;
            if (indexById.get(id) != null) {
                indexById.remove(id);
                changed = true;
            }
        }
        if (!changed) return;
        int kept = 0;
        for (int i = 0; i < messages.size(); i++) {
            MessageItem message = messages.get(i);
            if (indexById.get(message.id) == null) continue;
            if (kept != i) {
                messages.set(kept, message);
                indexById.put(message.id, windowStart + kept);
            }
            kept++;
        }
        messages.subList(kept, messages.size()).clear();
        rebuildRows();
        notifyDataSetChanged();
    }

    public void showReplyPreview(MessageItem message) {
        replyPreviews.put(message.id, message);
        notifyDataSetChanged();
    }

    public void replaceEditedMessage(MessageItem message) {
        Integer messageIndexRaw = indexById.get(message.id);
        int messageIndex = messageIndexRaw == null ? -1 : messageIndexRaw - windowStart;
        boolean hasPreview = replyPreviews.get(message.id) != null;
        boolean present = messageIndex >= 0 && messageIndex < messages.size();
        if (present) {
            messages.set(messageIndex, message);
        }
        if (hasPreview) replyPreviews.put(message.id, message);
        if (present || hasPreview) {
            rebuildRows();
            notifyDataSetChanged();
        }
    }

    @Override
    public int getCount() { return rows.size(); }

    @Override
    public MessageItem getItem(int position) {
        return (position >= 0 && position < rows.size() && !rows.get(position).isEmpty())
                ? rows.get(position).get(0) : null;
    }

    @Override
    public long getItemId(int position) {
        return getItem(position) == null ? 0L : getItem(position).id;
    }

    @Override public boolean hasStableIds() { return true; }

    @Override
    public int getViewTypeCount() { return 2; }

    @Override
    public int getItemViewType(int position) {
        MessageItem first = rows.get(position).get(0);
        return first.isOutgoing ? TYPE_OUT : TYPE_IN;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        final List<MessageItem> rowGroup = rows.get(position);
        final MessageItem msg = rowGroup.get(0);
        final boolean isAlbum = rowGroup.size() > 1;
        MessageItem captionMsg = msg;
        for (MessageItem candidate : rowGroup) {
            if (candidate.text != null && candidate.text.length() > 0) { captionMsg = candidate; break; }
        }
        long latestDate = 0L;
        long latestEdit = 0L;
        boolean allRead = true;
        for (MessageItem item : rowGroup) {
            if (item.date > latestDate) latestDate = item.editDate > 0 && item.date > latestDate ? item.date : Math.max(latestDate, item.date);
            if (item.editDate > latestEdit) latestEdit = item.editDate;
            if (!item.isRead) allRead = false;
        }
        MessageItem timeMsg = rowGroup.get(rowGroup.size() - 1);
        latestDate = Math.max(latestDate, timeMsg.date);

        int type = getItemViewType(position);
        ViewHolder vh;

        if (convertView == null) {
            int layoutId = (type == TYPE_OUT) ? R.layout.item_message_out : R.layout.item_message_in;
            convertView = inflater.inflate(layoutId, parent, false);
            vh = new ViewHolder();
            vh.row = (LinearLayout) convertView;
            vh.bubbleColumn = (LinearLayout) convertView.findViewById(R.id.layout_bubble_column);
            vh.bubble = (LinearLayout) convertView.findViewById(R.id.layout_bubble);
            vh.bubblePadding = vh.bubble.getPaddingLeft();
            vh.replyQuote = convertView.findViewById(R.id.layout_reply_quote);
            vh.replyAccent = convertView.findViewById(R.id.view_reply_accent);
            vh.replySender = (TextView) convertView.findViewById(R.id.tv_reply_sender);
            vh.replyText = (TextView) convertView.findViewById(R.id.tv_reply_text);
            vh.sender = (TextView) convertView.findViewById(R.id.tv_sender);
            vh.senderAvatarBox = convertView.findViewById(R.id.layout_sender_avatar);
            vh.senderAvatar = (ImageView) convertView.findViewById(R.id.iv_sender_avatar);
            vh.senderAvatarInitial = (TextView) convertView.findViewById(R.id.tv_sender_avatar_initial);
            vh.photo = (ImageView) convertView.findViewById(R.id.iv_photo);
            vh.photoWidth = vh.photo.getLayoutParams().width;
            vh.photoHeight = vh.photo.getLayoutParams().height;
            vh.mediaBadge = (TextView) convertView.findViewById(R.id.tv_media_badge);
            vh.transcript = (TextView) convertView.findViewById(R.id.tv_transcript);
            vh.album = (LinearLayout) convertView.findViewById(R.id.layout_album);
            vh.text = (TextView) convertView.findViewById(R.id.tv_message_text);
            vh.bodyTextSize = vh.text.getTextSize();
            vh.bodyGravity = vh.text.getGravity();
            vh.time = (TextView) convertView.findViewById(R.id.tv_message_time);
            vh.timeColors = vh.time.getTextColors();
            vh.comments = (TextView) convertView.findViewById(R.id.tv_comments);
            vh.reactions = (LinearLayout) convertView.findViewById(R.id.layout_reactions);
            final View row = convertView;
            vh.photo.setOnLongClickListener(v -> row.showContextMenu());
            if (vh.mediaBadge != null) vh.mediaBadge.setOnLongClickListener(v -> row.showContextMenu());
            convertView.setTag(vh);
        } else {
            vh = (ViewHolder) convertView.getTag();
        }

        Context ctx = convertView.getContext();
        boolean sticker = !isAlbum && msg.mediaType == MessageItem.MEDIA_STICKER;
        boolean roundVideo = !isAlbum && msg.mediaType == MessageItem.MEDIA_VIDEO_NOTE;
        boolean nakedMedia = sticker || roundVideo;
        boolean groupedWithPrevious = isGroupedWith(position - 1, position);
        boolean groupedWithNext = isGroupedWith(position, position + 1);
        vh.row.setPadding(vh.row.getPaddingLeft(), groupedWithPrevious ? dp(ctx, 1) : dp(ctx, 3),
                vh.row.getPaddingRight(), groupedWithNext ? dp(ctx, 1) : dp(ctx, 3));

        boolean highlighted = false;
        if (highlightedMessageId != 0L) {
            for (MessageItem item : rowGroup) if (item.id == highlightedMessageId) { highlighted = true; break; }
        }
        if (highlighted) {
            convertView.setBackgroundColor(ThemeManager.getSelectionColor(ctx));
        } else {
            convertView.setBackgroundColor(Color.TRANSPARENT);
        }

        int bubble = nakedMedia ? 0 : (type == TYPE_OUT ? 2 : 1);
        int bubbleStyle = nakedMedia ? (roundVideo ? -2 : -1) : (bubble * 1000 + ThemeManager.themeKey().hashCode());
        if (vh.bubbleStyle != bubbleStyle) {
            vh.bubbleStyle = bubbleStyle;
            if (bubble == 0) vh.bubble.setBackgroundResource(0);
            else vh.bubble.setBackgroundDrawable(ThemeManager.getBubbleBackground(ctx, type == TYPE_OUT));
            int pad = nakedMedia ? 0 : vh.bubblePadding;
            vh.bubble.setPadding(pad, pad, pad, pad);
            boolean overlayTime = sticker || roundVideo;
            vh.time.setBackgroundResource(overlayTime ? R.drawable.sticker_timestamp : 0);
            vh.time.setTextColor(overlayTime ? ColorStateList.valueOf(Color.WHITE) : vh.timeColors);
            vh.time.setPadding(overlayTime ? dp(ctx, 6) : 0, overlayTime ? dp(ctx, 2) : 0,
                    overlayTime ? dp(ctx, 6) : 0, overlayTime ? dp(ctx, 2) : 0);
            LinearLayout.LayoutParams timeParams = (LinearLayout.LayoutParams) vh.time.getLayoutParams();
            timeParams.gravity = Gravity.END;
            timeParams.topMargin = roundVideo ? -dp(ctx, 22) : dp(ctx, 2);
            timeParams.rightMargin = roundVideo ? dp(ctx, 4) : 0;
            vh.time.setLayoutParams(timeParams);
            vh.text.setGravity(sticker ? Gravity.CENTER : vh.bodyGravity);
            vh.text.setMinWidth(sticker ? dp(ctx, 108) : 0);
            vh.text.setMinHeight(sticker ? dp(ctx, 80) : 0);
        }
        vh.text.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                sticker ? dp(ctx, 44) : vh.bodyTextSize * SettingsStore.textScale());
        if (vh.senderAvatarBox != null) {
            boolean showAvatar = type != TYPE_OUT && SettingsStore.showSenderAvatars();
            if (showAvatar) {
                vh.senderAvatarBox.setVisibility(View.VISIBLE);
                long seed = msg.senderUserId > 0L ? msg.senderUserId : msg.senderId;
                int avatarColor = ThemeManager.getAvatarColor(ctx, seed);
                GradientDrawable avatarBg = new GradientDrawable();
                avatarBg.setColor(avatarColor);
                avatarBg.setCornerRadius(dp(ctx, 2));
                vh.senderAvatarBox.setBackgroundDrawable(avatarBg);
                vh.senderAvatarInitial.setBackgroundDrawable(avatarBg);
                String senderName = msg.senderName == null ? "" : msg.senderName.trim();
                String initial = senderName.isEmpty() ? "?"
                        : senderName.substring(0, senderName.offsetByCodePoints(0, 1)).toUpperCase(Locale.getDefault());
                vh.senderAvatarInitial.setText(initial);
                String avatarPath = TdLibManager.getInstance().getSenderAvatarPath(msg);
                if (avatarPath == null || avatarPath.isEmpty()) {
                    int avatarFileId = TdLibManager.getInstance().getSenderAvatarFileId(msg);
                    if (avatarFileId > 0) TdLibManager.getInstance().downloadFile(avatarFileId, 8);
                    vh.senderAvatar.setTag(null);
                    vh.senderAvatar.setImageDrawable(null);
                    vh.senderAvatar.setVisibility(View.GONE);
                    vh.senderAvatarInitial.setVisibility(View.VISIBLE);
                } else {
                    final ImageView avatarImage = vh.senderAvatar;
                    final TextView avatarInitial = vh.senderAvatarInitial;
                    avatarImage.setVisibility(View.VISIBLE);
                    avatarInitial.setVisibility(View.VISIBLE);
                    BitmapMemoryCache.AsyncLoader.load(avatarImage, avatarPath, 96, 96,
                            new BitmapMemoryCache.AsyncLoader.Callback() {
                                @Override public void onLoaded(Bitmap bitmap) {
                                    if (bitmap != null) {
                                        avatarImage.setVisibility(View.VISIBLE);
                                        avatarInitial.setVisibility(View.GONE);
                                    } else {
                                        avatarImage.setVisibility(View.GONE);
                                        avatarInitial.setVisibility(View.VISIBLE);
                                    }
                                }
                            });
                }
            } else {
                vh.senderAvatarBox.setVisibility(View.GONE);
                vh.senderAvatar.setTag(null);
                vh.senderAvatar.setImageDrawable(null);
            }
        }
        if (vh.sender != null) {
            boolean named = msg.senderName != null && !msg.senderName.isEmpty();
            boolean sentAsChat = msg.senderId != 0L && msg.senderUserId == 0L;
            boolean showSender = named && (type != TYPE_OUT || sentAsChat) && !groupedWithPrevious;
            vh.sender.setVisibility(showSender ? View.VISIBLE : View.GONE);
            if (showSender) {
                vh.sender.setText(msg.senderName);
                vh.sender.setTextColor(ThemeManager.getAccentColor(ctx));
            }
        }

        // Reply quote block
        if (msg.replyToMessageId > 0 && vh.replyQuote != null) {
            vh.replyQuote.setVisibility(View.VISIBLE);
            vh.replyQuote.setBackgroundColor(ThemeManager.getSelectionColor(ctx));
            if (vh.replyAccent != null) vh.replyAccent.setBackgroundColor(ThemeManager.getAccentColor(ctx));
            vh.replySender.setTextColor(ThemeManager.getAccentColor(ctx));
            vh.replyText.setTextColor(ThemeManager.getSecondaryTextColor(ctx));
            MessageItem replied = getMessage(msg.replyToMessageId);
            if (replied == null) replied = replyPreviews.get(msg.replyToMessageId);
            if (replied == null) {
                replied = TdLibManager.getInstance().getCachedMessage(msg.chatId, msg.replyToMessageId);
            }
            if (replied != null) {
                String rSender = (replied.senderName != null && replied.senderName.length() > 0)
                        ? replied.senderName
                        : (replied.isOutgoing ? "You" : "Message");
                vh.replySender.setText(rSender);
                vh.replyText.setText(replied.getPreviewSummary());
            } else {
                vh.replySender.setText("Reply");
                vh.replyText.setText("Loading message...");
                TdLibManager.getInstance().fetchRepliedMessage(msg.chatId, msg.replyToMessageId);
            }
            vh.replyQuote.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (actionListener != null) {
                        actionListener.onReplyQuoteClicked(msg.replyToMessageId);
                    }
                }
            });
        } else if (vh.replyQuote != null) {
            vh.replyQuote.setVisibility(View.GONE);
            vh.replyQuote.setOnClickListener(null);
        }

        // Media thumbnail & full-screen click (or album grid)
        boolean artworkSticker = sticker && msg.sticker != null;
        if (vh.artwork != null && (!artworkSticker || vh.artwork.fileId() != msg.sticker.fileId)) {
            vh.artwork.close();
            vh.artwork = null;
        }
        if (isAlbum) {
            if (vh.artwork != null) {
                vh.artwork.close();
                vh.artwork = null;
            }
            vh.photo.setVisibility(View.GONE);
            vh.photo.setOnClickListener(null);
            if (vh.album != null) {
                vh.album.setVisibility(View.VISIBLE);
                bindAlbum(vh.album, rowGroup, convertView, ctx);
            }
        } else {
            if (vh.album != null && vh.album.getVisibility() != View.GONE) {
                vh.album.removeAllViews();
                vh.album.setVisibility(View.GONE);
            }
            if (artworkSticker && vh.artwork == null) vh.artwork = new StickerArtwork(vh.photo, msg.sticker, dp(ctx, 160), false);
            String thumbPath = artworkSticker ? null : msg.mediaPhotoPath;
            if (!artworkSticker && thumbPath == null && msg.mediaFileId > 0) {
                thumbPath = TdLibManager.getInstance().getCompletedFilePath(msg.mediaFileId);
                if (thumbPath != null) msg.mediaPhotoPath = thumbPath;
                else TdLibManager.getInstance().downloadFile(msg.mediaFileId, 8);
            }
            if (thumbPath == null && msg.mediaType == MessageItem.MEDIA_PHOTO) {
                if (msg.fullMediaFileId > 0) {
                    thumbPath = TdLibManager.getInstance().getCompletedFilePath(msg.fullMediaFileId);
                }
                if (thumbPath == null && msg.fullMediaPath != null && msg.fullMediaPath.length() > 0
                        && new File(msg.fullMediaPath).isFile()) {
                    thumbPath = msg.fullMediaPath;
                }
                if (thumbPath == null && msg.isViewOnce) {
                    thumbPath = TdLibManager.getInstance().getPreservedViewOncePath(msg.chatId, msg.id);
                }
            }

            int previewSize = roundVideo || sticker ? 256 : 360;
            final boolean hasThumb = thumbPath != null && thumbPath.length() > 0;

            if (hasThumb || artworkSticker || roundVideo) {
                ViewGroup.LayoutParams params = vh.photo.getLayoutParams();
                int width = vh.photoWidth;
                int height = vh.photoHeight;
                if (roundVideo) {
                    int side = dp(ctx, 176);
                    width = side;
                    height = side;
                } else if (sticker) {
                    int max = dp(ctx, 160);
                    int imageWidth = msg.stickerWidth > 0 ? msg.stickerWidth : 1;
                    int imageHeight = msg.stickerHeight > 0 ? msg.stickerHeight : 1;
                    int side = Math.max(imageWidth, imageHeight);
                    width = Math.max(1, (int) ((long) max * imageWidth / side));
                    height = Math.max(1, (int) ((long) max * imageHeight / side));
                }
                if (params.width != width || params.height != height) {
                    params.width = width;
                    params.height = height;
                    vh.photo.setLayoutParams(params);
                }
                vh.photo.setScaleType(sticker ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
                vh.photo.setContentDescription(sticker ? ctx.getString(R.string.sticker_label)
                        : roundVideo ? ctx.getString(R.string.play_video_note) : null);
                vh.photo.setVisibility(View.VISIBLE);
                if (artworkSticker) {
                    vh.photo.setTag(null);
                    vh.photo.setBackgroundResource(0);
                    vh.photo.setImageDrawable(vh.artwork);
                } else if (hasThumb) {
                    if (roundVideo) {
                        vh.photo.setBackgroundResource(R.drawable.video_note_placeholder);
                        vh.photo.setScaleType(ImageView.ScaleType.CENTER);
                        vh.photo.setImageResource(android.R.drawable.ic_media_play);
                    }
                    BitmapMemoryCache.AsyncLoader.load(vh.photo, thumbPath, previewSize, previewSize,
                            new BitmapMemoryCache.AsyncLoader.Callback() {
                                @Override public void onLoaded(Bitmap bitmap) {
                                    if (bitmap == null) {
                                        if (roundVideo) {
                                            vh.photo.setBackgroundResource(R.drawable.video_note_placeholder);
                                            vh.photo.setScaleType(ImageView.ScaleType.CENTER);
                                            vh.photo.setImageResource(android.R.drawable.ic_media_play);
                                        }
                                        return;
                                    }
                                    if (roundVideo) {
                                        vh.photo.setBackgroundResource(0);
                                        vh.photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
                                        vh.photo.setImageDrawable(new CircularThumbnail(bitmap));
                                    } else {
                                        vh.photo.setBackgroundResource(0);
                                    }
                                }
                            });
                } else {
                    vh.photo.setTag(null);
                    vh.photo.setBackgroundResource(R.drawable.video_note_placeholder);
                    vh.photo.setScaleType(ImageView.ScaleType.CENTER);
                    vh.photo.setImageResource(android.R.drawable.ic_media_play);
                }
                vh.photo.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (actionListener != null) actionListener.onMediaClicked(msg);
                    }
                });
            } else {
                vh.photo.setTag(null);
                vh.photo.setImageDrawable(null);
                vh.photo.setBackgroundResource(0);
                vh.photo.setVisibility(View.GONE);
                vh.photo.setOnClickListener(null);
            }
        }

        // Media badge for Video / GIF / File / Loading Photo
        if (vh.mediaBadge != null) {
            String badge = null;
            if (!isAlbum) {
                if (msg.isRichPost) {
                    badge = ctx.getString(R.string.rich_post_open);
                } else if (msg.mediaType == MessageItem.MEDIA_VIDEO) {
                    String dur = MessageItem.formatDuration(msg.mediaDuration);
                    badge = dur.length() > 0 ? ("[PLAY VIDEO " + dur + "]") : "[PLAY VIDEO]";
                } else if (msg.mediaType == MessageItem.MEDIA_AUDIO) {
                    badge = ctx.getString(R.string.play_song, msg.getAudioTitle());
                    if (msg.audioArtist != null && !msg.audioArtist.isEmpty()) badge += "\n" + msg.audioArtist;
                } else if (msg.mediaType == MessageItem.MEDIA_VOICE) {
                    String duration = MessageItem.formatDuration(msg.mediaDuration);
                    badge = ctx.getString(R.string.record_voice) + (duration.isEmpty() ? "" : " · " + duration);
                } else if (msg.mediaType == MessageItem.MEDIA_ANIMATION) {
                    badge = "[PLAY GIF]";
                } else if (msg.mediaType == MessageItem.MEDIA_DOCUMENT) {
                    badge = "[OPEN FILE: " + (msg.mediaFileName != null ? msg.mediaFileName : "Document") + "]";
                } else if (msg.mediaType == MessageItem.MEDIA_PHOTO && vh.photo.getVisibility() != View.VISIBLE) {
                    badge = "[Loading Photo...]";
                }
            }

            if (badge != null) {
                vh.mediaBadge.setVisibility(View.VISIBLE);
                vh.mediaBadge.setText(badge);
                vh.mediaBadge.setTextColor(ThemeManager.getAccentColor(ctx));
                vh.mediaBadge.setBackgroundColor(ThemeManager.getSelectionColor(ctx));
                vh.mediaBadge.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (actionListener != null) actionListener.onMediaClicked(msg);
                    }
                });
            } else {
                vh.mediaBadge.setVisibility(View.GONE);
                vh.mediaBadge.setOnClickListener(null);
            }
        }

        // Voice/video note transcription (Premium)
        if (vh.transcript != null) {
            String transcriptText = null;
            if (msg.transcriptPending && (msg.transcript == null || msg.transcript.isEmpty())) {
                transcriptText = "Transcribing voice message…";
            } else if (msg.transcript != null && !msg.transcript.isEmpty()) {
                transcriptText = (msg.transcriptPending ? "Transcribing: " : "Transcription: ") + msg.transcript;
            } else if (msg.transcriptError != null && !msg.transcriptError.isEmpty()) {
                transcriptText = "Transcription failed: " + msg.transcriptError;
            }
            if (transcriptText != null) {
                vh.transcript.setVisibility(View.VISIBLE);
                vh.transcript.setText(transcriptText);
                vh.transcript.setTextColor(msg.transcriptError != null && (msg.transcript == null || msg.transcript.isEmpty())
                        ? 0xffff7043 : ThemeManager.getPrimaryTextColor(ctx));
                vh.transcript.setBackgroundColor(ThemeManager.getSelectionColor(ctx));
                vh.transcript.setTypeface(null, msg.transcriptPending ? android.graphics.Typeface.ITALIC
                        : android.graphics.Typeface.NORMAL);
            } else {
                vh.transcript.setVisibility(View.GONE);
                vh.transcript.setText("");
            }
        }

        // Message text with TDLib rich formatting
        String displayBody = captionMsg.text != null ? captionMsg.text : "";
        String displayEntities = captionMsg.entitiesJson;
        if (msg.poll != null && !isAlbum) {
            if (vh.poll == null) {
                vh.poll = new PollCard(ctx);
                int available = Math.max(dp(ctx, 120), ctx.getResources().getDisplayMetrics().widthPixels - dp(ctx, 84));
                int pollWidth = Math.min(available, dp(ctx, 330));
                vh.bubble.addView(vh.poll, vh.bubble.indexOfChild(vh.time),
                        new LinearLayout.LayoutParams(pollWidth, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            vh.poll.setVisibility(View.VISIBLE);
            vh.poll.bind(msg, TdLibManager.getInstance().getLatestPoll(msg.poll), isPollPending(msg.id), actionListener);
            displayBody = "";
            displayEntities = null;
        } else if (vh.poll != null && vh.poll.getVisibility() != View.GONE) {
            vh.poll.bind(msg, null, false, actionListener);
            vh.poll.setVisibility(View.GONE);
        }
        boolean showInlineKeyboard = msg.botKeyboard != null && !msg.botKeyboard.rows.isEmpty()
                && !msg.botKeyboard.isReplyKeyboard;
        vh.bubble.setMinimumWidth(showInlineKeyboard ? dp(ctx, 180) : 0);
        if (showInlineKeyboard) {
            if (vh.botKeyboard == null) {
                vh.botKeyboard = new BotKeyboardCard(ctx);
                vh.bubbleColumn.addView(vh.botKeyboard,
                        new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            vh.botKeyboard.setVisibility(View.VISIBLE);
            vh.botKeyboard.bind(msg, msg.botKeyboard, actionListener, isBotActionPending(msg.id));
        } else if (vh.botKeyboard != null && vh.botKeyboard.getVisibility() != View.GONE) {
            vh.botKeyboard.bind(null, null, null, false);
            vh.botKeyboard.setVisibility(View.GONE);
        }
        if (sticker) displayBody = artworkSticker ? "" : (displayBody.isEmpty() ? ctx.getString(R.string.sticker_label) : displayBody);
        boolean customEmojiChanged = vh.emojiRevision != emojiRevision && displayEntities != null && displayEntities.contains("CustomEmoji");
        if (customEmojiChanged || !TextUtils.equals(displayBody, vh.body) || !TextUtils.equals(displayEntities, vh.entities)) {
            TextFormatHelper.releaseInlineEmoji(vh.text);
            vh.body = displayBody;
            vh.entities = displayEntities;
            vh.emojiRevision = emojiRevision;
            if (displayBody.length() > 0) {
                vh.text.setVisibility(View.VISIBLE);
                vh.text.setText(TextFormatHelper.applyEntities(ctx, displayBody, displayEntities, vh.text));
                vh.text.setTextColor(ThemeManager.getPrimaryTextColor(ctx));
                vh.text.setLinkTextColor(ThemeManager.getAccentColor(ctx));
                vh.text.setMovementMethod(TextFormatHelper.needsLinkMovement(displayEntities)
                        ? LinkMovementMethod.getInstance() : null);
            } else {
                vh.text.setMovementMethod(null);
                vh.text.setText("");
                vh.text.setVisibility(View.GONE);
            }
        }

        String time = "";
        if (latestDate > 0) {
            reusableDate.setTime(latestDate * 1000L);
            time = timeFormat.format(reusableDate);
        }
        if (latestEdit > 0) time = ctx.getString(R.string.message_edited) + (time.isEmpty() ? "" : " · " + time);
        if (timeMsg.isSending || timeMsg.sendFailed) {
            if (time.length() > 0) time += " · ";
            time += ctx.getString(timeMsg.sendFailed ? R.string.message_send_failed : R.string.message_sending);
        } else if (msg.isOutgoing && time.length() > 0) {
            time += allRead ? " ✓✓" : " ✓";
        }
        boolean showTime = !groupedWithNext || latestEdit > 0 || timeMsg.isSending || timeMsg.sendFailed;
        if (showTime) {
            vh.time.setText(time);
            vh.time.setVisibility(time.isEmpty() ? View.GONE : View.VISIBLE);
            if (sticker || roundVideo) vh.time.setTextColor(Color.WHITE);
            else if (msg.isOutgoing) vh.time.setTextColor(ThemeManager.getAccentColor(ctx));
            else vh.time.setTextColor(ThemeManager.getSecondaryTextColor(ctx));
        } else {
            vh.time.setVisibility(View.GONE);
        }

        if (vh.comments != null) {
            final MessageItem commentTarget = msg;
            final View itemRow = convertView;
            ChatItem chat = TdLibManager.getInstance().getChat(msg.chatId);
            boolean showComments = chat != null && chat.isChannel && msg.id > 0L && !isAlbum
                    && !msg.isSending && !msg.sendFailed;
            if (showComments) {
                String label = msg.commentCount > 0
                        ? "Comments (" + msg.commentCount + ") ›" : "Add a comment ›";
                vh.comments.setText(label);
                vh.comments.setTextColor(ThemeManager.getAccentColor(ctx));
                vh.comments.setVisibility(View.VISIBLE);
                vh.comments.setOnClickListener(v -> {
                    if (actionListener != null) actionListener.onCommentsClicked(commentTarget);
                });
                vh.comments.setOnLongClickListener(v -> {
                    itemRow.showContextMenu();
                    return true;
                });
            } else {
                vh.comments.setVisibility(View.GONE);
                vh.comments.setOnClickListener(null);
                vh.comments.setOnLongClickListener(null);
            }
        }

        renderReactions(vh, msg, ctx);

        return convertView;
    }

    private void renderReactions(ViewHolder vh, final MessageItem msg, final Context ctx) {
        if (vh.reactions == null) return;
        vh.reactions.removeAllViews();
        if (!SettingsStore.reactionsEnabled() || msg.id <= 0L || msg.isSending || msg.sendFailed
                || msg.reactions.isEmpty()) {
            vh.reactions.setVisibility(View.GONE);
            return;
        }
        vh.reactions.setVisibility(View.VISIBLE);
        LinearLayout row = null;
        int inRow = 0;
        for (final Reaction reaction : msg.reactions) {
            if (row == null || inRow >= 4) {
                row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                vh.reactions.addView(row, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                inRow = 0;
            }
            int accent = ThemeManager.getAccentColor(ctx);
            TextView chip = new TextView(ctx);
            String text = reaction.label();
            if (reaction.count > 1) text += " " + reaction.count;
            chip.setText(text);
            chip.setTextSize(14);
            chip.setSingleLine(true);
            chip.setTextColor(reaction.chosen ? accent : ThemeManager.getPrimaryTextColor(ctx));
            chip.setPadding(dp(ctx, 8), dp(ctx, 3), dp(ctx, 8), dp(ctx, 3));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(reaction.chosen ? ThemeManager.getSelectionColor(ctx)
                    : (ThemeManager.isHoloDark() ? 0x22FFFFFF : 0x22000000));
            bg.setCornerRadius(dp(ctx, 12));
            bg.setStroke(dp(ctx, 1), reaction.chosen ? accent : ThemeManager.getDividerColor(ctx));
            chip.setBackgroundDrawable(bg);
            chip.setOnClickListener(v -> {
                if (actionListener != null) actionListener.onReactionClicked(msg, reaction);
            });
            chip.setOnLongClickListener(v -> {
                if (actionListener != null) actionListener.onAddReactionClicked(msg);
                return true;
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, dp(ctx, 5), dp(ctx, 4));
            row.addView(chip, lp);
            inRow++;
        }
        if (row != null && SettingsStore.reactionsEnabled()) {
            TextView add = new TextView(ctx);
            add.setText("+");
            add.setTextSize(15);
            add.setTextColor(ThemeManager.getAccentColor(ctx));
            add.setPadding(dp(ctx, 8), dp(ctx, 2), dp(ctx, 8), dp(ctx, 3));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0x00000000);
            bg.setCornerRadius(dp(ctx, 12));
            bg.setStroke(dp(ctx, 1), ThemeManager.getDividerColor(ctx));
            add.setBackgroundDrawable(bg);
            add.setOnClickListener(v -> {
                if (actionListener != null) actionListener.onAddReactionClicked(msg);
            });
            row.addView(add, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private void bindAlbum(LinearLayout container, List<MessageItem> items, final View rowView, Context ctx) {
        container.removeAllViews();
        int count = items.size();
        int screen = ctx.getResources().getDisplayMetrics().widthPixels;
        int albumWidth = Math.max(dp(ctx, 180), Math.min(screen - dp(ctx, 88), dp(ctx, 270)));
        if (count == 2) {
            LinearLayout row = albumRow(ctx);
            int tileW = (albumWidth - dp(ctx, 2)) / 2;
            for (int i = 0; i < 2; i++) {
                row.addView(albumTile(ctx, items.get(i), rowView), tileParams(tileW, dp(ctx, 138), i > 0 ? dp(ctx, 2) : 0, 0));
            }
            container.addView(row);
        } else if (count == 3) {
            LinearLayout top = albumRow(ctx);
            top.addView(albumTile(ctx, items.get(0), rowView), tileParams(albumWidth, dp(ctx, 132), 0, 0));
            container.addView(top);
            LinearLayout bottom = albumRow(ctx);
            int tileW = (albumWidth - dp(ctx, 2)) / 2;
            for (int i = 1; i < 3; i++) {
                bottom.addView(albumTile(ctx, items.get(i), rowView), tileParams(tileW, dp(ctx, 86), i > 1 ? dp(ctx, 2) : 0, 0));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(ctx, 2);
            container.addView(bottom, lp);
        } else {
            int columns = count > 4 ? 3 : 2;
            int rows = (count + columns - 1) / columns;
            int tileW = (albumWidth - dp(ctx, 2) * (columns - 1)) / columns;
            int tileH = count > 4 ? dp(ctx, 82) : dp(ctx, 116);
            int index = 0;
            for (int r = 0; r < rows; r++) {
                LinearLayout gridRow = albumRow(ctx);
                for (int c = 0; c < columns && index < count; c++, index++) {
                    gridRow.addView(albumTile(ctx, items.get(index), rowView),
                            tileParams(tileW, tileH, c > 0 ? dp(ctx, 2) : 0, 0));
                }
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (r > 0) rowLp.topMargin = dp(ctx, 2);
                container.addView(gridRow, rowLp);
            }
        }
    }

    private LinearLayout albumRow(Context ctx) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private LinearLayout.LayoutParams tileParams(int width, int height, int leftMargin, int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, height);
        lp.leftMargin = leftMargin;
        lp.topMargin = topMargin;
        return lp;
    }

    private View albumTile(Context ctx, final MessageItem item, final View rowView) {
        FrameLayout tile = new FrameLayout(ctx);
        tile.setBackgroundColor(ThemeManager.getSelectionColor(ctx));
        ImageView image = new ImageView(ctx);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        tile.addView(image, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        boolean video = item.mediaType == MessageItem.MEDIA_VIDEO || item.mediaType == MessageItem.MEDIA_ANIMATION;
        if (video) {
            TextView play = new TextView(ctx);
            play.setText("▶");
            play.setTextColor(Color.WHITE);
            play.setTextSize(22);
            play.setGravity(Gravity.CENTER);
            play.setBackgroundColor(0x55000000);
            tile.addView(play, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
        String thumbPath = item.mediaPhotoPath;
        if (thumbPath == null && item.mediaFileId > 0) {
            thumbPath = TdLibManager.getInstance().getCompletedFilePath(item.mediaFileId);
            if (thumbPath != null) item.mediaPhotoPath = thumbPath;
            else TdLibManager.getInstance().downloadFile(item.mediaFileId, 8);
        }
        if (thumbPath == null && item.fullMediaFileId > 0) {
            thumbPath = TdLibManager.getInstance().getCompletedFilePath(item.fullMediaFileId);
        }
        if (thumbPath == null && item.fullMediaPath != null && new File(item.fullMediaPath).isFile()) {
            thumbPath = item.fullMediaPath;
        }
        if (thumbPath == null && item.isViewOnce) {
            thumbPath = TdLibManager.getInstance().getPreservedViewOncePath(item.chatId, item.id);
        }
        final ImageView imageView = image;
        if (thumbPath != null && thumbPath.length() > 0) {
            final boolean isVideo = video;
            BitmapMemoryCache.AsyncLoader.load(imageView, thumbPath, 320, 320,
                    new BitmapMemoryCache.AsyncLoader.Callback() {
                        @Override public void onLoaded(Bitmap bitmap) {
                            if (bitmap == null) {
                                imageView.setImageResource(isVideo ? android.R.drawable.ic_media_play
                                        : android.R.drawable.ic_menu_gallery);
                            }
                        }
                    });
        } else {
            image.setImageResource(video ? android.R.drawable.ic_media_play : android.R.drawable.ic_menu_gallery);
            image.setScaleType(ImageView.ScaleType.CENTER);
        }
        tile.setOnClickListener(v -> {
            if (actionListener != null) actionListener.onMediaClicked(item);
        });
        tile.setOnLongClickListener(v -> {
            rowView.showContextMenu();
            return true;
        });
        return tile;
    }

    private static int dp(Context context, int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
    }

    private static final class ViewHolder {
        LinearLayout row;
        LinearLayout bubbleColumn;
        LinearLayout bubble;
        LinearLayout album;
        PollCard poll;
        BotKeyboardCard botKeyboard;
        int bubblePadding;
        int bubbleStyle = -1;
        View replyQuote;
        View replyAccent;
        TextView replySender;
        TextView replyText;
        TextView sender;
        View senderAvatarBox;
        ImageView senderAvatar;
        TextView senderAvatarInitial;
        ImageView photo;
        StickerArtwork artwork;
        int photoWidth;
        int photoHeight;
        TextView mediaBadge;
        TextView transcript;
        TextView text;
        String body, entities;
        int emojiRevision;
        float bodyTextSize;
        int bodyGravity;
        TextView time;
        ColorStateList timeColors;
        TextView comments;
        LinearLayout reactions;
    }
}
