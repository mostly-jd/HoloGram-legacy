package org.hologram.messenger.adapter;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.hologram.messenger.model.BotKeyboard;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.ui.ThemeManager;

/** Recycled inline keyboard shown under a bot message. */
final class BotKeyboardCard extends LinearLayout {
    private MessageItem boundMessage;
    private BotKeyboard boundKeyboard;
    private MessageAdapter.MessageActionListener boundListener;
    private boolean boundDisabled;

    BotKeyboardCard(Context context) {
        super(context);
        setOrientation(VERTICAL);
        setPadding(0, dp(4), 0, 0);
    }

    void bind(MessageItem message, BotKeyboard keyboard, MessageAdapter.MessageActionListener listener,
              boolean disabled) {
        if (boundMessage == message && boundKeyboard == keyboard && boundListener == listener
                && boundDisabled == disabled) return;
        boundMessage = message;
        boundKeyboard = keyboard;
        boundListener = listener;
        boundDisabled = disabled;
        removeAllViews();
        if (message == null || keyboard == null || listener == null) return;

        Context ctx = getContext();
        int accent = ThemeManager.getAccentColor(ctx);
        int muted = ThemeManager.getSecondaryTextColor(ctx);
        for (int r = 0; r < keyboard.rows.size(); r++) {
            java.util.List<BotKeyboard.Button> buttons = keyboard.rows.get(r);
            if (buttons.isEmpty()) continue;
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(HORIZONTAL);
            row.setWeightSum(buttons.size());
            for (int c = 0; c < buttons.size(); c++) {
                final BotKeyboard.Button button = buttons.get(c);
                TextView view = new TextView(ctx);
                view.setText(button.text);
                view.setTextSize(14);
                boolean inactive = disabled || button.type == BotKeyboard.TYPE_DISABLED
                        || button.type == BotKeyboard.TYPE_UNKNOWN;
                view.setTextColor(inactive ? muted : accent);
                view.setGravity(Gravity.CENTER);
                view.setSingleLine(false);
                view.setMaxLines(2);
                view.setEllipsize(TextUtils.TruncateAt.END);
                view.setPadding(dp(6), dp(8), dp(6), dp(8));
                view.setMinHeight(dp(38));
                view.setBackgroundDrawable(buttonBackground(ctx));
                if (!inactive) {
                    view.setOnClickListener(new OnClickListener() {
                        @Override public void onClick(View v) {
                            listener.onBotButton(message, button);
                        }
                    });
                } else {
                    view.setClickable(false);
                }
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
                if (c > 0) params.setMargins(dp(4), 0, 0, 0);
                row.addView(view, params);
            }
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            if (r > 0) rowParams.setMargins(0, dp(4), 0, 0);
            addView(row, rowParams);
        }
    }

    private StateListDrawable buttonBackground(Context ctx) {
        int accent = ThemeManager.getAccentColor(ctx);
        int fill = (accent & 0x00FFFFFF) | 0x22000000;
        int pressed = (accent & 0x00FFFFFF) | 0x44000000;
        int stroke = (accent & 0x00FFFFFF) | 0x88000000;
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, shape(pressed, stroke));
        states.addState(new int[]{}, shape(fill, stroke));
        return states;
    }

    private GradientDrawable shape(int fill, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(4));
        drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
