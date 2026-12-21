package org.hologram.messenger.ui;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.hologram.messenger.R;
import org.hologram.messenger.util.PasscodeManager;

/** Full-screen local passcode gate. */
public class LockActivity extends Activity {
    private EditText pin;
    private TextView error;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.applyTheme(this);
        super.onCreate(savedInstanceState);
        if (!PasscodeManager.isEnabled(this)) {
            PasscodeManager.markUnlocked();
            finish();
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        int pad = HoloViews.dp(this, 28);
        root.setPadding(pad, pad, pad, pad);
        root.setBackgroundColor(ThemeManager.getWindowBackgroundColor(this));

        TextView title = new TextView(this);
        title.setText(R.string.passcode_title);
        title.setTextSize(24);
        title.setGravity(Gravity.CENTER);
        title.setTextColor(ThemeManager.getPrimaryTextColor(this));
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText(R.string.passcode_enter_pin);
        hint.setTextSize(14);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, HoloViews.dp(this, 8), 0, HoloViews.dp(this, 16));
        hint.setTextColor(ThemeManager.getSecondaryTextColor(this));
        root.addView(hint);

        pin = new EditText(this);
        pin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setGravity(Gravity.CENTER);
        pin.setTextSize(26);
        pin.setHint("••••");
        pin.setTextColor(ThemeManager.getPrimaryTextColor(this));
        pin.setHintTextColor(ThemeManager.getSecondaryTextColor(this));
        root.addView(pin, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        error = new TextView(this);
        error.setTextColor(0xffff5252);
        error.setGravity(Gravity.CENTER);
        error.setPadding(0, HoloViews.dp(this, 6), 0, 0);
        root.addView(error);

        Button unlock = new Button(this);
        unlock.setText(R.string.passcode_unlock);
        unlock.setTextColor(ThemeManager.getAccentColor(this));
        unlock.setOnClickListener(v -> tryUnlock());
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        buttonParams.topMargin = HoloViews.dp(this, 16);
        root.addView(unlock, buttonParams);

        setContentView(root);
        pin.requestFocus();
    }

    private void tryUnlock() {
        String value = pin.getText().toString();
        if (PasscodeManager.verify(this, value)) {
            PasscodeManager.markUnlocked();
            pin.setText("");
            finish();
        } else {
            error.setText(R.string.passcode_wrong);
            pin.setText("");
            Toast.makeText(this, R.string.passcode_wrong, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onBackPressed() {
        // Move the app to the background instead of bypassing the lock screen.
        moveTaskToBack(true);
    }
}
