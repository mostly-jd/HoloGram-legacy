package org.hologram.messenger.ui;

import android.app.ActionBar;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import org.hologram.messenger.R;
import org.hologram.messenger.model.StickerAsset;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.util.StickerArtwork;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class StickerPickerActivity extends Activity {
    public static final String EMOJI_ID = "custom_emoji_id";
    public static final String FALLBACK = "fallback";
    public static final String FILE_ID = "sticker_file_id";
    public static final String WIDTH = "sticker_width";
    public static final String HEIGHT = "sticker_height";
    private final List<Long> packIds = new ArrayList<>();
    private boolean emoji, assigning, active;
    private int displayedPack = -1;
    private String requestTag;
    private Spinner packs;
    private TextView status;
    private Button stickers, custom;
    private GridView grid;
    private ArtAdapter adapter;

    @Override protected void onCreate(Bundle state) {
        ThemeManager.applyTheme(this);
        super.onCreate(state);
        emoji = state != null && state.getBoolean("emoji");
        ActionBar bar = getActionBar();
        if (bar != null) bar.setDisplayHomeAsUpEnabled(true);
        setTitle(R.string.sticker_picker);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout tabs = new LinearLayout(this);
        stickers = new Button(this);
        stickers.setText(R.string.stickers_tab);
        stickers.setOnClickListener(v -> select(false));
        custom = new Button(this);
        custom.setText(R.string.emoji_tab);
        custom.setOnClickListener(v -> select(true));
        tabs.addView(stickers, new LinearLayout.LayoutParams(0, -2, 1));
        tabs.addView(custom, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(tabs);
        packs = new Spinner(this);
        root.addView(packs, new LinearLayout.LayoutParams(-1, -2));
        status = new TextView(this);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(8), dp(8), dp(8), dp(8));
        root.addView(status, new LinearLayout.LayoutParams(-1, -2));
        grid = new GridView(this);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(dp(76));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setScrollingCacheEnabled(false);
        grid.setCacheColorHint(ThemeManager.getCacheColorHint(this));
        adapter = new ArtAdapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent, view, index, id) -> choose(adapter.getItem(index)));
        root.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        packs.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int index, long id) {
                if (active && !assigning && index != displayedPack && index < packIds.size()) loadPack(index);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        setContentView(root);
    }

    private void select(boolean customEmoji) {
        emoji = customEmoji;
        stickers.setEnabled(emoji);
        custom.setEnabled(!emoji);
        displayedPack = -1;
        packIds.clear();
        packs.setVisibility(View.GONE);
        adapter.replace(Collections.emptyList());
        showStatus(R.string.stickers_loading);
        try {
            JSONObject type = new JSONObject().put("@type", emoji ? "stickerTypeCustomEmoji" : "stickerTypeRegular");
            request(new JSONObject().put("@type", "getInstalledStickerSets").put("sticker_type", type), this::showPacks);
        } catch (JSONException ignored) { showStatus(R.string.stickers_load_failed); }
    }

    private void showPacks(JSONObject result) {
        JSONArray sets = result == null ? null : result.optJSONArray("sets");
        ArrayList<String> titles = new ArrayList<>();
        if (!emoji) {
            packIds.add(0L);
            titles.add(getString(R.string.recent_stickers));
            packIds.add(-1L);
            titles.add(getString(R.string.favorite_stickers));
        }
        if (sets != null) for (int i = 0; i < sets.length(); i++) {
            JSONObject pack = sets.optJSONObject(i);
            if (pack == null) continue;
            long id = StickerAsset.longId(pack, "id");
            if (id == 0L) continue;
            packIds.add(id);
            titles.add(pack.optString("title", ""));
        }
        if (titles.isEmpty()) {
            showStatus(sets == null ? R.string.stickers_load_failed : R.string.no_emoji_packs);
            return;
        }
        ArrayAdapter<String> choices = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, titles);
        choices.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        assigning = true;
        packs.setAdapter(choices);
        packs.setSelection(0);
        packs.setVisibility(View.VISIBLE);
        assigning = false;
        loadPack(0);
    }

    private void loadPack(int row) {
        displayedPack = row;
        adapter.replace(Collections.emptyList());
        showStatus(R.string.stickers_loading);
        long id = packIds.get(row);
        try {
            JSONObject query = new JSONObject();
            if (id == 0L) query.put("@type", "getRecentStickers").put("is_attached", false);
            else if (id == -1L) query.put("@type", "getFavoriteStickers");
            else query.put("@type", "getStickerSet").put("set_id", Long.toString(id));
            request(query, result -> {
                JSONArray entries = result == null ? null : result.optJSONArray("stickers");
                ArrayList<StickerAsset> assets = new ArrayList<>();
                if (entries != null) for (int i = 0; i < entries.length(); i++) {
                    StickerAsset asset = StickerAsset.fromJson(entries.optJSONObject(i));
                    if (asset != null && (!emoji || asset.customEmojiId != 0L)) assets.add(asset);
                }
                adapter.replace(assets);
                showStatus(assets.isEmpty() ? (entries == null ? R.string.stickers_load_failed : R.string.stickers_empty) : 0);
            });
        } catch (JSONException ignored) { showStatus(R.string.stickers_load_failed); }
    }

    private interface Response { void accept(JSONObject result); }

    private void request(JSONObject query, Response receiver) {
        TdLibManager manager = TdLibManager.getInstance();
        manager.cancelAction(requestTag);
        requestTag = manager.requestAction(query, (tag, result) -> {
            if (!active || !tag.equals(requestTag)) return;
            requestTag = null;
            receiver.accept(result);
        });
        if (requestTag == null) showStatus(R.string.stickers_load_failed);
    }

    private void choose(StickerAsset asset) {
        Intent result = new Intent().putExtra(FILE_ID, asset.fileId).putExtra(WIDTH, asset.width)
                .putExtra(HEIGHT, asset.height).putExtra(FALLBACK, asset.fallback());
        if (emoji) result.putExtra(EMOJI_ID, asset.customEmojiId);
        setResult(RESULT_OK, result);
        finish();
    }

    private void showStatus(int text) {
        status.setVisibility(text == 0 ? View.GONE : View.VISIBLE);
        if (text != 0) status.setText(text);
    }

    @Override protected void onResume() { super.onResume(); active = true; select(emoji); }
    @Override protected void onPause() {
        active = false;
        TdLibManager.getInstance().cancelAction(requestTag);
        requestTag = null;
        adapter.replace(Collections.emptyList());
        super.onPause();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("emoji", emoji);
        super.onSaveInstanceState(state);
    }
    @Override public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() != android.R.id.home) return super.onOptionsItemSelected(item);
        finish(); return true;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private final class ArtAdapter extends BaseAdapter {
        private List<StickerAsset> items = Collections.emptyList();
        void replace(List<StickerAsset> set) {
            for (int i = 0; i < grid.getChildCount(); i++) release(grid.getChildAt(i));
            items = set;
            notifyDataSetChanged();
        }
        void release(View row) {
            if (row.getTag() instanceof StickerArtwork) ((StickerArtwork) row.getTag()).close();
            row.setTag(null);
        }
        @Override public int getCount() { return items.size(); }
        @Override public StickerAsset getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return getItem(position).fileId; }
        @Override public View getView(int position, View old, ViewGroup parent) {
            ImageView image = old == null ? new ImageView(StickerPickerActivity.this) : (ImageView) old;
            release(image);
            image.setPadding(dp(5), dp(5), dp(5), dp(5));
            image.setLayoutParams(new AbsListView.LayoutParams(-1, dp(80)));
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            StickerAsset asset = getItem(position);
            image.setContentDescription(asset.fallback());
            StickerArtwork art = new StickerArtwork(image, asset, dp(64), emoji);
            image.setTag(art);
            image.setImageDrawable(art);
            return image;
        }
    }
}
