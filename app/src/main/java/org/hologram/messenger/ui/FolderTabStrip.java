package org.hologram.messenger.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.hologram.messenger.model.ChatFolder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Apollo/CyanogenMod-style scrollable folder tab strip with an animated underline indicator.
 * The indicator and label colors follow fractional pager positions during swipes.
 */
public final class FolderTabStrip extends HorizontalScrollView {

    public interface OnFolderTabSelectedListener {
        void onFolderTabSelected(int index);
    }

    private final TabRow row;
    private final List<ChatFolder> folders = new ArrayList<>();
    private final List<TextView> tabs = new ArrayList<>();
    private final Paint indicatorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int indicatorHeight;
    private final int indicatorPadding;
    private final int tabPaddingH;
    private final int tabMinHeight;
    private float position;
    private int selectedIndex;
    private int ensuredIndex = -1;
    private OnFolderTabSelectedListener listener;
    private int accentColor;
    private int selectedTextColor;
    private int unselectedTextColor;

    public FolderTabStrip(Context context) {
        this(context, null);
    }

    public FolderTabStrip(Context context, android.util.AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public FolderTabStrip(Context context, android.util.AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setHorizontalScrollBarEnabled(false);
        setFillViewport(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        float density = context.getResources().getDisplayMetrics().density;
        indicatorHeight = Math.max(2, Math.round(3 * density));
        indicatorPadding = Math.round(12 * density);
        tabPaddingH = Math.round(16 * density);
        tabMinHeight = Math.round(46 * density);
        row = new TabRow(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setMinimumHeight(tabMinHeight);
        addView(row, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        refreshColors();
    }

    public void refreshColors() {
        accentColor = ThemeManager.getAccentColor(getContext());
        selectedTextColor = accentColor;
        unselectedTextColor = ThemeManager.getSecondaryTextColor(getContext());
        indicatorPaint.setColor(accentColor);
        updateTabColors();
        row.invalidate();
    }

    public void setOnFolderTabSelectedListener(OnFolderTabSelectedListener listener) {
        this.listener = listener;
    }

    public void setFolders(List<ChatFolder> newFolders, int selectedFolderId) {
        folders.clear();
        if (newFolders != null) folders.addAll(newFolders);
        tabs.clear();
        row.removeAllViews();
        selectedIndex = 0;
        for (int i = 0; i < folders.size(); i++) {
            final int index = i;
            ChatFolder folder = folders.get(i);
            TextView tab = new TextView(getContext());
            String label = folder.name == null ? "" : folder.name.toUpperCase(Locale.getDefault());
            tab.setText(label);
            tab.setSingleLine(true);
            tab.setTextSize(14);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(tabPaddingH, 0, tabPaddingH, 0);
            tab.setMinHeight(tabMinHeight);
            tab.setTypeface(null, android.graphics.Typeface.BOLD);
            tab.setOnClickListener(v -> {
                if (listener != null) listener.onFolderTabSelected(index);
            });
            row.addView(tab, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT));
            tabs.add(tab);
            if (folder.id == selectedFolderId) selectedIndex = i;
        }
        if (selectedIndex < 0 || selectedIndex >= folders.size()) selectedIndex = 0;
        position = selectedIndex;
        ensuredIndex = -1;
        refreshColors();
        ensureVisible(selectedIndex, false);
        post(() -> ensureVisible(selectedIndex, false));
    }

    public int getSelectedIndex() {
        return selectedIndex;
    }

    public int getFolderCount() {
        return folders.size();
    }

    public int getFolderId(int index) {
        return index >= 0 && index < folders.size() ? folders.get(index).id : ChatFolder.MAIN;
    }

    public int indexOfFolder(int folderId) {
        for (int i = 0; i < folders.size(); i++) {
            if (folders.get(i).id == folderId) return i;
        }
        return -1;
    }

    /** Updates the fractional indicator position; used continuously during swipe animations. */
    public void setPosition(float pos) {
        if (folders.isEmpty()) return;
        float clamped = Math.max(0f, Math.min(folders.size() - 1f, pos));
        if (Math.abs(clamped - position) < 0.0005f) return;
        position = clamped;
        updateTabColors();
        row.invalidate();
        int nearest = Math.round(position);
        if (nearest != ensuredIndex) {
            ensureVisible(nearest, true);
        }
    }

    public void snapTo(int index) {
        if (folders.isEmpty()) return;
        selectedIndex = Math.max(0, Math.min(folders.size() - 1, index));
        position = selectedIndex;
        updateTabColors();
        row.invalidate();
        ensureVisible(selectedIndex, true);
    }

    private void updateTabColors() {
        for (int i = 0; i < tabs.size(); i++) {
            float t = Math.max(0f, 1f - Math.abs(i - position));
            tabs.get(i).setTextColor(blendColor(unselectedTextColor, selectedTextColor, t));
        }
    }

    private void ensureVisible(int index, boolean smooth) {
        if (index < 0 || index >= tabs.size() || getWidth() <= 0) return;
        ensuredIndex = index;
        TextView tab = tabs.get(index);
        int scrollX = getScrollX();
        int width = getWidth();
        int left = tab.getLeft();
        int right = tab.getRight();
        int target = scrollX;
        if (left < scrollX + indicatorPadding) target = Math.max(0, left - indicatorPadding);
        else if (right > scrollX + width - indicatorPadding) target = Math.max(0, right - width + indicatorPadding);
        if (target != scrollX) {
            if (smooth) smoothScrollTo(target, 0);
            else scrollTo(target, 0);
        }
    }

    private static int blendColor(int from, int to, float t) {
        float clamped = Math.max(0f, Math.min(1f, t));
        int ar = (from >> 16) & 0xff, ag = (from >> 8) & 0xff, ab = from & 0xff;
        int br = (to >> 16) & 0xff, bg = (to >> 8) & 0xff, bb = to & 0xff;
        int r = Math.round(ar + (br - ar) * clamped);
        int g = Math.round(ag + (bg - ag) * clamped);
        int b = Math.round(ab + (bb - ab) * clamped);
        return (from & 0xff000000) | (r << 16) | (g << 8) | b;
    }

    private final class TabRow extends LinearLayout {
        TabRow(Context context) {
            super(context);
            setWillNotDraw(false);
            setClipChildren(false);
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            super.dispatchDraw(canvas);
            int count = getChildCount();
            if (count == 0) return;
            float pos = Math.max(0f, Math.min(count - 1f, position));
            int leftIndex = (int) Math.floor(pos);
            int rightIndex = Math.min(count - 1, leftIndex + 1);
            float fraction = pos - leftIndex;
            View leftTab = getChildAt(leftIndex);
            View rightTab = getChildAt(rightIndex);
            float left = leftTab.getLeft() + (rightTab.getLeft() - leftTab.getLeft()) * fraction + indicatorPadding;
            float right = leftTab.getRight() + (rightTab.getRight() - leftTab.getRight()) * fraction - indicatorPadding;
            if (right < left) right = left;
            float bottom = getHeight();
            canvas.drawRect(left, bottom - indicatorHeight, right, bottom, indicatorPaint);
        }
    }
}
