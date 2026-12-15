package com.muort.localbotapi.data

import org.json.JSONArray
import org.json.JSONObject

/** A Telegram text entity (bold, italic, link, code, blockquote, …). Offsets are UTF-16. */
data class MessageEntity(
    val type: String,
    val offset: Int,
    val length: Int,
    val url: String? = null,
    val language: String? = null
)

/** One inline keyboard button attached to a message. */
data class MessageButton(
    val text: String,
    /** callback | url | copy | switch_inline | unsupported */
    val kind: String,
    val value: String? = null
)

/** Compact quote of the message being replied to. */
data class MessageReply(
    val messageId: Long? = null,
    val senderName: String? = null,
    val snippet: String? = null,
    val contentType: String? = null
)

data class PollOption(val text: String, val votes: Int = 0)

data class LinkPreviewInfo(
    val url: String? = null,
    val siteName: String? = null,
    val title: String? = null,
    val description: String? = null
)

/** JSON helpers used by [MessageStore] to persist rich message metadata. */
object MessageExtras {
    fun encodeEntities(list: List<MessageEntity>): JSONArray {
        val array = JSONArray()
        for (entity in list) {
            val obj = JSONObject()
                .put("type", entity.type)
                .put("offset", entity.offset)
                .put("length", entity.length)
            entity.url?.takeIf { it.isNotBlank() }?.let { obj.put("url", it) }
            entity.language?.takeIf { it.isNotBlank() }?.let { obj.put("language", it) }
            array.put(obj)
        }
        return array
    }

    fun decodeEntities(array: JSONArray?): List<MessageEntity> {
        if (array == null) return emptyList()
        val out = ArrayList<MessageEntity>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val type = obj.optString("type")
            if (type.isBlank()) continue
            out.add(
                MessageEntity(
                    type = type,
                    offset = obj.optInt("offset", 0),
                    length = obj.optInt("length", 0),
                    url = obj.optString("url").ifBlank { null },
                    language = obj.optString("language").ifBlank { null }
                )
            )
        }
        return out
    }

    fun encodeButtons(rows: List<List<MessageButton>>): JSONArray {
        val out = JSONArray()
        for (row in rows) {
            val rowArray = JSONArray()
            for (button in row) {
                val obj = JSONObject()
                    .put("text", button.text)
                    .put("kind", button.kind)
                button.value?.let { obj.put("value", it) }
                rowArray.put(obj)
            }
            if (rowArray.length() > 0) out.put(rowArray)
        }
        return out
    }

    fun decodeButtons(array: JSONArray?): List<List<MessageButton>> {
        if (array == null) return emptyList()
        val rows = ArrayList<List<MessageButton>>(array.length())
        for (i in 0 until array.length()) {
            val rowArray = array.optJSONArray(i) ?: continue
            val row = ArrayList<MessageButton>(rowArray.length())
            for (j in 0 until rowArray.length()) {
                val obj = rowArray.optJSONObject(j) ?: continue
                val text = obj.optString("text")
                if (text.isBlank()) continue
                row.add(
                    MessageButton(
                        text = text,
                        kind = obj.optString("kind").ifBlank { "unsupported" },
                        value = obj.optString("value").ifBlank { null }
                    )
                )
            }
            if (row.isNotEmpty()) rows.add(row)
        }
        return rows
    }

    fun encodeReply(reply: MessageReply?): String? {
        if (reply == null) return null
        val obj = JSONObject()
        reply.messageId?.let { obj.put("message_id", it) }
        reply.senderName?.takeIf { it.isNotBlank() }?.let { obj.put("sender_name", it) }
        reply.snippet?.takeIf { it.isNotBlank() }?.let { obj.put("snippet", it) }
        reply.contentType?.takeIf { it.isNotBlank() }?.let { obj.put("content_type", it) }
        return obj.toString()
    }

    fun decodeReply(raw: String?): MessageReply? {
        if (raw.isNullOrBlank()) return null
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val reply = MessageReply(
            messageId = obj.optLong("message_id", 0L).takeIf { it > 0L },
            senderName = obj.optString("sender_name").ifBlank { null },
            snippet = obj.optString("snippet").ifBlank { null },
            contentType = obj.optString("content_type").ifBlank { null }
        )
        return if (reply.senderName == null && reply.snippet == null &&
            reply.contentType == null && reply.messageId == null
        ) null else reply
    }

    fun encodePoll(options: List<PollOption>): JSONArray {
        val out = JSONArray()
        for (option in options) {
            out.put(JSONObject().put("text", option.text).put("votes", option.votes))
        }
        return out
    }

    fun decodePoll(array: JSONArray?): List<PollOption> {
        if (array == null) return emptyList()
        val out = ArrayList<PollOption>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            out.add(PollOption(obj.optString("text"), obj.optInt("votes", 0)))
        }
        return out
    }

    fun encodeLinkPreview(preview: LinkPreviewInfo?): String? {
        if (preview == null) return null
        val obj = JSONObject()
        preview.url?.takeIf { it.isNotBlank() }?.let { obj.put("url", it) }
        preview.siteName?.takeIf { it.isNotBlank() }?.let { obj.put("site_name", it) }
        preview.title?.takeIf { it.isNotBlank() }?.let { obj.put("title", it) }
        preview.description?.takeIf { it.isNotBlank() }?.let { obj.put("description", it) }
        return if (obj.length() == 0) null else obj.toString()
    }

    fun decodeLinkPreview(raw: String?): LinkPreviewInfo? {
        if (raw.isNullOrBlank()) return null
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val preview = LinkPreviewInfo(
            url = obj.optString("url").ifBlank { null },
            siteName = obj.optString("site_name").ifBlank { null },
            title = obj.optString("title").ifBlank { null },
            description = obj.optString("description").ifBlank { null }
        )
        return if (preview.url == null && preview.title == null &&
            preview.siteName == null && preview.description == null
        ) null else preview
    }
}