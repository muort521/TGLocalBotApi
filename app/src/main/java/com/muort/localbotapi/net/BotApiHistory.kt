package com.muort.localbotapi.net

import com.muort.localbotapi.data.TelegramMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Best-effort recent-history import through the official Bot API.
 *
 * TDLib refuses getChatHistory/getMessageThreadHistory for bot accounts, so
 * this is the only supported way to recover messages that arrived before the
 * app started. Telegram only retains a short window of updates and older
 * history stays available to user accounts only.
 */
object BotApiHistory {
    suspend fun fetchRecent(
        token: String,
        chatId: Long,
        threadId: Long?,
        limit: Int = 100
    ): List<TelegramMessage> = withContext(Dispatchers.IO) {
        if (token.isBlank() || chatId == 0L) return@withContext emptyList()
        val allowed = URLEncoder.encode("[\"message\",\"channel_post\"]", "UTF-8")
        val url = URL(
            "https://api.telegram.org/bot${token.trim()}/getUpdates" +
                "?offset=-${limit.coerceIn(1, 100)}" +
                "&limit=${limit.coerceIn(1, 100)}" +
                "&timeout=0" +
                "&allowed_updates=$allowed"
        )
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()
                ?.use { it.readText() }
                .orEmpty()
            val json = runCatching { JSONObject(body) }.getOrElse {
                throw IllegalStateException("Bot API returned HTTP $code")
            }
            if (!json.optBoolean("ok", false)) {
                val description = json.optString("description").ifBlank { "HTTP $code" }
                throw IllegalStateException(description)
            }
            val updates = json.optJSONArray("result") ?: JSONArray()
            buildList {
                for (index in 0 until updates.length()) {
                    val update = updates.optJSONObject(index) ?: continue
                    val message = update.optJSONObject("message")
                        ?: update.optJSONObject("channel_post")
                        ?: continue
                    val chat = message.optJSONObject("chat") ?: continue
                    if (chat.optLong("id", 0L) != chatId) continue
                    val messageThread = message.optLong("message_thread_id", 0L)
                        .takeIf { it > 0L }
                    if (!threadMatches(messageThread, threadId)) continue
                    parseMessage(message).let(::add)
                }
            }.distinctBy { it.id }.sortedBy { it.id }
        } finally {
            connection.disconnect()
        }
    }

    private fun threadMatches(messageThread: Long?, wanted: Long?): Boolean {
        if (wanted == null) return messageThread == null || messageThread == 1L
        return messageThread == wanted
    }

    private fun parseMessage(message: JSONObject): TelegramMessage {
        val chat = message.optJSONObject("chat")
        val from = message.optJSONObject("from") ?: message.optJSONObject("sender")
        val senderName = listOf(
            from?.optString("first_name").orEmpty(),
            from?.optString("last_name").orEmpty()
        ).filter { it.isNotBlank() }.joinToString(" ")
            .ifBlank { from?.optString("username").orEmpty() }
            .ifBlank { chat?.optString("title").orEmpty() }
        val caption = message.optString("caption")
        val text = message.optString("text")
        val serviceText = message.optJSONObject("forum_topic_created")?.optString("name").orEmpty()
            .ifBlank { message.optJSONObject("forum_topic_edited")?.optString("name").orEmpty() }
        val body = text.ifBlank { caption }.ifBlank { serviceText }
        val media = detectMedia(message)
        return TelegramMessage(
            id = message.optLong("message_id", 0L),
            chatId = chat?.optLong("id", 0L) ?: 0L,
            threadId = message.optLong("message_thread_id", 0L).takeIf { it > 0L },
            date = message.optInt("date", 0),
            isOutgoing = false,
            senderId = from?.optLong("id", 0L)?.takeIf { it != 0L },
            senderKind = if (from != null) "messageSenderUser" else null,
            senderName = senderName,
            senderUsername = from?.optString("username").orEmpty().ifBlank { null },
            text = body,
            contentType = media.first,
            mediaName = media.second,
            isEdited = message.has("edit_date"),
            isChannelPost = false,
            isService = media.first == "service"
        )
    }

    private fun detectMedia(message: JSONObject): Pair<String, String?> = when {
        message.has("photo") -> "photo" to null
        message.has("video") -> "video" to message.optJSONObject("video")?.optString("file_name")
        message.has("document") -> "document" to message.optJSONObject("document")?.optString("file_name")
        message.has("audio") -> {
            val audio = message.optJSONObject("audio")
            val name = listOf(
                audio?.optString("title").orEmpty(),
                audio?.optString("performer").orEmpty()
            ).filter { it.isNotBlank() }.joinToString(" · ")
            "audio" to name.ifBlank { audio?.optString("file_name").orEmpty() }
        }
        message.has("voice") -> "voice" to null
        message.has("animation") -> "animation" to message.optJSONObject("animation")?.optString("file_name")
        message.has("sticker") -> "sticker" to message.optJSONObject("sticker")?.optString("emoji")
        message.has("video_note") -> "video_note" to null
        message.has("contact") -> "contact" to null
        message.has("location") || message.has("venue") -> "location" to null
        message.has("poll") -> "poll" to message.optJSONObject("poll")?.optString("question")
        message.has("dice") -> "other" to message.optJSONObject("dice")?.optString("emoji")
        message.has("new_chat_members") ||
            message.has("left_chat_member") ||
            message.has("new_chat_title") ||
            message.has("pinned_message") ||
            message.has("forum_topic_created") ||
            message.has("forum_topic_edited") ||
            message.has("forum_topic_closed") ||
            message.has("forum_topic_reopened") ||
            message.has("general_forum_topic_hidden") ||
            message.has("general_forum_topic_unhidden") ||
            message.has("video_chat_started") ||
            message.has("video_chat_ended") ||
            message.has("video_chat_scheduled") -> "service" to null
        else -> "text" to null
    }
}
