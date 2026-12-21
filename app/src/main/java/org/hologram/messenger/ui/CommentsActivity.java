package org.hologram.messenger.ui;

import android.app.ActionBar;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.ContextMenu;
import android.view.Gravity;
import android.view.MenuItem;
import android.widget.AdapterView;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.hologram.messenger.R;
import org.hologram.messenger.adapter.MessageAdapter;
import org.hologram.messenger.model.BotKeyboard;
import org.hologram.messenger.model.ChatItem;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.tdlib.UpdateListener;
import org.hologram.messenger.util.MediaExport;
import org.hologram.messenger.util.TextFormatHelper;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Channel post comments: loads the linked discussion thread and sends comments into it. */
public class CommentsActivity extends Activity implements UpdateListener, MessageAdapter.MessageActionListener {
    public static final String EXTRA_CHAT_ID = "chat_id";
    public static final String EXTRA_MESSAGE_ID = "message_id";
    public static final String EXTRA_PREVIEW = "preview";

    private static final int CTX_REPLY = 1;
    private static final int CTX_COPY = 2;
    private static final int CTX_EDIT = 3;
    private static final int CTX_DELETE = 4;
    private static final int CTX_FORWARD = 5;
    private static final int CTX_SAVE = 6;
    private static final int CTX_RESEND = 7;
    private static final int CTX_TRANSCRIBE = 8;

    private long channelChatId;
    private long postMessageId;
    private long linkedChatId;
    private long threadId;
    private int commentCount;
    private String preview;
    private MessageAdapter adapter;
    private ListView listView;
    private EditText input;
    private Button send;
    private TextView status;
    private TextView replyBanner;
    private long replyTargetId = 0L;
    private boolean loading;
    private boolean sending;

    public static Intent intent(Context context, long chatId, long messageId, String preview) {
        return new Intent(context, CommentsActivity.class)
                .putExtra(EXTRA_CHAT_ID, chatId)
                .putExtra(EXTRA_MESSAGE_ID, messageId)
                .putExtra(EXTRA_PREVIEW, preview);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.applyTheme(this);
        super.onCreate(savedInstanceState);
        channelChatId = getIntent().getLongExtra(EXTRA_CHAT_ID, 0L);
        postMessageId = getIntent().getLongExtra(EXTRA_MESSAGE_ID, 0L);
        preview = getIntent().getStringExtra(EXTRA_PREVIEW);
        ActionBar ab = getActionBar();
        if (ab != null) {
            ab.setDisplayHomeAsUpEnabled(true);
            ab.setTitle("Comments");
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.getContentBackgroundColor(this));

        if (preview != null && !preview.trim().isEmpty()) {
            TextView post = new TextView(this);
            post.setText(preview);
            post.setTextSize(13);
            post.setTextColor(ThemeManager.getSecondaryTextColor(this));
            post.setBackgroundColor(ThemeManager.getSurfaceColor(this));
            post.setPadding(HoloViews.dp(this, 12), HoloViews.dp(this, 8),
                    HoloViews.dp(this, 12), HoloViews.dp(this, 8));
            post.setMaxLines(3);
            root.addView(post, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        status = new TextView(this);
        status.setTextColor(ThemeManager.getSecondaryTextColor(this));
        status.setPadding(HoloViews.dp(this, 12), HoloViews.dp(this, 8),
                HoloViews.dp(this, 12), HoloViews.dp(this, 8));
        status.setText("Loading comments...");
        root.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setCacheColorHint(ThemeManager.getCacheColorHint(this));
        listView.setStackFromBottom(false);
        adapter = new MessageAdapter(this);
        adapter.setActionListener(this);
        listView.setAdapter(adapter);
        registerForContextMenu(listView);
        root.addView(listView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        replyBanner = new TextView(this);
        replyBanner.setTextSize(12);
        replyBanner.setTextColor(ThemeManager.getAccentColor(this));
        replyBanner.setBackgroundColor(ThemeManager.getSurfaceColor(this));
        replyBanner.setPadding(HoloViews.dp(this, 10), HoloViews.dp(this, 5),
                HoloViews.dp(this, 10), HoloViews.dp(this, 5));
        replyBanner.setVisibility(View.GONE);
        replyBanner.setOnClickListener(v -> clearReplyTarget());
        root.addView(replyBanner, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout composer = new LinearLayout(this);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        composer.setPadding(HoloViews.dp(this, 6), HoloViews.dp(this, 4),
                HoloViews.dp(this, 6), HoloViews.dp(this, 4));
        input = new EditText(this);
        input.setHint("Write a comment...");
        input.setMaxLines(4);
        input.setTextColor(ThemeManager.getPrimaryTextColor(this));
        input.setHintTextColor(ThemeManager.getSecondaryTextColor(this));
        composer.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        send = new Button(this);
        send.setText("Send");
        send.setTextColor(ThemeManager.getAccentColor(this));
        send.setOnClickListener(v -> submitComment());
        composer.addView(send, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(composer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        input.setEnabled(false);
        send.setEnabled(false);
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        TdLibManager.getInstance().addListener(this);
        if (linkedChatId == 0L && !loading) resolveThread();
    }

    @Override
    protected void onPause() {
        TdLibManager.getInstance().removeListener(this);
        super.onPause();
    }

    private void resolveThread() {
        if (channelChatId == 0L || postMessageId <= 0L) {
            status.setText("Comments are unavailable for this post.");
            return;
        }
        loading = true;
        TdLibManager manager = TdLibManager.getInstance();
        String tag = manager.requestMessageThread(channelChatId, postMessageId, (t, result) -> {
            loading = false;
            if (isFinishing()) return;
            if (result == null || !"messageThreadInfo".equals(result.optString("@type"))) {
                status.setText(result != null && "error".equals(result.optString("@type"))
                        ? result.optString("message", "Comments are unavailable for this post.")
                        : "Comments are unavailable for this post.");
                return;
            }
            linkedChatId = result.optLong("chat_id", 0L);
            threadId = result.optLong("message_thread_id", 0L);
            JSONObject reply = result.optJSONObject("reply_info");
            commentCount = reply == null ? 0 : reply.optInt("reply_count", 0);
            updateTitle();
            if (linkedChatId == 0L || threadId == 0L) {
                status.setText("Comments are unavailable for this post.");
                return;
            }
            input.setEnabled(true);
            send.setEnabled(true);
            loadComments(0L, 0, 100);
        });
        if (tag == null) {
            loading = false;
            status.setText("Comments are unavailable for this post.");
        }
    }

    private void updateTitle() {
        ActionBar ab = getActionBar();
        if (ab != null) ab.setTitle(commentCount > 0 ? "Comments (" + commentCount + ")" : "Comments");
    }

    private void loadComments(long fromMessageId, int offset, int limit) {
        status.setText("Loading comments...");
        status.setVisibility(View.VISIBLE);
        String tag = TdLibManager.getInstance().requestMessageThreadHistory(
                channelChatId, postMessageId, fromMessageId, offset, limit,
                (t, messages, next, error) -> {
                    if (isFinishing()) return;
                    if (messages == null) {
                        status.setText(error != null && "error".equals(error.optString("@type"))
                                ? error.optString("message", "Could not load comments.")
                                : "Could not load comments.");
                        return;
                    }
                    if (fromMessageId == 0L) adapter.setMessages(messages);
                    else adapter.prependMessages(messages);
                    status.setVisibility(messages.isEmpty() && adapter.getCount() == 0 ? View.VISIBLE : View.GONE);
                    if (messages.isEmpty() && adapter.getCount() == 0) status.setText("No comments yet.");
                    if (fromMessageId == 0L && adapter.getCount() > 0) {
                        listView.setSelection(adapter.getCount() - 1);
                    }
                });
        if (tag == null) status.setText("Could not load comments.");
    }

    private void clearReplyTarget() {
        replyTargetId = 0L;
        if (replyBanner != null) replyBanner.setVisibility(View.GONE);
    }

    private void submitComment() {
        if (sending || linkedChatId == 0L || threadId == 0L) return;
        TextFormatHelper.FormattedPayload text = TextFormatHelper.composerText(input.getText());
        if (text.text.trim().isEmpty()) return;
        sending = true;
        send.setEnabled(false);
        long replyId = replyTargetId;
        String tag = TdLibManager.getInstance().sendThreadMessage(linkedChatId, threadId, replyId, text, (t, result) -> {
            sending = false;
            if (isFinishing()) return;
            send.setEnabled(true);
            if (result != null && ("message".equals(result.optString("@type")) || "ok".equals(result.optString("@type")))) {
                input.setText("");
                if (replyId == replyTargetId) clearReplyTarget();
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
            } else {
                Toast.makeText(this, result == null ? "Telegram did not answer."
                        : result.optString("message", "Could not send the comment."), Toast.LENGTH_SHORT).show();
            }
        });
        if (tag == null) {
            sending = false;
            send.setEnabled(true);
            Toast.makeText(this, "Could not send the comment.", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public boolean onOptionsItemSelected(android.view.MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private long commentChatId(MessageItem msg) {
        return msg.chatId != 0L ? msg.chatId : linkedChatId;
    }

    @Override
    public void onCreateContextMenu(ContextMenu menu, View v, ContextMenu.ContextMenuInfo menuInfo) {
        super.onCreateContextMenu(menu, v, menuInfo);
        AdapterView.AdapterContextMenuInfo info = (AdapterView.AdapterContextMenuInfo) menuInfo;
        MessageItem msg = info == null ? null : adapter.getMessage(info.id);
        if (msg == null) return;
        menu.setHeaderTitle("Comment actions");
        menu.add(0, CTX_REPLY, 0, "Reply");
        if (msg.text != null && !msg.text.isEmpty()) menu.add(0, CTX_COPY, 1, R.string.message_copy_text);
        if (msg.id > 0L && !msg.isSending && !msg.sendFailed && (msg.isTextMessage || msg.hasEditableCaption())) {
            menu.add(0, CTX_EDIT, 2, msg.isTextMessage ? R.string.message_edit : R.string.caption_edit);
        }
        if (msg.id > 0L && !msg.isSending && !msg.sendFailed) {
            menu.add(0, CTX_FORWARD, 3, R.string.message_forward);
        }
        if (MediaExport.hasOriginal(msg) && msg.canSaveMedia) {
            menu.add(0, CTX_SAVE, 4, R.string.save_to_downloads);
        }
        if (msg.canRetrySend) menu.add(0, CTX_RESEND, 5, R.string.message_retry_send);
        if (msg.id > 0L && (msg.mediaType == MessageItem.MEDIA_VOICE || msg.mediaType == MessageItem.MEDIA_VIDEO_NOTE)) {
            menu.add(0, CTX_TRANSCRIBE, 5, "Transcribe voice message");
        }
        if (msg.id > 0L) menu.add(0, CTX_DELETE, 6, "Delete comment");
    }

    @Override
    public boolean onContextItemSelected(MenuItem item) {
        AdapterView.AdapterContextMenuInfo info = (AdapterView.AdapterContextMenuInfo) item.getMenuInfo();
        if (info == null) return super.onContextItemSelected(item);
        final MessageItem msg = adapter.getMessage(info.id);
        if (msg == null) return super.onContextItemSelected(item);
        int id = item.getItemId();
        if (id == CTX_REPLY) {
            replyTargetId = msg.id;
            String who = msg.isOutgoing ? "yourself" : (msg.senderName == null || msg.senderName.isEmpty()
                    ? "comment" : msg.senderName);
            replyBanner.setText("Replying to " + who + ": " + msg.getPreviewSummary() + "  (tap to cancel)");
            replyBanner.setVisibility(View.VISIBLE);
            input.requestFocus();
            return true;
        } else if (id == CTX_COPY) {
            TdLibManager manager = TdLibManager.getInstance();
            long chat = commentChatId(msg);
            manager.requestMessageProperties(chat, msg.id, (tag, result) -> {
                if (isFinishing()) return;
                if (!TdLibManager.permitsMessageAction(result, "can_be_copied") || manager.isExportRestricted(msg)) {
                    Toast.makeText(this, R.string.message_copy_unavailable, Toast.LENGTH_SHORT).show();
                    return;
                }
                ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(ClipData.newPlainText("Telegram", msg.text));
                    Toast.makeText(this, R.string.message_copied, Toast.LENGTH_SHORT).show();
                }
            });
            return true;
        } else if (id == CTX_EDIT) {
            final long chat = commentChatId(msg);
            TdLibManager.getInstance().requestMessageProperties(chat, msg.id, (tag, result) -> {
                if (isFinishing()) return;
                if (result == null || !"messageProperties".equals(result.optString("@type"))
                        || !result.optBoolean("can_be_edited")) {
                    Toast.makeText(this, R.string.message_edit_denied, Toast.LENGTH_SHORT).show();
                    return;
                }
                showCommentEditor(msg);
            });
            return true;
        } else if (id == CTX_DELETE) {
            TdLibManager.getInstance().deleteMessage(commentChatId(msg), msg.id);
            return true;
        } else if (id == CTX_FORWARD) {
            showForwardDialog(msg);
            return true;
        } else if (id == CTX_SAVE) {
            MediaExport.save(this, msg);
            return true;
        } else if (id == CTX_TRANSCRIBE) {
            transcribeComment(msg);
            return true;
        } else if (id == CTX_RESEND) {
            String request = TdLibManager.getInstance().resendMessage(msg, (tag, result) -> {
                JSONArray sent = result == null ? null : result.optJSONArray("messages");
                if (!isFinishing() && (sent == null || sent.optJSONObject(0) == null)) {
                    Toast.makeText(this, result == null ? "Could not resend comment."
                            : result.optString("message", "Could not resend comment."), Toast.LENGTH_SHORT).show();
                }
            });
            if (request == null) Toast.makeText(this, "Could not resend comment.", Toast.LENGTH_SHORT).show();
            return true;
        }
        return super.onContextItemSelected(item);
    }

    private void transcribeComment(final MessageItem msg) {
        TdLibManager manager = TdLibManager.getInstance();
        if (!manager.isMyPremium()) {
            Toast.makeText(this, "Voice message transcription requires Telegram Premium.", Toast.LENGTH_SHORT).show();
            return;
        }
        long chat = commentChatId(msg);
        manager.requestMessageProperties(chat, msg.id, (tag, props) -> {
            if (isFinishing()) return;
            if (props != null && "messageProperties".equals(props.optString("@type"))
                    && !props.optBoolean("can_recognize_speech", false)) {
                Toast.makeText(this, "Telegram cannot transcribe this message.", Toast.LENGTH_SHORT).show();
                return;
            }
            msg.transcriptPending = true;
            msg.transcriptError = null;
            adapter.notifyDataSetChanged();
            String request = manager.recognizeSpeech(chat, msg.id, (t, result) -> {
                if (isFinishing()) return;
                if (result != null && "ok".equals(result.optString("@type"))) {
                    Toast.makeText(this, "Transcribing voice message…", Toast.LENGTH_SHORT).show();
                } else {
                    msg.transcriptPending = false;
                    msg.transcriptError = result == null ? "Telegram did not answer."
                            : result.optString("message", "Transcription failed.");
                    adapter.notifyDataSetChanged();
                    Toast.makeText(this, msg.transcriptError, Toast.LENGTH_SHORT).show();
                }
            });
            if (request == null) {
                msg.transcriptPending = false;
                Toast.makeText(this, "Could not start transcription.", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void showCommentEditor(final MessageItem msg) {
        final EditText editorInput = new EditText(this);
        editorInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        editorInput.setGravity(Gravity.TOP);
        editorInput.setMinLines(3);
        editorInput.setMaxLines(8);
        editorInput.setText(TextFormatHelper.prepareEditorText(this, msg.text, msg.entitiesJson));
        editorInput.setSelection(editorInput.length());
        final AlertDialog editor = new AlertDialog.Builder(this)
                .setTitle(msg.isTextMessage ? R.string.message_edit : R.string.caption_edit)
                .setView(editorInput)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null).create();
        editor.show();
        Button save = editor.getButton(DialogInterface.BUTTON_POSITIVE);
        save.setOnClickListener(v -> {
            TextFormatHelper.FormattedPayload edit = TextFormatHelper.readEditorText(editorInput.getText(),
                    msg.entitiesJson != null);
            if (msg.isTextMessage && edit.text.trim().isEmpty()) {
                editorInput.setError(getString(R.string.message_edit_empty));
                return;
            }
            final MessageItem target = msg;
            String started = TdLibManager.getInstance().editMessage(target, edit, (tag, result) -> {
                if (isFinishing() || !editor.isShowing()) return;
                if (result != null && "message".equals(result.optString("@type"))) {
                    editor.dismiss();
                } else {
                    save.setEnabled(true);
                    editorInput.setEnabled(true);
                    Toast.makeText(this, result == null ? "Telegram did not answer."
                            : result.optString("message", getString(R.string.message_edit_failed)),
                            Toast.LENGTH_SHORT).show();
                }
            });
            if (started != null) {
                save.setEnabled(false);
                editorInput.setEnabled(false);
            } else {
                Toast.makeText(this, R.string.message_edit_failed, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void showForwardDialog(final MessageItem msg) {
        TdLibManager manager = TdLibManager.getInstance();
        if (manager.isExportRestricted(msg)) {
            Toast.makeText(this, R.string.message_forward_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        final long chat = commentChatId(msg);
        manager.requestMessageProperties(chat, msg.id, (tag, result) -> {
            if (isFinishing()) return;
            if (!TdLibManager.permitsMessageAction(result, "can_be_forwarded") || manager.isExportRestricted(msg)) {
                Toast.makeText(this, R.string.message_forward_unavailable, Toast.LENGTH_SHORT).show();
                return;
            }
            final List<ChatItem> destinations = new ArrayList<>();
            List<String> names = new ArrayList<>();
            names.add(getString(R.string.saved_messages));
            long self = manager.getMyUserId();
            for (ChatItem c : manager.getKnownChats()) {
                if (c.title == null || c.title.isEmpty() || (self > 0L && c.peerUserId == self)) continue;
                destinations.add(c);
                names.add(c.title);
            }
            new AlertDialog.Builder(this).setTitle(R.string.forward_to_chat)
                    .setItems(names.toArray(new String[0]), (dialog, index) -> {
                        if (index > 0) {
                            doForward(msg, destinations.get(index - 1).id);
                            return;
                        }
                        String request = manager.openSavedMessages((t, r) -> {
                            if (isFinishing()) return;
                            long saved = r != null && "chat".equals(r.optString("@type")) ? r.optLong("id") : 0L;
                            if (saved != 0L) doForward(msg, saved);
                            else Toast.makeText(this, R.string.saved_messages_unavailable, Toast.LENGTH_SHORT).show();
                        });
                        if (request == null) Toast.makeText(this, R.string.saved_messages_unavailable, Toast.LENGTH_SHORT).show();
                    }).setNegativeButton(android.R.string.cancel, null).show();
        });
    }

    private void doForward(MessageItem msg, long destination) {
        String request = TdLibManager.getInstance().forwardMessage(msg, destination, (tag, result) -> {
            if (isFinishing()) return;
            JSONArray messages = result == null ? null : result.optJSONArray("messages");
            if (messages != null && messages.optJSONObject(0) != null) {
                Toast.makeText(this, R.string.message_forwarded, Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, result == null ? getString(R.string.message_forward_unavailable)
                        : result.optString("message", getString(R.string.message_forward_unavailable)),
                        Toast.LENGTH_SHORT).show();
            }
        });
        if (request == null) Toast.makeText(this, R.string.message_forward_unavailable, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onNewMessage(MessageItem message) {
        if (message == null || linkedChatId == 0L || message.chatId != linkedChatId) return;
        boolean belongs = message.messageThreadId == threadId || message.replyToMessageId == threadId;
        if (!belongs && !message.isOutgoing) return;
        if (adapter.findPositionById(message.id) >= 0) {
            adapter.replaceEditedMessage(message);
        } else {
            adapter.appendMessage(message);
            if (message.isOutgoing) listView.setSelection(adapter.getCount() - 1);
        }
    }

    @Override public void onMessageEdited(MessageItem message) {
        if (message != null && (linkedChatId == 0L || message.chatId == linkedChatId)) adapter.replaceEditedMessage(message);
    }

    @Override public void onMessagesDeleted(long chatId, long[] messageIds) {
        if (linkedChatId != 0L && chatId == linkedChatId) adapter.removeMessages(messageIds);
    }

    @Override public void onMediaClicked(MessageItem msg) {
        if (msg == null) return;
        if (msg.isRichPost) startActivity(RichPostActivity.forPost(this, msg));
        else if (msg.mediaType == MessageItem.MEDIA_AUDIO || msg.mediaType == MessageItem.MEDIA_VOICE) {
            startActivity(MusicPlayerActivity.forSong(this, msg));
        } else startActivity(MediaViewerActivity.forMedia(this, msg));
    }

    @Override public void onReplyQuoteClicked(long replyToMessageId) {
        int pos = adapter.findPositionById(replyToMessageId);
        if (pos >= 0) listView.setSelection(pos);
    }

    @Override public void onPollOption(long messageId, int option) {
        MessageItem message = adapter.getMessage(messageId);
        if (message == null) return;
        TdLibManager.getInstance().changePoll(message, option >= 0 ? new int[]{option} : new int[0], (tag, result) -> {});
    }

    @Override public void onBotButton(MessageItem msg, BotKeyboard.Button button) {
        if (msg == null || button == null) return;
        if (button.type == BotKeyboard.TYPE_URL || button.type == BotKeyboard.TYPE_WEB_APP) {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(button.data))); }
            catch (ActivityNotFoundException ignored) {}
        } else if (button.type == BotKeyboard.TYPE_COPY) {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("Telegram", button.data));
        } else if (button.type == BotKeyboard.TYPE_CALLBACK) {
            TdLibManager.getInstance().sendBotCallback(msg.chatId, msg.id, button.data, null,
                    (tag, result) -> { if (result != null && !result.optString("text", "").isEmpty()) {
                        Toast.makeText(this, result.optString("text"), Toast.LENGTH_SHORT).show();
                    }});
        }
    }

    @Override public void onCommentsClicked(MessageItem msg) {}
    @Override public void onFileDownloaded(int fileId, String localPath) {
        boolean changed = false;
        for (int i = 0; i < adapter.getCount(); i++) {
            MessageItem item = adapter.getItem(i);
            if (item == null) continue;
            if (item.mediaFileId == fileId) { item.mediaPhotoPath = localPath; changed = true; }
            if (item.fullMediaFileId == fileId) { item.fullMediaPath = localPath; changed = true; }
        }
        if (changed) adapter.notifyDataSetChanged();
    }
    @Override public void onFileDownloadProgress(int fileId, int downloadedSize, int expectedSize) {}
    @Override public void onConnectionStateChanged(String stateText) {}
    @Override public void onChatsUpdated() {}
    @Override public void onMessagesRead(long chatId, long lastReadOutboxMessageId) {}
    @Override public void onHistoryLoaded(long chatId, List<MessageItem> messages) {}
}
