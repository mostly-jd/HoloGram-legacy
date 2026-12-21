package org.hologram.messenger.adapter;

import android.content.Context;
import android.graphics.Typeface;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.hologram.messenger.R;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.model.Poll;
import org.hologram.messenger.ui.ThemeManager;

/** A recycled inline poll. Rebuild its controls only when the poll snapshot changes. */
final class PollCard extends LinearLayout {
    private long messageId;
    private Poll bound;
    private boolean disabled;

    PollCard(Context context) {
        super(context);
        setOrientation(VERTICAL);
        setMinimumWidth(Math.min(dp(230), getResources().getDisplayMetrics().widthPixels - dp(80)));
    }

    void bind(MessageItem message, Poll poll, boolean inFlight, MessageAdapter.MessageActionListener listener) {
        boolean locked = inFlight || message.isSending || message.sendFailed;
        if (bound == poll && messageId == message.id && disabled == locked) return;
        bound = poll;
        messageId = message.id;
        disabled = locked;
        removeAllViews();
        if (poll == null) return;
        Context ctx = getContext();
        int accent = ThemeManager.getAccentColor(ctx);
        int primary = ThemeManager.getPrimaryTextColor(ctx);
        int muted = ThemeManager.getSecondaryTextColor(ctx);
        TextView title = line(poll.question, 16, primary);
        title.setTypeface(null, Typeface.BOLD);
        int kind = poll.quiz ? R.string.poll_quiz : poll.anonymous ? R.string.poll_anonymous : R.string.poll_public;
        line(getResources().getString(kind), 12, accent).setPadding(0, 0, 0, dp(4));
        if (message.pollDescription != null && !message.pollDescription.isEmpty()) line(message.pollDescription, 14, primary);

        boolean voting = !disabled && poll.canVote() && listener != null;
        for (Poll.Option option : poll.options) {
            String prefix = option.correct ? "✓  " : option.chosen || option.pending ? "●  " : "○  ";
            boolean emphasized = option.chosen || option.correct || option.pending;
            TextView label = line(prefix + (poll.showResults ? getResources().getString(R.string.poll_percentage, option.percentage) + "  " : "")
                    + option.text, 14, emphasized ? accent : primary);
            label.setPadding(dp(4), dp(5), dp(4), dp(5));
            if (voting) {
                label.setMinHeight(dp(40));
                label.setGravity(android.view.Gravity.CENTER_VERTICAL);
                selectable(label, () -> listener.onPollOption(message.id, option.id));
            }
            if (poll.showResults) {
                ProgressBar progress = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
                progress.setMax(100);
                progress.setProgress(option.percentage);
                progress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                addView(progress, new LayoutParams(LayoutParams.MATCH_PARENT, dp(4)));
            }
        }
        if (voting && poll.multiple) {
            TextView vote = line(getResources().getString(poll.voted ? R.string.poll_change_vote : R.string.poll_vote), 14, accent);
            vote.setPadding(dp(4), dp(8), dp(4), dp(6));
            selectable(vote, () -> listener.onPollOption(message.id, -1));
        }
        if (!poll.explanation.isEmpty()) line(poll.explanation, 13, muted).setPadding(0, dp(6), 0, 0);
        String count = getResources().getQuantityString(R.plurals.poll_voters, poll.voters, poll.voters);
        if (poll.closed) count = getResources().getString(R.string.poll_closed_count, count);
        else if (poll.busy || inFlight) count = getResources().getString(R.string.poll_voting);
        line(count, 12, muted).setPadding(0, dp(6), 0, dp(2));
    }

    private TextView line(String value, int size, int color) {
        TextView text = new TextView(getContext());
        text.setTextSize(size);
        text.setTextColor(color);
        text.setText(value);
        addView(text, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        return text;
    }

    private void selectable(TextView view, Runnable action) {
        android.util.TypedValue background = new android.util.TypedValue();
        if (getContext().getTheme().resolveAttribute(android.R.attr.selectableItemBackground, background, true)) {
            view.setBackgroundResource(background.resourceId);
        }
        view.setOnClickListener(v -> action.run());
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
