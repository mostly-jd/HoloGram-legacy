package org.hologram.messenger.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.hologram.messenger.R;
import org.hologram.messenger.adapter.ChatListAdapter;
import org.hologram.messenger.model.ChatFolder;
import org.hologram.messenger.model.ChatItem;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.net.ProxyManager;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.tdlib.UpdateListener;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Main Holo chat list screen with Apollo-style animated folder tabs and horizontal paging.
 */
public class MainActivity extends Activity implements UpdateListener {

    private static final int CHAT_PAGE_SIZE = 40;
    private static final int NO_FOLDER = Integer.MIN_VALUE;
    private static final String STATE_SELECTED_LIST = "selected_chat_list";
    private static final String[] INCLUDE_TYPES = {"include_contacts", "include_non_contacts", "include_groups",
            "include_channels", "include_bots"};
    private static final int[] INCLUDE_LABELS = {R.string.folder_contacts, R.string.folder_non_contacts,
            R.string.folder_groups, R.string.folder_channels, R.string.folder_bots};

    private FolderTabStrip tabStrip;
    private FolderPagerLayout pager;
    private View rootView;
    private Page activePage;
    private Page idlePage;
    private final List<ChatFolder> folderList = new ArrayList<>();
    private int selectedList;
    private int requestedAtCount = -1;
    private int editingFolder;
    private String savedRequest;
    private int pendingFolderId = NO_FOLDER;
    private int pendingTargetIndex = -1;
    private boolean pendingAnimatedSwitch;
    private String appliedThemeKey;

    private final class Page {
        final FrameLayout root;
        final ListView list;
        final TextView empty;
        final ChatListAdapter adapter;
        int folderId = NO_FOLDER;

        Page() {
            root = new FrameLayout(MainActivity.this);
            list = new ListView(MainActivity.this);
            list.setDivider(null);
            list.setDividerHeight(0);
            list.setFastScrollEnabled(true);
            list.setScrollingCacheEnabled(false);
            list.setCacheColorHint(ThemeManager.getCacheColorHint(MainActivity.this));
            empty = new TextView(MainActivity.this);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(16), dp(16), dp(16));
            empty.setTextSize(15);
            root.addView(list, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            FrameLayout.LayoutParams emptyParams = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
            root.addView(empty, emptyParams);
            list.setEmptyView(empty);
            adapter = new ChatListAdapter(MainActivity.this);
            list.setAdapter(adapter);
            list.setOnItemClickListener((parent, view, position, id) -> {
                ChatItem item = adapter.getItem(position);
                if (item != null) openChat(item);
            });
            list.setOnScrollListener(new AbsListView.OnScrollListener() {
                private boolean scrolling;

                @Override public void onScrollStateChanged(AbsListView view, int state) {
                    scrolling = state != SCROLL_STATE_IDLE;
                    if (!scrolling) requestedAtCount = -1;
                    else onScroll(view, view.getFirstVisiblePosition(), view.getChildCount(), adapter.getCount());
                }

                @Override public void onScroll(AbsListView view, int first, int visible, int total) {
                    TdLibManager manager = TdLibManager.getInstance();
                    if (scrolling && total > 0 && first + visible >= total - 5 && requestedAtCount != total
                            && folderId != NO_FOLDER && !manager.isChatListLoading(folderId) && !manager.isChatListFinished(folderId)) {
                        requestedAtCount = total;
                        manager.loadChats(folderId, CHAT_PAGE_SIZE);
                    }
                }
            });
            stylePage();
        }

        void stylePage() {
            int bg = ThemeManager.getContentBackgroundColor(MainActivity.this);
            root.setBackgroundColor(bg);
            list.setBackgroundColor(bg);
            list.setCacheColorHint(ThemeManager.getCacheColorHint(MainActivity.this));
            empty.setBackgroundColor(bg);
            empty.setTextColor(ThemeManager.getSecondaryTextColor(MainActivity.this));
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.applyTheme(this);
        super.onCreate(savedInstanceState);
        appliedThemeKey = ThemeManager.themeKey();
        setContentView(R.layout.activity_main);
        selectedList = savedInstanceState == null ? ChatFolder.MAIN : savedInstanceState.getInt(STATE_SELECTED_LIST);

        rootView = findViewById(R.id.root_main);
        tabStrip = (FolderTabStrip) findViewById(R.id.folder_tab_strip);
        pager = (FolderPagerLayout) findViewById(R.id.folder_pager);
        activePage = new Page();
        idlePage = new Page();
        pager.setPages(activePage.root, idlePage.root);
        pager.setListener(new FolderPagerLayout.Listener() {
            @Override public boolean onPrepareIncoming(int direction) {
                return prepareIncoming(direction);
            }

            @Override public void onDragProgress(int direction, float progress) {
                int start = tabStrip.getSelectedIndex();
                if (pendingAnimatedSwitch && pendingTargetIndex >= 0) {
                    float fraction = Math.min(1f, Math.abs(progress));
                    tabStrip.setPosition(start + (pendingTargetIndex - start) * fraction);
                } else {
                    tabStrip.setPosition(start + progress);
                }
            }

            @Override public void onPageSwitched(int direction) {
                completeFolderSwitch();
            }

            @Override public void onSwipeCancelled() {
                pendingFolderId = NO_FOLDER;
                pendingTargetIndex = -1;
                pendingAnimatedSwitch = false;
                tabStrip.snapTo(tabStrip.indexOfFolder(selectedList));
            }
        });
        tabStrip.setOnFolderTabSelectedListener(this::switchToFolderIndex);
        styleRoot();
    }

    private void styleRoot() {
        rootView.setBackgroundColor(ThemeManager.getContentBackgroundColor(this));
        if (activePage != null) activePage.stylePage();
        if (idlePage != null) idlePage.stylePage();
        tabStrip.refreshColors();
        View divider = findViewById(R.id.folder_tab_divider);
        if (divider != null) divider.setBackgroundColor(ThemeManager.getDividerColor(this));
    }

    private boolean prepareIncoming(int direction) {
        int currentIndex = tabStrip.getSelectedIndex();
        int targetIndex = currentIndex + direction;
        if (targetIndex < 0 || targetIndex >= folderList.size()) return false;
        int targetId = folderList.get(targetIndex).id;
        pendingFolderId = targetId;
        pendingTargetIndex = -1;
        pendingAnimatedSwitch = false;
        bindPage(idlePage, targetId, true);
        return true;
    }

    private void switchToFolderIndex(int index) {
        if (index < 0 || index >= folderList.size()) return;
        int currentIndex = tabStrip.getSelectedIndex();
        if (index == currentIndex) {
            if (activePage != null) activePage.list.setSelection(0);
            return;
        }
        if (pager.isAnimating() || pager.isDragging()) return;
        int targetId = folderList.get(index).id;
        int direction = index > currentIndex ? 1 : -1;
        pendingFolderId = targetId;
        pendingTargetIndex = index;
        pendingAnimatedSwitch = true;
        bindPage(idlePage, targetId, true);
        if (!pager.animateToPrepared(direction)) {
            pendingFolderId = NO_FOLDER;
            pendingTargetIndex = -1;
            pendingAnimatedSwitch = false;
        }
    }

    private void completeFolderSwitch() {
        int target = pendingFolderId;
        if (target == NO_FOLDER) {
            int current = tabStrip.getSelectedIndex();
            if (current >= 0 && current < folderList.size()) target = folderList.get(current).id;
        }
        pendingFolderId = NO_FOLDER;
        pendingTargetIndex = -1;
        pendingAnimatedSwitch = false;
        if (target != NO_FOLDER) selectedList = target;
        Page oldActive = activePage;
        activePage = idlePage;
        idlePage = oldActive;
        int index = tabStrip.indexOfFolder(selectedList);
        if (index >= 0) tabStrip.snapTo(index);
        bindPage(activePage, selectedList, false);
        requestedAtCount = -1;
        TdLibManager.getInstance().loadChats(selectedList, CHAT_PAGE_SIZE);
        invalidateOptionsMenu();
    }

    private void bindPage(Page page, int folderId, boolean resetScroll) {
        if (page == null) return;
        page.folderId = folderId;
        TdLibManager manager = TdLibManager.getInstance();
        page.stylePage();
        page.empty.setText(manager.isChatListLoading(folderId) ? R.string.folder_loading : R.string.folder_empty);
        page.adapter.setChats(manager.getSortedChats(folderId));
        if (resetScroll) page.list.setSelection(0);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!appliedThemeKey.equals(ThemeManager.themeKey())) {
            recreate();
            return;
        }
        TdLibManager.getInstance().addListener(this);
        refreshChatList();
        TdLibManager.getInstance().loadChats(selectedList, CHAT_PAGE_SIZE);
        updateActionBarSubtitle(TdLibManager.getInstance().getConnectionStateText());
    }

    @Override
    protected void onPause() {
        super.onPause();
        pager.cancelMotion(false);
        pendingFolderId = NO_FOLDER;
        pendingTargetIndex = -1;
        pendingAnimatedSwitch = false;
        TdLibManager.getInstance().cancelAction(savedRequest);
        savedRequest = null;
        editingFolder = 0;
        TdLibManager.getInstance().removeListener(this);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt(STATE_SELECTED_LIST, selectedList);
        super.onSaveInstanceState(state);
    }

    private List<ChatFolder> buildFolderList() {
        TdLibManager manager = TdLibManager.getInstance();
        List<ChatFolder> customs = manager.getChatFolders();
        int mainPosition = Math.max(0, Math.min(customs.size(), manager.getMainListPosition()));
        List<ChatFolder> result = new ArrayList<>(customs.size() + 2);
        for (int i = 0; i <= customs.size(); i++) {
            if (i == mainPosition) result.add(new ChatFolder(ChatFolder.MAIN, getString(R.string.folder_all)));
            if (i < customs.size()) result.add(customs.get(i));
        }
        result.add(new ChatFolder(ChatFolder.ARCHIVE, getString(R.string.folder_archive)));
        return result;
    }

    private static boolean sameFolders(List<ChatFolder> a, List<ChatFolder> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            ChatFolder x = a.get(i);
            ChatFolder y = b.get(i);
            if (x.id != y.id || !x.name.equals(y.name)) return false;
        }
        return true;
    }

    private void refreshChatList() {
        TdLibManager manager = TdLibManager.getInstance();
        List<ChatFolder> fresh = buildFolderList();
        boolean changed = !sameFolders(fresh, folderList);
        if (changed) {
            if (pager.isAnimating() || pager.isDragging()) {
                pager.cancelMotion(false);
                pendingFolderId = NO_FOLDER;
                pendingTargetIndex = -1;
                pendingAnimatedSwitch = false;
            }
            folderList.clear();
            folderList.addAll(fresh);
            int restoredIndex = -1;
            for (int i = 0; i < folderList.size(); i++) {
                if (folderList.get(i).id == selectedList) { restoredIndex = i; break; }
            }
            if (restoredIndex < 0) selectedList = ChatFolder.MAIN;
            tabStrip.setFolders(folderList, selectedList);
        } else if (tabStrip.getFolderCount() != folderList.size()) {
            tabStrip.setFolders(folderList, selectedList);
        }
        if (!pager.isDragging() && !pager.isAnimating()) {
            int index = tabStrip.indexOfFolder(selectedList);
            if (index >= 0) tabStrip.snapTo(index);
        }
        bindPage(activePage, selectedList, false);
        if (idlePage.folderId != NO_FOLDER && (pager.isDragging() || pager.isAnimating())) {
            bindPage(idlePage, idlePage.folderId, false);
        }
    }

    private void openChat(ChatItem chat) {
        Intent intent = new Intent(this, ChatActivity.class);
        intent.putExtra(ChatActivity.EXTRA_CHAT_ID, chat.id);
        intent.putExtra(ChatActivity.EXTRA_CHAT_TITLE, chat.title);
        startActivity(intent);
    }

    @Override public void onPublicChatFound(ChatItem chat) { openChat(chat); }

    private void updateActionBarSubtitle(String connText) {
        android.app.ActionBar ab = getActionBar();
        if (ab != null) {
            String warpTag = ProxyManager.getInstance().isWarpEnabled() ? " [WARP]" : "";
            ab.setSubtitle(connText + warpTag);
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.main_menu, menu);
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        MenuItem saved = menu.findItem(R.id.action_saved_messages);
        if (saved != null) saved.setEnabled(savedRequest == null);
        MenuItem warpItem = menu.findItem(R.id.action_toggle_warp);
        if (warpItem != null) {
            ProxyManager proxy = ProxyManager.getInstance();
            warpItem.setTitle(proxy.isWarpStarting() ? "WARP: CONNECTING" : (proxy.isWarpEnabled() ? "WARP: ON" : "WARP: OFF"));
        }
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_search_user) {
            startActivity(new Intent(this, GlobalSearchActivity.class));
            return true;
        } else if (id == R.id.action_saved_messages) {
            openSavedMessages();
            return true;
        } else if (id == R.id.action_toggle_warp) {
            ProxyManager proxy = ProxyManager.getInstance();
            boolean next = !proxy.isWarpEnabled() && !proxy.isWarpStarting();
            if (next && !proxy.hasWarpProfile()) {
                startActivity(new Intent(this, ProxySettingsActivity.class));
                return true;
            }
            proxy.setWarpEnabled(next, new ProxyManager.WarpStateCallback() {
                @Override
                public void onWarpStateChanged(boolean active, String statusText) {
                    Toast.makeText(MainActivity.this, statusText, Toast.LENGTH_SHORT).show();
                    updateActionBarSubtitle(TdLibManager.getInstance().getConnectionStateText());
                    invalidateOptionsMenu();
                }
            });
            invalidateOptionsMenu();
            return true;
        } else if (id == R.id.action_proxy) {
            startActivity(new Intent(this, ProxySettingsActivity.class));
            return true;
        } else if (id == R.id.action_theme) {
            ThemeManager.setHoloDark(this, !ThemeManager.isHoloDark());
            recreate();
            return true;
        } else if (id == R.id.action_settings) {
            startActivity(new Intent(this, SettingsActivity.class));
            return true;
        } else if (id == R.id.action_chat_folders) {
            showFolderMenu();
            return true;
        } else if (id == R.id.action_music_player) {
            startActivity(new Intent(this, MusicPlayerActivity.class));
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void openSavedMessages() {
        if (savedRequest != null) return;
        savedRequest = TdLibManager.getInstance().openSavedMessages((tag, result) -> {
            if (!tag.equals(savedRequest) || isFinishing()) return;
            savedRequest = null;
            invalidateOptionsMenu();
            long id = result != null && "chat".equals(result.optString("@type")) ? result.optLong("id") : 0L;
            if (id == 0L) {
                Toast.makeText(this, R.string.saved_messages_unavailable, Toast.LENGTH_SHORT).show();
            } else {
                startActivity(new Intent(this, ChatActivity.class).putExtra(ChatActivity.EXTRA_CHAT_ID, id)
                        .putExtra(ChatActivity.EXTRA_CHAT_TITLE, getString(R.string.saved_messages)));
            }
        });
        invalidateOptionsMenu();
        if (savedRequest == null) Toast.makeText(this, R.string.saved_messages_unavailable, Toast.LENGTH_SHORT).show();
    }

    private void showFolderMenu() {
        List<ChatFolder> folders = TdLibManager.getInstance().getChatFolders();
        String[] choices = new String[folders.size() + 1];
        choices[0] = getString(R.string.folder_new);
        for (int i = 0; i < folders.size(); i++) choices[i + 1] = folders.get(i).name;
        new AlertDialog.Builder(this).setTitle(R.string.chat_folders).setItems(choices, (dialog, which) -> {
            if (which == 0) showFolderEditor(0, "", new JSONObject());
            else showExistingFolder(folders.get(which - 1));
        }).show();
    }

    private void showExistingFolder(ChatFolder folder) {
        CharSequence[] actions = {getText(R.string.folder_edit), getText(R.string.folder_delete)};
        new AlertDialog.Builder(this).setTitle(folder.name).setItems(actions, (dialog, which) -> {
            if (which == 0) {
                editingFolder = folder.id;
                TdLibManager.getInstance().requestChatFolder(folder.id);
            } else {
                new AlertDialog.Builder(this).setMessage(getString(R.string.folder_confirm_delete, folder.name))
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.folder_delete, (confirm, button) ->
                                TdLibManager.getInstance().deleteChatFolder(folder.id)).show();
            }
        }).show();
    }

    @Override public void onChatFolderDetails(int id, JSONObject folder) {
        if (id != editingFolder || id <= 0) return;
        editingFolder = 0;
        if (folder == null) {
            Toast.makeText(this, R.string.folder_load_error, Toast.LENGTH_SHORT).show();
            return;
        }
        for (ChatFolder summary : TdLibManager.getInstance().getChatFolders()) {
            if (summary.id == id) {
                showFolderEditor(id, summary.name, folder);
                return;
            }
        }
    }

    private void showFolderEditor(int id, String oldName, JSONObject original) {
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setHint(R.string.folder_name);
        name.setText(oldName);
        Set<Long> included = readChatIds(original.optJSONArray("included_chat_ids"));
        Set<Long> pinned = readChatIds(original.optJSONArray("pinned_chat_ids"));
        Set<Long> excluded = readChatIds(original.optJSONArray("excluded_chat_ids"));
        List<ChatItem> choices = new ArrayList<>();
        for (ChatItem chat : TdLibManager.getInstance().getKnownChats()) {
            if (!pinned.contains(chat.id) && !excluded.contains(chat.id)) choices.add(chat);
        }

        int types = original.optBoolean("is_shareable") ? 0 : INCLUDE_TYPES.length;
        String[] labels = new String[types + choices.size()];
        boolean[] checked = new boolean[labels.length];
        for (int i = 0; i < types; i++) {
            labels[i] = getString(INCLUDE_LABELS[i]);
            checked[i] = original.optBoolean(INCLUDE_TYPES[i]);
        }
        for (int i = 0; i < choices.size(); i++) {
            labels[types + i] = choices.get(i).title;
            checked[types + i] = included.contains(choices.get(i).id);
        }
        AlertDialog editor = new AlertDialog.Builder(this).setTitle(id == 0 ? R.string.folder_new : R.string.folder_edit)
                .setView(name).setMultiChoiceItems(labels, checked, (dialog, which, value) -> checked[which] = value)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok, null).create();
        editor.show();
        editor.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            String newName = name.getText().toString().trim();
            if (newName.length() == 0 || newName.codePointCount(0, newName.length()) > 12) {
                name.setError(getString(R.string.folder_name_error));
                return;
            }
            try {
                JSONObject config = new JSONObject(original.toString()).put("@type", "chatFolder");
                config.remove("@extra");
                if (id == 0) config.put("color_id", -1);
                if (!newName.equals(oldName) || !config.has("name")) {
                    config.put("name", new JSONObject().put("@type", "chatFolderName").put("text",
                            new JSONObject().put("@type", "formattedText").put("text", newName)));
                }
                boolean includeType = false;
                for (int i = 0; i < types; i++) {
                    config.put(INCLUDE_TYPES[i], checked[i]);
                    includeType |= checked[i];
                }
                for (int i = 0; i < choices.size(); i++) {
                    long chatId = choices.get(i).id;
                    if (checked[types + i]) included.add(chatId);
                    else included.remove(chatId);
                }
                if (!includeType && pinned.isEmpty() && included.isEmpty()) {
                    Toast.makeText(this, R.string.folder_choose_chats, Toast.LENGTH_SHORT).show();
                    return;
                }
                config.put("included_chat_ids", new JSONArray(included));
                TdLibManager.getInstance().saveChatFolder(id, config);
                editor.dismiss();
            } catch (JSONException e) {
                Toast.makeText(this, R.string.folder_load_error, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static Set<Long> readChatIds(JSONArray values) {
        Set<Long> result = new LinkedHashSet<>();
        if (values != null) for (int i = 0; i < values.length(); i++) result.add(values.optLong(i));
        return result;
    }

    private void showFindUsernameDialog() {
        final EditText input = new EditText(this);
        input.setHint("@username");
        new AlertDialog.Builder(this)
                .setTitle("Open Chat by @username")
                .setView(input)
                .setPositiveButton("Open", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String u = input.getText().toString().trim();
                        if (u.length() > 0) {
                            TdLibManager.getInstance().searchPublicChat(u);
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    @Override
    public void onAuthorizationStateChanged(String stateType, String extraHint) {
        if ("authorizationStateReady".equals(stateType)) {
            TdLibManager.getInstance().loadChats(selectedList, CHAT_PAGE_SIZE);
        } else if ("authorizationStateWaitPhoneNumber".equals(stateType) || "authorizationStateClosed".equals(stateType)) {
            Intent intent = new Intent(this, LoginActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(intent);
            finish();
        }
    }

    @Override
    public void onConnectionStateChanged(String stateText) {
        updateActionBarSubtitle(stateText);
    }

    @Override
    public void onChatsUpdated() {
        refreshChatList();
    }

    @Override
    public void onChatActionUpdated(long chatId) {
        if (activePage != null) activePage.adapter.notifyDataSetChanged();
        if (idlePage != null && idlePage.root.getVisibility() == View.VISIBLE) idlePage.adapter.notifyDataSetChanged();
    }

    @Override
    public void onNewMessage(MessageItem message) {}

    @Override
    public void onHistoryLoaded(long chatId, List<MessageItem> messages) {}

    @Override public void onFileDownloaded(int fileId, String localPath) {
        if (activePage != null) {
            activePage.adapter.onAvatarDownloaded(fileId, localPath,
                    activePage.list.getFirstVisiblePosition(), activePage.list.getLastVisiblePosition());
        }
        if (idlePage != null && idlePage.root.getVisibility() == View.VISIBLE) {
            idlePage.adapter.onAvatarDownloaded(fileId, localPath,
                    idlePage.list.getFirstVisiblePosition(), idlePage.list.getLastVisiblePosition());
        }
    }
    @Override public void onFileDownloadProgress(int fileId, int downloadedSize, int expectedSize) {}
    @Override public void onMessageFetched(MessageItem message) {}
    @Override public void onMessagesDeleted(long chatId, long[] messageIds) {}

    @Override
    public void onError(int code, String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
