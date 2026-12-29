package org.hologram.messenger.ui;

import android.app.ActionBar;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.text.InputType;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.hologram.messenger.BuildConfig;
import org.hologram.messenger.R;
import org.hologram.messenger.service.MusicPlaybackService;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.util.AnimationSettings;
import org.hologram.messenger.util.BitmapMemoryCache;
import org.hologram.messenger.util.LocaleManager;
import org.hologram.messenger.util.MemoryBudget;
import org.hologram.messenger.util.PasscodeManager;
import org.hologram.messenger.util.PrivacyRules;
import org.hologram.messenger.util.SettingsStore;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** All Telegram-style settings sections except theme controls (which stay in SettingsActivity). */
public class SettingsSectionActivity extends SettingsBaseActivity {
    public static final String EXTRA_SECTION = "section";
    public static final int SECTION_ACCOUNT = 1;
    public static final int SECTION_PRIVACY = 2;
    public static final int SECTION_NOTIFICATIONS = 3;
    public static final int SECTION_DATA = 4;
    public static final int SECTION_CHAT = 5;
    public static final int SECTION_DEVICES = 6;
    public static final int SECTION_STICKERS = 7;
    public static final int SECTION_LANGUAGE = 8;
    public static final int SECTION_PREMIUM = 9;
    public static final int SECTION_ADVANCED = 10;
    private int section;

    public static Intent intent(Context context, int section) {
        return new Intent(context, SettingsSectionActivity.class).putExtra(EXTRA_SECTION, section);
    }

    @Override
    protected String pageTitle() {
        section = getIntent().getIntExtra(EXTRA_SECTION, SECTION_ACCOUNT);
        switch (section) {
            case SECTION_ACCOUNT: return "Account";
            case SECTION_PRIVACY: return "Privacy & Security";
            case SECTION_NOTIFICATIONS: return "Notifications & Sounds";
            case SECTION_DATA: return "Data & Storage";
            case SECTION_CHAT: return "Chat Settings";
            case SECTION_DEVICES: return "Devices";
            case SECTION_STICKERS: return "Stickers & Emoji";
            case SECTION_LANGUAGE: return "Language";
            case SECTION_PREMIUM: return "Telegram Premium";
            default: return "Advanced & About";
        }
    }

    @Override
    protected void buildContent() {
        switch (section) {
            case SECTION_ACCOUNT: buildAccount(); break;
            case SECTION_PRIVACY: buildPrivacy(); break;
            case SECTION_NOTIFICATIONS: buildNotifications(); break;
            case SECTION_DATA: buildData(); break;
            case SECTION_CHAT: buildChat(); break;
            case SECTION_DEVICES: buildDevices(); break;
            case SECTION_STICKERS: buildStickers(); break;
            case SECTION_LANGUAGE: buildLanguage(); break;
            case SECTION_PREMIUM: buildPremium(); break;
            default: buildAdvanced(); break;
        }
    }

    // ------------------------------------------------------------------ Account
    private void buildAccount() {
        TdLibManager manager = TdLibManager.getInstance();
        addSection("ACCOUNT");
        String name = manager.getMyFullName();
        String phone = manager.getMyPhone();
        addText((name.length() > 0 ? name : "Telegram User") + "\nPhone: +" + phone
                + (manager.isMyPremium() ? "\n★ Telegram Premium" : ""));
        addButton("Edit profile (name, username, bio, photo)", v ->
                startActivity(UserProfileActivity.newIntent(this, UserProfileActivity.MY_PROFILE)));
        addSmallText("Your phone number, username, bio and profile photo are managed by Telegram. "
                + "Changes made in Edit profile sync to all your devices.");
        addDivider();
        addButton("Log Out", v -> {
            stopService(new Intent(this, MusicPlaybackService.class));
            TdLibManager.getInstance().logOut();
            Intent intent = new Intent(this, LoginActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(intent);
            finish();
        });
    }

    // -------------------------------------------------------- Privacy & Security
    private void buildPrivacy() {
        addSection("PRIVACY");
        addSmallText("Tap any setting to choose who can see/contact you and add excluded or allowed people and chats.");
        addPrivacyRow("Last seen & online", "userPrivacySettingShowStatus");
        addPrivacyRow("Profile photo", "userPrivacySettingShowProfilePhoto");
        addPrivacyRow("Phone number", "userPrivacySettingShowPhoneNumber");
        addPrivacyRow("Find by phone number", "userPrivacySettingAllowFindingByPhoneNumber");
        addPrivacyRow("Bio", "userPrivacySettingShowBio");
        addPrivacyRow("Profile music", "userPrivacySettingShowProfileAudio");
        addPrivacyRow("Link in forwarded messages", "userPrivacySettingShowLinkInForwardedMessages");
        addPrivacyRow("Voice & video notes", "userPrivacySettingAllowPrivateVoiceAndVideoNoteMessages");
        addPrivacyRow("Calls", "userPrivacySettingAllowCalls");
        addPrivacyRow("Chat invites", "userPrivacySettingAllowChatInvites");
        addPrivacyRow("Peer-to-peer calls", "userPrivacySettingAllowPeerToPeerCalls");

        addSection("BLOCKED USERS");
        addButton("Blocked users", v -> showBlockedUsers());

        addSection("SECURITY");
        final boolean[] passIgnore = {false};
        final Switch passToggle = addSwitch("App passcode", "Require a local PIN to open HoloGram",
                PasscodeManager.isEnabled(this), null);
        passToggle.setOnCheckedChangeListener((button, checked) -> {
            if (passIgnore[0]) return;
            if (checked) {
                if (!PasscodeManager.isEnabled(this)) promptSetPasscode(passToggle, true, passIgnore);
            } else if (PasscodeManager.isEnabled(this)) {
                promptDisablePasscode(passToggle, passIgnore);
            }
        });
        addButton("Change passcode", v -> {
            if (PasscodeManager.isEnabled(this)) promptSetPasscode(null, false, passIgnore);
            else Toast.makeText(this, "Enable the app passcode first.", Toast.LENGTH_SHORT).show();
        });
        addButton("Lock now", v -> {
            if (!PasscodeManager.isEnabled(this)) {
                Toast.makeText(this, "Enable the app passcode first.", Toast.LENGTH_SHORT).show();
                return;
            }
            PasscodeManager.lockNow();
            startActivity(new Intent(this, LockActivity.class));
        });
        addNavRow("Auto-lock timeout", timeoutLabel(PasscodeManager.lockTimeoutSeconds(this)), v -> showTimeoutDialog());

        addSection("PROTECTED CONTENT");
        addSwitch("Bypass protected content & keep view-once media",
                "Local client-side bypass for saving/forwarding protected media",
                ThemeManager.isBypassProtected(), (button, checked) -> ThemeManager.setBypassProtected(this, checked));
    }

    private void addPrivacyRow(final String title, final String settingType) {
        final LinearLayout row = addNavRow(title, "Loading…", v ->
                startActivityForResult(PrivacySettingActivity.intent(this, settingType, title), 72));
        try {
            JSONObject request = new JSONObject().put("@type", "getUserPrivacySettingRules")
                    .put("setting", new JSONObject().put("@type", settingType));
            TdLibManager.getInstance().requestAction(request, (tag, result) -> {
                if (isFinishing()) return;
                if (result == null || !"userPrivacySettingRules".equals(result.optString("@type"))) {
                    updateNavRowSummary(row, "Tap to configure audience & exceptions");
                    return;
                }
                PrivacyRules rules = PrivacyRules.fromJson(result);
                rules.resolveNames();
                updateNavRowSummary(row, rules.describe());
            });
        } catch (Exception e) {
            updateNavRowSummary(row, "Tap to configure audience & exceptions");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 72 && resultCode == RESULT_OK) recreate();
    }

    private void addPrivacySwitch(final String title, final String settingType) {
        final boolean[] ignore = {false};
        final Switch toggle = addSwitch(title, "Telegram server privacy rule", false, null);
        toggle.setEnabled(false);
        try {
            JSONObject request = new JSONObject().put("@type", "getUserPrivacySettingRules")
                    .put("setting", new JSONObject().put("@type", settingType));
            TdLibManager.getInstance().requestAction(request, (tag, result) -> {
                if (isFinishing()) return;
                if (result == null || !"userPrivacySettingRules".equals(result.optString("@type"))) {
                    toggle.setEnabled(false);
                    return;
                }
                boolean allow = false;
                JSONArray rules = result.optJSONArray("rules");
                if (rules != null) {
                    for (int i = 0; i < rules.length(); i++) {
                        JSONObject rule = rules.optJSONObject(i);
                        if (rule == null) continue;
                        String type = rule.optString("@type");
                        if ("userPrivacySettingRuleAllowAll".equals(type)) allow = true;
                        if ("userPrivacySettingRuleRestrictAll".equals(type)) allow = false;
                    }
                }
                ignore[0] = true;
                toggle.setChecked(allow);
                ignore[0] = false;
                toggle.setEnabled(true);
            });
            toggle.setOnCheckedChangeListener((button, checked) -> {
                if (ignore[0]) return;
                setPrivacyRule(settingType, checked, toggle, ignore);
            });
        } catch (Exception e) {
            toggle.setEnabled(false);
        }
    }

    private void setPrivacyRule(String settingType, boolean allow, final Switch toggle, final boolean[] ignore) {
        try {
            JSONObject rule = new JSONObject().put("@type", allow
                    ? "userPrivacySettingRuleAllowAll" : "userPrivacySettingRuleRestrictAll");
            JSONObject request = new JSONObject().put("@type", "setUserPrivacySettingRules")
                    .put("setting", new JSONObject().put("@type", settingType))
                    .put("rules", new JSONArray().put(rule));
            toggle.setEnabled(false);
            TdLibManager.getInstance().requestAction(request, (tag, result) -> {
                if (isFinishing()) return;
                toggle.setEnabled(true);
                if (result == null || "error".equals(result.optString("@type"))) {
                    ignore[0] = true;
                    toggle.setChecked(!allow);
                    ignore[0] = false;
                    Toast.makeText(this, result == null ? "Telegram did not answer."
                            : result.optString("message", "Could not update privacy setting."),
                            Toast.LENGTH_SHORT).show();
                }
            });
        } catch (Exception e) {
            Toast.makeText(this, "Could not update privacy setting.", Toast.LENGTH_SHORT).show();
        }
    }

    private void showBlockedUsers() {
        try {
            JSONObject request = new JSONObject().put("@type", "getBlockedMessageSenders")
                    .put("block_list", new JSONObject().put("@type", "blockListMain"))
                    .put("offset", 0).put("limit", 100);
            TdLibManager.getInstance().requestAction(request, (tag, result) -> {
                if (isFinishing()) return;
                if (result == null || result.optJSONArray("senders") == null) {
                    Toast.makeText(this, "Could not load blocked users.", Toast.LENGTH_SHORT).show();
                    return;
                }
                final JSONArray senders = result.optJSONArray("senders");
                final List<JSONObject> ids = new ArrayList<>();
                final List<String> labels = new ArrayList<>();
                final TdLibManager manager = TdLibManager.getInstance();
                for (int i = 0; i < senders.length(); i++) {
                    JSONObject sender = senders.optJSONObject(i);
                    if (sender == null) continue;
                    ids.add(sender);
                    String label;
                    String type = sender.optString("@type");
                    if ("messageSenderUser".equals(type) || sender.has("user_id")) {
                        long uid = sender.optLong("user_id", 0L);
                        String name = manager.getKnownUserName(uid);
                        label = name.isEmpty() ? "User #" + uid : name;
                    } else {
                        long cid = sender.optLong("chat_id", 0L);
                        org.hologram.messenger.model.ChatItem chat = manager.getChat(cid);
                        label = chat != null && chat.title != null && !chat.title.isEmpty() ? chat.title : "Chat #" + cid;
                    }
                    labels.add(label);
                }
                if (labels.isEmpty()) {
                    Toast.makeText(this, "No blocked users.", Toast.LENGTH_SHORT).show();
                    return;
                }
                new AlertDialog.Builder(this).setTitle("Blocked users")
                        .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                            final JSONObject sender = ids.get(which);
                            new AlertDialog.Builder(this).setTitle(labels.get(which))
                                    .setMessage("Unblock this sender?")
                                    .setNegativeButton(android.R.string.cancel, null)
                                    .setPositiveButton("Unblock", (d, w) -> {
                                        try {
                                            JSONObject req = new JSONObject().put("@type", "setMessageSenderBlockList")
                                                    .put("sender_id", sender).put("block_list", JSONObject.NULL);
                                            TdLibManager.getInstance().requestAction(req, (t, res) -> {
                                                if (isFinishing()) return;
                                                Toast.makeText(this, res != null && "ok".equals(res.optString("@type"))
                                                        ? "Unblocked." : "Could not unblock this sender.",
                                                        Toast.LENGTH_SHORT).show();
                                            });
                                        } catch (Exception ignored) {}
                                    }).show();
                        }).setNegativeButton(android.R.string.cancel, null).show();
            });
        } catch (Exception e) {
            Toast.makeText(this, "Could not load blocked users.", Toast.LENGTH_SHORT).show();
        }
    }

    private void promptSetPasscode(final CompoundButton revertToggle, final boolean enabling, final boolean[] ignore) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        form.setPadding(pad, dp(8), pad, dp(8));
        final EditText first = new EditText(this);
        first.setHint("New PIN (4-8 digits)");
        first.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        final EditText second = new EditText(this);
        second.setHint("Repeat PIN");
        second.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        form.addView(first);
        form.addView(second);
        final Runnable revert = () -> {
            if (enabling && revertToggle != null) {
                if (ignore != null) ignore[0] = true;
                revertToggle.setChecked(false);
                if (ignore != null) ignore[0] = false;
            }
        };
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Set app passcode")
                .setView(form)
                .setNegativeButton(android.R.string.cancel, (d, w) -> revert.run())
                .setOnCancelListener(d -> revert.run())
                .setPositiveButton("Save", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String pin = first.getText().toString();
            String repeat = second.getText().toString();
            if (pin.length() < 4 || pin.length() > 8) {
                first.setError("Use 4 to 8 digits.");
                return;
            }
            if (!pin.equals(repeat)) {
                second.setError("PINs do not match.");
                return;
            }
            if (!PasscodeManager.setPasscode(this, pin)) {
                Toast.makeText(this, "Could not save the passcode.", Toast.LENGTH_SHORT).show();
                return;
            }
            Toast.makeText(this, "App passcode enabled.", Toast.LENGTH_SHORT).show();
            dialog.dismiss();
            recreate();
        });
    }

    private void promptDisablePasscode(final CompoundButton revertToggle, final boolean[] ignore) {
        final EditText input = new EditText(this);
        input.setHint("Current PIN");
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        final Runnable revert = () -> {
            if (ignore != null) ignore[0] = true;
            revertToggle.setChecked(true);
            if (ignore != null) ignore[0] = false;
        };
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Disable app passcode")
                .setView(input)
                .setNegativeButton(android.R.string.cancel, (d, w) -> revert.run())
                .setOnCancelListener(d -> revert.run())
                .setPositiveButton("Disable", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!PasscodeManager.verify(this, input.getText().toString())) {
                input.setError("Wrong PIN.");
                return;
            }
            PasscodeManager.clear(this);
            Toast.makeText(this, "App passcode disabled.", Toast.LENGTH_SHORT).show();
            dialog.dismiss();
            recreate();
        });
    }

    private String timeoutLabel(int seconds) {
        if (seconds <= 0) return "Immediately";
        if (seconds < 60) return seconds + " seconds";
        return (seconds / 60) + " minute" + (seconds >= 120 ? "s" : "");
    }

    private void showTimeoutDialog() {
        final int[] values = {0, 30, 60, 300};
        final String[] labels = {"Immediately", "30 seconds", "1 minute", "5 minutes"};
        int current = PasscodeManager.lockTimeoutSeconds(this);
        int checked = 0;
        for (int i = 0; i < values.length; i++) if (values[i] == current) checked = i;
        new AlertDialog.Builder(this).setTitle("Auto-lock timeout")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    PasscodeManager.setLockTimeoutSeconds(this, values[which]);
                    dialog.dismiss();
                    recreate();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    // ------------------------------------------------------ Notifications
    private void buildNotifications() {
        addSection("NOTIFICATION SCOPES");
        addSmallText("Mute or unmute Telegram notification scopes stored on your account.");
        addScopeSwitch("Private chats", "notificationSettingsScopePrivateChats");
        addScopeSwitch("Groups", "notificationSettingsScopeGroupChats");
        addScopeSwitch("Channels", "notificationSettingsScopeChannelChats");
        addDivider();
        addButton("Unmute all scopes", v -> unmuteAllScopes());
        addSmallText("Per-chat mute settings can also be changed from a chat's menu.");
    }

    private void addScopeSwitch(final String title, final String scopeType) {
        final boolean[] ignore = {false};
        final Switch toggle = addSwitch(title, "Mute notifications for this scope", false, null);
        toggle.setEnabled(false);
        try {
            JSONObject request = new JSONObject().put("@type", "getScopeNotificationSettings")
                    .put("scope", new JSONObject().put("@type", scopeType));
            TdLibManager.getInstance().requestAction(request, (tag, result) -> {
                if (isFinishing() || result == null) return;
                boolean muted = result.optInt("mute_for", 0) > 0;
                ignore[0] = true;
                toggle.setChecked(muted);
                ignore[0] = false;
                toggle.setEnabled(true);
            });
            toggle.setOnCheckedChangeListener((button, checked) -> {
                if (ignore[0]) return;
                setScopeMuted(scopeType, checked, toggle, ignore);
            });
        } catch (Exception e) {
            toggle.setEnabled(false);
        }
    }

    private JSONObject scopeNotificationSettings(boolean muted) throws Exception {
        return new JSONObject()
                .put("@type", "scopeNotificationSettings")
                .put("mute_for", muted ? Integer.MAX_VALUE : 0)
                .put("sound_id", muted ? 0L : 1L)
                .put("show_preview", true)
                .put("use_default_mute_stories", true)
                .put("mute_stories", false)
                .put("story_sound_id", 0L)
                .put("show_story_poster", true)
                .put("disable_pinned_message_notifications", false)
                .put("disable_mention_notifications", false);
    }

    private void setScopeMuted(final String scopeType, boolean muted, final Switch toggle, final boolean[] ignore) {
        try {
            JSONObject request = new JSONObject().put("@type", "setScopeNotificationSettings")
                    .put("scope", new JSONObject().put("@type", scopeType))
                    .put("notification_settings", scopeNotificationSettings(muted));
            toggle.setEnabled(false);
            TdLibManager.getInstance().requestAction(request, (tag, result) -> {
                if (isFinishing()) return;
                toggle.setEnabled(true);
                if (result == null || "error".equals(result.optString("@type"))) {
                    ignore[0] = true;
                    toggle.setChecked(!muted);
                    ignore[0] = false;
                    Toast.makeText(this, result == null ? "Telegram did not answer."
                            : result.optString("message", "Could not update notifications."),
                            Toast.LENGTH_SHORT).show();
                }
            });
        } catch (Exception e) {
            Toast.makeText(this, "Could not update notifications.", Toast.LENGTH_SHORT).show();
        }
    }

    private void unmuteAllScopes() {
        String[] scopes = {"notificationSettingsScopePrivateChats", "notificationSettingsScopeGroupChats",
                "notificationSettingsScopeChannelChats"};
        for (String scope : scopes) {
            try {
                JSONObject request = new JSONObject().put("@type", "setScopeNotificationSettings")
                        .put("scope", new JSONObject().put("@type", scope))
                        .put("notification_settings", scopeNotificationSettings(false));
                TdLibManager.getInstance().requestAction(request, (tag, result) -> {});
            } catch (Exception ignored) {}
        }
        Toast.makeText(this, "Unmute requested for all scopes.", Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------- Data & Storage
    private void buildData() {
        final TextView storageStats = addSectionText("STORAGE", "Storage usage: loading...");
        requestStorageStats(storageStats);
        addButton("Optimize TDLib storage", v -> {
            TdLibManager.getInstance().optimizeStorage();
            Toast.makeText(this, "Storage optimization requested.", Toast.LENGTH_SHORT).show();
            requestStorageStats(storageStats);
        });
        addButton("Auto-download settings", v -> showAutoDownloadSettings());
        addButton("WARP & Proxy settings", v -> startActivity(new Intent(this, ProxySettingsActivity.class)));

        addSection("MEMORY & CACHE");
        final TextView heap = addSmallText(heapSummary());
        final EditText photoLimit = addEditText("Photo cache limit (MB)", MemoryBudget.photoMb(),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        final EditText ramLimit = addEditText("App RAM target (MB)", MemoryBudget.ramMb(),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        addSmallText(getString(R.string.memory_limits_help));
        addButton(getString(R.string.memory_save_limits), v -> {
            String photo = readLimit(photoLimit);
            String ram = readLimit(ramLimit);
            if (photo == null || ram == null) return;
            MemoryBudget.save(this, photo, ram);
            BitmapMemoryCache.getInstance().applyLimits();
            TdLibManager manager = TdLibManager.getInstance();
            manager.applyMemoryBudget();
            if (MemoryBudget.isOverRamTarget()) {
                BitmapMemoryCache.getInstance().clear();
                manager.trimMemoryCaches();
            }
            photoLimit.setText(photo);
            ramLimit.setText(ram);
            heap.setText(heapSummary());
            Toast.makeText(this, R.string.memory_limits_saved, Toast.LENGTH_SHORT).show();
        });
        addButton("Trim RAM & clear image cache", v -> {
            BitmapMemoryCache.getInstance().clear();
            TdLibManager.getInstance().trimMemoryCaches();
            heap.setText(heapSummary());
            Toast.makeText(this, "Memory caches cleared.", Toast.LENGTH_SHORT).show();
        });
    }

    private TextView addSectionText(String sectionTitle, String text) {
        addSection(sectionTitle);
        return addText(text);
    }

    private String heapSummary() {
        return getString(R.string.java_heap_usage, MemoryBudget.usedJavaBytes() / MemoryBudget.MB,
                Runtime.getRuntime().maxMemory() / MemoryBudget.MB);
    }

    private String readLimit(EditText field) {
        try {
            return MemoryBudget.normalize(field.getText().toString());
        } catch (NumberFormatException e) {
            field.setError(getString(R.string.memory_invalid_limit));
            return null;
        }
    }

    private void requestStorageStats(final TextView target) {
        try {
            JSONObject request = new JSONObject().put("@type", "getStorageStatistics").put("chat_limit", 0);
            TdLibManager.getInstance().requestAction(request, (tag, result) -> {
                if (isFinishing()) return;
                if (result == null || !"storageStatistics".equals(result.optString("@type"))) {
                    target.setText("Storage usage: unavailable.");
                    return;
                }
                long size = result.optLong("size", 0L);
                int count = result.optInt("count", 0);
                target.setText("Storage used: " + formatBytes(size) + "\nStored chats/messages/files: " + count);
            });
        } catch (Exception e) {
            target.setText("Storage usage: unavailable.");
        }
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb);
        return String.format(Locale.US, "%.2f GB", mb / 1024.0);
    }

    private void showAutoDownloadSettings() {
        try {
            JSONObject request = new JSONObject().put("@type", "getAutoDownloadSettingsPresets");
            TdLibManager.getInstance().requestAction(request, (tag, result) -> {
                if (isFinishing()) return;
                if (result == null) {
                    Toast.makeText(this, "Could not load auto-download settings.", Toast.LENGTH_SHORT).show();
                    return;
                }
                StringBuilder out = new StringBuilder();
                appendPreset(out, "Low", result.optJSONObject("low"));
                appendPreset(out, "Medium", result.optJSONObject("medium"));
                appendPreset(out, "High", result.optJSONObject("high"));
                new AlertDialog.Builder(this).setTitle("Auto-download presets")
                        .setMessage(out.toString())
                        .setPositiveButton(android.R.string.ok, null).show();
            });
        } catch (Exception e) {
            Toast.makeText(this, "Could not load auto-download settings.", Toast.LENGTH_SHORT).show();
        }
    }

    private static void appendPreset(StringBuilder out, String name, JSONObject preset) {
        if (preset == null) return;
        if (out.length() > 0) out.append("\n\n");
        out.append(name).append(":\n");
        out.append("  Enabled: ").append(preset.optBoolean("is_auto_download_enabled", true) ? "yes" : "no").append('\n');
        out.append("  Photos ≤ ").append(formatBytes(preset.optLong("max_photo_file_size", 0L))).append('\n');
        out.append("  Videos ≤ ").append(formatBytes(preset.optLong("max_video_file_size", 0L))).append('\n');
        out.append("  Files ≤ ").append(formatBytes(preset.optLong("max_other_file_size", 0L)));
    }

    // -------------------------------------------------------------- Chat settings
    private void buildChat() {
        addSection("MESSAGE DISPLAY");
        final String[] labels = {"80%", "90%", "100%", "110%", "125%", "150%"};
        final float[] values = {0.8f, 0.9f, 1.0f, 1.1f, 1.25f, 1.5f};
        final Button[] textSizeButton = new Button[1];
        textSizeButton[0] = addButton("Message text size: " + Math.round(SettingsStore.textScale() * 100) + "%", v -> {
            int checked = 2;
            for (int i = 0; i < values.length; i++) {
                if (Math.abs(values[i] - SettingsStore.textScale()) < 0.01f) { checked = i; break; }
            }
            new AlertDialog.Builder(this).setTitle("Message text size")
                    .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                        SettingsStore.setTextScale(this, values[which]);
                        textSizeButton[0].setText("Message text size: " + labels[which]);
                        dialog.dismiss();
                        Toast.makeText(this, "Text size saved.", Toast.LENGTH_SHORT).show();
                    }).setNegativeButton(android.R.string.cancel, null).show();
        });
        addSwitch("Send with Enter", "Pressing Enter sends the message; Shift+Enter inserts a new line",
                SettingsStore.sendOnEnter(), (button, checked) -> SettingsStore.setSendOnEnter(this, checked));
        addSwitch("Show sender profile photos", "Show rounded-square sender avatars next to incoming messages",
                SettingsStore.showSenderAvatars(), (button, checked) -> SettingsStore.setShowSenderAvatars(this, checked));
        addSwitch("Telegram reactions", "Show reaction chips and allow adding/removing reactions",
                SettingsStore.reactionsEnabled(), (button, checked) -> SettingsStore.setReactionsEnabled(this, checked));
        addSection("MEDIA");
        addSwitch("Save to gallery", "Allow saving received media to Downloads/gallery from the viewer",
                SettingsStore.saveToGallery(), (button, checked) -> SettingsStore.setSaveToGallery(this, checked));
        addSmallText("Received media is always saved explicitly through the media viewer's Save action.");
    }

    // -------------------------------------------------------------------- Devices
    private void buildDevices() {
        addSection("DEVICES");
        addSmallText("Active Telegram sessions signed in to your account. Terminate any session you do not recognize.");
        final TextView status = addText("Tap below to load active sessions.");
        addButton("Show active sessions", v -> loadSessions(status));
        addButton("Refresh", v -> loadSessions(status));
    }

    private void loadSessions(final TextView status) {
        status.setText("Loading active sessions...");
        try {
            JSONObject request = new JSONObject().put("@type", "getActiveSessions");
            TdLibManager.getInstance().requestAction(request, (tag, result) -> {
                if (isFinishing()) return;
                if (result == null || result.optJSONArray("sessions") == null) {
                    status.setText("Could not load active sessions.");
                    Toast.makeText(this, "Could not load active sessions.", Toast.LENGTH_SHORT).show();
                    return;
                }
                final JSONArray sessions = result.optJSONArray("sessions");
                final List<String> labels = new ArrayList<>();
                final List<JSONObject> objects = new ArrayList<>();
                for (int i = 0; i < sessions.length(); i++) {
                    JSONObject s = sessions.optJSONObject(i);
                    if (s == null) continue;
                    objects.add(s);
                    StringBuilder label = new StringBuilder();
                    if (s.optBoolean("is_current", false)) label.append("[Current] ");
                    String app = s.optString("application_name", s.optString("platform", "Session"));
                    String ver = s.optString("application_version", "");
                    label.append(app).append(ver.isEmpty() ? "" : " " + ver);
                    String model = s.optString("device_model", "");
                    if (!model.isEmpty()) label.append(" · ").append(model);
                    String ip = s.optString("ip_address", s.optString("ip", ""));
                    String location = s.optString("location", s.optString("country", ""));
                    if (!ip.isEmpty()) label.append("\n").append(ip).append(location.isEmpty() ? "" : " (" + location + ")");
                    long last = s.optLong("last_active_date", 0L);
                    if (last > 0) label.append("\nLast active: ").append(DateFormat.format("MMM d, yyyy HH:mm", last * 1000L));
                    labels.add(label.toString());
                }
                status.setText(labels.isEmpty() ? "No active sessions." : labels.size() + " active session(s).");
                if (labels.isEmpty()) return;
                new AlertDialog.Builder(this).setTitle("Active sessions")
                        .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                            final JSONObject s = objects.get(which);
                            if (s.optBoolean("is_current", false)) {
                                Toast.makeText(this, "This is the current session.", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            new AlertDialog.Builder(this).setTitle("Terminate session")
                                    .setMessage(labels.get(which))
                                    .setNegativeButton(android.R.string.cancel, null)
                                    .setPositiveButton("Terminate", (d, w) -> terminateSession(s, status))
                                    .show();
                        }).setNegativeButton(android.R.string.cancel, null).show();
            });
        } catch (Exception e) {
            status.setText("Could not load active sessions.");
        }
    }

    private void terminateSession(JSONObject session, final TextView status) {
        try {
            long id = session.optLong("id", 0L);
            if (id == 0L) {
                Toast.makeText(this, "Could not terminate this session.", Toast.LENGTH_SHORT).show();
                return;
            }
            JSONObject request = new JSONObject().put("@type", "terminateSession").put("session_id", id);
            TdLibManager.getInstance().requestAction(request, (tag, result) -> {
                if (isFinishing()) return;
                if (result != null && "ok".equals(result.optString("@type"))) {
                    Toast.makeText(this, "Session terminated.", Toast.LENGTH_SHORT).show();
                    loadSessions(status);
                } else {
                    Toast.makeText(this, result == null ? "Telegram did not answer."
                            : result.optString("message", "Could not terminate session."), Toast.LENGTH_SHORT).show();
                }
            });
        } catch (Exception e) {
            Toast.makeText(this, "Could not terminate session.", Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------ Stickers & Emoji
    private void buildStickers() {
        addSection("ANIMATION");
        addSwitch("Animate stickers", "Play TGS/Lottie sticker animations", AnimationSettings.enabled(false),
                (button, checked) -> AnimationSettings.set(this, false, checked));
        addSwitch("Animate premium emoji", "Play animated custom emoji", AnimationSettings.enabled(true),
                (button, checked) -> AnimationSettings.set(this, true, checked));
        addSection("STICKER PACKS");
        addSmallText("Installed sticker packs and premium emoji are managed through Stickers & emoji in any chat. "
                + "HoloGram renders WebP, TGS/Lottie and standard custom emoji assets from Telegram.");
        addSmallText("Premium stickers and emoji from packs on your account are displayed when Telegram provides their files.");
    }

    // ------------------------------------------------------------------ Language
    private void buildLanguage() {
        addSection("LANGUAGE");
        addSmallText("Current: " + LocaleManager.displayName(this) + ". Restarting HoloGram applies the locale to all screens.");
        final String current = SettingsStore.languageCode(this);
        for (int i = 0; i < LocaleManager.CODES.length; i++) {
            final String code = LocaleManager.CODES[i];
            final String name = LocaleManager.NAMES[i];
            addNavRow(name, code.equals(current) ? "Selected" : "", v -> {
                SettingsStore.setLanguageCode(this, code);
                Locale locale = code.isEmpty() ? Locale.getDefault() : new Locale(code);
                Locale.setDefault(locale);
                Configuration config = new Configuration(getResources().getConfiguration());
                config.locale = locale;
                getResources().updateConfiguration(config, getResources().getDisplayMetrics());
                Toast.makeText(this, "Language set to " + name + ".", Toast.LENGTH_SHORT).show();
                recreate();
            });
        }
    }

    // ------------------------------------------------------------------- Premium
    private void buildPremium() {
        addSection("TELEGRAM PREMIUM STATUS");
        final TextView status = addText("Checking Telegram Premium status...");
        try {
            JSONObject request = new JSONObject().put("@type", "getMe");
            TdLibManager.getInstance().requestAction(request, (tag, result) -> {
                if (isFinishing()) return;
                if (result == null || !"user".equals(result.optString("@type"))) {
                    status.setText("Could not load Premium status from Telegram.");
                    return;
                }
                boolean premium = result.optBoolean("is_premium", false);
                TdLibManager.getInstance().setMyPremiumStatus(premium);
                if (premium) {
                    status.setText("★ Telegram Premium: Active on this account.");
                } else {
                    status.setText("Telegram Premium: Not active on this account.");
                }
            });
        } catch (Exception e) {
            status.setText("Could not load Premium status.");
        }
        addButton("Refresh Premium status", v -> recreate());
        addButton("Open Telegram Premium", v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://telegram.org/blog/premium")));
            } catch (Exception e) {
                Toast.makeText(this, "No browser found.", Toast.LENGTH_SHORT).show();
            }
        });
        addSmallText("Telegram Premium itself is a server-side subscription. Larger uploads, faster downloads and "
                + "subscriber-only sending are enforced by Telegram and require an official Premium subscription.");

        addSection("HOLOGRAM CLIENT-SIDE FEATURE PACK");
        addSwitch("Enable client-side Premium features", "Toggles local spoiler masking and album grid grouping",
                SettingsStore.premiumClientPack(), (button, checked) -> SettingsStore.setPremiumClientPack(this, checked));
        addSmallText("Included locally: clickable spoilers, multi-photo albums, custom multi-select gallery, "
                + "premium emoji/sticker rendering when files are available, protected-content bypass, "
                + "view-once preservation, app passcode and extended settings.");
    }

    // ----------------------------------------------------------- Advanced & About
    private void buildAdvanced() {
        addSection("ABOUT");
        addText("HoloGram " + BuildConfig.VERSION_NAME + " (legacy)\nPackage: " + BuildConfig.APPLICATION_ID
                + "\nMinimum Android: 4.1 (API 16)\nNative ABIs: armeabi-v7a, arm64-v8a"
                + "\nTDLib: 1.8.72");
        addSmallText("Device: " + Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE);
        addSection("DIAGNOSTICS");
        final TextView heap = addText(heapSummary());
        addButton("Refresh memory stats", v -> heap.setText(heapSummary()));
        addButton("Trim RAM & optimize TDLib storage", v -> {
            BitmapMemoryCache.getInstance().clear();
            TdLibManager.getInstance().trimMemoryCaches();
            TdLibManager.getInstance().optimizeStorage();
            heap.setText(heapSummary());
            Toast.makeText(this, "Memory & storage optimized.", Toast.LENGTH_SHORT).show();
        });
        addButton("WARP & Proxy settings", v -> startActivity(new Intent(this, ProxySettingsActivity.class)));
        addSection("PRIVACY & VIEW-ONCE");
        addSwitch("Bypass protected content & keep view-once media",
                "Local client-side bypass for protected media", ThemeManager.isBypassProtected(),
                (button, checked) -> ThemeManager.setBypassProtected(this, checked));
        addDivider();
        addButton("Log Out", v -> {
            stopService(new Intent(this, MusicPlaybackService.class));
            TdLibManager.getInstance().logOut();
            Intent intent = new Intent(this, LoginActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(intent);
            finish();
        });
    }
}
