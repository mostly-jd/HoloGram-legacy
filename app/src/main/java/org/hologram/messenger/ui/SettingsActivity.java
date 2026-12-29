package org.hologram.messenger.ui;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.hologram.messenger.R;
import org.hologram.messenger.service.MusicPlaybackService;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.util.BitmapMemoryCache;
import org.hologram.messenger.util.PasscodeManager;

/** Main settings hub with all Telegram-style sections and Holo theme controls. */
public class SettingsActivity extends SettingsBaseActivity {

    @Override
    protected String pageTitle() {
        return getString(R.string.title_settings);
    }

    @Override
    protected void buildContent() {
        addSection("ACCOUNT");
        TextView accountInfo = addText(accountSummary());
        accountInfo.setId(R.id.tv_account_info);
        addButton(getString(R.string.title_my_profile), v ->
                startActivity(UserProfileActivity.newIntent(this, UserProfileActivity.MY_PROFILE)));
        if (PasscodeManager.isEnabled(this)) {
            addSmallText("App passcode lock is enabled.");
        }

        addSection("TELEGRAM SETTINGS");
        addNavRow("Account", "Profile, phone number, username, bio, profile photo", v ->
                startActivity(SettingsSectionActivity.intent(this, SettingsSectionActivity.SECTION_ACCOUNT)));
        addNavRow("Privacy & Security", "Last seen, profile photo, blocked users, passcode, sessions", v ->
                startActivity(SettingsSectionActivity.intent(this, SettingsSectionActivity.SECTION_PRIVACY)));
        addNavRow("Notifications & Sounds", "Private chats, groups and channels", v ->
                startActivity(SettingsSectionActivity.intent(this, SettingsSectionActivity.SECTION_NOTIFICATIONS)));
        addNavRow("Data & Storage", "Auto-download, storage usage, cache and memory limits", v ->
                startActivity(SettingsSectionActivity.intent(this, SettingsSectionActivity.SECTION_DATA)));
        addNavRow("Chat Settings", "Message text size, Enter to send, gallery saving", v ->
                startActivity(SettingsSectionActivity.intent(this, SettingsSectionActivity.SECTION_CHAT)));
        addNavRow("Devices", "Active sessions and connected devices", v ->
                startActivity(SettingsSectionActivity.intent(this, SettingsSectionActivity.SECTION_DEVICES)));
        addNavRow("Stickers & Emoji", "Animation switches and sticker packs", v ->
                startActivity(SettingsSectionActivity.intent(this, SettingsSectionActivity.SECTION_STICKERS)));
        addNavRow("Language", "Current: " + org.hologram.messenger.util.LocaleManager.displayName(this), v ->
                startActivity(SettingsSectionActivity.intent(this, SettingsSectionActivity.SECTION_LANGUAGE)));
        addNavRow("Telegram Premium", premiumSummary(), v ->
                startActivity(SettingsSectionActivity.intent(this, SettingsSectionActivity.SECTION_PREMIUM)));
        addNavRow("Advanced & About", "Diagnostics, storage optimization, version, log out", v ->
                startActivity(SettingsSectionActivity.intent(this, SettingsSectionActivity.SECTION_ADVANCED)));

        addSection("APPEARANCE (THEMING)");
        Switch switchDark = addSwitch("Holo Dark (#000000 AMOLED)", "Off = Holo White", ThemeManager.isHoloDark(),
                (buttonView, isChecked) -> {
                    ThemeManager.setHoloDark(SettingsActivity.this, isChecked);
                    recreate();
                });
        Switch switchLate = addSwitch("Late Holo", "Android 4.4 KitKat style: white accents & colors",
                ThemeManager.isLateHolo(), (buttonView, isChecked) -> {
                    ThemeManager.setLateHolo(SettingsActivity.this, isChecked);
                    recreate();
                });
        Switch switchGradient = addSwitch("Holo gradient background", "Theme-aware gradient behind lists",
                ThemeManager.isHoloGradient(), (buttonView, isChecked) -> {
                    ThemeManager.setHoloGradient(SettingsActivity.this, isChecked);
                    recreate();
                });
        switchDark.setTag("theme_dark");
        switchLate.setTag("theme_late");
        switchGradient.setTag("theme_gradient");
        addNavRow("Accent color", accentSummary(), v -> showAccentPicker());

        addSection("PRIVACY & VIEW-ONCE");
        addSwitch("Bypass protected content & keep view-once media",
                "AyuGram-style local bypass for saving and forwarding protected media",
                ThemeManager.isBypassProtected(), (buttonView, isChecked) -> {
                    ThemeManager.setBypassProtected(SettingsActivity.this, isChecked);
                    Toast.makeText(SettingsActivity.this, "Saved.", Toast.LENGTH_SHORT).show();
                });

        addDivider();
        addButton("WARP & Proxy Settings", v -> startActivity(new Intent(this, ProxySettingsActivity.class)));
        addButton("Log Out", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopService(new Intent(SettingsActivity.this, MusicPlaybackService.class));
                TdLibManager.getInstance().logOut();
                Intent intent = new Intent(SettingsActivity.this, LoginActivity.class);
                intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                startActivity(intent);
                finish();
            }
        });
    }

    private String accentSummary() {
        int color = ThemeManager.getAccentColor(this);
        return String.format(java.util.Locale.US, "%s#%06X", ThemeManager.hasCustomAccent() ? "Custom " : "Default Holo blue ",
                color & 0xFFFFFF);
    }

    private void showAccentPicker() {
        final int initial = ThemeManager.getAccentColor(this);
        final int[] color = {initial};
        final boolean[] syncing = {false};
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, dp(8), pad, dp(8));

        final View preview = new View(this);
        preview.setBackgroundColor(initial);
        box.addView(preview, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));

        TextView presetLabel = new TextView(this);
        presetLabel.setText("Presets");
        presetLabel.setTextColor(secondaryColor);
        presetLabel.setPadding(0, dp(8), 0, dp(4));
        box.addView(presetLabel);
        final int[] presets = {0xFF33B5E5, 0xFF99CC00, 0xFFFFBB33, 0xFFFF4444, 0xFFAA66CC,
                0xFFFF4081, 0xFF00BFA5, 0xFFFFC107, 0xFF3F51B5, 0xFF00BCD4};
        LinearLayout presetRow1 = new LinearLayout(this);
        presetRow1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout presetRow2 = new LinearLayout(this);
        presetRow2.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < presets.length; i++) {
            final int presetColor = presets[i];
            View swatch = new View(this);
            swatch.setBackgroundColor(presetColor);
            swatch.setOnClickListener(v -> {
                color[0] = presetColor;
                syncing[0] = true;
                preview.setBackgroundColor(color[0]);
                syncing[0] = false;
                syncViews(color[0]);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(30), 1f);
            lp.setMargins(dp(2), dp(2), dp(2), dp(2));
            (i < 5 ? presetRow1 : presetRow2).addView(swatch, lp);
        }
        box.addView(presetRow1);
        box.addView(presetRow2);

        final SeekBar[] bars = new SeekBar[3];
        final TextView[] valueLabels = new TextView[3];
        String[] names = {"Red", "Green", "Blue"};
        for (int i = 0; i < 3; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            TextView label = new TextView(this);
            label.setText(names[i]);
            label.setTextColor(primaryColor);
            row.addView(label, new LinearLayout.LayoutParams(dp(54), ViewGroup.LayoutParams.WRAP_CONTENT));
            final SeekBar bar = new SeekBar(this);
            bar.setMax(255);
            row.addView(bar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView value = new TextView(this);
            value.setTextColor(secondaryColor);
            row.addView(value, new LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.WRAP_CONTENT));
            final int channel = i;
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (syncing[0] || !fromUser) return;
                    int r = channel == 0 ? progress : bars[0].getProgress();
                    int g = channel == 1 ? progress : bars[1].getProgress();
                    int b = channel == 2 ? progress : bars[2].getProgress();
                    color[0] = Color.rgb(r, g, b);
                    preview.setBackgroundColor(color[0]);
                    syncViews(color[0]);
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
            bars[i] = bar;
            valueLabels[i] = value;
            box.addView(row);
        }

        final EditText hex = new EditText(this);
        hex.setSingleLine(true);
        hex.setHint("#RRGGBB");
        hex.setInputType(InputType.TYPE_CLASS_TEXT);
        hex.setTextColor(primaryColor);
        hex.setHintTextColor(secondaryColor);
        hex.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (syncing[0]) return;
                int parsed = parseHexColor(s.toString());
                if (parsed == 0) return;
                color[0] = parsed;
                preview.setBackgroundColor(color[0]);
                syncViews(color[0]);
            }
        });
        box.addView(hex);

        // Keep references for the synchronized UI updater.
        final View[] previewRef = {preview};
        final EditText[] hexRef = {hex};
        final Runnable[] updater = new Runnable[1];
        updateViews = (int c) -> {
            previewRef[0].setBackgroundColor(c);
            syncing[0] = true;
            bars[0].setProgress(Color.red(c));
            bars[1].setProgress(Color.green(c));
            bars[2].setProgress(Color.blue(c));
            valueLabels[0].setText(String.valueOf(Color.red(c)));
            valueLabels[1].setText(String.valueOf(Color.green(c)));
            valueLabels[2].setText(String.valueOf(Color.blue(c)));
            hexRef[0].setText(String.format(java.util.Locale.US, "#%06X", c & 0xFFFFFF));
            hexRef[0].setSelection(hexRef[0].length());
            syncing[0] = false;
        };
        updateViews.update(color[0]);

        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Accent color").setView(box)
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton("Reset default", (d, w) -> {
                    ThemeManager.resetAccentColor(this);
                    recreate();
                })
                .setPositiveButton("Apply", (d, w) -> {
                    ThemeManager.setAccentColor(this, color[0]);
                    recreate();
                }).create();
        dialog.show();
    }

    private interface ColorUpdater { void update(int color); }
    private ColorUpdater updateViews;

    private void syncViews(int color) {
        if (updateViews != null) updateViews.update(color);
    }

    private static int parseHexColor(String raw) {
        if (raw == null) return 0;
        String s = raw.trim();
        if (s.startsWith("#")) s = s.substring(1);
        if (s.length() == 3) {
            s = "" + s.charAt(0) + s.charAt(0) + s.charAt(1) + s.charAt(1) + s.charAt(2) + s.charAt(2);
        }
        if (s.length() != 6) return 0;
        try { return 0xFF000000 | Integer.parseInt(s, 16); }
        catch (NumberFormatException e) { return 0; }
    }

    private String accountSummary() {
        TdLibManager manager = TdLibManager.getInstance();
        String name = manager.getMyFullName();
        String phone = manager.getMyPhone();
        String premium = manager.isMyPremium() ? "  ·  ★ Premium" : "";
        return (name.length() > 0 ? name : "Telegram User") + "\n+" + phone + premium;
    }

    private String premiumSummary() {
        TdLibManager manager = TdLibManager.getInstance();
        if (manager.isMyPremium()) return "Active subscription";
        return "Not active · client-side feature pack available";
    }
}
