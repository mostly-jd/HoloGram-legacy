package org.hologram.messenger.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

import org.hologram.messenger.R;
import org.hologram.messenger.model.Poll;
import org.hologram.messenger.tdlib.TdLibManager;

import java.util.ArrayList;
import java.util.List;

final class PollComposer {
    static void show(Context context, long chatId, long replyId, boolean channel, Runnable sent) {
        show(context, chatId, replyId, 0, channel, sent);
    }

    static void show(Context context, long chatId, long replyId, int topicId, boolean channel, Runnable sent) {
        show(context, chatId, replyId, topicId, 0L, channel, sent);
    }

    static void show(Context context, long chatId, long replyId, int topicId, long threadId, boolean channel, Runnable sent) {
        LinearLayout form = new LinearLayout(context);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * context.getResources().getDisplayMetrics().density);
        form.setPadding(pad, pad / 2, pad, pad / 2);
        EditText question = field(context, R.string.poll_question, Poll.MAX_QUESTION, true);
        form.addView(question);
        LinearLayout answers = new LinearLayout(context);
        answers.setOrientation(LinearLayout.VERTICAL);
        form.addView(answers);
        List<EditText> inputs = new ArrayList<>();
        Button add = new Button(context);
        add.setText(R.string.poll_add_option);
        Runnable addOption = () -> {
            EditText option = field(context, R.string.poll_option, Poll.MAX_OPTION, false);
            option.setHint(context.getString(R.string.poll_option_number, inputs.size() + 1));
            inputs.add(option);
            answers.addView(option);
            add.setEnabled(inputs.size() < Poll.MAX_OPTIONS);
        };
        addOption.run();
        addOption.run();
        add.setOnClickListener(v -> addOption.run());
        form.addView(add);
        CheckBox anonymous = check(form, R.string.poll_anonymous, true);
        anonymous.setEnabled(!channel);
        CheckBox multiple = check(form, R.string.poll_multiple, false);
        CheckBox quiz = check(form, R.string.poll_quiz, false);
        EditText correct = field(context, R.string.poll_correct_number, 2, false);
        correct.setInputType(InputType.TYPE_CLASS_NUMBER);
        EditText explanation = field(context, R.string.poll_explanation, Poll.MAX_EXPLANATION, true);
        form.addView(correct);
        form.addView(explanation);
        correct.setVisibility(View.GONE);
        explanation.setVisibility(View.GONE);
        quiz.setOnCheckedChangeListener((v, checked) -> {
            multiple.setEnabled(!checked);
            correct.setVisibility(checked ? View.VISIBLE : View.GONE);
            explanation.setVisibility(checked ? View.VISIBLE : View.GONE);
        });
        ScrollView scroll = new ScrollView(context);
        scroll.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(context).setTitle(R.string.poll_create).setView(scroll)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.record_send, null).create();
        dialog.show();
        Button submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        submit.setOnClickListener(v -> {
            String title = question.getText().toString().trim();
            if (title.isEmpty()) { question.setError(context.getText(R.string.poll_question_required)); return; }
            List<String> options = new ArrayList<>();
            int chosen = -1;
            if (quiz.isChecked()) {
                try { chosen = Integer.parseInt(correct.getText().toString()) - 1; }
                catch (NumberFormatException ignored) {}
                if (chosen < 0 || chosen >= inputs.size() || inputs.get(chosen).getText().toString().trim().isEmpty()) {
                    correct.setError(context.getText(R.string.poll_correct_required));
                    return;
                }
            }
            int answer = -1;
            for (int i = 0; i < inputs.size(); i++) {
                String option = inputs.get(i).getText().toString().trim();
                if (option.isEmpty()) continue;
                if (i == chosen) answer = options.size();
                options.add(option);
            }
            if (options.size() < 2) { inputs.get(1).setError(context.getText(R.string.poll_two_options)); return; }
            String note = quiz.isChecked() ? explanation.getText().toString().trim() : "";
            if (note.indexOf('\n') != note.lastIndexOf('\n') && note.split("\n", -1).length > 3) {
                explanation.setError(context.getText(R.string.poll_explanation_lines));
                return;
            }
            String tag = threadId > 0L
                    ? TdLibManager.getInstance().sendPollInThread(chatId, threadId, title, options, anonymous.isChecked(),
                            !quiz.isChecked() && multiple.isChecked(), answer, note, replyId, (request, result) -> {
                                if (result != null && "message".equals(result.optString("@type"))) {
                                    sent.run();
                                    dialog.dismiss();
                                } else if (dialog.isShowing()) {
                                    submit.setEnabled(true);
                                    Toast.makeText(context, result != null && result.optInt("code") != 406
                                            ? result.optString("message", context.getString(R.string.poll_send_failed))
                                            : context.getString(R.string.poll_send_failed), Toast.LENGTH_SHORT).show();
                                }
                            })
                    : TdLibManager.getInstance().sendPoll(chatId, title, options, anonymous.isChecked(),
                            !quiz.isChecked() && multiple.isChecked(), answer, note, replyId, topicId, (request, result) -> {
                                if (result != null && "message".equals(result.optString("@type"))) {
                                    sent.run();
                                    dialog.dismiss();
                                } else if (dialog.isShowing()) {
                                    submit.setEnabled(true);
                                    Toast.makeText(context, result != null && result.optInt("code") != 406
                                            ? result.optString("message", context.getString(R.string.poll_send_failed))
                                            : context.getString(R.string.poll_send_failed), Toast.LENGTH_SHORT).show();
                                }
                            });
            if (tag != null) submit.setEnabled(false);
            else Toast.makeText(context, R.string.poll_send_failed, Toast.LENGTH_SHORT).show();
        });
    }

    private static EditText field(Context context, int hint, int length, boolean multiline) {
        EditText field = new EditText(context);
        field.setHint(hint);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        field.setMaxLines(multiline ? 4 : 1);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(length)});
        return field;
    }

    private static CheckBox check(LinearLayout form, int label, boolean checked) {
        CheckBox box = new CheckBox(form.getContext());
        box.setText(label);
        box.setChecked(checked);
        form.addView(box);
        return box;
    }

    private PollComposer() {}
}
