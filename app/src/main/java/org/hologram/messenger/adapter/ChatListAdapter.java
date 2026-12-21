package org.hologram.messenger.adapter;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import org.hologram.messenger.R;
import org.hologram.messenger.model.ChatItem;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.ui.ThemeManager;
import org.hologram.messenger.util.BitmapMemoryCache;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class ChatListAdapter extends BaseAdapter {

    private final LayoutInflater inflater;
    private List<ChatItem> items = Collections.emptyList();
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm", Locale.getDefault());
    private final Date reusableDate = new Date();

    public ChatListAdapter(Context context) {
        this.inflater = LayoutInflater.from(context);
    }

    public void setChats(List<ChatItem> newChats) {
        items = newChats == null ? Collections.<ChatItem>emptyList() : newChats;
        notifyDataSetChanged();
    }

    @Override
    public int getCount() { return items.size(); }

    @Override
    public ChatItem getItem(int position) { return items.get(position); }

    @Override
    public long getItemId(int position) { return items.get(position).id; }

    @Override public boolean hasStableIds() { return true; }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        ViewHolder vh;
        if (convertView == null) {
            convertView = inflater.inflate(R.layout.item_chat, parent, false);
            vh = new ViewHolder();
            vh.avatar = (TextView) convertView.findViewById(R.id.tv_avatar);
            vh.avatarImage = (ImageView) convertView.findViewById(R.id.iv_chat_avatar);
            vh.title = (TextView) convertView.findViewById(R.id.tv_chat_title);
            vh.preview = (TextView) convertView.findViewById(R.id.tv_chat_preview);
            vh.time = (TextView) convertView.findViewById(R.id.tv_chat_time);
            vh.unread = (TextView) convertView.findViewById(R.id.tv_unread_badge);
            vh.mutedBadge = new GradientDrawable();
            vh.mutedBadge.setColor(0xff555555);
            vh.mutedBadge.setCornerRadius(10f);
            convertView.setTag(vh);
        } else {
            vh = (ViewHolder) convertView.getTag();
        }

        ChatItem chat = items.get(position);
        Context ctx = convertView.getContext();
        vh.boundId = chat.id;

        String initial = (chat.title != null && chat.title.length() > 0)
                ? chat.title.substring(0, chat.title.offsetByCodePoints(0, 1)).toUpperCase(Locale.getDefault())
                : "?";
        vh.avatar.setText(initial);
        vh.avatar.setBackgroundDrawable(avatarBackground(ctx, chat));
        bindAvatar(vh, chat, ctx);

        vh.title.setText(chat.title);
        vh.title.setTextColor(ThemeManager.getPrimaryTextColor(ctx));

        String action = chat.peerUserId > 0L && !chat.isGroup && !chat.isChannel
                ? TdLibManager.getInstance().getChatActionText(chat.id) : "";
        if (action.length() > 0) {
            vh.preview.setText(action);
            vh.preview.setTextColor(ThemeManager.getAccentColor(ctx));
        } else {
            vh.preview.setText(chat.lastMessage);
            vh.preview.setTextColor(ThemeManager.getSecondaryTextColor(ctx));
        }

        if (chat.lastMessageDate > 0) {
            reusableDate.setTime(chat.lastMessageDate * 1000L);
            vh.time.setText(timeFormat.format(reusableDate));
        } else {
            vh.time.setText("");
        }
        vh.time.setTextColor(ThemeManager.getAccentColor(ctx));

        if (chat.unreadCount > 0) {
            vh.unread.setVisibility(View.VISIBLE);
            vh.unread.setText(String.valueOf(chat.unreadCount));
            if (chat.isMuted) {
                vh.unread.setBackgroundDrawable(vh.mutedBadge);
                vh.unread.setTextColor(Color.WHITE);
            } else {
                GradientDrawable badge = new GradientDrawable();
                badge.setColor(ThemeManager.getAccentColor(ctx));
                badge.setCornerRadius(2f * ctx.getResources().getDisplayMetrics().density);
                vh.unread.setBackgroundDrawable(badge);
                vh.unread.setTextColor(ThemeManager.isHoloDark() ? Color.BLACK : Color.WHITE);
            }
        } else {
            vh.unread.setVisibility(View.GONE);
        }

        return convertView;
    }

    private static GradientDrawable avatarBackground(Context context, ChatItem chat) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ThemeManager.getAvatarColor(context, chat.id));
        bg.setCornerRadius(2f * context.getResources().getDisplayMetrics().density);
        return bg;
    }

    private static void bindAvatar(final ViewHolder holder, final ChatItem chat, Context context) {
        TdLibManager manager = TdLibManager.getInstance();
        String path = chat.smallAvatarPath;
        if (path == null && chat.smallAvatarId > 0) path = manager.getCompletedFilePath(chat.smallAvatarId);
        if (path == null && chat.smallAvatarId > 0) manager.downloadFile(chat.smallAvatarId, 6);
        int size = Math.min(128, Math.round(44 * context.getResources().getDisplayMetrics().density));
        holder.avatarImage.setVisibility(View.GONE);
        holder.avatar.setVisibility(View.VISIBLE);
        final long chatId = chat.id;
        BitmapMemoryCache.AsyncLoader.load(holder.avatarImage, path, size, size, new BitmapMemoryCache.AsyncLoader.Callback() {
            @Override public void onLoaded(Bitmap bitmap) {
                if (holder.boundId != chatId) return;
                if (bitmap != null) {
                    holder.avatarImage.setVisibility(View.VISIBLE);
                    holder.avatar.setVisibility(View.GONE);
                } else {
                    holder.avatarImage.setVisibility(View.GONE);
                    holder.avatar.setVisibility(View.VISIBLE);
                }
            }
        });
    }

    public void onAvatarDownloaded(int fileId, String path, int first, int last) {
        boolean changed = false;
        for (int i = Math.max(0, first); i <= Math.min(last, items.size() - 1); i++) {
            ChatItem item = items.get(i);
            if (fileId == item.smallAvatarId && !path.equals(item.smallAvatarPath)) {
                item.smallAvatarPath = path;
                changed = true;
            }
        }
        if (changed) notifyDataSetChanged();
    }

    private static final class ViewHolder {
        TextView avatar;
        ImageView avatarImage;
        TextView title;
        TextView preview;
        TextView time;
        TextView unread;
        GradientDrawable mutedBadge;
        long boundId;
    }
}
