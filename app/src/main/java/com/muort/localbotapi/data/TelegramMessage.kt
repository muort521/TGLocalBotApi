package com.muort.localbotapi.data

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A rendered Telegram message. It is deliberately transport-neutral so the
 * timeline can use the same model for history pages and live TDLib updates.
 */
data class TelegramMessage(
    val id: Long,
    val chatId: Long,
    val threadId: Long?,
    val date: Int,
    val isOutgoing: Boolean,
    val senderId: Long?,
    val senderKind: String?,
    val senderName: String,
    val senderUsername: String?,
    val text: String,
    val contentType: String,
    val mediaName: String?,
    val isEdited: Boolean,
    val isChannelPost: Boolean,
    val isService: Boolean
) {
    val timeLabel: String
        get() = SimpleDateFormat("HH:mm", Locale.getDefault())
            .format(Date(date.toLong() * 1000L))

    val dayKey: String
        get() = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            .format(Date(date.toLong() * 1000L))

    val stableKey: String get() = "$chatId:$id"

    /**
     * Content-level identity used when the same Telegram post arrives through
     * more than one source (TDLib live update, local JSONL cache, Bot API
     * getUpdates). Message ids can differ between transport paths, while date,
     * sender and body stay identical.
     */
    val dedupeKey: String get() = buildString {
        append(chatId).append('|')
        append(threadId ?: 0L).append('|')
        append(date).append('|')
        append(senderId ?: 0L).append('|')
        append(senderName).append('|')
        append(contentType).append('|')
        append(mediaName.orEmpty()).append('|')
        append(text)
    }

    companion object {
        fun fromJson(
            json: JSONObject,
            senderName: String,
            senderUsername: String? = null
        ): TelegramMessage {
            val content = json.optJSONObject("content")
            val type = content?.optString("@type").orEmpty()
            val parsed = parseContent(type, content)
            val sender = json.optJSONObject("sender_id")
            val senderType = sender?.optString("@type").orEmpty()
            val senderId = when (senderType) {
                "messageSenderUser" -> sender?.optLong("user_id", 0L)?.takeIf { it != 0L }
                "messageSenderChat" -> sender?.optLong("chat_id", 0L)?.takeIf { it != 0L }
                else -> null
            }
            return TelegramMessage(
                id = json.optLong("id", 0L),
                chatId = json.optLong("chat_id", 0L),
                threadId = json.optLong("message_thread_id", 0L).takeIf { it > 0L }
                    ?: json.optJSONObject("topic_id")
                        ?.takeIf { it.optString("@type") == "messageTopicForum" }
                        ?.optLong("forum_topic_id", 0L)
                        ?.takeIf { it > 0L },
                date = json.optInt("date", 0),
                isOutgoing = json.optBoolean("is_outgoing", false),
                senderId = senderId,
                senderKind = senderType.ifBlank { null },
                senderName = senderName.trim(),
                senderUsername = senderUsername?.trim()?.trimStart('@')?.takeIf { it.isNotBlank() },
                text = parsed.first,
                contentType = parsed.second,
                mediaName = parsed.third,
                isEdited = json.optInt("edit_date", 0) > 0,
                isChannelPost = json.optBoolean("is_channel_post", false),
                isService = type == "messageService"
            )
        }

        private fun parseContent(type: String, content: JSONObject?): Triple<String, String, String?> {
            if (content == null) return Triple("", "other", null)
            return when (type) {
                "messageText" -> Triple(formattedText(content.optJSONObject("text")), "text", null)
                "messagePhoto" -> Triple(
                    formattedText(content.optJSONObject("caption")),
                    "photo",
                    null
                )
                "messageVideo" -> Triple(
                    formattedText(content.optJSONObject("caption")),
                    "video",
                    content.optJSONObject("video")?.optString("file_name").orEmpty().ifBlank { null }
                )
                "messageDocument" -> {
                    val name = content.optJSONObject("document")?.optString("file_name")
                        .orEmpty().ifBlank { null }
                    Triple(formattedText(content.optJSONObject("caption")), "document", name)
                }
                "messageAudio" -> {
                    val audio = content.optJSONObject("audio")
                    val name = listOfNotNull(
                        audio?.optString("title")?.takeIf { it.isNotBlank() },
                        audio?.optString("performer")?.takeIf { it.isNotBlank() }
                    ).joinToString(" · ").ifBlank {
                        audio?.optString("file_name").orEmpty()
                    }.ifBlank { null }
                    Triple(formattedText(content.optJSONObject("caption")), "audio", name)
                }
                "messageVoiceNote" -> Triple(
                    formattedText(content.optJSONObject("caption")),
                    "voice",
                    null
                )
                "messageAnimation" -> Triple(
                    formattedText(content.optJSONObject("caption")),
                    "animation",
                    content.optJSONObject("animation")?.optString("file_name").orEmpty().ifBlank { null }
                )
                "messageSticker" -> {
                    val emoji = content.optJSONObject("sticker")?.optString("emoji").orEmpty()
                    Triple(emoji, "sticker", null)
                }
                "messageVideoNote" -> Triple("", "video_note", null)
                "messageContact" -> {
                    val contact = content.optJSONObject("contact")
                    val name = listOfNotNull(
                        contact?.optString("first_name")?.takeIf { it.isNotBlank() },
                        contact?.optString("last_name")?.takeIf { it.isNotBlank() }
                    ).joinToString(" ").ifBlank { null }
                    Triple(name.orEmpty(), "contact", contact?.optString("phone_number").orEmpty().ifBlank { null })
                }
                "messageLocation" -> Triple("", "location", null)
                "messageVenue" -> {
                    val venue = content.optJSONObject("venue")
                    Triple(venue?.optString("title").orEmpty(), "location", venue?.optString("address").orEmpty().ifBlank { null })
                }
                "messagePoll" -> {
                    val poll = content.optJSONObject("poll")
                    Triple(poll?.optString("question").orEmpty(), "poll", null)
                }
                "messageDice" -> {
                    val dice = content.optJSONObject("dice")
                    Triple(dice?.optString("emoji").orEmpty(), "other", null)
                }
                "messageGame" -> {
                    val game = content.optJSONObject("game")
                    Triple(game?.optString("title").orEmpty(), "other", null)
                }
                "messageCall" -> Triple("", "call", null)
                "messageStory" -> Triple("", "story", null)
                "messageService" -> Triple(
                    formattedText(content.optJSONObject("text")),
                    "service",
                    null
                )
                "messageUnsupported" -> Triple("", "other", null)
                else -> Triple("", "other", null)
            }
        }

        private fun formattedText(node: JSONObject?): String {
            if (node == null) return ""
            return node.optJSONObject("text")?.optString("text").orEmpty()
                .ifBlank { node.optString("text") }
        }
    }
}

/** A history page loaded from TDLib, with the numeric chat id actually resolved. */
data class LoadedHistory(
    val chatId: Long,
    val messages: List<TelegramMessage>,
    val restricted: Boolean = false
)

/** An incoming update from TDLib. */
data class LiveChatMessage(
    val sessionKey: String,
    val message: TelegramMessage
)

/** A history page delivered back to the UI. */
data class ChatHistorySnapshot(
    val targetKey: String,
    val chatId: Long,
    val messages: List<TelegramMessage>,
    val error: String? = null,
    val notice: String? = null
)
