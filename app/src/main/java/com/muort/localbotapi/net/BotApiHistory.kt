package com.muort.localbotapi.net

import com.muort.localbotapi.data.LinkPreviewInfo
import com.muort.localbotapi.data.MessageButton
import com.muort.localbotapi.data.MessageEntity
import com.muort.localbotapi.data.MessageReply
import com.muort.localbotapi.data.PollOption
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

    private data class CloudMedia(
        val type: String,
        val name: String? = null,
        val body: String? = null,
        val previewKey: String? = null,
        val mediaKey: String? = null,
        val width: Int = 0,
        val height: Int = 0,
        val duration: Int = 0,
        val size: Long = 0L,
        val mime: String? = null,
        val latitude: Double = 0.0,
        val longitude: Double = 0.0,
        val pollOptions: List<PollOption> = emptyList(),
        val pollTotalVotes: Int = 0,
        val pollClosed: Boolean = false,
        val diceValue: Int = 0
    )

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
        val media = detectMedia(message)
        val body = text.ifBlank { caption }.ifBlank { serviceText }.ifBlank { media.body.orEmpty() }
        val entities = if (text.isNotBlank()) {
            parseEntities(message.optJSONArray("entities"))
        } else {
            parseEntities(message.optJSONArray("caption_entities"))
        }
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
            contentType = media.type,
            mediaName = media.name?.ifBlank { null },
            isEdited = message.has("edit_date"),
            isChannelPost = false,
            isService = media.type == "service",
            previewFileKey = media.previewKey,
            previewPath = null,
            mediaFileKey = media.mediaKey,
            mediaPath = null,
            mediaSize = media.size,
            mediaWidth = media.width,
            mediaHeight = media.height,
            mediaDuration = media.duration,
            mediaMime = media.mime,
            entities = entities,
            reply = parseReply(message.optJSONObject("reply_to_message")),
            buttons = parseButtons(message.optJSONObject("reply_markup")),
            diceValue = media.diceValue,
            pollOptions = media.pollOptions,
            pollTotalVotes = media.pollTotalVotes,
            pollClosed = media.pollClosed,
            locationLat = media.latitude,
            locationLon = media.longitude,
            forwardFrom = parseForwardFrom(message)
        )
    }

    private fun tgKey(fileId: String?): String? = TelegramMessage.tgFileKey(fileId)

    private fun thumbKey(thumbnail: JSONObject?): String? = tgKey(thumbnail?.optString("file_id"))

    private fun parseEntities(array: JSONArray?): List<MessageEntity> {
        if (array == null) return emptyList()
        val out = ArrayList<MessageEntity>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val rawType = item.optString("type")
            val type = when (rawType) {
                "phone_number" -> "phone"
                "expandable_blockquote" -> "blockquote"
                "text_mention" -> "text_mention"
                else -> rawType
            }
            if (type.isBlank()) continue
            out.add(
                MessageEntity(
                    type = type,
                    offset = item.optInt("offset", 0),
                    length = item.optInt("length", 0),
                    url = item.optString("url").ifBlank { null },
                    language = item.optString("language").ifBlank { null }
                )
            )
        }
        return out
    }

    private fun parseReply(reply: JSONObject?): MessageReply? {
        if (reply == null) return null
        val from = reply.optJSONObject("from") ?: reply.optJSONObject("sender")
        val senderName = if (from != null) {
            listOf(
                from.optString("first_name").orEmpty(),
                from.optString("last_name").orEmpty()
            ).filter { it.isNotBlank() }.joinToString(" ")
                .ifBlank { from.optString("username").orEmpty() }
                .ifBlank { null }
        } else reply.optJSONObject("sender_chat")?.optString("title").orEmpty().ifBlank { null }
        val body = reply.optString("text").ifBlank { reply.optString("caption") }
        val replyMedia = detectMedia(reply)
        if (replyMedia.type == "service") return null
        val snippet = body.ifBlank { replyMedia.name.orEmpty() }.ifBlank { null }
        if (snippet == null && replyMedia.type in setOf("text", "other")) return null
        return MessageReply(
            messageId = reply.optLong("message_id", 0L).takeIf { it > 0L },
            senderName = senderName,
            snippet = snippet,
            contentType = replyMedia.type
        )
    }

    private fun parseButtons(markup: JSONObject?): List<List<MessageButton>> {
        val rowsArray = markup?.optJSONArray("inline_keyboard") ?: return emptyList()
        val rows = ArrayList<List<MessageButton>>()
        for (rowIndex in 0 until rowsArray.length()) {
            val rowArray = rowsArray.optJSONArray(rowIndex) ?: continue
            val row = ArrayList<MessageButton>()
            for (buttonIndex in 0 until rowArray.length()) {
                val button = rowArray.optJSONObject(buttonIndex) ?: continue
                val label = button.optString("text")
                if (label.isBlank()) continue
                val mapped = when {
                    button.has("callback_data") -> MessageButton(
                        label,
                        "callback",
                        button.optString("callback_data")
                    )
                    button.has("url") -> MessageButton(label, "url", button.optString("url"))
                    button.has("web_app") -> MessageButton(
                        label,
                        "url",
                        button.optJSONObject("web_app")?.optString("url")
                    )
                    button.has("login_url") -> MessageButton(
                        label,
                        "url",
                        button.optJSONObject("login_url")?.optString("url")
                    )
                    button.has("copy_text") -> MessageButton(
                        label,
                        "copy",
                        button.optJSONObject("copy_text")?.optString("text")
                    )
                    button.has("switch_inline_query_current_chat") ||
                        button.has("switch_inline_query") -> MessageButton(
                        label,
                        "switch_inline",
                        button.optString("switch_inline_query_current_chat")
                            .ifBlank { button.optString("switch_inline_query") }
                    )
                    else -> MessageButton(label, "unsupported", null)
                }
                row.add(mapped)
            }
            if (row.isNotEmpty()) rows.add(row)
        }
        return rows
    }

    private fun parseForwardFrom(message: JSONObject): String? {
        val origin = message.optJSONObject("forward_origin")
        if (origin != null) {
            val name = when (origin.optString("type")) {
                "user" -> listOf(
                    origin.optJSONObject("sender_user")?.optString("first_name").orEmpty(),
                    origin.optJSONObject("sender_user")?.optString("last_name").orEmpty()
                ).filter { it.isNotBlank() }.joinToString(" ")
                "hidden_user" -> origin.optString("sender_user_name")
                "chat", "channel" -> origin.optJSONObject("sender_chat")?.optString("title").orEmpty()
                    .ifBlank { origin.optJSONObject("chat")?.optString("title").orEmpty() }
                else -> ""
            }.trim()
            if (name.isNotBlank()) return name
        }
        val forwardFrom = message.optJSONObject("forward_from")
        if (forwardFrom != null) {
            val name = listOf(
                forwardFrom.optString("first_name").orEmpty(),
                forwardFrom.optString("last_name").orEmpty()
            ).filter { it.isNotBlank() }.joinToString(" ")
            if (name.isNotBlank()) return name
        }
        message.optJSONObject("forward_from_chat")?.optString("title").orEmpty()
            .takeIf { it.isNotBlank() }?.let { return it }
        message.optString("forward_sender_name").takeIf { it.isNotBlank() }?.let { return it }
        return null
    }

    private fun detectMedia(message: JSONObject): CloudMedia = when {
        message.has("photo") -> {
            val sizes = message.optJSONArray("photo") ?: JSONArray()
            var full: JSONObject? = null
            var preview: JSONObject? = null
            var bestArea = -1
            var previewArea = Int.MAX_VALUE
            for (index in 0 until sizes.length()) {
                val size = sizes.optJSONObject(index) ?: continue
                val width = size.optInt("width", 0)
                val height = size.optInt("height", 0)
                val area = width * height
                if (area > bestArea) {
                    bestArea = area
                    full = size
                }
                if (width >= 200 && area > 0 && area < previewArea) {
                    previewArea = area
                    preview = size
                }
            }
            if (full == null) full = sizes.optJSONObject(sizes.length() - 1)
            if (preview == null) preview = full
            CloudMedia(
                type = "photo",
                previewKey = tgKey(preview?.optString("file_id")),
                mediaKey = tgKey(full?.optString("file_id")),
                width = full?.optInt("width", 0) ?: 0,
                height = full?.optInt("height", 0) ?: 0,
                size = full?.optLong("file_size", 0L) ?: 0L,
                mime = "image/jpeg"
            )
        }

        message.has("video") -> {
            val video = message.optJSONObject("video")
            CloudMedia(
                type = "video",
                name = video?.optString("file_name"),
                previewKey = thumbKey(video?.optJSONObject("thumbnail")),
                mediaKey = tgKey(video?.optString("file_id")),
                width = video?.optInt("width", 0) ?: 0,
                height = video?.optInt("height", 0) ?: 0,
                duration = video?.optInt("duration", 0) ?: 0,
                size = video?.optLong("file_size", 0L) ?: 0L,
                mime = video?.optString("mime_type").orEmpty().ifBlank { null }
            )
        }

        message.has("animation") -> {
            val animation = message.optJSONObject("animation")
            CloudMedia(
                type = "animation",
                name = animation?.optString("file_name"),
                previewKey = thumbKey(animation?.optJSONObject("thumbnail")),
                mediaKey = tgKey(animation?.optString("file_id")),
                width = animation?.optInt("width", 0) ?: 0,
                height = animation?.optInt("height", 0) ?: 0,
                duration = animation?.optInt("duration", 0) ?: 0,
                size = animation?.optLong("file_size", 0L) ?: 0L,
                mime = animation?.optString("mime_type").orEmpty().ifBlank { null }
            )
        }

        message.has("sticker") -> {
            val sticker = message.optJSONObject("sticker")
            val animated = sticker?.optBoolean("is_animated", false) == true ||
                sticker?.optBoolean("is_video", false) == true
            val stickerKey = tgKey(sticker?.optString("file_id"))
            val thumb = thumbKey(sticker?.optJSONObject("thumbnail"))
            CloudMedia(
                type = "sticker",
                body = sticker?.optString("emoji"),
                previewKey = if (!animated && stickerKey != null) stickerKey else (thumb ?: stickerKey),
                mediaKey = stickerKey,
                width = sticker?.optInt("width", 0) ?: 0,
                height = sticker?.optInt("height", 0) ?: 0,
                size = sticker?.optLong("file_size", 0L) ?: 0L,
                mime = when {
                    sticker?.optBoolean("is_video", false) == true -> "video/webm"
                    animated -> "application/x-tgsticker"
                    else -> "image/webp"
                }
            )
        }

        message.has("document") -> {
            val document = message.optJSONObject("document")
            CloudMedia(
                type = "document",
                name = document?.optString("file_name"),
                previewKey = thumbKey(document?.optJSONObject("thumbnail")),
                mediaKey = tgKey(document?.optString("file_id")),
                size = document?.optLong("file_size", 0L) ?: 0L,
                mime = document?.optString("mime_type").orEmpty().ifBlank { null }
            )
        }

        message.has("audio") -> {
            val audio = message.optJSONObject("audio")
            val name = listOf(
                audio?.optString("title").orEmpty(),
                audio?.optString("performer").orEmpty()
            ).filter { it.isNotBlank() }.joinToString(" · ")
                .ifBlank { audio?.optString("file_name").orEmpty() }
            CloudMedia(
                type = "audio",
                name = name,
                previewKey = thumbKey(audio?.optJSONObject("thumbnail")),
                mediaKey = tgKey(audio?.optString("file_id")),
                duration = audio?.optInt("duration", 0) ?: 0,
                size = audio?.optLong("file_size", 0L) ?: 0L,
                mime = audio?.optString("mime_type").orEmpty().ifBlank { null }
            )
        }

        message.has("voice") -> {
            val voice = message.optJSONObject("voice")
            CloudMedia(
                type = "voice",
                mediaKey = tgKey(voice?.optString("file_id")),
                duration = voice?.optInt("duration", 0) ?: 0,
                size = voice?.optLong("file_size", 0L) ?: 0L,
                mime = voice?.optString("mime_type").orEmpty().ifBlank { null }
            )
        }

        message.has("video_note") -> {
            val note = message.optJSONObject("video_note")
            val length = note?.optInt("length", 0) ?: 0
            CloudMedia(
                type = "video_note",
                previewKey = thumbKey(note?.optJSONObject("thumbnail")),
                mediaKey = tgKey(note?.optString("file_id")),
                width = length,
                height = length,
                duration = note?.optInt("duration", 0) ?: 0,
                size = note?.optLong("file_size", 0L) ?: 0L,
                mime = "video/mp4"
            )
        }

        message.has("contact") -> {
            val contact = message.optJSONObject("contact")
            val name = listOf(
                contact?.optString("first_name").orEmpty(),
                contact?.optString("last_name").orEmpty()
            ).filter { it.isNotBlank() }.joinToString(" ")
            CloudMedia(
                type = "contact",
                body = name,
                name = contact?.optString("phone_number")
            )
        }

        message.has("venue") -> {
            val venue = message.optJSONObject("venue")
            val location = venue?.optJSONObject("location")
                ?: message.optJSONObject("location")
            CloudMedia(
                type = "location",
                body = venue?.optString("title"),
                name = venue?.optString("address"),
                latitude = location?.optDouble("latitude", 0.0) ?: 0.0,
                longitude = location?.optDouble("longitude", 0.0) ?: 0.0
            )
        }

        message.has("location") -> {
            val location = message.optJSONObject("location")
            CloudMedia(
                type = "location",
                latitude = location?.optDouble("latitude", 0.0) ?: 0.0,
                longitude = location?.optDouble("longitude", 0.0) ?: 0.0
            )
        }

        message.has("poll") -> {
            val poll = message.optJSONObject("poll")
            val options = ArrayList<PollOption>()
            val raw = poll?.optJSONArray("options") ?: JSONArray()
            for (i in 0 until raw.length()) {
                val option = raw.optJSONObject(i) ?: continue
                options.add(
                    PollOption(option.optString("text"), option.optInt("voter_count", 0))
                )
            }
            CloudMedia(
                "poll",
                body = poll?.optString("question"),
                pollOptions = options,
                pollTotalVotes = poll?.optInt("total_voter_count", 0) ?: 0,
                pollClosed = poll?.optBoolean("is_closed", false) == true
            )
        }

        message.has("dice") -> {
            val dice = message.optJSONObject("dice")
            CloudMedia(
                "dice",
                body = dice?.optString("emoji"),
                diceValue = dice?.optInt("value", 0) ?: 0
            )
        }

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
            message.has("video_chat_scheduled") -> CloudMedia("service")
        else -> CloudMedia("text")
    }
}