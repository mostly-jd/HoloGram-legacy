package org.hologram.messenger.ui;

import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.util.PrivacyRules;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Map;

/** Detail screen for one Telegram privacy setting: base audience plus excluded/allowed users and chats. */
public class PrivacySettingActivity extends SettingsBaseActivity {
    public static final String EXTRA_SETTING = "setting_type";
    public static final String EXTRA_TITLE = "setting_title";
    private static final int REQ_PICK_EXCEPTIONS = 71;

    private String settingType;
    private String settingTitle;
    private PrivacyRules rules;
    private boolean loaded;
    private String loadError;

    public static Intent intent(Context context, String settingType, String title) {
        return new Intent(context, PrivacySettingActivity.class)
                .putExtra(EXTRA_SETTING, settingType)
                .putExtra(EXTRA_TITLE, title);
    }

    @Override
    protected String pageTitle() {
        settingType = getIntent().getStringExtra(EXTRA_SETTING);
        settingTitle = getIntent().getStringExtra(EXTRA_TITLE);
        return settingTitle == null ? "Privacy" : settingTitle;
    }

    @Override
    protected void buildContent() {
        if (!loaded) {
            addSmallText("Loading privacy rules from Telegram…");
            load();
            return;
        }
        render();
    }

    private void load() {
        try {
            JSONObject request = new JSONObject().put("@type", "getUserPrivacySettingRules")
                    .put("setting", new JSONObject().put("@type", settingType));
            TdLibManager.getInstance().requestAction(request, (tag, result) -> {
                if (isFinishing()) return;
                if (result == null || !"userPrivacySettingRules".equals(result.optString("@type"))) {
                    loadError = result == null ? "Telegram did not answer." :
                            result.optString("message", "Could not load privacy rules.");
                    loaded = true;
                    content.removeAllViews();
                    buildContent();
                    return;
                }
                rules = PrivacyRules.fromJson(result);
                rules.resolveNames();
                loaded = true;
                content.removeAllViews();
                render();
            });
        } catch (Exception e) {
            loadError = "Could not load privacy rules.";
            loaded = true;
            content.removeAllViews();
            buildContent();
        }
    }

    private void render() {
        if (loadError != null) {
            addText(loadError);
            addButton("Retry", v -> {
                loadError = null;
                loaded = false;
                content.removeAllViews();
                buildContent();
            });
            return;
        }
        if (rules == null) rules = new PrivacyRules();
        addSection("WHO CAN SEE / CONTACT YOU");
        addModeRow("Everybody", "Anyone on Telegram", PrivacyRules.MODE_EVERYBODY);
        addModeRow("My contacts", "Only people saved in your contacts", PrivacyRules.MODE_CONTACTS);
        addModeRow("Nobody", "Only the people and chats you allow below", PrivacyRules.MODE_NOBODY);

        addSection(rules.exceptionSectionTitle());
        addSmallText(rules.exceptionHelp());
        if (rules.exceptions.isEmpty()) {
            addSmallText("No exceptions selected.");
        } else {
            ArrayList<PrivacyRules.Entry> entries = new ArrayList<>(rules.exceptions.values());
            for (PrivacyRules.Entry entry : entries) {
                final String key = entry.key();
                addNavRow(entry.name, (entry.isUser ? "Person" : "Chat") + " · Tap to remove", v -> {
                    rules.exceptions.remove(key);
                    content.removeAllViews();
                    render();
                });
            }
        }
        addButton("Add people or chats", v -> openPicker());
        addDivider();
        addButton("Save privacy settings", v -> save());
        addButton("Cancel", v -> finish());
    }

    private void addModeRow(String title, String summary, final int mode) {
        String shown = rules.mode == mode ? "✓ Selected" : summary;
        addNavRow(title, shown, v -> {
            rules.mode = mode;
            content.removeAllViews();
            render();
        });
    }

    private void openPicker() {
        ArrayList<String> tokens = new ArrayList<>();
        for (PrivacyRules.Entry entry : rules.exceptions.values()) tokens.add(PrivacyRules.token(entry));
        startActivityForResult(PrivacyExceptionPickerActivity.intent(this, tokens), REQ_PICK_EXCEPTIONS);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_EXCEPTIONS || resultCode != RESULT_OK || data == null || rules == null) return;
        ArrayList<String> tokens = data.getStringArrayListExtra(PrivacyExceptionPickerActivity.EXTRA_SELECTED);
        rules.exceptions.clear();
        for (PrivacyRules.Entry entry : PrivacyRules.parseTokens(tokens)) {
            entry.name = entry.name.isEmpty() ? (entry.isUser ? "User #" + entry.id : "Chat #" + entry.id) : entry.name;
            rules.exceptions.put(entry.key(), entry);
        }
        content.removeAllViews();
        render();
    }

    private void save() {
        try {
            JSONObject request = rules.toRequestJson(settingType);
            TdLibManager.getInstance().requestAction(request, (tag, result) -> {
                if (isFinishing()) return;
                if (result != null && "ok".equals(result.optString("@type"))) {
                    Toast.makeText(this, "Privacy settings saved.", Toast.LENGTH_SHORT).show();
                    setResult(RESULT_OK);
                    finish();
                } else {
                    Toast.makeText(this, result == null ? "Telegram did not answer."
                            : result.optString("message", "Could not save privacy settings."),
                            Toast.LENGTH_SHORT).show();
                }
            });
        } catch (Exception e) {
            Toast.makeText(this, "Could not save privacy settings.", Toast.LENGTH_SHORT).show();
        }
    }
}
