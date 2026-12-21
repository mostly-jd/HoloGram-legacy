package org.hologram.messenger.tdlib;

import org.hologram.messenger.model.BotKeyboard;
import org.hologram.messenger.model.Poll;
import org.hologram.messenger.util.RichHtml;
import org.hologram.messenger.util.RichPostText;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Arrays;

public final class ProtocolFeaturesTest {
    public static void main(String[] args) throws Exception {
        videoNoteReply();
        quizAndShuffledOptions();
        richHtmlPost();
        richPreviewHidesSpoilers();
        botKeyboardButtons();
    }

    private static void videoNoteReply() throws Exception {
        File file = new File("telescope-clip.mp4");
        long reply = 1234567891234L;
        JSONObject request = MessageRequests.messageRequest(-1001234567891L, MessageRequests.recording(file, 60, 320, true), reply);
        require("sendMessage".equals(request.getString("@type")) && request.getLong("chat_id") == -1001234567891L, "Telescope route");
        require(request.getJSONObject("reply_to").getLong("message_id") == reply, "Telescope reply target");
        JSONObject content = request.getJSONObject("input_message_content");
        require("inputMessageVideoNote".equals(content.getString("@type")), "must send as a video note");
        JSONObject note = content.getJSONObject("video_note");
        JSONObject upload = note.getJSONObject("video_note");
        require("inputVideoNote".equals(note.getString("@type")) && note.getInt("length") == 320 && note.getInt("duration") == 60,
                "square clip metadata belongs to inputVideoNote");
        require("inputFileLocal".equals(upload.getString("@type")) && file.getAbsolutePath().equals(upload.getString("path")), "local upload path");
    }

    private static void quizAndShuffledOptions() throws Exception {
        JSONObject input = Poll.input("Choose a planet", Arrays.asList("Moon", "Earth"), true, false, 1, "The Moon is a satellite.");
        require(input.getJSONObject("type").getJSONArray("correct_option_ids").getInt(0) == 1, "quiz correct option index");
        require("inputPollOption".equals(input.getJSONArray("options").getJSONObject(0).getString("@type")), "typed poll answers");
        require(!input.getBoolean("allows_revoting"), "quizzes cannot be revoted");
        JSONObject result = new JSONObject("{\"id\":\"9223372036854775783\",\"question\":{\"text\":\"Choose\"},"
                + "\"options\":[{\"text\":{\"text\":\"A\"}},{\"text\":{\"text\":\"B\"},\"is_chosen\":true,\"vote_percentage\":100}],"
                + "\"option_order\":[1,0],\"can_see_results\":false,\"allows_revoting\":false,"
                + "\"type\":{\"@type\":\"pollTypeQuiz\",\"correct_option_ids\":[1]}}");
        Poll poll = Poll.fromJson(result);
        require(poll.id == 9223372036854775783L, "lossless TDLib int64 poll ID");
        require(poll.options.get(0).id == 1 && poll.options.get(0).correct && poll.options.get(0).percentage == 100,
                "display order does not change answer IDs");
        require(poll.voted && !poll.showResults && !poll.canVote(), "respect hidden results and disabled revote");
    }

    private static void richHtmlPost() throws Exception {
        JSONObject input = RichHtml.inputMessage("<!DOCTYPE html><html dir=rtl><head><title>Ignored</title></head><body>"
                + "<h2>News &amp; &#x1F680;</h2><script>ignored()</script>"
                + "<blockquote expandable><p>Hello <b>world</b></p></blockquote>"
                + "<ol start=3><li>First<li>Second</ol><table><tr><th>Name</th><td>Value</td></tr></table>"
                + "<pre><code class='language-java'>a &lt; b\n  c()</code></pre>"
                + "<p><a href='https://example.com/?a=1&amp;b=2'>link</a><a href='javascript:alert(1)'>label</a></p></body></html>");
        JSONObject message = input.getJSONObject("message");
        JSONObject source = message.getJSONObject("source");
        require(message.getBoolean("is_rtl") && "richMessageSourceBlocks".equals(source.getString("@type")), "native block source and RTL");
        JSONArray blocks = source.getJSONArray("blocks");
        require(blocks.length() == 6, "markup produces the intended blocks");
        require("News & 🚀".equals(blocks.getJSONObject(0).getJSONObject("text").getString("text")), "HTML entities and Unicode");
        require("inputPageBlockExpandableBlockQuote".equals(blocks.getJSONObject(1).getString("@type")), "expandable quote");
        JSONArray items = blocks.getJSONObject(2).getJSONArray("items");
        require(items.length() == 2 && items.getJSONObject(1).getInt("value") == 4, "ordered list with implied end tags");
        require(blocks.getJSONObject(3).getJSONArray("cells").getJSONArray(0).length() == 2, "HTML table");
        JSONObject code = blocks.getJSONObject(4);
        require("java".equals(code.getString("language")) && "a < b\n  c()".equals(code.getJSONObject("text").getString("text")), "preformatted code");
        String data = input.toString();
        require(data.contains("https:") && data.contains("?a=1&b=2") && !data.contains("javascript:") && !data.contains("ignored()"), "native links only");
    }

    private static void richPreviewHidesSpoilers() throws Exception {
        JSONObject post = new JSONObject("{\"blocks\":[{\"@type\":\"pageBlockParagraph\",\"text\":{\"@type\":\"richTexts\",\"texts\":["
                + "{\"@type\":\"richTextPlain\",\"text\":\"A post \"},{\"@type\":\"richTextSpoiler\",\"text\":{\"@type\":\"richTextPlain\",\"text\":\"secret\"}}]}}]}");
        require("A post •••".equals(RichPostText.summary(post)), "message previews keep spoilers hidden");
    }

    private static void botKeyboardButtons() throws Exception {
        JSONObject markup = new JSONObject("{\"@type\":\"replyMarkupInlineKeyboard\",\"rows\":[["
                + "{\"text\":\"Yes\",\"type\":{\"@type\":\"inlineKeyboardButtonTypeCallback\",\"data\":\"yes\"}},"
                + "{\"text\":\"Docs\",\"type\":{\"@type\":\"inlineKeyboardButtonTypeUrl\",\"url\":\"https://example.com\"}}],"
                + "[{\"text\":\"Profile\",\"type\":{\"@type\":\"inlineKeyboardButtonTypeUser\",\"user_id\":\"42\"}},"
                + "{\"text\":\"Off\",\"type\":{\"@type\":\"inlineKeyboardButtonTypeDisabled\"}}]]}");
        BotKeyboard keyboard = BotKeyboard.fromJson(markup);
        require(keyboard != null && keyboard.rows.size() == 2, "inline keyboard rows");
        BotKeyboard.Button callback = keyboard.rows.get(0).get(0);
        require(callback.type == BotKeyboard.TYPE_CALLBACK && "yes".equals(callback.data), "callback payload");
        require(keyboard.rows.get(0).get(1).type == BotKeyboard.TYPE_URL, "url button");
        require(keyboard.rows.get(1).get(0).type == BotKeyboard.TYPE_USER
                && keyboard.rows.get(1).get(0).userId == 42L, "user button");
        require(keyboard.rows.get(1).get(1).type == BotKeyboard.TYPE_DISABLED, "disabled button");
        require(BotKeyboard.fromJson(new JSONObject().put("@type", "replyMarkupShowKeyboard")) == null,
                "only inline keyboards are shown under messages");
    }

    private static void require(boolean condition, String name) {
        if (!condition) throw new AssertionError(name);
    }
}
