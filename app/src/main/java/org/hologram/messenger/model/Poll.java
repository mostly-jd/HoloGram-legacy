package org.hologram.messenger.model;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Option indices are wire IDs, independent of the displayed order. */
public final class Poll {
    public static final int MAX_OPTIONS = 12;
    public static final int MAX_QUESTION = 300;
    public static final int MAX_OPTION = 100;
    public static final int MAX_EXPLANATION = 200;

    public static final class Option {
        public final int id, percentage;
        public final String text;
        public final boolean chosen, pending, correct;

        Option(int id, JSONObject option, boolean correct) {
            this.id = id;
            this.correct = correct;
            text = textOf(option.opt("text"));
            percentage = Math.max(0, Math.min(100, option.optInt("vote_percentage")));
            chosen = option.optBoolean("is_chosen");
            pending = option.optBoolean("is_being_chosen");
        }
    }

    public final long id;
    public final String question, explanation;
    public final List<Option> options;
    public final int voters;
    public final boolean closed, anonymous, quiz, multiple, revote, restricted, voted, busy, showResults;

    private Poll(JSONObject poll, JSONArray raw) {
        id = StickerAsset.longId(poll, "id");
        question = textOf(poll.opt("question"));
        voters = Math.max(0, poll.optInt("total_voter_count"));
        closed = poll.optBoolean("is_closed");
        anonymous = poll.optBoolean("is_anonymous", true);
        JSONObject type = poll.optJSONObject("type");
        quiz = type != null && "pollTypeQuiz".equals(type.optString("@type"));
        multiple = poll.optBoolean("allows_multiple_answers", type != null && type.optBoolean("allow_multiple_answers"));
        revote = poll.optBoolean("allows_revoting", !quiz);
        restricted = poll.optJSONObject("vote_restriction_reason") != null;
        explanation = quiz ? textOf(type.opt("explanation")) : "";
        boolean[] correct = new boolean[raw.length()];
        if (quiz) {
            JSONArray ids = type.optJSONArray("correct_option_ids");
            if (ids == null) mark(correct, type.optInt("correct_option_id", -1));
            else for (int i = 0; i < ids.length(); i++) mark(correct, ids.optInt(i, -1));
        }
        Option[] indexed = new Option[raw.length()];
        boolean anyChosen = false, anyPending = false;
        for (int i = 0; i < indexed.length; i++) {
            JSONObject option = raw.optJSONObject(i);
            if (option == null) continue;
            Option parsed = indexed[i] = new Option(i, option, correct[i]);
            anyChosen |= parsed.chosen;
            anyPending |= parsed.pending;
        }
        voted = anyChosen;
        busy = anyPending;
        showResults = poll.optBoolean("can_see_results", voted || closed);
        List<Option> ordered = new ArrayList<>(indexed.length);
        JSONArray order = poll.optJSONArray("option_order");
        if (order != null) for (int i = 0; i < order.length(); i++) {
            int index = order.optInt(i, -1);
            if (index < 0 || index >= indexed.length || indexed[index] == null) continue;
            ordered.add(indexed[index]);
            indexed[index] = null;
        }
        for (Option option : indexed) if (option != null) ordered.add(option);
        options = Collections.unmodifiableList(ordered);
    }

    public static Poll fromJson(JSONObject poll) {
        if (poll == null) return null;
        JSONArray options = poll.optJSONArray("options");
        return options == null || options.length() == 0 ? null : new Poll(poll, options);
    }

    public boolean canVote() { return !closed && !restricted && !busy && (!voted || revote); }

    public long memoryBytes() {
        long size = 160L + 2L * (question.length() + explanation.length());
        for (Option option : options) size += 56L + 2L * option.text.length();
        return size;
    }

    public static JSONObject input(String question, List<String> options, boolean anonymous, boolean multiple,
                                   int correct, String explanation) throws JSONException {
        if (!valid(question, MAX_QUESTION) || options.size() < 2 || options.size() > MAX_OPTIONS
                || correct < -1 || correct >= options.size() || explanation.codePointCount(0, explanation.length()) > MAX_EXPLANATION
                || (correct >= 0 && multiple)) throw new IllegalArgumentException("Invalid poll");
        JSONArray items = new JSONArray();
        for (String option : options) {
            if (!valid(option, MAX_OPTION)) throw new IllegalArgumentException("Invalid option");
            items.put(new JSONObject().put("@type", "inputPollOption").put("text", formatted(option.trim())));
        }
        boolean quiz = correct >= 0;
        JSONObject type = new JSONObject().put("@type", quiz ? "inputPollTypeQuiz" : "inputPollTypeRegular");
        if (quiz) type.put("correct_option_ids", new JSONArray().put(correct)).put("explanation", formatted(explanation.trim()));
        return new JSONObject().put("@type", "inputMessagePoll").put("question", formatted(question.trim()))
                .put("options", items).put("type", type).put("is_anonymous", anonymous)
                .put("allows_multiple_answers", multiple).put("allows_revoting", !quiz);
    }

    private static boolean valid(String value, int max) {
        return !value.trim().isEmpty() && value.codePointCount(0, value.length()) <= max;
    }

    private static void mark(boolean[] values, int i) { if (i >= 0 && i < values.length) values[i] = true; }

    private static String textOf(Object value) {
        return value instanceof JSONObject ? ((JSONObject) value).optString("text", "") : value instanceof String ? (String) value : "";
    }

    private static JSONObject formatted(String text) throws JSONException {
        return new JSONObject().put("@type", "formattedText").put("text", text).put("entities", new JSONArray());
    }
}
