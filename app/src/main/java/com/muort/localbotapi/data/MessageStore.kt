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
        val hidden = readHidden(sessionKey, chatId, threadId)
        return runCatching {
            file.useLines { lines ->
                lines.mapNotNull { line ->
                    decode(line)?.takeIf {
                        it.chatId == chatId &&
                            threadMatches(it.threadId, threadId) &&
                            it.date >= since &&
                            it.id !in hidden.ids &&
                            it.editMatchKey !in hidden.keys
                    }
                }.toList().asReversed()
                    .distinctBy { it.chatId to it.id }
                    .distinctBy { it.dedupeKey }
                    .asReversed()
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
        val hidden = readHidden(sessionKey, chatId, threadId)
        return messages
            .filter {
                it.date >= since &&
                    it.id !in hidden.ids &&
                    it.editMatchKey !in hidden.keys
            }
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
        val state = readHidden(sessionKey, chatId, threadId)
        writeHidden(sessionKey, chatId, threadId, state.ids + messageIds, state.keys)
    }

    /** Hides the given id plus any cached duplicate of the same post from another transport. */
    @Synchronized
    fun hideMatching(
        sessionKey: String,
        chatId: Long,
        threadId: Long?,
        messageId: Long,
        matchKey: String?
    ) {
        val ids = mutableSetOf(messageId)
        val key = matchKey?.takeIf { it.isNotBlank() }
        // Transport ids differ: Bot API uses the short server id, TDLib prefixes it
        // with the chat/local bits (server_id << 20). Hide both representations and
        // remember the content key so stale getUpdates copies cannot reappear.
        if (messageId >= (1L shl 20)) {
            ids.add(messageId ushr 20)
        } else if (messageId > 0L) {
            ids.add(messageId shl 20)
        }
        if (key != null) {
            val file = fileFor(sessionKey, chatId, threadId)
            if (file.isFile) {
                runCatching {
                    file.useLines { lines ->
                        lines.forEach { line ->
                            decode(line)?.takeIf { it.editMatchKey == key }?.let { ids.add(it.id) }
                        }
                    }
                }
            }
        }
        val state = readHidden(sessionKey, chatId, threadId)
        writeHidden(
            sessionKey,
            chatId,
            threadId,
            state.ids + ids,
            if (key != null) state.keys + key else state.keys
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
        return readHidden(sessionKey, chatId, threadId).ids
    }

    private data class HiddenState(val ids: Set<Long>, val keys: Set<String>)

    @Synchronized
    private fun readHidden(sessionKey: String, chatId: Long, threadId: Long?): HiddenState {
        val file = hiddenFileFor(sessionKey, chatId, threadId)
        if (!file.isFile) return HiddenState(emptySet(), emptySet())
        return runCatching {
            val ids = mutableSetOf<Long>()
            val keys = mutableSetOf<String>()
            file.readLines().forEach { raw ->
                val line = raw.trim()
                if (line.startsWith(KEY_PREFIX)) {
                    val key = line.removePrefix(KEY_PREFIX)
                    if (key.isNotBlank()) keys.add(key)
                } else {
                    line.toLongOrNull()?.let { ids.add(it) }
                }
            }
            HiddenState(ids, keys)
        }.getOrDefault(HiddenState(emptySet(), emptySet()))
    }

    private fun writeHidden(
        sessionKey: String,
        chatId: Long,
        threadId: Long?,
        ids: Set<Long>,
        keys: Set<String>
    ) {
        val lines = ArrayList<String>(ids.size + keys.size)
        ids.forEach { lines.add(it.toString()) }
        keys.forEach { lines.add(KEY_PREFIX + it) }
        hiddenFileFor(sessionKey, chatId, threadId)
            .writeText(lines.joinToString("\n", postfix = if (lines.isEmpty()) "" else "\n"))
    }

    /** Replaces cached rows that share the message id (used after an in-place edit). */
    @Synchronized
    fun update(sessionKey: String, message: TelegramMessage) {
        if (sessionKey.isBlank()) return
        val storageThread = message.threadId?.takeIf { it != 1L }
        val file = fileFor(sessionKey, message.chatId, storageThread)
        runCatching {
            val lines = if (file.isFile) file.readLines() else emptyList()
            val out = ArrayList<String>(lines.size + 1)
            var replaced = false
            lines.forEach { line ->
                val existing = decode(line)
                val sameMessage = existing != null && (
                    (existing.id == message.id && existing.chatId == message.chatId) ||
                        existing.editMatchKey == message.editMatchKey
                    )
                if (sameMessage) {
                    if (!replaced) {
                        out.add(encode(message).toString())
                        replaced = true
                    }
                } else {
                    out.add(line)
                }
            }
            if (!replaced) out.add(encode(message).toString())
            file.writeText(out.takeLast(MAX_MESSAGES).joinToString("\n", postfix = "\n"))
        }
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
        .put("preview_file_key", message.previewFileKey.orEmpty())
        .put("preview_path", message.previewPath.orEmpty())
        .put("media_file_key", message.mediaFileKey.orEmpty())
        .put("media_path", message.mediaPath.orEmpty())
        .put("media_size", message.mediaSize)
        .put("media_width", message.mediaWidth)
        .put("media_height", message.mediaHeight)
        .put("media_duration", message.mediaDuration)
        .put("media_mime", message.mediaMime.orEmpty())
        .put("entities", MessageExtras.encodeEntities(message.entities))
        .put("buttons", MessageExtras.encodeButtons(message.buttons))
        .put("sender_is_admin", message.senderIsAdmin)
        .put("dice_value", message.diceValue)
        .put("poll_options", MessageExtras.encodePoll(message.pollOptions))
        .put("poll_total_votes", message.pollTotalVotes)
        .put("poll_closed", message.pollClosed)
        .put("location_lat", message.locationLat)
        .put("location_lon", message.locationLon)
        .put("forward_from", message.forwardFrom.orEmpty())
        .put("sender_avatar_file_key", message.senderAvatarFileKey.orEmpty())
        .put("sender_avatar_path", message.senderAvatarPath.orEmpty())
        .apply {
            MessageExtras.encodeReply(message.reply)?.let { put("reply", it) }
            MessageExtras.encodeLinkPreview(message.linkPreview)?.let { put("link_preview", it) }
        }

    private val LEGACY_DICE_EMOJIS = setOf("🎲", "🎯", "🎳", "🏀", "⚽", "🎰")

    private fun decode(line: String): TelegramMessage? = runCatching {
        val json = JSONObject(line)
        if (json.optLong("id", 0L) == 0L) return@runCatching null
        val rawText = json.optString("text")
        val rawType = json.optString("content_type").ifBlank { "other" }
        // Older cache rows stored dice/contact messages without structured fields.
        val migratedType = if (!json.has("dice_value") && rawType == "other" &&
            rawText.trim() in LEGACY_DICE_EMOJIS
        ) "dice" else rawType
        val rawMediaName = json.optString("media_name").ifBlank { null }
        if (migratedType == "contact" && rawText.isBlank() && rawMediaName.isNullOrBlank()) {
            return@runCatching null
        }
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
            text = rawText,
            contentType = migratedType,
            mediaName = rawMediaName,
            isEdited = json.optBoolean("is_edited", false),
            isChannelPost = json.optBoolean("is_channel_post", false),
            isService = json.optBoolean("is_service", false),
            previewFileKey = json.optString("preview_file_key").ifBlank { null },
            previewPath = json.optString("preview_path").ifBlank { null },
            mediaFileKey = json.optString("media_file_key").ifBlank { null },
            mediaPath = json.optString("media_path").ifBlank { null },
            mediaSize = json.optLong("media_size", 0L),
            mediaWidth = json.optInt("media_width", 0),
            mediaHeight = json.optInt("media_height", 0),
            mediaDuration = json.optInt("media_duration", 0),
            mediaMime = json.optString("media_mime").ifBlank { null },
            entities = MessageExtras.decodeEntities(json.optJSONArray("entities")),
            reply = MessageExtras.decodeReply(if (json.isNull("reply")) null else json.optString("reply"))
                ?.takeIf {
                    it.contentType != "service" &&
                        (it.snippet != null || it.contentType != null || it.senderName != null)
                },
            buttons = MessageExtras.decodeButtons(json.optJSONArray("buttons")),
            senderIsAdmin = json.optBoolean("sender_is_admin", false),
            diceValue = json.optInt("dice_value", 0),
            pollOptions = MessageExtras.decodePoll(json.optJSONArray("poll_options")),
            pollTotalVotes = json.optInt("poll_total_votes", 0),
            pollClosed = json.optBoolean("poll_closed", false),
            locationLat = json.optDouble("location_lat", 0.0),
            locationLon = json.optDouble("location_lon", 0.0),
            linkPreview = MessageExtras.decodeLinkPreview(
                if (json.isNull("link_preview")) null else json.optString("link_preview")
            ),
            forwardFrom = json.optString("forward_from").ifBlank { null },
            senderAvatarFileKey = json.optString("sender_avatar_file_key").ifBlank { null },
            senderAvatarPath = json.optString("sender_avatar_path").ifBlank { null }
        )
    }.getOrNull()

    private companion object {
        const val KEY_PREFIX = "k:"
        const val MAX_BYTES = 8L * 1024L * 1024L
        const val MAX_MESSAGES = 3000
    }
}
