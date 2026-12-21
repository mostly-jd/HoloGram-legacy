package org.hologram.messenger.ui;

import android.app.ActionBar;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SearchView;
import android.widget.TextView;

import org.hologram.messenger.R;
import org.hologram.messenger.model.ChatItem;
import org.hologram.messenger.tdlib.TdLibManager;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class GlobalSearchActivity extends Activity {
    private static final int CHATS = 1, MESSAGES = 2, POSTS = 3, MAX_RESULTS = 200;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TdLibManager manager = TdLibManager.getInstance();
    private final Set<String> requests = new HashSet<>();
    private final Set<String> seen = new HashSet<>();
    private final List<Hit> hits = new ArrayList<>();
    private final Runnable typeahead = () -> begin(false);
    private SearchView search;
    private TextView status;
    private ResultsAdapter adapter;
    private Button more;
    private int mode = CHATS, revision, successful;
    private boolean visible, limited;
    private String next = "";

    private static final class Hit {
        final long chat, message;
        final String preview;
        Hit(long chat, long message, String preview) { this.chat = chat; this.message = message; this.preview = preview; }
    }

    @Override protected void onCreate(Bundle state) {
        ThemeManager.applyTheme(this);
        super.onCreate(state);
        setTitle(R.string.global_search);
        ActionBar bar = getActionBar();
        if (bar != null) bar.setDisplayHomeAsUpEnabled(true);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        search = new SearchView(this);
        search.setIconifiedByDefault(false);
        search.setQueryHint(getString(R.string.global_search_hint));
        body.addView(search, new LinearLayout.LayoutParams(-1, -2));

        RadioGroup modes = new RadioGroup(this);
        modes.setOrientation(RadioGroup.HORIZONTAL);
        addMode(modes, CHATS, R.string.search_chats);
        addMode(modes, MESSAGES, R.string.search_messages);
        addMode(modes, POSTS, R.string.search_public_posts);
        if (state != null) mode = state.getInt("mode", CHATS);
        modes.check(mode);
        modes.setOnCheckedChangeListener((group, id) -> { mode = id; if (visible) begin(false); });
        body.addView(modes, new LinearLayout.LayoutParams(-1, -2));

        status = new TextView(this);
        status.setGravity(Gravity.CENTER);
        int padding = Math.round(10 * getResources().getDisplayMetrics().density);
        status.setPadding(padding, padding, padding, padding);
        body.addView(status, new LinearLayout.LayoutParams(-1, -2));
        ListView list = new ListView(this);
        list.setScrollingCacheEnabled(false);
        adapter = new ResultsAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, row, position, id) -> open(hits.get(position)));
        body.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        more = new Button(this);
        more.setText(R.string.search_more);
        more.setVisibility(View.GONE);
        more.setOnClickListener(v -> { if (requests.isEmpty() && !next.isEmpty()) begin(true); });
        body.addView(more, new LinearLayout.LayoutParams(-1, -2));
        setContentView(body);

        if (state != null) search.setQuery(state.getString("query", ""), false);
        search.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override public boolean onQueryTextSubmit(String query) { search.clearFocus(); begin(false); return true; }
            @Override public boolean onQueryTextChange(String query) {
                if (!visible) return true;
                cancel();
                clearHits();
                show(R.string.search_hint_results);
                main.postDelayed(typeahead, 350L);
                return true;
            }
        });
    }

    private void addMode(RadioGroup group, int id, int title) {
        RadioButton button = new RadioButton(this);
        button.setId(id);
        button.setText(title);
        button.setSingleLine(true);
        group.addView(button, new RadioGroup.LayoutParams(0, -2, 1));
    }

    private void begin(boolean append) {
        if (!visible) return;
        cancel();
        String query = search.getQuery().toString().trim();
        if (query.length() > 256) query = query.substring(0, 256);
        if (!append) clearHits();
        if (query.isEmpty()) { show(R.string.search_hint_results); return; }
        int run = revision;
        TdLibManager.ActionReply reply = (tag, result) -> accept(run, tag, result);
        if (mode == CHATS) {
            if (query.startsWith("@")) query = query.substring(1).trim();
            if (!query.isEmpty()) {
                track(manager.searchChats(query, false, reply));
                track(manager.searchChats(query, true, reply));
            }
        } else {
            track(manager.searchMessages(query, append ? next : "", mode == POSTS, reply));
        }
        updateStatus();
    }

    private void track(String tag) { if (tag != null) requests.add(tag); }

    private void accept(int run, String tag, JSONObject result) {
        if (!visible || run != revision || !requests.remove(tag)) return;
        if (result != null) {
            String type = result.optString("@type");
            if ("chats".equals(type)) {
                successful++;
                JSONArray ids = result.optJSONArray("chat_ids");
                if (ids != null) for (int i = 0; i < ids.length(); ++i) add(ids.optLong(i), 0L, "");
            } else if ("foundMessages".equals(type) || "foundPublicPosts".equals(type)) {
                successful++;
                String cursor = result.optString("next_offset", "");
                next = cursor.equals(next) ? "" : cursor;
                limited = result.optBoolean("are_limits_exceeded");
                JSONArray messages = result.optJSONArray("messages");
                if (messages != null) for (int i = 0; i < messages.length(); ++i) {
                    JSONObject message = messages.optJSONObject(i);
                    if (message != null) add(message.optLong("chat_id"), message.optLong("id"), manager.searchPreview(message));
                }
            }
        }
        adapter.notifyDataSetChanged();
        updateStatus();
    }

    private void add(long chat, long message, String preview) {
        if (chat != 0 && hits.size() < MAX_RESULTS && seen.add(chat + ":" + message)) hits.add(new Hit(chat, message, preview));
    }

    private void updateStatus() {
        more.setVisibility(requests.isEmpty() && !limited && !next.isEmpty() && hits.size() < MAX_RESULTS ? View.VISIBLE : View.GONE);
        if (!requests.isEmpty()) show(R.string.search_loading);
        else if (limited) show(R.string.search_public_limit);
        else if (!hits.isEmpty()) show(0);
        else if (successful > 0) show(R.string.search_no_results);
        else show(R.string.search_failed);
    }

    private void show(int string) {
        status.setVisibility(string == 0 ? View.GONE : View.VISIBLE);
        if (string != 0) status.setText(string);
    }

    private void cancel() {
        revision++;
        main.removeCallbacks(typeahead);
        for (String tag : requests) manager.cancelAction(tag);
        requests.clear();
    }

    private void clearHits() {
        hits.clear(); seen.clear(); next = ""; limited = false; successful = 0;
        more.setVisibility(View.GONE);
        adapter.notifyDataSetChanged();
    }

    private String title(long id) {
        ChatItem chat = manager.getChat(id);
        return chat == null || chat.title.isEmpty() ? getString(R.string.chat_sender_id, id) : chat.title;
    }

    private void open(Hit hit) {
        search.clearFocus();
        startActivity(new Intent(this, ChatActivity.class).putExtra(ChatActivity.EXTRA_CHAT_ID, hit.chat)
                .putExtra(ChatActivity.EXTRA_CHAT_TITLE, title(hit.chat))
                .putExtra(ChatActivity.EXTRA_FOCUS_MESSAGE_ID, hit.message));
    }

    @Override protected void onResume() {
        super.onResume(); visible = true;
        if (hits.isEmpty()) begin(false); else updateStatus();
    }
    @Override protected void onPause() { visible = false; cancel(); super.onPause(); }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("mode", mode);
        state.putString("query", search.getQuery().toString());
        super.onSaveInstanceState(state);
    }
    @Override public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() != android.R.id.home) return super.onOptionsItemSelected(item);
        finish(); return true;
    }

    private final class ResultsAdapter extends BaseAdapter {
        @Override public int getCount() { return hits.size(); }
        @Override public Hit getItem(int position) { return hits.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View row, ViewGroup parent) {
            if (row == null) row = getLayoutInflater().inflate(android.R.layout.simple_list_item_2, parent, false);
            Hit item = getItem(position);
            ((TextView) row.findViewById(android.R.id.text1)).setText(title(item.chat));
            TextView preview = (TextView) row.findViewById(android.R.id.text2);
            preview.setText(item.preview);
            preview.setVisibility(item.preview.isEmpty() ? View.GONE : View.VISIBLE);
            return row;
        }
    }
}
