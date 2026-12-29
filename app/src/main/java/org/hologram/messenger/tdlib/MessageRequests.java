package org.hologram.messenger.tdlib;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;

/** JSON constructors shared by the send paths. See the pinned TDLib td_api.tl. */
final class MessageRequests {
    private MessageRequests() {}

    static JSONObject inputLocalFile(File file) throws JSONException {
        return new JSONObject().put("@type", "inputFileLocal").put("path", file.getAbsolutePath());
    }

    static JSONObject newMediaContent(String type, String field, File file, JSONObject media) throws JSONException {
        media.put("@type", "input" + type).put(field, inputLocalFile(file));
        return new JSONObject().put("@type", "inputMessage" + type).put(field, media);
    }

    static JSONObject recording(File file, int seconds, int side, boolean video) throws JSONException {
        if (video) {
            JSONObject note = new JSONObject()
                    .put("@type", "inputVideoNote")
                    .put("video_note", inputLocalFile(file))
                    .put("thumbnail", JSONObject.NULL)
                    .put("duration", seconds)
                    .put("length", side);
            return new JSONObject()
                    .put("@type", "inputMessageVideoNote")
                    .put("video_note", note)
                    .put("self_destruct_type", JSONObject.NULL);
        }
        JSONObject note = new JSONObject()
                .put("@type", "inputVoiceNote")
                .put("voice_note", inputLocalFile(file))
                .put("duration", seconds)
                .put("waveform", "");
        return new JSONObject()
                .put("@type", "inputMessageVoiceNote")
                .put("voice_note", note)
                .put("caption", new JSONObject().put("@type", "formattedText")
                        .put("text", "").put("entities", new org.json.JSONArray()))
                .put("self_destruct_type", JSONObject.NULL);
    }

    static JSONObject topic(int forumTopicId) throws JSONException {
        return new JSONObject().put("@type", "messageTopicForum").put("forum_topic_id", forumTopicId);
    }

    static JSONObject threadTopic(long messageThreadId) throws JSONException {
        return new JSONObject().put("@type", "messageTopicThread").put("message_thread_id", messageThreadId);
    }

    static JSONObject messageRequest(long chatId, JSONObject content, long replyToMessageId) throws JSONException {
        return messageRequest(chatId, content, replyToMessageId, 0);
    }

    static JSONObject messageRequest(long chatId, JSONObject content, long replyToMessageId, int forumTopicId) throws JSONException {
        JSONObject request = new JSONObject().put("@type", "sendMessage").put("chat_id", chatId);
        if (forumTopicId > 0) request.put("topic_id", topic(forumTopicId));
        if (replyToMessageId > 0) request.put("reply_to", new JSONObject().put("@type", "inputMessageReplyToMessage")
                .put("message_id", replyToMessageId));
        return request.put("input_message_content", content);
    }
}
