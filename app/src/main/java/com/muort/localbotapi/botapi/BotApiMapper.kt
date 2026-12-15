package com.muort.localbotapi.botapi

import android.util.Base64
import com.muort.localbotapi.core.BotRuntime
import com.muort.localbotapi.net.TdClient
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Translates TDLib updates into Bot API `Update` objects.
 *
 * TDLib is the same engine the official `telegram-bot-api` server is built on, so the
 * mapping is mostly mechanical. The parts that need care:
 *  - Bot API splits channel posts into `channel_post` / `edited_channel_post`;
 *  - callback data arrives base64-encoded from TDLib but is a plain string in Bot API;
 *  - chat/message ids are already the Bot API ids for bots, so they pass through.
 */
class BotApiMapper(private val td: TdClient) {

    private val chatCache = ConcurrentHashMap<Long, JSONObject>()
    private val userCache = ConcurrentHashMap<Long, JSONObject>()

    suspend fun map(raw: JSONObject): JSONObject? {
        return try {
            when (raw.optString("@type")) {
                "updateNewMessage", "updateNewChannelMessage" -> {
                    val message = raw.optJSONObject("message") ?: return null
                    if (message.optBoolean("is_outgoing")) return null
                    val chat = chat(message.optLong("chat_id"))
                    val key = if (chat.optString("type") == "channel") "channel_post" else "message"
                    JSONObject().put(key, message(message, chat))
                }

                "updateMessageContent" -> editedMessage(raw)

                "updateNewCallbackQuery" -> {
                    val query = raw
                    val body = JSONObject()
                        .put("id", query.optLong("id").toString())
                        .put("from", user(query.optLong("sender_user_id")))
                        .put("chat_instance", query.optString("chat_instance"))
                    query.optJSONObject("message")?.let { message ->
                        body.put("message", message(message, chat(message.optLong("chat_id"))))
                    }
                    query.optString("inline_message_id").takeIf { it.isNotBlank() }?.let {
                        body.put("inline_message_id", it)
                    }
                    decodeBase64(query.optString("data"))?.let { body.put("data", it) }
                    query.optString("game_short_name").takeIf { it.isNotBlank() }?.let {
                        body.put("game_short_name", it)
                    }
                    JSONObject().put("callback_query", body)
                }

                "updateNewInlineCallbackQuery" -> {
                    val body = JSONObject()
                        .put("id", raw.optLong("id").toString())
                        .put("from", user(raw.optLong("sender_user_id")))
                        .put("chat_instance", raw.optString("chat_instance"))
                    raw.optString("inline_message_id").takeIf { it.isNotBlank() }?.let {
                        body.put("inline_message_id", it)
                    }
                    decodeBase64(raw.optString("data"))?.let { body.put("data", it) }
                    JSONObject().put("callback_query", body)
                }

                "updateNewInlineQuery" -> {
                    val body = JSONObject()
                        .put("id", raw.optLong("id").toString())
                        .put("from", user(raw.optLong("sender_user_id")))
                        .put("query", raw.optString("query"))
                        .put("offset", raw.optString("offset"))
                    raw.optJSONObject("user_location")?.let { body.put("location", location(it)) }
                    JSONObject().put("inline_query", body)
                }

                "updateNewChosenInlineResult" -> {
                    val body = JSONObject()
                        .put("result_id", raw.optString("result_id"))
                        .put("from", user(raw.optLong("sender_user_id")))
                        .put("query", raw.optString("query"))
                    raw.optString("inline_message_id").takeIf { it.isNotBlank() }?.let {
                        body.put("inline_message_id", it)
                    }
                    raw.optJSONObject("user_location")?.let { body.put("location", location(it)) }
                    JSONObject().put("chosen_inline_result", body)
                }

                "updateNewShippingQuery" -> {
                    val body = JSONObject()
                        .put("id", raw.optLong("id").toString())
                        .put("from", user(raw.optLong("sender_user_id")))
                        .put("invoice_payload", decodeBase64(raw.optString("invoice_payload")).orEmpty())
                    raw.optJSONObject("shipping_address")?.let {
                        body.put("shipping_address", shippingAddress(it))
                    }
                    JSONObject().put("shipping_query", body)
                }

                "updateNewPreCheckoutQuery" -> {
                    val body = JSONObject()
                        .put("id", raw.optLong("id").toString())
                        .put("from", user(raw.optLong("sender_user_id")))
                        .put("currency", raw.optString("currency"))
                        .put("total_amount", raw.optInt("total_amount", 0))
                        .put(
                            "invoice_payload",
                            decodeBase64(raw.optString("invoice_payload")).orEmpty()
                        )
                    raw.optString("shipping_option_id").takeIf { it.isNotBlank() }?.let {
                        body.put("shipping_option_id", it)
                    }
                    raw.optJSONObject("order_info")?.let { body.put("order_info", orderInfo(it)) }
                    JSONObject().put("pre_checkout_query", body)
                }

                "updatePollAnswer" -> {
                    val body = JSONObject()
                        .put("poll_id", raw.optLong("poll_id").toString())
                        .put("option_ids", raw.optJSONArray("option_ids") ?: JSONArray())
                    val voter = raw.optJSONObject("voter_id")
                    when (voter?.optString("@type")) {
                        "messageSenderUser" -> body.put("user", user(voter.optLong("user_id")))
                        "messageSenderChat" -> body.put("voter_chat", chat(voter.optLong("chat_id")))
                    }
                    JSONObject().put("poll_answer", body)
                }

                else -> null
            }
        } catch (e: Exception) {
            BotRuntime.log("Bot API update mapping failed: ${e.message}")
            null
        }
    }

    private suspend fun editedMessage(raw: JSONObject): JSONObject? {
        val chatId = raw.optLong("chat_id")
        val messageId = raw.optLong("message_id")
        if (chatId == 0L || messageId == 0L) return null
        val message = runCatching {
            td.call(
                "getMessage",
                JSONObject().put("chat_id", chatId).put("message_id", messageId),
                15_000L
            )
        }.getOrNull() ?: return null
        // Bot edits of its own messages must not come back as edited_message.
        if (message.optBoolean("is_outgoing")) return null
        val chat = chat(chatId)
        val key = if (chat.optString("type") == "channel") "edited_channel_post" else "edited_message"
        return JSONObject().put(key, message(message, chat))
    }

    private suspend fun message(message: JSONObject, chat: JSONObject): JSONObject {
        // TDLib packs message ids as server_id << 20 | local bits; the Bot API exposes
        // the plain server id, so it has to be shifted back before leaving this layer.
        val out = JSONObject()
            .put("message_id", message.optLong("id") ushr 20)
            .put("date", message.optLong("date"))
            .put("chat", chat)

        val topic = message.optJSONObject("topic_id")
        val isForumTopic = topic != null && topic.optString("@type") == "messageTopicForum"
        val threadId = forumThreadId(message)
        if (isForumTopic) {
            out.put("is_topic_message", true)
        }
        if (threadId > 0L) out.put("message_thread_id", threadId)

        val sender = message.optJSONObject("sender_id")
        when (sender?.optString("@type")) {
            "messageSenderUser" -> out.put("from", user(sender.optLong("user_id")))
            "messageSenderChat" -> out.put("sender_chat", chat(sender.optLong("chat_id")))
        }
        message.optString("author_signature").takeIf { it.isNotBlank() }?.let {
            out.put("author_signature", it)
        }

        message.optJSONObject("reply_to")?.let { reply ->
            if (reply.optString("@type") == "messageReplyToMessage") {
                val replyId = reply.optLong("message_id", 0L)
                val replyServerId = replyId ushr 20
                // TDLib links every forum-topic message to the topic's root message; the
                // Bot API does not expose that as reply_to_message (it uses message_thread_id).
                if (replyServerId > 0L && replyServerId != threadId) {
                    out.put(
                        "reply_to_message",
                        JSONObject().put("message_id", replyServerId)
                    )
                }
            }
        }

        val content = message.optJSONObject("content")
        if (content != null) fillContent(out, content)

        val editDate = message.optLong("edit_date", 0L)
        if (editDate > 0L) out.put("edit_date", editDate)
        if (message.optBoolean("has_protected_content", false)) out.put("has_protected_content", true)

        return out
    }

    private fun forumThreadId(message: JSONObject): Long {
        val topic = message.optJSONObject("topic_id")
        if (topic != null && topic.optString("@type") == "messageTopicForum") {
            return topic.optLong("forum_topic_id", 0L)
        }
        return message.optLong("message_thread_id", 0L)
    }

    private suspend fun fillContent(out: JSONObject, content: JSONObject) {
        when (content.optString("@type")) {
            "messageText" -> {
                val formatted = content.optJSONObject("text") ?: return
                out.put("text", formatted.optString("text"))
                formatted.optJSONArray("entities")?.let { entities ->
                    val mapped = entities(entities)
                    if (mapped.length() > 0) out.put("entities", mapped)
                }
                content.optJSONObject("link_preview_options")?.let { preview ->
                    if (!preview.optBoolean("is_disabled", false)) {
                        preview.optString("url").takeIf { it.isNotBlank() }?.let { url ->
                            out.put(
                                "link_preview_options",
                                JSONObject().put("url", url)
                                    .put("is_disabled", false)
                            )
                        }
                    }
                }
            }

            "messagePhoto" -> {
                val sizes = content.optJSONArray("sizes") ?: JSONArray()
                val photos = JSONArray()
                for (index in 0 until sizes.length()) {
                    val size = sizes.optJSONObject(index) ?: continue
                    val file = size.optJSONObject("photo") ?: continue
                    photos.put(
                        JSONObject()
                            .put("file_id", fileId(file))
                            .put("file_unique_id", fileUniqueId(file))
                            .put("width", size.optInt("width", 0))
                            .put("height", size.optInt("height", 0))
                            .put("file_size", fileSize(file))
                    )
                }
                if (photos.length() > 0) out.put("photo", photos)
                fillCaption(out, content.optJSONObject("caption"))
                if (content.optBoolean("has_spoiler", false)) out.put("has_media_spoiler", true)
            }

            "messageVideo" -> {
                val video = content.optJSONObject("video") ?: return
                out.put(
                    "video",
                    mediaFile(video.optJSONObject("video"), content.optString("file_name"))
                        .put("width", video.optInt("width", 0))
                        .put("height", video.optInt("height", 0))
                        .put("duration", video.optInt("duration", 0))
                        .put("mime_type", video.optString("mime_type").ifBlank { "video/mp4" })
                )
                fillCaption(out, content.optJSONObject("caption"))
                if (content.optBoolean("has_spoiler", false)) out.put("has_media_spoiler", true)
            }

            "messageAnimation" -> {
                val animation = content.optJSONObject("animation") ?: return
                out.put(
                    "animation",
                    mediaFile(animation.optJSONObject("animation"), content.optString("file_name"))
                        .put("width", animation.optInt("width", 0))
                        .put("height", animation.optInt("height", 0))
                        .put("duration", animation.optInt("duration", 0))
                        .put("mime_type", animation.optString("mime_type").ifBlank { "video/mp4" })
                )
                fillCaption(out, content.optJSONObject("caption"))
            }

            "messageDocument" -> {
                val document = content.optJSONObject("document") ?: return
                out.put(
                    "document",
                    mediaFile(document.optJSONObject("document"), document.optString("file_name"))
                        .put(
                            "mime_type",
                            document.optString("mime_type").ifBlank { "application/octet-stream" }
                        )
                )
                fillCaption(out, content.optJSONObject("caption"))
            }

            "messageAudio" -> {
                val audio = content.optJSONObject("audio") ?: return
                out.put(
                    "audio",
                    mediaFile(audio.optJSONObject("audio"), audio.optString("file_name"))
                        .put("duration", audio.optInt("duration", 0))
                        .put("performer", audio.optString("performer"))
                        .put("title", audio.optString("title"))
                        .put("mime_type", audio.optString("mime_type").ifBlank { "audio/mpeg" })
                )
                fillCaption(out, content.optJSONObject("caption"))
            }

            "messageVoiceNote" -> {
                val voice = content.optJSONObject("voice_note") ?: return
                out.put(
                    "voice",
                    mediaFile(voice.optJSONObject("voice_note"), "voice.ogg")
                        .put("duration", content.optInt("duration", 0))
                        .put("mime_type", content.optString("mime_type").ifBlank { "audio/ogg" })
                )
                fillCaption(out, content.optJSONObject("caption"))
            }

            "messageVideoNote" -> {
                val note = content.optJSONObject("video_note") ?: return
                out.put(
                    "video_note",
                    mediaFile(note.optJSONObject("video_note"), "video_note.mp4")
                        .put("length", content.optInt("length", 0))
                        .put("duration", content.optInt("duration", 0))
                )
            }

            "messageSticker" -> {
                val sticker = content.optJSONObject("sticker") ?: return
                val file = sticker.optJSONObject("sticker") ?: return
                val isAnimated = sticker.optJSONObject("format")
                    ?.optString("@type") == "stickerFormatAnimated"
                val isVideo = sticker.optJSONObject("format")
                    ?.optString("@type") == "stickerFormatVideo"
                out.put(
                    "sticker",
                    mediaFile(file, "sticker.webp")
                        .put("width", sticker.optInt("width", 0))
                        .put("height", sticker.optInt("height", 0))
                        .put("is_animated", isAnimated)
                        .put("is_video", isVideo)
                        .put("emoji", sticker.optString("emoji"))
                        .put("set_name", "")
                        .put("type", if (isVideo) "video" else if (isAnimated) "animated" else "regular")
                )
            }

            "messageLocation" -> {
                content.optJSONObject("location")?.let { out.put("location", location(it)) }
            }

            "messageVenue" -> {
                val venue = content.optJSONObject("venue") ?: return
                out.put(
                    "venue",
                    JSONObject()
                        .put("location", location(venue.optJSONObject("location") ?: JSONObject()))
                        .put("title", venue.optString("title"))
                        .put("address", venue.optString("address"))
                )
            }

            "messageContact" -> {
                val contact = content.optJSONObject("contact") ?: return
                out.put(
                    "contact",
                    JSONObject()
                        .put("phone_number", contact.optString("phone_number"))
                        .put("first_name", contact.optString("first_name"))
                        .put("last_name", contact.optString("last_name"))
                        .put("user_id", contact.optLong("user_id", 0L))
                )
            }

            "messagePoll" -> {
                content.optJSONObject("poll")?.let { out.put("poll", poll(it)) }
            }

            "messageDice" -> {
                // TDLib 1.8.72 flattens the dice fields onto messageDice (no nested "dice").
                out.put(
                    "dice",
                    JSONObject().put("emoji", content.optString("emoji"))
                        .put("value", content.optInt("value", 0))
                )
            }

            "messageInvoice" -> {
                out.put(
                    "invoice",
                    JSONObject()
                        .put("title", content.optString("title"))
                        .put("description", content.optString("description"))
                        .put("currency", content.optString("currency"))
                        .put("total_amount", content.optInt("total_amount", 0))
                )
            }
        }
    }

    private suspend fun fillCaption(out: JSONObject, caption: JSONObject?) {
        if (caption == null) return
        val text = caption.optString("text")
        if (text.isBlank()) return
        out.put("caption", text)
        caption.optJSONArray("entities")?.let { entities ->
            val mapped = entities(entities)
            if (mapped.length() > 0) out.put("caption_entities", mapped)
        }
    }

    private fun mediaFile(file: JSONObject?, name: String?): JSONObject {
        val result = JSONObject()
        if (file == null) {
            result.put("file_id", "").put("file_unique_id", "")
            return result
        }
        result
            .put("file_id", fileId(file))
            .put("file_unique_id", fileUniqueId(file))
            .put("file_size", fileSize(file))
        name?.takeIf { it.isNotBlank() }?.let { result.put("file_name", it) }
        return result
    }

    private suspend fun entities(entities: JSONArray): JSONArray {
        val result = JSONArray()
        for (index in 0 until entities.length()) {
            val entity = entities.optJSONObject(index) ?: continue
            val type = entity.optJSONObject("type") ?: continue
            val mapped = JSONObject()
                .put("offset", entity.optInt("offset", 0))
                .put("length", entity.optInt("length", 0))
            when (type.optString("@type")) {
                "textEntityTypeBold" -> mapped.put("type", "bold")
                "textEntityTypeItalic" -> mapped.put("type", "italic")
                "textEntityTypeUnderline" -> mapped.put("type", "underline")
                "textEntityTypeStrikethrough" -> mapped.put("type", "strikethrough")
                "textEntityTypeSpoiler" -> mapped.put("type", "spoiler")
                "textEntityTypeCode" -> mapped.put("type", "code")
                "textEntityTypePre" -> mapped.put("type", "pre")
                "textEntityTypePreCode" -> mapped.put("type", "pre")
                    .put("language", type.optString("language"))
                "textEntityTypeBlockquote" -> mapped.put("type", "blockquote")
                "textEntityTypeTextUrl" -> mapped.put("type", "text_link")
                    .put("url", type.optString("url"))
                "textEntityTypeUrl" -> mapped.put("type", "url")
                "textEntityTypeEmailAddress" -> mapped.put("type", "email")
                "textEntityTypePhoneNumber" -> mapped.put("type", "phone_number")
                "textEntityTypeMention" -> mapped.put("type", "mention")
                "textEntityTypeHashtag" -> mapped.put("type", "hashtag")
                "textEntityTypeCashtag" -> mapped.put("type", "cashtag")
                "textEntityTypeBotCommand" -> mapped.put("type", "bot_command")
                "textEntityTypeCustomEmoji" -> mapped.put("type", "custom_emoji")
                    .put("custom_emoji_id", type.optLong("custom_emoji_id").toString())
                "textEntityTypeMentionName" -> {
                    mapped.put("type", "text_mention")
                    mapped.put("user", user(type.optLong("user_id")))
                }
                else -> continue
            }
            result.put(mapped)
        }
        return result
    }

    private fun poll(poll: JSONObject): JSONObject {
        val options = JSONArray()
        val rawOptions = poll.optJSONArray("options") ?: JSONArray()
        for (index in 0 until rawOptions.length()) {
            val option = rawOptions.optJSONObject(index) ?: continue
            options.put(
                JSONObject()
                    .put("text", option.optString("text"))
                    .put("voter_count", option.optInt("voter_count", 0))
            )
        }
        val type = poll.optJSONObject("type")
        val isQuiz = type?.optString("@type") == "pollTypeQuiz"
        return JSONObject()
            .put("id", poll.optLong("id").toString())
            .put("question", poll.optString("question"))
            .put("options", options)
            .put("total_voter_count", poll.optInt("total_voter_count", 0))
            .put("is_closed", poll.optBoolean("is_closed", false))
            .put("is_anonymous", poll.optBoolean("is_anonymous", true))
            .put("type", if (isQuiz) "quiz" else "regular")
            .put(
                "allows_multiple_answers",
                type?.optBoolean("allow_multiple_answers", false) ?: false
            )
    }

    private fun location(location: JSONObject): JSONObject = JSONObject()
        .put("latitude", location.optDouble("latitude", 0.0))
        .put("longitude", location.optDouble("longitude", 0.0))

    private fun shippingAddress(address: JSONObject): JSONObject = JSONObject()
        .put("country_code", address.optString("country_code"))
        .put("state", address.optString("state"))
        .put("city", address.optString("city"))
        .put("street_line1", address.optString("street_line1"))
        .put("street_line2", address.optString("street_line2"))
        .put("post_code", address.optString("post_code"))

    private fun orderInfo(order: JSONObject): JSONObject {
        val result = JSONObject()
        order.optString("name").takeIf { it.isNotBlank() }?.let { result.put("name", it) }
        order.optString("phone_number").takeIf { it.isNotBlank() }?.let {
            result.put("phone_number", it)
        }
        order.optString("email").takeIf { it.isNotBlank() }?.let { result.put("email", it) }
        order.optJSONObject("shipping_address")?.let {
            result.put("shipping_address", shippingAddress(it))
        }
        return result
    }

    /** Maps a full TDLib message, resolving its chat metadata. */
    suspend fun toMessage(message: JSONObject): JSONObject =
        message(message, chat(message.optLong("chat_id")))

    suspend fun chat(chatId: Long): JSONObject {
        chatCache[chatId]?.let { return JSONObject(it.toString()) }
        val raw = runCatching {
            td.call("getChat", JSONObject().put("chat_id", chatId), 10_000L)
        }.getOrNull()
        val chat = JSONObject().put("id", chatId)
        if (raw == null) {
            chat.put("type", if (chatId > 0) "private" else "supergroup")
            return chat
        }
        val type = raw.optJSONObject("type")
        when (type?.optString("@type")) {
            "chatTypePrivate" -> {
                chat.put("type", "private")
                user(type.optLong("user_id", chatId)).let { user ->
                    user.optString("first_name").takeIf { it.isNotBlank() }?.let {
                        chat.put("first_name", it)
                    }
                    user.optString("last_name").takeIf { it.isNotBlank() }?.let {
                        chat.put("last_name", it)
                    }
                    user.optString("username").takeIf { it.isNotBlank() }?.let {
                        chat.put("username", it)
                    }
                }
            }

            "chatTypeBasicGroup" -> {
                chat.put("type", "group")
                chat.put("title", raw.optString("title"))
            }

            "chatTypeSupergroup" -> {
                val isChannel = type.optBoolean("is_channel", false)
                chat.put("type", if (isChannel) "channel" else "supergroup")
                chat.put("title", raw.optString("title"))
                usernameOf(raw)?.let { chat.put("username", it) }
                val supergroupId = type.optLong("supergroup_id", 0L)
                if (supergroupId != 0L) {
                    runCatching {
                        td.call("getSupergroup", JSONObject().put("supergroup_id", supergroupId), 10_000L)
                    }.getOrNull()?.let { supergroup ->
                        if (supergroup.optBoolean("is_forum", false)) chat.put("is_forum", true)
                    }
                    runCatching {
                        td.call(
                            "getSupergroupFullInfo",
                            JSONObject().put("supergroup_id", supergroupId),
                            10_000L
                        )
                    }.getOrNull()?.let { full ->
                        full.optString("description").takeIf { it.isNotBlank() }
                            ?.let { chat.put("description", it) }
                    }
                }
            }

            else -> chat.put("type", if (chatId > 0) "private" else "supergroup")
        }
        usernameOf(raw)?.let { chat.put("username", it) }
        chatCache[chatId] = JSONObject(chat.toString())
        return chat
    }

    suspend fun user(userId: Long): JSONObject {
        if (userId == 0L) return JSONObject().put("id", 0L).put("is_bot", false)
        userCache[userId]?.let { return JSONObject(it.toString()) }
        val raw = runCatching {
            td.call("getUser", JSONObject().put("user_id", userId), 10_000L)
        }.getOrNull()
        val user = JSONObject()
            .put("id", userId)
            .put("is_bot", raw?.optJSONObject("type")?.optString("@type") == "userTypeBot")
            .put("first_name", raw?.optString("first_name").orEmpty())
        raw?.optString("last_name")?.takeIf { it.isNotBlank() }?.let { user.put("last_name", it) }
        raw?.let { usernameOf(it) }?.let { user.put("username", it) }
        raw?.optString("language_code")?.takeIf { it.isNotBlank() }?.let {
            user.put("language_code", it)
        }
        userCache[userId] = JSONObject(user.toString())
        return user
    }

    private fun usernameOf(obj: JSONObject): String? {
        obj.optString("username").trim().trimStart('@').takeIf { it.isNotBlank() }?.let { return it }
        val usernames = obj.optJSONObject("usernames") ?: return null
        usernames.optJSONArray("active_usernames")?.optString(0)?.takeIf { it.isNotBlank() }
            ?.let { return it }
        return usernames.optJSONObject("active_username")?.optString("username")
            ?.takeIf { it.isNotBlank() }
    }

    companion object {
        fun fileId(file: JSONObject): String {
            val remote = file.optJSONObject("remote")
            val remoteId = remote?.optString("id").orEmpty()
            val uniqueId = remote?.optString("unique_id").orEmpty()
            val raw = "${file.optInt("id")}|$remoteId|$uniqueId"
            return "td_" + Base64.encodeToString(
                raw.toByteArray(),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
        }

        /** Returns the TDLib local file id encoded in [value], or null for foreign ids. */
        fun decodeFileId(value: String): Int? {
            if (!value.startsWith("td_")) return null
            val decoded = runCatching {
                String(
                    Base64.decode(value.removePrefix("td_"), Base64.URL_SAFE or Base64.NO_PADDING),
                    Charsets.UTF_8
                )
            }.getOrNull() ?: return null
            return decoded.substringBefore('|').toIntOrNull()?.takeIf { it > 0 }
        }

        fun fileUniqueId(file: JSONObject): String {
            val uniqueId = file.optJSONObject("remote")?.optString("unique_id").orEmpty()
            return uniqueId.ifBlank { "u${file.optInt("id")}" }
        }

        fun fileSize(file: JSONObject): Long {
            val size = file.optLong("size", 0L)
            return if (size > 0L) size else file.optLong("expected_size", 0L)
        }

        private fun decodeBase64(value: String): String? {
            if (value.isBlank()) return null
            return runCatching {
                String(Base64.decode(value, Base64.DEFAULT), Charsets.UTF_8)
            }.getOrNull()?.takeIf { it.isNotEmpty() }
        }
    }
}