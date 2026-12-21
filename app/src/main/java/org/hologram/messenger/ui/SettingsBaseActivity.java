package org.hologram.messenger.ui;

import android.app.ActionBar;
import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/** Shared Holo-styled layout builder for the main settings and all settings sections. */
abstract class SettingsBaseActivity extends Activity {
    protected LinearLayout content;
    protected int accentColor;
    protected int primaryColor;
    protected int secondaryColor;
    protected int surfaceColor;
    protected int dividerColor;

    protected abstract String pageTitle();
    protected abstract void buildContent();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.applyTheme(this);
        super.onCreate(savedInstanceState);
        accentColor = ThemeManager.getAccentColor(this);
        primaryColor = ThemeManager.getPrimaryTextColor(this);
        secondaryColor = ThemeManager.getSecondaryTextColor(this);
        surfaceColor = ThemeManager.getSurfaceColor(this);
        dividerColor = ThemeManager.getDividerColor(this);
        ActionBar ab = getActionBar();
        if (ab != null) {
            ab.setDisplayHomeAsUpEnabled(true);
            ab.setTitle(pageTitle());
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(ThemeManager.getContentBackgroundColor(this));
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = HoloViews.dp(this, 14);
        content.setPadding(pad, pad, pad, pad);
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
        buildContent();
    }

    protected int dp(int value) { return HoloViews.dp(this, value); }

    protected TextView addSection(String title) {
        TextView view = new TextView(this);
        view.setText(title);
        view.setTextColor(accentColor);
        view.setTextSize(13);
        view.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        lp.bottomMargin = dp(4);
        content.addView(view, lp);
        return view;
    }

    protected TextView addText(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(primaryColor);
        view.setTextSize(14);
        view.setPadding(0, dp(4), 0, dp(4));
        content.addView(view, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return view;
    }

    protected TextView addSmallText(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(secondaryColor);
        view.setTextSize(12);
        view.setPadding(0, dp(2), 0, dp(4));
        content.addView(view, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return view;
    }

    protected void addDivider() {
        View divider = new View(this);
        divider.setBackgroundColor(dividerColor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(8);
        content.addView(divider, lp);
    }

    protected Button addButton(String text, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextColor(accentColor);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        content.addView(button, lp);
        return button;
    }

    protected LinearLayout addNavRow(String title, String summary, View.OnClickListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(2), dp(10), dp(2), dp(10));
        HoloViews.selectable(row);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextColor(primaryColor);
        titleView.setTextSize(16);
        texts.addView(titleView);
        if (summary != null && summary.length() > 0) {
            TextView summaryView = new TextView(this);
            summaryView.setText(summary);
            summaryView.setTextColor(secondaryColor);
            summaryView.setTextSize(12);
            texts.addView(summaryView);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextColor(secondaryColor);
        arrow.setTextSize(22);
        row.addView(arrow);
        row.setOnClickListener(listener);
        content.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    protected void updateNavRowSummary(LinearLayout row, String summary) {
        if (row == null || row.getChildCount() == 0) return;
        View first = row.getChildAt(0);
        if (!(first instanceof LinearLayout)) return;
        LinearLayout texts = (LinearLayout) first;
        if (texts.getChildCount() > 1 && texts.getChildAt(1) instanceof TextView) {
            ((TextView) texts.getChildAt(1)).setText(summary);
        }
    }

    protected Switch addSwitch(String title, String summary, boolean checked,
                               CompoundButton.OnCheckedChangeListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(2), dp(8), dp(2), dp(8));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextColor(primaryColor);
        titleView.setTextSize(15);
        texts.addView(titleView);
        TextView summaryView = null;
        if (summary != null && summary.length() > 0) {
            summaryView = new TextView(this);
            summaryView.setText(summary);
            summaryView.setTextColor(secondaryColor);
            summaryView.setTextSize(12);
            texts.addView(summaryView);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch toggle = new Switch(this);
        toggle.setChecked(checked);
        row.addView(toggle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (listener != null) toggle.setOnCheckedChangeListener(listener);
        content.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return toggle;
    }

    protected EditText addEditText(String hint, String value, int inputType) {
        EditText edit = new EditText(this);
        edit.setHint(hint);
        edit.setText(value);
        edit.setInputType(inputType);
        edit.setSingleLine(true);
        edit.setTextColor(primaryColor);
        edit.setHintTextColor(secondaryColor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        content.addView(edit, lp);
        return edit;
    }

    protected LinearLayout addHorizontal() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        content.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    protected Button addWeightedButton(LinearLayout row, String text, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextColor(accentColor);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(button, lp);
        return button;
    }

    @Override
    public boolean onOptionsItemSelected(android.view.MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
