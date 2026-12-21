package org.hologram.messenger.ui;

import android.Manifest;
import android.app.ActionBar;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.hologram.messenger.R;
import org.hologram.messenger.util.BitmapMemoryCache;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** In-app multi-select gallery picker that works on Android 4.1+ (no API 18 multi-select needed). */
public class ImagePickerActivity extends Activity {
    public static final String EXTRA_PATHS = "image_paths";
    private static final int REQ_STORAGE = 41;
    private static final int MAX_ITEMS = 500;

    private final List<String> paths = new ArrayList<>();
    private final List<String> selected = new ArrayList<>();
    private GridView grid;
    private TextView status;
    private Button send;
    private ImageAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.applyTheme(this);
        super.onCreate(savedInstanceState);
        ActionBar ab = getActionBar();
        if (ab != null) {
            ab.setDisplayHomeAsUpEnabled(true);
            ab.setTitle(R.string.picker_title);
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.getContentBackgroundColor(this));

        status = new TextView(this);
        status.setTextColor(ThemeManager.getSecondaryTextColor(this));
        status.setPadding(HoloViews.dp(this, 12), HoloViews.dp(this, 8), HoloViews.dp(this, 12), HoloViews.dp(this, 8));
        status.setText(R.string.picker_loading);
        root.addView(status);

        grid = new GridView(this);
        grid.setNumColumns(3);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(HoloViews.dp(this, 2));
        grid.setVerticalSpacing(HoloViews.dp(this, 2));
        grid.setBackgroundColor(ThemeManager.getWindowBackgroundColor(this));
        adapter = new ImageAdapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent, view, position, id) -> toggle(position));
        root.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        send = new Button(this);
        send.setTextColor(ThemeManager.getAccentColor(this));
        send.setOnClickListener(v -> finishWithSelection());
        root.addView(send, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        updateSendButton();
        setContentView(root);

        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_STORAGE);
        } else {
            loadImages();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_STORAGE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) loadImages();
            else {
                status.setText(R.string.picker_permission);
                Toast.makeText(this, R.string.picker_permission, Toast.LENGTH_LONG).show();
            }
        }
    }

    private void loadImages() {
        new Thread(() -> {
            final List<String> found = new ArrayList<>();
            Cursor cursor = null;
            try {
                cursor = getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        new String[]{MediaStore.Images.Media.DATA}, null, null,
                        MediaStore.Images.Media.DATE_MODIFIED + " DESC");
                if (cursor != null) {
                    int dataIndex = cursor.getColumnIndex(MediaStore.Images.Media.DATA);
                    while (cursor.moveToNext() && found.size() < MAX_ITEMS) {
                        String path = dataIndex >= 0 ? cursor.getString(dataIndex) : null;
                        if (path == null || path.isEmpty()) continue;
                        File file = new File(path);
                        if (file.isFile() && file.length() > 0) found.add(path);
                    }
                }
            } catch (RuntimeException ignored) {
            } finally {
                if (cursor != null) try { cursor.close(); } catch (RuntimeException ignored) {}
            }
            runOnUiThread(() -> {
                if (isFinishing()) return;
                paths.clear();
                paths.addAll(found);
                adapter.notifyDataSetChanged();
                status.setText(paths.isEmpty() ? getString(R.string.picker_empty)
                        : getString(R.string.picker_count, paths.size()));
            });
        }, "ImagePickerQuery").start();
    }

    private void toggle(int position) {
        if (position < 0 || position >= paths.size()) return;
        String path = paths.get(position);
        if (selected.contains(path)) selected.remove(path);
        else {
            if (selected.size() >= 10) {
                Toast.makeText(this, R.string.picker_limit, Toast.LENGTH_SHORT).show();
                return;
            }
            selected.add(path);
        }
        adapter.notifyDataSetChanged();
        updateSendButton();
    }

    private void updateSendButton() {
        send.setEnabled(!selected.isEmpty());
        send.setText(selected.isEmpty() ? getString(R.string.picker_send_empty)
                : getString(R.string.picker_send, selected.size()));
    }

    private void finishWithSelection() {
        if (selected.isEmpty()) return;
        Intent data = new Intent();
        data.putStringArrayListExtra(EXTRA_PATHS, new ArrayList<>(selected));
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

    private final class ImageAdapter extends BaseAdapter {
        @Override public int getCount() { return paths.size(); }
        @Override public Object getItem(int position) { return paths.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View convertView, ViewGroup parent) {
            TileHolder holder;
            if (convertView == null) {
                FrameLayout tile = new FrameLayout(ImagePickerActivity.this);
                tile.setLayoutParams(new AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, HoloViews.dp(ImagePickerActivity.this, 108)));
                ImageView image = new ImageView(ImagePickerActivity.this);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                tile.addView(image, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                TextView badge = new TextView(ImagePickerActivity.this);
                badge.setTextColor(0xffffffff);
                badge.setTextSize(13);
                badge.setGravity(Gravity.CENTER);
                badge.setPadding(HoloViews.dp(ImagePickerActivity.this, 5), 0, HoloViews.dp(ImagePickerActivity.this, 5), 0);
                badge.setBackgroundColor(ThemeManager.getAccentColor(ImagePickerActivity.this));
                FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.gravity = Gravity.TOP | Gravity.RIGHT;
                blp.topMargin = HoloViews.dp(ImagePickerActivity.this, 3);
                blp.rightMargin = HoloViews.dp(ImagePickerActivity.this, 3);
                tile.addView(badge, blp);
                holder = new TileHolder(image, badge);
                tile.setTag(holder);
                convertView = tile;
            } else {
                holder = (TileHolder) convertView.getTag();
            }
            final TileHolder tileHolder = holder;
            String path = paths.get(position);
            int selectedNumber = selected.indexOf(path);
            if (selectedNumber >= 0) {
                tileHolder.badge.setVisibility(View.VISIBLE);
                tileHolder.badge.setText(String.valueOf(selectedNumber + 1));
                tileHolder.image.setAlpha(0.65f);
            } else {
                tileHolder.badge.setVisibility(View.GONE);
                tileHolder.image.setAlpha(1f);
            }
            tileHolder.image.setImageDrawable(null);
            tileHolder.image.setTag(path);
            BitmapMemoryCache.AsyncLoader.load(tileHolder.image, path, 220, 220,
                    new BitmapMemoryCache.AsyncLoader.Callback() {
                        @Override public void onLoaded(Bitmap bitmap) {
                            if (bitmap == null) tileHolder.image.setImageResource(android.R.drawable.ic_menu_gallery);
                        }
                    });
            return convertView;
        }
    }

    private static final class TileHolder {
        final ImageView image;
        final TextView badge;
        TileHolder(ImageView image, TextView badge) {
            this.image = image;
            this.badge = badge;
        }
    }
}
