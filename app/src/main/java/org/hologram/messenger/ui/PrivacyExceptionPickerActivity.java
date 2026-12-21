package org.hologram.messenger.ui;

import android.app.ActionBar;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.hologram.messenger.R;
import org.hologram.messenger.model.ChatItem;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.util.PrivacyRules;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/** Multi-select picker for privacy exceptions: known chats, contacts and manual IDs. */
public class PrivacyExceptionPickerActivity extends Activity {
    public static final String EXTRA_SELECTED = "selected_tokens";

    private final List<PrivacyRules.Entry> all = new ArrayList<>();
    private final List<PrivacyRules.Entry> shown = new ArrayList<>();
    private final LinkedHashMap<String, PrivacyRules.Entry> selected = new LinkedHashMap<>();
    private EditText search;
    private ListView list;
    private PickerAdapter adapter;
    private TextView countView;

    public static Intent intent(android.content.Context context, ArrayList<String> selectedTokens) {
        return new Intent(context, PrivacyExceptionPickerActivity.class)
                .putStringArrayListExtra(EXTRA_SELECTED, selectedTokens);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.applyTheme(this);
        super.onCreate(savedInstanceState);
        ActionBar ab = getActionBar();
        if (ab != null) {
            ab.setDisplayHomeAsUpEnabled(true);
            ab.setTitle("Choose people & chats");
        }
        ArrayList<String> initial = getIntent().getStringArrayListExtra(EXTRA_SELECTED);
        for (PrivacyRules.Entry entry : PrivacyRules.parseTokens(initial)) {
            if (entry.name.isEmpty()) entry.name = entry.isUser ? "User #" + entry.id : "Chat #" + entry.id;
            selected.put(entry.key(), entry);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.getContentBackgroundColor(this));

        search = new EditText(this);
        search.setHint("Search by name or ID");
        search.setSingleLine(true);
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setTextColor(ThemeManager.getPrimaryTextColor(this));
        search.setHintTextColor(ThemeManager.getSecondaryTextColor(this));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { applyFilter(); }
        });
        root.addView(search, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        countView = new TextView(this);
        countView.setTextSize(12);
        countView.setTextColor(ThemeManager.getSecondaryTextColor(this));
        countView.setPadding(HoloViews.dp(this, 12), HoloViews.dp(this, 4), HoloViews.dp(this, 12), HoloViews.dp(this, 4));
        root.addView(countView);

        list = new ListView(this);
        list.setCacheColorHint(ThemeManager.getCacheColorHint(this));
        adapter = new PickerAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= shown.size()) return;
            toggle(shown.get(position));
        });
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button addId = new Button(this);
        addId.setText("Add by ID");
        addId.setTextColor(ThemeManager.getAccentColor(this));
        addId.setOnClickListener(v -> addByIdDialog());
        actions.addView(addId, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button save = new Button(this);
        save.setText("Done");
        save.setTextColor(ThemeManager.getAccentColor(this));
        save.setOnClickListener(v -> finishWithSelection());
        actions.addView(save, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(actions, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);

        loadCandidates();
    }

    private void loadCandidates() {
        TdLibManager manager = TdLibManager.getInstance();
        LinkedHashMap<String, PrivacyRules.Entry> byKey = new LinkedHashMap<>();
        for (PrivacyRules.Entry entry : selected.values()) byKey.put(entry.key(), entry);
        long self = manager.getMyUserId();
        for (ChatItem chat : manager.getKnownChats()) {
            if (chat.title == null || chat.title.isEmpty()) continue;
            if (chat.peerUserId > 0L) {
                if (self > 0L && chat.peerUserId == self) continue;
                PrivacyRules.Entry entry = new PrivacyRules.Entry(true, chat.peerUserId, chat.title);
                if (!byKey.containsKey(entry.key())) byKey.put(entry.key(), entry);
            } else {
                PrivacyRules.Entry entry = new PrivacyRules.Entry(false, chat.id, chat.title);
                if (!byKey.containsKey(entry.key())) byKey.put(entry.key(), entry);
            }
        }
        all.clear();
        all.addAll(byKey.values());
        applyFilter();
        adapter.notifyDataSetChanged();

        try {
            JSONObject request = new JSONObject().put("@type", "getContacts");
            manager.requestAction(request, (tag, result) -> {
                if (isFinishing() || result == null) return;
                JSONArray ids = result.optJSONArray("user_ids");
                if (ids == null) return;
                LinkedHashMap<String, PrivacyRules.Entry> merged = new LinkedHashMap<>();
                for (PrivacyRules.Entry entry : all) merged.put(entry.key(), entry);
                for (int i = 0; i < ids.length(); i++) {
                    long uid = ids.optLong(i, 0L);
                    if (uid <= 0L) continue;
                    String name = resolveUserName(manager, uid);
                    PrivacyRules.Entry entry = new PrivacyRules.Entry(true, uid, name);
                    if (!merged.containsKey(entry.key())) merged.put(entry.key(), entry);
                }
                all.clear();
                all.addAll(merged.values());
                applyFilter();
                adapter.notifyDataSetChanged();
            });
        } catch (Exception ignored) {}
    }

    private static String resolveUserName(TdLibManager manager, long uid) {
        String name = manager.getKnownUserName(uid);
        if (name != null && !name.isEmpty()) return name;
        for (ChatItem chat : manager.getKnownChats()) {
            if (chat.peerUserId == uid && chat.title != null && !chat.title.isEmpty()) return chat.title;
        }
        return "User #" + uid;
    }

    private void applyFilter() {
        String query = search == null ? "" : search.getText().toString().trim().toLowerCase(Locale.ROOT);
        shown.clear();
        for (PrivacyRules.Entry entry : all) {
            if (query.isEmpty() || entry.name.toLowerCase(Locale.ROOT).contains(query)
                    || String.valueOf(entry.id).contains(query)) {
                shown.add(entry);
            }
        }
        if (countView != null) countView.setText(shown.size() + " entries · " + selected.size() + " selected");
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    private void toggle(PrivacyRules.Entry entry) {
        if (selected.containsKey(entry.key())) selected.remove(entry.key());
        else selected.put(entry.key(), entry);
        applyFilter();
    }

    private void addByIdDialog() {
        final EditText input = new EditText(this);
        input.setHint("Numeric Telegram ID");
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        new AlertDialog.Builder(this).setTitle("Add by ID").setView(input)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Next", (d, w) -> {
                    final long id;
                    try { id = Long.parseLong(input.getText().toString().trim()); }
                    catch (NumberFormatException e) {
                        Toast.makeText(this, "Enter a numeric ID.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (id <= 0L) {
                        Toast.makeText(this, "Enter a numeric ID.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    new AlertDialog.Builder(this).setTitle("Type of ID")
                            .setItems(new String[]{"Person (user ID)", "Chat / group / channel (chat ID)"}, (dd, which) -> {
                                boolean isUser = which == 0;
                                String name = isUser ? resolveUserName(TdLibManager.getInstance(), id)
                                        : resolveChatName(id);
                                PrivacyRules.Entry entry = new PrivacyRules.Entry(isUser, id, name);
                                if (!containsKey(all, entry.key())) all.add(0, entry);
                                selected.put(entry.key(), entry);
                                applyFilter();
                            }).setNegativeButton(android.R.string.cancel, null).show();
                }).show();
    }

    private String resolveChatName(long id) {
        ChatItem chat = TdLibManager.getInstance().getChat(id);
        return chat != null && chat.title != null && !chat.title.isEmpty() ? chat.title : "Chat #" + id;
    }

    private static boolean containsKey(List<PrivacyRules.Entry> list, String key) {
        for (PrivacyRules.Entry entry : list) if (entry.key().equals(key)) return true;
        return false;
    }

    private void finishWithSelection() {
        ArrayList<String> tokens = new ArrayList<>();
        for (PrivacyRules.Entry entry : selected.values()) tokens.add(PrivacyRules.token(entry));
        Intent data = new Intent();
        data.putStringArrayListExtra(EXTRA_SELECTED, tokens);
        setResult(RESULT_OK, data);
        finish();
    }

    @Override
    public boolean onOptionsItemSelected(android.view.MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private final class PickerAdapter extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public PrivacyRules.Entry getItem(int position) { return shown.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View convertView, ViewGroup parent) {
            Row row;
            if (convertView == null) {
                LinearLayout root = new LinearLayout(PrivacyExceptionPickerActivity.this);
                root.setOrientation(LinearLayout.HORIZONTAL);
                root.setPadding(HoloViews.dp(PrivacyExceptionPickerActivity.this, 12),
                        HoloViews.dp(PrivacyExceptionPickerActivity.this, 8),
                        HoloViews.dp(PrivacyExceptionPickerActivity.this, 12),
                        HoloViews.dp(PrivacyExceptionPickerActivity.this, 8));
                CheckBox check = new CheckBox(PrivacyExceptionPickerActivity.this);
                check.setClickable(false);
                check.setFocusable(false);
                root.addView(check, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                LinearLayout texts = new LinearLayout(PrivacyExceptionPickerActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(HoloViews.dp(PrivacyExceptionPickerActivity.this, 8), 0, 0, 0);
                TextView title = new TextView(PrivacyExceptionPickerActivity.this);
                title.setTextSize(15);
                title.setTextColor(ThemeManager.getPrimaryTextColor(PrivacyExceptionPickerActivity.this));
                texts.addView(title);
                TextView summary = new TextView(PrivacyExceptionPickerActivity.this);
                summary.setTextSize(12);
                summary.setTextColor(ThemeManager.getSecondaryTextColor(PrivacyExceptionPickerActivity.this));
                texts.addView(summary);
                root.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                row = new Row(check, title, summary, root);
                row.root.setTag(row);
                root.setTag(row);
                convertView = root;
            } else {
                row = (Row) convertView.getTag();
            }
            PrivacyRules.Entry entry = getItem(position);
            row.title.setText(entry.name);
            row.summary.setText((entry.isUser ? "Person · ID " : "Chat · ID ") + entry.id);
            row.check.setChecked(selected.containsKey(entry.key()));
            return convertView;
        }
    }

    private static final class Row {
        final CheckBox check;
        final TextView title;
        final TextView summary;
        final View root;
        Row(CheckBox check, TextView title, TextView summary, View root) {
            this.check = check;
            this.title = title;
            this.summary = summary;
            this.root = root;
        }
    }
}
