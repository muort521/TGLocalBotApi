package com.muort.localbotapi.data

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Small JSONL message cache. Telegram bot accounts cannot read chat history
 * through TDLib, so every live update is kept locally and merged with recent
 * Bot API updates when the timeline is opened.
 */
class MessageStore(context: Context) {
    private val root = File(context.filesDir, "chat_stream").apply { mkdirs() }

    @Synchronized
    fun load(sessionKey: String, chatId: Long, threadId: Long?): List<TelegramMessage> {
        val file = fileFor(sessionKey, chatId, threadId)
        if (!file.isFile) return emptyList()
        val since = clearedAt(sessionKey, chatId, threadId)
        val hiddenIds = hiddenIds(sessionKey, chatId, threadId)
        return runCatching {
            file.useLines { lines ->
                lines.mapNotNull { line ->
                    decode(line)?.takeIf {
                        it.chatId == chatId &&
                            threadMatches(it.threadId, threadId) &&
                            it.date >= since &&
                            it.id !in hiddenIds
                    }
                }.distinctBy { it.dedupeKey }.toList()
            }
        }.getOrElse { emptyList() }
    }

    fun visible(
        sessionKey: String,
        chatId: Long,
        threadId: Long?,
        messages: List<TelegramMessage>
    ): List<TelegramMessage> {
        val since = clearedAt(sessionKey, chatId, threadId)
        val hiddenIds = hiddenIds(sessionKey, chatId, threadId)
        return messages
            .filter { it.date >= since && it.id !in hiddenIds }
            .distinctBy { it.dedupeKey }
    }

    @Synchronized
    fun clear(sessionKey: String, chatId: Long, threadId: Long?): Long {
        val now = System.currentTimeMillis() / 1000L
        fileFor(sessionKey, chatId, threadId).delete()
        hiddenFileFor(sessionKey, chatId, threadId).delete()
        markerFileFor(sessionKey, chatId, threadId).writeText(
            JSONObject().put("cleared_at", now).toString()
        )
        return now
    }

    @Synchronized
    fun hide(sessionKey: String, chatId: Long, threadId: Long?, messageIds: Set<Long>) {
        if (messageIds.isEmpty()) return
        val hidden = hiddenIds(sessionKey, chatId, threadId).toMutableSet()
        hidden.addAll(messageIds)
        hiddenFileFor(sessionKey, chatId, threadId).writeText(
            hidden.joinToString("\n", postfix = "\n")
        )
    }

    @Synchronized
    fun clearedAt(sessionKey: String, chatId: Long, threadId: Long?): Long {
        val file = markerFileFor(sessionKey, chatId, threadId)
        if (!file.isFile) return 0L
        return runCatching {
            JSONObject(file.readText()).optLong("cleared_at", 0L)
        }.getOrDefault(0L)
    }

    @Synchronized
    fun hiddenIds(sessionKey: String, chatId: Long, threadId: Long?): Set<Long> {
        val file = hiddenFileFor(sessionKey, chatId, threadId)
        if (!file.isFile) return emptySet()
        return runCatching {
            file.readLines().mapNotNull { it.trim().toLongOrNull() }.toSet()
        }.getOrDefault(emptySet())
    }

    @Synchronized
    fun append(sessionKey: String, message: TelegramMessage) {
        if (sessionKey.isBlank()) return
        val storageThread = message.threadId?.takeIf { it != 1L }
        val file = fileFor(sessionKey, message.chatId, storageThread)
        runCatching {
            file.appendText(encode(message).toString() + "\n")
            if (file.length() > MAX_BYTES) {
                val tail = file.readLines().takeLast(MAX_MESSAGES)
                file.writeText(tail.joinToString("\n", postfix = "\n"))
            }
        }
    }

    private fun fileFor(sessionKey: String, chatId: Long, threadId: Long?): File {
        return File(root, "${safeKey(sessionKey, chatId, threadId)}.jsonl")
    }

    private fun markerFileFor(sessionKey: String, chatId: Long, threadId: Long?): File {
        return File(root, "${safeKey(sessionKey, chatId, threadId)}.clear.json")
    }

    private fun hiddenFileFor(sessionKey: String, chatId: Long, threadId: Long?): File {
        return File(root, "${safeKey(sessionKey, chatId, threadId)}.hidden")
    }

    private fun safeKey(sessionKey: String, chatId: Long, threadId: Long?): String {
        return "${sessionKey}_${chatId}_${threadId ?: 0L}"
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
    }

    private fun threadMatches(stored: Long?, wanted: Long?): Boolean {
        if (wanted == null) return stored == null || stored == 1L
        return stored == wanted
    }

    private fun encode(message: TelegramMessage): JSONObject = JSONObject()
        .put("id", message.id)
        .put("chat_id", message.chatId)
        .put("thread_id", message.threadId ?: 0L)
        .put("date", message.date)
        .put("is_outgoing", message.isOutgoing)
        .put("sender_id", message.senderId ?: 0L)
        .put("sender_kind", message.senderKind.orEmpty())
        .put("sender_name", message.senderName)
        .put("sender_username", message.senderUsername.orEmpty())
        .put("text", message.text)
        .put("content_type", message.contentType)
        .put("media_name", message.mediaName.orEmpty())
        .put("is_edited", message.isEdited)
        .put("is_channel_post", message.isChannelPost)
        .put("is_service", message.isService)

    private fun decode(line: String): TelegramMessage? = runCatching {
        val json = JSONObject(line)
        if (json.optLong("id", 0L) == 0L) return@runCatching null
        TelegramMessage(
            id = json.optLong("id", 0L),
            chatId = json.optLong("chat_id", 0L),
            threadId = json.optLong("thread_id", 0L).takeIf { it > 0L },
            date = json.optInt("date", 0),
            isOutgoing = json.optBoolean("is_outgoing", false),
            senderId = json.optLong("sender_id", 0L).takeIf { it > 0L },
            senderKind = json.optString("sender_kind").ifBlank { null },
            senderName = json.optString("sender_name"),
            senderUsername = json.optString("sender_username").ifBlank { null },
            text = json.optString("text"),
            contentType = json.optString("content_type").ifBlank { "other" },
            mediaName = json.optString("media_name").ifBlank { null },
            isEdited = json.optBoolean("is_edited", false),
            isChannelPost = json.optBoolean("is_channel_post", false),
            isService = json.optBoolean("is_service", false)
        )
    }.getOrNull()

    private companion object {
        const val MAX_BYTES = 8L * 1024L * 1024L
        const val MAX_MESSAGES = 3000
    }
}
