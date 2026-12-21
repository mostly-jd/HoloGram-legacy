package org.hologram.messenger.adapter;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.hologram.messenger.R;
import org.hologram.messenger.model.BotKeyboard;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.model.Poll;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.ui.ThemeManager;
import org.hologram.messenger.util.BitmapMemoryCache;
import org.hologram.messenger.util.CircularThumbnail;
import org.hologram.messenger.util.StickerArtwork;
import org.hologram.messenger.util.TextFormatHelper;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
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
    }

    private static final int TYPE_IN = 0;
    private static final int TYPE_OUT = 1;

    private final LayoutInflater inflater;
    private final List<MessageItem> messages = new ArrayList<>();
    private final LongSparseArray<Integer> indexById = new LongSparseArray<>();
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

    public MessageItem getMessage(long id) { return getItem(findPositionById(id)); }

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

    private boolean isGroupedWith(int first, int second) {
        if (first < 0 || second < 0 || first >= messages.size() || second >= messages.size()) return false;
        MessageItem a = messages.get(first);
        MessageItem b = messages.get(second);
        if (a.isOutgoing != b.isOutgoing) return false;
        if (a.senderId != b.senderId || a.senderUserId != b.senderUserId) return false;
        if (!a.isOutgoing && !TextUtils.equals(a.senderName, b.senderName)) return false;
        long diff = b.date - a.date;
        return diff >= 0 && diff <= 300L;
    }

    public void setHighlightedMessageId(long msgId) {
        this.highlightedMessageId = msgId;
        notifyDataSetChanged();
    }

    public int findPositionById(long msgId) {
        Integer index = indexById.get(msgId);
        return index == null ? -1 : index - windowStart;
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
        notifyDataSetChanged();
    }

    public void appendMessage(MessageItem msg) {
        int existing = findPositionById(msg.id);
        if (existing >= 0) {
            messages.set(existing, msg);
        } else {
            indexById.put(msg.id, windowStart + messages.size());
            messages.add(msg);
            trimWindow(false);
        }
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
        notifyDataSetChanged();
        return trimmed;
    }

    public void setWindowLimit(int limit, boolean keepOldest) {
        windowLimit = limit;
        if (trimWindow(keepOldest)) notifyDataSetChanged();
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
        // Compact the visible window once, even when Telegram removes many IDs.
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
        notifyDataSetChanged();
    }

    public void showReplyPreview(MessageItem message) {
        replyPreviews.put(message.id, message);
        notifyDataSetChanged();
    }

    public void replaceEditedMessage(MessageItem message) {
        int position = findPositionById(message.id);
        boolean hasPreview = replyPreviews.get(message.id) != null;
        if (position >= 0) {
            messages.set(position, message);
        }
        if (hasPreview) replyPreviews.put(message.id, message);
        if (position >= 0 || hasPreview) notifyDataSetChanged();
    }

    @Override
    public int getCount() { return messages.size(); }

    @Override
    public MessageItem getItem(int position) {
        return (position >= 0 && position < messages.size()) ? messages.get(position) : null;
    }

    @Override
    public long getItemId(int position) { return messages.get(position).id; }

    @Override public boolean hasStableIds() { return true; }

    @Override
    public int getViewTypeCount() { return 2; }

    @Override
    public int getItemViewType(int position) { return messages.get(position).isOutgoing ? TYPE_OUT : TYPE_IN; }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        final MessageItem msg = messages.get(position);
        int type = getItemViewType(position);
        ViewHolder vh;

        if (convertView == null) {
            int layoutId = (type == TYPE_OUT) ? R.layout.item_message_out : R.layout.item_message_in;
            convertView = inflater.inflate(layoutId, parent, false);
            vh = new ViewHolder();
            vh.row = (LinearLayout) convertView;
            vh.bubble = (LinearLayout) convertView.findViewById(R.id.layout_bubble);
            vh.bubblePadding = vh.bubble.getPaddingLeft();
            vh.replyQuote = convertView.findViewById(R.id.layout_reply_quote);
            vh.replySender = (TextView) convertView.findViewById(R.id.tv_reply_sender);
            vh.replyText = (TextView) convertView.findViewById(R.id.tv_reply_text);
            vh.sender = (TextView) convertView.findViewById(R.id.tv_sender);
            vh.photo = (ImageView) convertView.findViewById(R.id.iv_photo);
            vh.photoWidth = vh.photo.getLayoutParams().width;
            vh.photoHeight = vh.photo.getLayoutParams().height;
            vh.mediaBadge = (TextView) convertView.findViewById(R.id.tv_media_badge);
            vh.text = (TextView) convertView.findViewById(R.id.tv_message_text);
            vh.bodyTextSize = vh.text.getTextSize();
            vh.bodyGravity = vh.text.getGravity();
            vh.time = (TextView) convertView.findViewById(R.id.tv_message_time);
            vh.timeColors = vh.time.getTextColors();
            final View row = convertView;
            vh.photo.setOnLongClickListener(v -> row.showContextMenu());
            if (vh.mediaBadge != null) vh.mediaBadge.setOnLongClickListener(v -> row.showContextMenu());
            convertView.setTag(vh);
        } else {
            vh = (ViewHolder) convertView.getTag();
        }

        Context ctx = convertView.getContext();
        boolean dark = ThemeManager.isHoloDark();
        boolean sticker = msg.mediaType == MessageItem.MEDIA_STICKER;
        boolean roundVideo = msg.mediaType == MessageItem.MEDIA_VIDEO_NOTE;
        boolean nakedMedia = sticker || roundVideo;
        boolean groupedWithPrevious = isGroupedWith(position - 1, position);
        boolean groupedWithNext = isGroupedWith(position, position + 1);
        vh.row.setPadding(vh.row.getPaddingLeft(), groupedWithPrevious ? dp(ctx, 1) : dp(ctx, 3),
                vh.row.getPaddingRight(), groupedWithNext ? dp(ctx, 1) : dp(ctx, 3));

        if (msg.id == highlightedMessageId && highlightedMessageId != 0L) {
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
            android.widget.LinearLayout.LayoutParams timeParams =
                    (android.widget.LinearLayout.LayoutParams) vh.time.getLayoutParams();
            timeParams.gravity = Gravity.END;
            timeParams.topMargin = roundVideo ? -dp(ctx, 22) : dp(ctx, 2);
            timeParams.rightMargin = roundVideo ? dp(ctx, 4) : 0;
            vh.time.setLayoutParams(timeParams);
            vh.text.setGravity(sticker ? Gravity.CENTER : vh.bodyGravity);
            vh.text.setTextSize(TypedValue.COMPLEX_UNIT_PX, sticker ? dp(ctx, 44) : vh.bodyTextSize);
            vh.text.setMinWidth(sticker ? dp(ctx, 108) : 0);
            vh.text.setMinHeight(sticker ? dp(ctx, 80) : 0);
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

        // Media thumbnail & full-screen click
        boolean artworkSticker = sticker && msg.sticker != null;
        if (vh.artwork != null && (!artworkSticker || vh.artwork.fileId() != msg.sticker.fileId)) {
            vh.artwork.close();
            vh.artwork = null;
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

        // Media badge for Video / GIF / File / Loading Photo
        if (vh.mediaBadge != null) {
            String badge = null;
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
            } else if (msg.mediaType == MessageItem.MEDIA_PHOTO && !hasThumb) {
                badge = "[Loading Photo...]";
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

        // Message text with TDLib rich formatting
        String displayBody = msg.text != null ? msg.text : "";
        if (msg.poll != null) {
            if (vh.poll == null) {
                vh.poll = new PollCard(ctx);
                vh.bubble.addView(vh.poll, vh.bubble.indexOfChild(vh.time),
                        new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            vh.poll.setVisibility(View.VISIBLE);
            vh.poll.bind(msg, TdLibManager.getInstance().getLatestPoll(msg.poll), isPollPending(msg.id), actionListener);
            displayBody = "";
        } else if (vh.poll != null && vh.poll.getVisibility() != View.GONE) {
            vh.poll.bind(msg, null, false, actionListener);
            vh.poll.setVisibility(View.GONE);
        }
        if (msg.botKeyboard != null && !msg.botKeyboard.rows.isEmpty() && !msg.botKeyboard.isReplyKeyboard) {
            if (vh.botKeyboard == null) {
                vh.botKeyboard = new BotKeyboardCard(ctx);
                vh.row.addView(vh.botKeyboard,
                        new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            vh.botKeyboard.setVisibility(View.VISIBLE);
            vh.botKeyboard.bind(msg, msg.botKeyboard, actionListener, isBotActionPending(msg.id));
        } else if (vh.botKeyboard != null && vh.botKeyboard.getVisibility() != View.GONE) {
            vh.botKeyboard.bind(null, null, null, false);
            vh.botKeyboard.setVisibility(View.GONE);
        }
        if (sticker) displayBody = artworkSticker ? "" : (displayBody.isEmpty() ? ctx.getString(R.string.sticker_label) : displayBody);
        boolean customEmojiChanged = vh.emojiRevision != emojiRevision && msg.entitiesJson != null && msg.entitiesJson.contains("CustomEmoji");
        if (customEmojiChanged || !TextUtils.equals(displayBody, vh.body) || !TextUtils.equals(msg.entitiesJson, vh.entities)) {
            TextFormatHelper.releaseInlineEmoji(vh.text);
            vh.body = displayBody;
            vh.entities = msg.entitiesJson;
            vh.emojiRevision = emojiRevision;
            if (displayBody.length() > 0) {
                vh.text.setVisibility(View.VISIBLE);
                vh.text.setText(TextFormatHelper.applyEntities(ctx, displayBody, msg.entitiesJson, vh.text));
                vh.text.setTextColor(ThemeManager.getPrimaryTextColor(ctx));
                vh.text.setLinkTextColor(ThemeManager.getAccentColor(ctx));
                vh.text.setMovementMethod(msg.entitiesJson != null && msg.entitiesJson.contains("Url") ? LinkMovementMethod.getInstance() : null);
            } else {
                vh.text.setMovementMethod(null);
                vh.text.setText("");
                vh.text.setVisibility(View.GONE);
            }
        }

        String time = "";
        if (msg.date > 0) {
            reusableDate.setTime(msg.date * 1000L);
            time = timeFormat.format(reusableDate);
        }
        if (msg.editDate > 0) time = ctx.getString(R.string.message_edited) + (time.isEmpty() ? "" : " · " + time);
        if (msg.isSending || msg.sendFailed) {
            if (time.length() > 0) time += " · ";
            time += ctx.getString(msg.sendFailed ? R.string.message_send_failed : R.string.message_sending);
        } else if (msg.isOutgoing && time.length() > 0) {
            time += msg.isRead ? " \u2713\u2713" : " \u2713";
        }
        boolean showTime = !groupedWithNext || msg.editDate > 0 || msg.isSending || msg.sendFailed;
        if (showTime) {
            vh.time.setText(time);
            vh.time.setVisibility(time.isEmpty() ? View.GONE : View.VISIBLE);
            if (sticker || roundVideo) vh.time.setTextColor(Color.WHITE);
            else if (msg.isOutgoing) vh.time.setTextColor(ThemeManager.getAccentColor(ctx));
            else vh.time.setTextColor(ThemeManager.getSecondaryTextColor(ctx));
        } else {
            vh.time.setVisibility(View.GONE);
        }

        return convertView;
    }

    private static int dp(Context context, int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
    }

    private static final class ViewHolder {
        LinearLayout row;
        LinearLayout bubble;
        PollCard poll;
        BotKeyboardCard botKeyboard;
        int bubblePadding;
        int bubbleStyle = -1;
        View replyQuote;
        TextView replySender;
        TextView replyText;
        TextView sender;
        ImageView photo;
        StickerArtwork artwork;
        int photoWidth;
        int photoHeight;
        TextView mediaBadge;
        TextView text;
        String body, entities;
        int emojiRevision;
        float bodyTextSize;
        int bodyGravity;
        TextView time;
        ColorStateList timeColors;
    }
}
