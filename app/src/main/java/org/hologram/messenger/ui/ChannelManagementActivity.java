package org.hologram.messenger.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.Toast;

import org.hologram.messenger.model.ChatItem;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.util.ProfilePhoto;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Admin-only channel management screen (visible from ChannelProfileActivity only to admins/owner). */
public class ChannelManagementActivity extends SettingsBaseActivity {
    public static final String EXTRA_CHAT_ID = "chat_id";
    public static final String EXTRA_SUPERGROUP_ID = "supergroup_id";
    private static final int REQ_CHAT_PHOTO = 301;

    private long chatId;
    private long supergroupId;
    private ChatItem chat;
    private boolean loading = true;
    private int pending;
    private String loadError;
    private String description = "";
    private long linkedChatId = 0L;
    private String linkedTitle = "";
    private boolean signMessages, hasProtected, hiddenMembers, aggressiveAntiSpam;

    private boolean isAdmin, isCreator;
    private boolean canChangeInfo, canPinMessages, canInviteUsers, canRestrictMembers;
    private boolean canPostMessages, canEditMessages, canDeleteMessages, canManageChat, canPromoteMembers;
    private boolean canHideMembers, canToggleAntiSpam;

    public static Intent intent(Context context, long chatId, long supergroupId) {
        return new Intent(context, ChannelManagementActivity.class)
                .putExtra(EXTRA_CHAT_ID, chatId)
                .putExtra(EXTRA_SUPERGROUP_ID, supergroupId);
    }

    @Override
    protected String pageTitle() {
        chatId = getIntent().getLongExtra(EXTRA_CHAT_ID, 0L);
        supergroupId = getIntent().getLongExtra(EXTRA_SUPERGROUP_ID, 0L);
        return "Channel management";
    }

    @Override
    protected void buildContent() {
        if (loading) {
            addSmallText("Loading channel permissions…");
            load();
            return;
        }
        render();
    }

    private void load() {
        chat = TdLibManager.getInstance().getChat(chatId);
        if (chat != null) {
            supergroupId = supergroupId != 0L ? supergroupId : chat.supergroupId;
            hasProtected = chat.hasProtectedContent;
        }
        if (supergroupId == 0L) {
            loading = false;
            loadError = "This chat does not support channel management.";
            content.removeAllViews();
            buildContent();
            return;
        }
        pending = 2;
        TdLibManager manager = TdLibManager.getInstance();
        try {
            manager.requestAction(new JSONObject().put("@type", "getSupergroup")
                    .put("supergroup_id", supergroupId), (tag, result) -> {
                if (isFinishing()) return;
                if (result != null) {
                    signMessages = result.optBoolean("sign_messages", false);
                    hiddenMembers = result.optBoolean("has_hidden_members", false);
                    parseMembership(result.optJSONObject("status"));
                } else {
                    loadError = "Could not load channel permissions.";
                }
                finishLoad();
            });
            manager.requestAction(new JSONObject().put("@type", "getSupergroupFullInfo")
                    .put("supergroup_id", supergroupId), (tag, result) -> {
                if (isFinishing()) return;
                if (result != null) {
                    description = result.optString("description", "");
                    linkedChatId = result.optLong("linked_chat_id", 0L);
                    canHideMembers = result.optBoolean("can_hide_members", false);
                    canToggleAntiSpam = result.optBoolean("can_toggle_aggressive_anti_spam", false);
                } else if (loadError == null) {
                    loadError = "Could not load channel details.";
                }
                finishLoad();
            });
        } catch (Exception e) {
            loading = false;
            loadError = "Could not load channel details.";
            content.removeAllViews();
            buildContent();
        }
    }

    private void finishLoad() {
        pending--;
        if (pending > 0) return;
        loading = false;
        content.removeAllViews();
        buildContent();
    }

    private void parseMembership(JSONObject status) {
        isAdmin = isCreator = false;
        if (status == null) return;
        String type = status.optString("@type", "");
        isCreator = "chatMemberStatusCreator".equals(type);
        isAdmin = isCreator || "chatMemberStatusAdministrator".equals(type);
        if (!isAdmin) return;
        JSONObject rights = isCreator ? null : status.optJSONObject("rights");
        canManageChat = isCreator || (rights != null && rights.optBoolean("can_manage_chat", false));
        canChangeInfo = isCreator || (rights != null && rights.optBoolean("can_change_info", false));
        canPinMessages = isCreator || (rights != null && rights.optBoolean("can_pin_messages", false));
        canInviteUsers = isCreator || (rights != null && rights.optBoolean("can_invite_users", false));
        canRestrictMembers = isCreator || (rights != null && rights.optBoolean("can_restrict_members", false));
        canPostMessages = isCreator || (rights != null && rights.optBoolean("can_post_messages", false));
        canEditMessages = isCreator || (rights != null && rights.optBoolean("can_edit_messages", false));
        canDeleteMessages = isCreator || (rights != null && rights.optBoolean("can_delete_messages", false));
        canPromoteMembers = isCreator || (rights != null && rights.optBoolean("can_promote_members", false));
    }

    private void render() {
        if (loadError != null) {
            addText(loadError);
            addButton("Retry", v -> {
                loadError = null;
                loading = true;
                content.removeAllViews();
                buildContent();
            });
            return;
        }
        if (!isAdmin) {
            addText("You don't have permission to manage this channel.");
            addSmallText("Only channel owners and administrators with management rights can change these settings.");
            return;
        }
        chat = TdLibManager.getInstance().getChat(chatId);
        addSection("CHANNEL INFO");
        if (canChangeInfo) {
            addNavRow("Channel name", chat == null ? "" : chat.title, v -> editName());
            addNavRow("Description", description.isEmpty() ? "No description" : description, v -> editDescription());
            addButton("Change channel photo", v -> pickPhoto());
            addNavRow("Discussion group", linkedChatId == 0L ? "Not set" : (linkedTitle.isEmpty() ? "Chat #" + linkedChatId : linkedTitle),
                    v -> discussionDialog());
        } else {
            addSmallText("You don't have permission to edit channel info.");
        }

        addSection("CHANNEL SETTINGS");
        addToggle("Sign messages", "Show the channel name as signature on posts", signMessages,
                req -> new JSONObject().put("@type", "toggleSupergroupSignMessages")
                        .put("supergroup_id", supergroupId).put("sign_messages", req).put("show_message_sender", req));
        addToggle("Protected content", "Disable forwarding and saving of channel posts", hasProtected,
                req -> new JSONObject().put("@type", "toggleChatHasProtectedContent")
                        .put("chat_id", chatId).put("has_protected_content", req));
        if (canHideMembers || canChangeInfo) {
            addToggle("Hide members list", "Only administrators can see the member list", hiddenMembers,
                    req -> new JSONObject().put("@type", "toggleSupergroupHasHiddenMembers")
                            .put("supergroup_id", supergroupId).put("has_hidden_members", req));
        }
        if (canToggleAntiSpam) {
            addToggle("Aggressive anti-spam", "Enable Telegram's aggressive anti-spam checks", aggressiveAntiSpam,
                    req -> new JSONObject().put("@type", "toggleSupergroupHasAggressiveAntiSpamEnabled")
                            .put("supergroup_id", supergroupId).put("has_aggressive_anti_spam_enabled", req));
        }
        if (canInviteUsers) {
            addButton("Create invite link", v -> createInviteLink());
        }
        if (canRestrictMembers || canPromoteMembers || canDeleteMessages) {
            addSection("ADMINISTRATION");
            addSmallText("Your admin rights: "
                    + (canManageChat ? "manage chat · " : "")
                    + (canChangeInfo ? "change info · " : "")
                    + (canPostMessages ? "post messages · " : "")
                    + (canEditMessages ? "edit messages · " : "")
                    + (canDeleteMessages ? "delete messages · " : "")
                    + (canRestrictMembers ? "restrict members · " : "")
                    + (canPromoteMembers ? "promote members" : ""));
        }
    }

    private interface ToggleRequest {
        JSONObject make(boolean checked) throws Exception;
    }

    private void addToggle(String title, String summary, boolean initial, final ToggleRequest builder) {
        final boolean[] ignore = {false};
        final Switch toggle = addSwitch(title, summary, initial, null);
        toggle.setOnCheckedChangeListener((button, checked) -> {
            if (ignore[0]) return;
            try {
                toggle.setEnabled(false);
                TdLibManager.getInstance().requestAction(builder.make(checked), (tag, result) -> {
                    if (isFinishing()) return;
                    toggle.setEnabled(true);
                    if (result != null && "ok".equals(result.optString("@type"))) {
                        Toast.makeText(this, "Saved.", Toast.LENGTH_SHORT).show();
                    } else {
                        ignore[0] = true;
                        toggle.setChecked(!checked);
                        ignore[0] = false;
                        Toast.makeText(this, result == null ? "Telegram did not answer."
                                : result.optString("message", "Could not update channel setting."),
                                Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Exception e) {
                ignore[0] = true;
                toggle.setChecked(!checked);
                ignore[0] = false;
                Toast.makeText(this, "Could not update channel setting.", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void editName() {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(chat == null ? "" : chat.title);
        input.setSelection(input.length());
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Channel name").setView(input)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Save", null).create();
        dialog.show();
        Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        save.setOnClickListener(v -> {
            String value = input.getText().toString().trim();
            if (value.isEmpty()) { input.setError("Enter a name."); return; }
            try {
                requestOk(new JSONObject().put("@type", "setChatTitle").put("chat_id", chatId).put("title", value),
                        dialog, "Channel name updated.");
            } catch (Exception ignored) {}
        });
    }

    private void editDescription() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(3);
        input.setMaxLines(8);
        input.setText(description);
        input.setSelection(input.length());
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Channel description").setView(input)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Save", null).create();
        dialog.show();
        Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        save.setOnClickListener(v -> {
            String value = input.getText().toString().trim();
            try {
                requestOk(new JSONObject().put("@type", "setChatDescription").put("chat_id", chatId)
                        .put("description", value), dialog, "Description updated.");
            } catch (Exception ignored) {}
        });
    }

    private void requestOk(final JSONObject request, final AlertDialog dialog, final String success) {
        String tag = TdLibManager.getInstance().requestAction(request, (t, result) -> {
            if (isFinishing()) return;
            if (result != null && "ok".equals(result.optString("@type"))) {
                if (dialog != null && dialog.isShowing()) dialog.dismiss();
                Toast.makeText(this, success, Toast.LENGTH_SHORT).show();
                TdLibManager.getInstance().fetchChat(chatId);
                recreate();
            } else {
                Toast.makeText(this, result == null ? "Telegram did not answer."
                        : result.optString("message", "Could not update channel."), Toast.LENGTH_SHORT).show();
            }
        });
        if (tag == null) Toast.makeText(this, "Could not update channel.", Toast.LENGTH_SHORT).show();
    }

    private void pickPhoto() {
        Intent pick = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*")
                .addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(pick, REQ_CHAT_PHOTO);
        } catch (Exception e) {
            try {
                startActivityForResult(new Intent(Intent.ACTION_PICK,
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI), REQ_CHAT_PHOTO);
            } catch (Exception ignored) {
                Toast.makeText(this, "No image picker found.", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_CHAT_PHOTO || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        final Context app = getApplicationContext();
        new Thread(() -> {
            File photo = null;
            try { photo = ProfilePhoto.prepare(app, uri); }
            catch (IOException | RuntimeException | OutOfMemoryError ignored) {}
            final File ready = photo;
            runOnUiThread(() -> {
                if (isFinishing()) { if (ready != null) ready.delete(); return; }
                if (ready == null) {
                    Toast.makeText(this, "Could not prepare the selected photo.", Toast.LENGTH_SHORT).show();
                    return;
                }
                try {
                    JSONObject inputPhoto = new JSONObject().put("@type", "inputFileLocal")
                            .put("path", ready.getAbsolutePath());
                    JSONObject request = new JSONObject().put("@type", "setChatPhoto").put("chat_id", chatId)
                            .put("photo", new JSONObject().put("@type", "inputChatPhotoStatic").put("photo", inputPhoto));
                    String tag = TdLibManager.getInstance().requestAction(request, (t, result) -> {
                        ready.delete();
                        if (isFinishing()) return;
                        if (result != null && "ok".equals(result.optString("@type"))) {
                            Toast.makeText(this, "Channel photo updated.", Toast.LENGTH_SHORT).show();
                            TdLibManager.getInstance().fetchChat(chatId);
                        } else {
                            Toast.makeText(this, result == null ? "Telegram did not answer."
                                    : result.optString("message", "Could not update channel photo."),
                                    Toast.LENGTH_SHORT).show();
                        }
                    });
                    if (tag == null) {
                        ready.delete();
                        Toast.makeText(this, "Could not update channel photo.", Toast.LENGTH_SHORT).show();
                    }
                } catch (Exception e) {
                    ready.delete();
                    Toast.makeText(this, "Could not update channel photo.", Toast.LENGTH_SHORT).show();
                }
            });
        }, "ChannelPhoto").start();
    }

    private void discussionDialog() {
        final String[] options = {"Choose an existing group", "Enter chat ID", "Remove discussion group"};
        new AlertDialog.Builder(this).setTitle("Discussion group").setItems(options, (dialog, which) -> {
            if (which == 0) chooseDiscussionGroup();
            else if (which == 1) enterDiscussionChatId();
            else setDiscussionGroup(0L);
        }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private void chooseDiscussionGroup() {
        final List<ChatItem> candidates = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        for (ChatItem candidate : TdLibManager.getInstance().getKnownChats()) {
            if (candidate.id == chatId || candidate.isChannel || candidate.supergroupId == 0L) continue;
            candidates.add(candidate);
            names.add(candidate.title + "  (ID " + candidate.id + ")");
        }
        if (names.isEmpty()) {
            Toast.makeText(this, "No suitable supergroups found. Use Enter chat ID.", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Choose discussion group")
                .setItems(names.toArray(new String[0]), (d, which) -> setDiscussionGroup(candidates.get(which).id))
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private void enterDiscussionChatId() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint("Supergroup chat ID");
        new AlertDialog.Builder(this).setTitle("Discussion chat ID").setView(input)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Set", (d, w) -> {
                    try {
                        long id = Long.parseLong(input.getText().toString().trim());
                        setDiscussionGroup(id);
                    } catch (NumberFormatException e) {
                        Toast.makeText(this, "Enter a numeric chat ID.", Toast.LENGTH_SHORT).show();
                    }
                }).show();
    }

    private void setDiscussionGroup(long targetChatId) {
        try {
            linkedChatId = targetChatId;
            requestOk(new JSONObject().put("@type", "setChatDiscussionGroup")
                    .put("chat_id", chatId).put("discussion_chat_id", targetChatId), null,
                    targetChatId == 0L ? "Discussion group removed." : "Discussion group updated.");
        } catch (Exception ignored) {}
    }

    private void createInviteLink() {
        try {
            TdLibManager.getInstance().requestAction(new JSONObject().put("@type", "createChatInviteLink")
                    .put("chat_id", chatId).put("name", "").put("expiration_date", 0)
                    .put("member_limit", 0).put("creates_join_request", false), (tag, result) -> {
                if (isFinishing()) return;
                String link = result == null ? "" : result.optString("invite_link", "");
                if (link.isEmpty()) {
                    Toast.makeText(this, result == null ? "Could not create invite link."
                            : result.optString("message", "Could not create invite link."), Toast.LENGTH_SHORT).show();
                    return;
                }
                new AlertDialog.Builder(this).setTitle("Invite link").setMessage(link)
                        .setPositiveButton(android.R.string.ok, null).show();
            });
        } catch (Exception ignored) {}
    }
}
