package org.hologram.messenger.ui;

import android.app.ActionBar;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.hologram.messenger.R;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.util.TextFormatHelper;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Full-text search inside one chat or channel. */
public class ChatSearchActivity extends Activity {
    public static final String EXTRA_CHAT_ID = "chat_id";
    public static final String EXTRA_TITLE = "title";
    private static final int PAGE_SIZE = 50;

    private long chatId;
    private String chatTitle;
    private EditText queryField;
    private TextView status;
    private ListView listView;
    private Button moreButton;
    private final List<MessageItem> results = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ResultAdapter adapter;
    private String requestTag;
    private long nextFromId = 0L;
    private boolean loading;
    private boolean visible;
    private boolean moreAvailable;

    private final Runnable runSearch = () -> performSearch(false);

    public static Intent intent(android.content.Context context, long chatId, String title) {
        return new Intent(context, ChatSearchActivity.class)
                .putExtra(EXTRA_CHAT_ID, chatId)
                .putExtra(EXTRA_TITLE, title);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.applyTheme(this);
        super.onCreate(savedInstanceState);
        chatId = getIntent().getLongExtra(EXTRA_CHAT_ID, 0L);
        chatTitle = getIntent().getStringExtra(EXTRA_TITLE);
        ActionBar ab = getActionBar();
        if (ab != null) {
            ab.setDisplayHomeAsUpEnabled(true);
            ab.setTitle("Search in " + (chatTitle == null ? "chat" : chatTitle));
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.getContentBackgroundColor(this));

        queryField = new EditText(this);
        queryField.setHint("Search messages...");
        queryField.setSingleLine(true);
        queryField.setTextColor(ThemeManager.getPrimaryTextColor(this));
        queryField.setHintTextColor(ThemeManager.getSecondaryTextColor(this));
        queryField.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                handler.removeCallbacks(runSearch);
                if (s.toString().trim().isEmpty()) {
                    cancelRequest();
                    results.clear();
                    adapter.notifyDataSetChanged();
                    status.setVisibility(View.GONE);
                    moreButton.setVisibility(View.GONE);
                    return;
                }
                handler.postDelayed(runSearch, 350L);
            }
        });
        root.addView(queryField, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        status = new TextView(this);
        status.setGravity(Gravity.CENTER);
        status.setTextSize(13);
        status.setTextColor(ThemeManager.getSecondaryTextColor(this));
        status.setPadding(12, 12, 12, 12);
        status.setVisibility(View.GONE);
        root.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        listView = new ListView(this);
        listView.setCacheColorHint(ThemeManager.getCacheColorHint(this));
        adapter = new ResultAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, position, id) -> openResult(results.get(position)));
        root.addView(listView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        moreButton = new Button(this);
        moreButton.setText(R.string.search_more);
        moreButton.setTextColor(ThemeManager.getAccentColor(this));
        moreButton.setVisibility(View.GONE);
        moreButton.setOnClickListener(v -> performSearch(true));
        root.addView(moreButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);
        queryField.requestFocus();
    }

    private void cancelRequest() {
        handler.removeCallbacks(runSearch);
        if (requestTag != null) {
            TdLibManager.getInstance().cancelAction(requestTag);
            requestTag = null;
        }
        loading = false;
    }

    private void performSearch(boolean loadMore) {
        String query = queryField.getText().toString().trim();
        if (!visible || query.isEmpty() || loading) return;
        if (loadMore && !moreAvailable) return;
        if (!loadMore) {
            cancelRequest();
            results.clear();
            nextFromId = 0L;
            moreAvailable = false;
            adapter.notifyDataSetChanged();
        }
        final long fromId = loadMore ? nextFromId : 0L;
        loading = true;
        moreButton.setVisibility(View.GONE);
        status.setText(R.string.search_loading);
        status.setVisibility(View.VISIBLE);
        final String expectedQuery = query;
        requestTag = TdLibManager.getInstance().searchChatMessages(chatId, query, fromId, 0, PAGE_SIZE,
                (tag, messages, next, error) -> {
                    if (!tag.equals(requestTag) || isFinishing()) return;
                    requestTag = null;
                    loading = false;
                    if (!expectedQuery.equals(queryField.getText().toString().trim())) return;
                    if (messages == null) {
                        if (results.isEmpty()) {
                            status.setText(error != null && "error".equals(error.optString("@type"))
                                    ? error.optString("message", getString(R.string.search_failed))
                                    : getString(R.string.search_failed));
                            status.setVisibility(View.VISIBLE);
                        }
                        return;
                    }
                    java.util.Collections.sort(messages, (a, b) -> Long.compare(b.id, a.id));
                    if (loadMore) results.addAll(messages);
                    else results.addAll(messages);
                    nextFromId = next;
                    moreAvailable = next > 0L && !messages.isEmpty();
                    adapter.notifyDataSetChanged();
                    if (results.isEmpty()) {
                        status.setText(R.string.search_no_results);
                        status.setVisibility(View.VISIBLE);
                    } else {
                        status.setVisibility(View.GONE);
                    }
                    moreButton.setVisibility(moreAvailable ? View.VISIBLE : View.GONE);
                });
        if (requestTag == null) {
            loading = false;
            status.setText(R.string.search_failed);
            status.setVisibility(View.VISIBLE);
        }
    }

    private void openResult(MessageItem message) {
        startActivity(new Intent(this, ChatActivity.class)
                .putExtra(ChatActivity.EXTRA_CHAT_ID, chatId)
                .putExtra(ChatActivity.EXTRA_CHAT_TITLE, chatTitle)
                .putExtra(ChatActivity.EXTRA_FOCUS_MESSAGE_ID, message.id));
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
    }

    @Override
    protected void onPause() {
        visible = false;
        cancelRequest();
        super.onPause();
    }

    @Override
    public boolean onOptionsItemSelected(android.view.MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private final class ResultAdapter extends BaseAdapter {
        private final SimpleDateFormat timeFormat = new SimpleDateFormat("MMM d, HH:mm", Locale.getDefault());
        @Override public int getCount() { return results.size(); }
        @Override public MessageItem getItem(int position) { return results.get(position); }
        @Override public long getItemId(int position) { return results.get(position).id; }
        @Override public View getView(int position, View convertView, ViewGroup parent) {
            Row row;
            if (convertView == null) {
                LinearLayout root = new LinearLayout(ChatSearchActivity.this);
                root.setOrientation(LinearLayout.VERTICAL);
                int pad = HoloViews.dp(ChatSearchActivity.this, 12);
                root.setPadding(pad, pad / 2, pad, pad / 2);
                HoloViews.selectable(root);
                TextView sender = new TextView(ChatSearchActivity.this);
                sender.setTextSize(13);
                sender.setTypeface(null, android.graphics.Typeface.BOLD);
                root.addView(sender);
                TextView text = new TextView(ChatSearchActivity.this);
                text.setTextSize(15);
                text.setMaxLines(3);
                text.setEllipsize(android.text.TextUtils.TruncateAt.END);
                root.addView(text);
                TextView time = new TextView(ChatSearchActivity.this);
                time.setTextSize(11);
                root.addView(time);
                row = new Row(sender, text, time);
                root.setTag(row);
                convertView = root;
            } else {
                row = (Row) convertView.getTag();
            }
            MessageItem msg = getItem(position);
            String sender = msg.isOutgoing ? "You" : (msg.senderName == null || msg.senderName.isEmpty()
                    ? (chatTitle == null ? "Message" : chatTitle) : msg.senderName);
            row.sender.setText(sender);
            row.sender.setTextColor(ThemeManager.getAccentColor(ChatSearchActivity.this));
            String body = msg.getPreviewSummary();
            if (body == null || body.isEmpty()) body = msg.text == null ? "" : msg.text;
            row.text.setText(body);
            row.text.setTextColor(ThemeManager.getPrimaryTextColor(ChatSearchActivity.this));
            row.time.setText(msg.date > 0 ? timeFormat.format(new Date(msg.date * 1000L)) : "");
            row.time.setTextColor(ThemeManager.getSecondaryTextColor(ChatSearchActivity.this));
            return convertView;
        }
    }

    private static final class Row {
        final TextView sender, text, time;
        Row(TextView sender, TextView text, TextView time) {
            this.sender = sender;
            this.text = text;
            this.time = time;
        }
    }
}
