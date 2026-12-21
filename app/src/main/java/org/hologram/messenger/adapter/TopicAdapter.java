package org.hologram.messenger.adapter;

import android.content.Context;
import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import org.hologram.messenger.R;
import org.hologram.messenger.model.ForumTopicItem;
import org.hologram.messenger.ui.ThemeManager;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Topic rows reuse the same look as the chat list overview. */
public final class TopicAdapter extends BaseAdapter {
    private final LayoutInflater inflater;
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm", Locale.getDefault());
    private final Date reusableDate = new Date();
    private List<ForumTopicItem> topics = Collections.emptyList();

    public TopicAdapter(Context context) {
        this.inflater = LayoutInflater.from(context);
    }

    public void setTopics(List<ForumTopicItem> list) {
        topics = list == null ? Collections.<ForumTopicItem>emptyList() : new ArrayList<>(list);
        notifyDataSetChanged();
    }

    @Override public int getCount() { return topics.size(); }
    @Override public ForumTopicItem getItem(int position) { return topics.get(position); }
    @Override public long getItemId(int position) { return topics.get(position).id; }
    @Override public boolean hasStableIds() { return true; }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        Holder h;
        if (convertView == null) {
            convertView = inflater.inflate(R.layout.item_chat, parent, false);
            h = new Holder();
            h.avatar = (TextView) convertView.findViewById(R.id.tv_avatar);
            h.avatarImage = (ImageView) convertView.findViewById(R.id.iv_chat_avatar);
            h.title = (TextView) convertView.findViewById(R.id.tv_chat_title);
            h.preview = (TextView) convertView.findViewById(R.id.tv_chat_preview);
            h.time = (TextView) convertView.findViewById(R.id.tv_chat_time);
            h.unread = (TextView) convertView.findViewById(R.id.tv_unread_badge);
            convertView.setTag(h);
        } else {
            h = (Holder) convertView.getTag();
        }

        ForumTopicItem topic = topics.get(position);
        Context ctx = convertView.getContext();
        String name = topic.name == null ? "" : topic.name;
        String initial = name.isEmpty()
                ? "#"
                : name.substring(0, name.offsetByCodePoints(0, 1)).toUpperCase(Locale.getDefault());
        h.avatarImage.setVisibility(View.GONE);
        h.avatar.setVisibility(View.VISIBLE);
        h.avatar.setText(initial);
        android.graphics.drawable.GradientDrawable avatarBg = new android.graphics.drawable.GradientDrawable();
        avatarBg.setColor(ThemeManager.getAvatarColor(ctx, topic.id));
        avatarBg.setCornerRadius(2f * ctx.getResources().getDisplayMetrics().density);
        h.avatar.setBackgroundDrawable(avatarBg);

        h.title.setText(topic.closed ? "[Closed] " + (name.isEmpty() ? "Topic" : name) : (name.isEmpty() ? "Topic" : name));
        h.title.setTextColor(ThemeManager.getPrimaryTextColor(ctx));
        h.preview.setText(topic.lastMessage == null ? "" : topic.lastMessage);
        h.preview.setTextColor(ThemeManager.getSecondaryTextColor(ctx));

        if (topic.lastMessageDate > 0) {
            reusableDate.setTime(topic.lastMessageDate * 1000L);
            h.time.setText(timeFormat.format(reusableDate));
        } else {
            h.time.setText("");
        }
        h.time.setTextColor(ThemeManager.getAccentColor(ctx));

        if (topic.unreadCount > 0) {
            h.unread.setVisibility(View.VISIBLE);
            h.unread.setText(String.valueOf(topic.unreadCount));
            android.graphics.drawable.GradientDrawable badge = new android.graphics.drawable.GradientDrawable();
            badge.setColor(ThemeManager.getAccentColor(ctx));
            badge.setCornerRadius(2f * ctx.getResources().getDisplayMetrics().density);
            h.unread.setBackgroundDrawable(badge);
            h.unread.setTextColor(ThemeManager.isHoloDark() ? Color.BLACK : Color.WHITE);
        } else {
            h.unread.setVisibility(View.GONE);
        }
        return convertView;
    }

    private static final class Holder {
        TextView avatar;
        ImageView avatarImage;
        TextView title;
        TextView preview;
        TextView time;
        TextView unread;
    }
}
