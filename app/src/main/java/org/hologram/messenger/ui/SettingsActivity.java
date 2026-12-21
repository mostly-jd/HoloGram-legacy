package org.hologram.messenger.ui;

import android.content.Intent;
import android.view.View;
import android.widget.CompoundButton;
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
