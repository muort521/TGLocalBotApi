package com.muort.localbotapi.botapi

import android.content.Context
import com.muort.localbotapi.config.BotConfig
import com.muort.localbotapi.net.TdClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * Handles the Bot API methods that are implemented natively by this app.
 *
 * Returning `null` means "not handled here" and lets the HTTP layer fall back to the
 * existing send-oriented handlers, so the refactor can grow method by method instead of
 * replacing everything at once.
 */
class BotApiDispatcher(
    context: Context,
    private val configProvider: () -> BotConfig,
    private val tdProvider: () -> TdClient?
) {
    private val queue = UpdateQueue.get(context)
    private val webhooks = WebhookStore(context)
    private val updateMutex = Mutex()

    @Volatile
    private var mapperClient: TdClient? = null

    @Volatile
    private var mapper: BotApiMapper? = null

    suspend fun handle(method: String, request: BotApiRequest): JSONObject? {
        val bot = configProvider().botToken.trim()
        if (bot.isBlank()) throw BotApiException(401, "Unauthorized")
        return when (method) {
            "getUpdates" -> getUpdates(bot, request)
            "setWebhook" -> setWebhook(bot, request)
            "deleteWebhook" -> deleteWebhook(bot, request)
            "getWebhookInfo" -> getWebhookInfo(bot)
            "editMessageText" -> editMessageText(request)
            "editMessageCaption" -> editMessageCaption(request)
            "editMessageReplyMarkup" -> editMessageReplyMarkup(request)
            "deleteMessage" -> deleteMessage(request)
            "deleteMessages" -> deleteMessages(request)
            "answerCallbackQuery" -> answerCallbackQuery(request)
            "sendChatAction" -> sendChatAction(request)
            "getChat" -> getChat(request)
            "getChatMemberCount" -> getChatMemberCount(request)
            "getFile" -> getFile(request)
            "forwardMessage" -> forwardMessage(request, copy = false)
            "copyMessage" -> forwardMessage(request, copy = true)
            "setMyCommands" -> setMyCommands(request)
            "deleteMyCommands" -> deleteMyCommands(request)
            "getMyCommands" -> getMyCommands(request)
            "setChatTitle" -> setChatTitle(request)
            "setChatDescription" -> setChatDescription(request)
            "pinChatMessage" -> pinChatMessage(request)
            "unpinChatMessage" -> unpinChatMessage(request)
            "unpinAllChatMessages" -> unpinAllChatMessages(request)
            "createForumTopic" -> createForumTopic(request)
            "editForumTopic" -> editForumTopic(request)
            "closeForumTopic" -> toggleForumTopic(request, closed = true)
            "reopenForumTopic" -> toggleForumTopic(request, closed = false)
            "deleteForumTopic" -> deleteForumTopic(request)
            "getForumTopicIconStickers" -> getForumTopicIconStickers()
            "getChatMember" -> getChatMember(request)
            "getChatAdministrators" -> getChatAdministrators(request)
            "getUserProfilePhotos" -> getUserProfilePhotos(request)
            "sendDice" -> sendDice(request)
            "sendLocation" -> sendLocation(request)
            "sendVenue" -> sendVenue(request)
            "sendContact" -> sendContact(request)
            else -> null
        }
    }

    // ---------------------------------------------------------------- updates

    private suspend fun getUpdates(bot: String, request: BotApiRequest): JSONObject =
        updateMutex.withLock { getUpdatesLocked(bot, request) }

    private suspend fun getUpdatesLocked(bot: String, request: BotApiRequest): JSONObject {
        val hook = webhooks.load(bot)
        if (hook.isActive) {
            throw BotApiException(
                409,
                "Conflict: can't use getUpdates method while webhook is active; " +
                    "use deleteWebhook to delete the webhook first"
            )
        }

        val offset = request.long("offset") ?: 0L
        if (offset > 0L) queue.confirm(bot, offset - 1)
        val limit = (request.int("limit") ?: 100).coerceIn(1, 100)
        val timeout = (request.int("timeout") ?: 0).coerceIn(0, 50)
        val allowed = request.stringList("allowed_updates")
        val deadline = System.currentTimeMillis() + timeout * 1_000L

        while (true) {
            val from = maxOf(offset, queue.confirmed(bot) + 1)
            val rows = queue.peek(bot, from - 1, limit)
            if (rows.isNotEmpty()) {
                val selected = rows.filter { row ->
                    allowed == null || updateType(row.payload) in allowed
                }
                if (selected.isNotEmpty()) {
                    // Rows stay unconfirmed until the client passes offset = last_update_id + 1,
                    // matching the Bot API contract (a crash before processing must redeliver).
                    val result = JSONArray()
                    selected.forEach { row ->
                        result.put(JSONObject(row.payload.toString()).put("update_id", row.id))
                    }
                    return JSONObject().put("ok", true).put("result", result)
                }
                // Nothing in this batch matches allowed_updates; drop it so the queue
                // does not stall forever on unsubscribed update types.
                queue.confirm(bot, rows.last().id)
            }

            if (System.currentTimeMillis() >= deadline) {
                return JSONObject().put("ok", true).put("result", JSONArray())
            }
            delay(250L)
        }
    }

    private fun setWebhook(bot: String, request: BotApiRequest): JSONObject {
        val url = request.string("url")?.trim().orEmpty()
        if (url.isEmpty()) {
            webhooks.delete(bot)
            if (request.bool("drop_pending_updates") == true) queue.dropPending(bot)
            return ok()
        }
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            throw BotApiException(400, "Bad Request: bad webhook: URL is not a valid HTTP URL")
        }
        val secret = request.string("secret_token").orEmpty()
        if (secret.isNotEmpty() && !SECRET_TOKEN.matches(secret)) {
            throw BotApiException(
                400,
                "Bad Request: bad webhook: secret token contains unallowed characters"
            )
        }
        val maxConnections = (request.int("max_connections") ?: 40).coerceIn(1, 100)
        val allowed = request.stringList("allowed_updates")
        webhooks.save(
            bot,
            WebhookConfig(
                url = url,
                secretToken = secret,
                maxConnections = maxConnections,
                allowedUpdates = allowed
            )
        )
        if (request.bool("drop_pending_updates") == true) queue.dropPending(bot)
        return ok()
    }

    private fun deleteWebhook(bot: String, request: BotApiRequest): JSONObject {
        webhooks.delete(bot)
        if (request.bool("drop_pending_updates") == true) queue.dropPending(bot)
        return ok()
    }

    private fun getWebhookInfo(bot: String): JSONObject {
        val hook = webhooks.load(bot)
        val result = JSONObject()
            .put("url", hook.url)
            .put("has_custom_certificate", false)
            .put("pending_update_count", queue.pendingCount(bot))
            .put("max_connections", hook.maxConnections)
        val allowed = JSONArray()
        hook.allowedUpdates?.forEach { allowed.put(it) }
        result.put("allowed_updates", allowed)
        hook.lastErrorDate?.let { result.put("last_error_date", it) }
        hook.lastErrorMessage?.let { result.put("last_error_message", it) }
        hook.lastSynchronizationErrorDate?.let {
            result.put("last_synchronization_error_date", it)
        }
        return JSONObject().put("ok", true).put("result", result)
    }

    // ------------------------------------------------------- message editing

    private suspend fun editMessageText(request: BotApiRequest): JSONObject {
        val text = request.string("text")
            ?: throw BotApiException(400, "Bad Request: text is required")
        val formatted = td().parseFormattedText(text, request.string("parse_mode").orEmpty())
        val content = JSONObject()
            .put("@type", "inputMessageText")
            .put("text", formatted)
            .put("link_preview_options", JSONObject.NULL)
            .put("clear_draft", false)
        val markup = ReplyMarkupMapper.map(
            ReplyMarkupMapper.parse(request.raw("reply_markup"))
        )

        val inlineMessageId = request.string("inline_message_id")
        if (!inlineMessageId.isNullOrBlank()) {
            td().call(
                "editInlineMessageText",
                JSONObject()
                    .put("inline_message_id", inlineMessageId)
                    .put("input_message_content", content)
                    .put("reply_markup", markup ?: JSONObject.NULL)
            )
            return ok()
        }

        val messageId = request.long("message_id")
            ?: throw BotApiException(400, "Bad Request: message_id is required")
        val message = td().call(
            "editMessageText",
            JSONObject()
                .put("chat_id", chatId(request))
                .put("message_id", messageId shl 20)
                .put("input_message_content", content)
                .put("reply_markup", markup ?: JSONObject.NULL)
        )
        return JSONObject().put("ok", true).put("result", mapper().toMessage(message))
    }

    private suspend fun editMessageCaption(request: BotApiRequest): JSONObject {
        val caption = request.string("caption")
            ?: throw BotApiException(400, "Bad Request: caption is required")
        val formatted = td().parseFormattedText(caption, request.string("parse_mode").orEmpty())
        val markup = ReplyMarkupMapper.map(
            ReplyMarkupMapper.parse(request.raw("reply_markup"))
        )
        val messageId = request.long("message_id")
            ?: throw BotApiException(400, "Bad Request: message_id is required")
        val message = td().call(
            "editMessageCaption",
            JSONObject()
                .put("chat_id", chatId(request))
                .put("message_id", messageId shl 20)
                .put("caption", formatted)
                .put("show_caption_above_media", false)
                .put("reply_markup", markup ?: JSONObject.NULL)
        )
        return JSONObject().put("ok", true).put("result", mapper().toMessage(message))
    }

    private suspend fun editMessageReplyMarkup(request: BotApiRequest): JSONObject {
        val markup = ReplyMarkupMapper.map(ReplyMarkupMapper.parse(request.raw("reply_markup")))
        val messageId = request.long("message_id")
            ?: throw BotApiException(400, "Bad Request: message_id is required")
        val message = td().call(
            "editMessageReplyMarkup",
            JSONObject()
                .put("chat_id", chatId(request))
                .put("message_id", messageId shl 20)
                .put("reply_markup", markup ?: JSONObject.NULL)
        )
        return JSONObject().put("ok", true).put("result", mapper().toMessage(message))
    }

    private suspend fun deleteMessage(request: BotApiRequest): JSONObject {
        val messageId = request.long("message_id")
            ?: throw BotApiException(400, "Bad Request: message_id is required")
        return deleteMessages(request, listOf(messageId))
    }

    private suspend fun deleteMessages(request: BotApiRequest): JSONObject {
        val ids = request.stringList("message_ids")
            ?.mapNotNull { it.toLongOrNull() }
            ?.takeIf { it.isNotEmpty() }
            ?: throw BotApiException(400, "Bad Request: message_ids is required")
        return deleteMessages(request, ids)
    }

    private suspend fun deleteMessages(request: BotApiRequest, ids: List<Long>): JSONObject {
        val array = JSONArray()
        ids.forEach { array.put(it shl 20) }
        td().call(
            "deleteMessages",
            JSONObject()
                .put("chat_id", chatId(request))
                .put("message_ids", array)
                .put("revoke", true)
        )
        return ok()
    }

    private suspend fun answerCallbackQuery(request: BotApiRequest): JSONObject {
        val rawId = request.string("callback_query_id")
            ?: throw BotApiException(400, "Bad Request: callback_query_id is required")
        val id = rawId.toLongOrNull()
            ?: throw BotApiException(400, "Bad Request: callback_query_id is invalid")
        // Callback queries raised from the in-app chat timeline are synthesized by
        // BotService; TDLib has no answerCallbackQuery method for bot accounts, so a
        // failure here must not turn the bot's acknowledgement into an API error.
        runCatching {
            td().call(
                "answerCallbackQuery",
                JSONObject()
                    .put("callback_query_id", id)
                    .put("text", request.string("text").orEmpty())
                    .put("show_alert", request.bool("show_alert") ?: false)
                    .put("url", request.string("url").orEmpty())
                    .put("cache_time", request.int("cache_time") ?: 0)
            )
        }
        return ok()
    }

    private suspend fun sendChatAction(request: BotApiRequest): JSONObject {
        val action = when (request.string("action")?.lowercase()) {
            "typing" -> "chatActionTyping"
            "upload_photo" -> "chatActionUploadingPhoto"
            "record_video" -> "chatActionRecordingVideo"
            "upload_video" -> "chatActionUploadingVideo"
            "record_voice" -> "chatActionRecordingVoiceNote"
            "upload_voice" -> "chatActionUploadingVoiceNote"
            "upload_document" -> "chatActionUploadingDocument"
            "choose_sticker" -> "chatActionChoosingSticker"
            "find_location" -> "chatActionChoosingLocation"
            "record_video_note" -> "chatActionRecordingVideoNote"
            "upload_video_note" -> "chatActionUploadingVideoNote"
            else -> throw BotApiException(400, "Bad Request: action is invalid")
        }
        td().call(
            "sendChatAction",
            JSONObject()
                .put("chat_id", chatId(request))
                .put(
                    "topic_id",
                    td().messageTopic(chatId(request), request.long("message_thread_id"))
                )
                .put("business_connection_id", "")
                .put("action", JSONObject().put("@type", action))
        )
        return ok()
    }

    // ------------------------------------------------------------------ chats

    private suspend fun getChat(request: BotApiRequest): JSONObject {
        val chat = mapper().chat(chatId(request))
        return JSONObject().put("ok", true).put("result", chat)
    }

    private suspend fun getChatMemberCount(request: BotApiRequest): JSONObject {
        val chatId = chatId(request)
        val chat = td().call("getChat", JSONObject().put("chat_id", chatId))
        val type = chat.optJSONObject("type")?.optString("@type")
        val count = when (type) {
            "chatTypeSupergroup" -> {
                val supergroupId = chat.optJSONObject("type")
                    ?.optLong("supergroup_id", 0L) ?: 0L
                runCatching {
                    td().call(
                        "getSupergroup",
                        JSONObject().put("supergroup_id", supergroupId)
                    ).optInt("member_count", 0)
                }.getOrDefault(0).takeIf { it > 0 } ?: runCatching {
                    td().call(
                        "getSupergroupFullInfo",
                        JSONObject().put("supergroup_id", supergroupId)
                    ).optInt("member_count", 0)
                }.getOrDefault(0)
            }

            "chatTypeBasicGroup" -> {
                val basicGroupId = chat.optJSONObject("type")
                    ?.optLong("basic_group_id", 0L) ?: 0L
                runCatching {
                    td().call(
                        "getBasicGroup",
                        JSONObject().put("basic_group_id", basicGroupId)
                    ).optInt("member_count", 0)
                }.getOrDefault(0)
            }

            else -> 2
        }
        return JSONObject().put("ok", true).put("result", count)
    }

    // ------------------------------------------------------------------ files

    private suspend fun getFile(request: BotApiRequest): JSONObject {
        val value = request.string("file_id")
            ?: throw BotApiException(400, "Bad Request: file_id is required")
        val fileId = BotApiMapper.decodeFileId(value)
            ?: throw BotApiException(400, "Bad Request: invalid file_id")
        val file = td().call("getFile", JSONObject().put("file_id", fileId), 15_000L)
        val size = BotApiMapper.fileSize(file)
        return JSONObject().put("ok", true).put(
            "result",
            JSONObject()
                .put("file_id", value)
                .put("file_unique_id", BotApiMapper.fileUniqueId(file))
                .put("file_size", size)
                // Downloaded on demand by /file/bot<token>/<file_path>; the official
                // local server also hands out a path instead of the bytes here.
                .put("file_path", "td/$fileId")
        )
    }

    // --------------------------------------------------------------- messaging

    private suspend fun forwardMessage(request: BotApiRequest, copy: Boolean): JSONObject {
        val fromChatId = request.long("from_chat_id")
            ?: throw BotApiException(400, "Bad Request: from_chat_id is required")
        val messageId = request.long("message_id")
            ?: throw BotApiException(400, "Bad Request: message_id is required")
        val ids = JSONArray().put(messageId shl 20)
        val result = td().call(
            "forwardMessages",
            JSONObject()
                .put("chat_id", chatId(request))
                .put("topic_id", JSONObject.NULL)
                .put("from_chat_id", fromChatId)
                .put("message_ids", ids)
                .put("options", sendOptions(request))
                .put("send_copy", copy)
                .put("remove_caption", false),
            60_000L
        )
        val messages = result.optJSONArray("messages")
        val rawMessage = messages?.optJSONObject(0)
            ?: throw BotApiException(400, "Bad Request: message can't be forwarded")
        val message = td().awaitSentMessage(rawMessage)
        if (copy) {
            return JSONObject()
                .put("ok", true)
                .put(
                    "result",
                    JSONObject().put("message_id", message.optLong("id") ushr 20)
                )
        }
        return JSONObject().put("ok", true).put("result", mapper().toMessage(message))
    }

    private fun sendOptions(request: BotApiRequest): JSONObject = JSONObject()
        .put("@type", "messageSendOptions")
        .put("suggested_post_info", JSONObject.NULL)
        .put("disable_notification", request.bool("disable_notification") ?: false)
        .put("from_background", false)
        .put("protect_content", request.bool("protect_content") ?: false)
        .put("allow_paid_broadcast", false)
        .put("paid_message_star_count", 0)
        .put("update_order_of_installed_sticker_sets", false)
        .put("scheduling_state", JSONObject.NULL)
        .put("effect_id", 0)
        .put("sending_id", 0)
        .put("only_preview", false)

    // -------------------------------------------------------------- commands

    private suspend fun setMyCommands(request: BotApiRequest): JSONObject {
        val commands = JSONArray()
        val raw = request.array("commands")
            ?: throw BotApiException(400, "Bad Request: commands is required")
        for (index in 0 until raw.length()) {
            val item = raw.optJSONObject(index) ?: continue
            val command = item.optString("command").trim()
            if (command.isEmpty()) continue
            commands.put(
                JSONObject()
                    .put("command", command)
                    .put("description", item.optString("description"))
            )
        }
        td().call(
            "setCommands",
            JSONObject()
                .put("scope", commandScope(request.jsonObject("scope")))
                .put("language_code", request.string("language_code").orEmpty())
                .put("commands", commands)
        )
        return ok()
    }

    private suspend fun deleteMyCommands(request: BotApiRequest): JSONObject {
        td().call(
            "deleteCommands",
            JSONObject()
                .put("scope", commandScope(request.jsonObject("scope")))
                .put("language_code", request.string("language_code").orEmpty())
        )
        return ok()
    }

    private suspend fun getMyCommands(request: BotApiRequest): JSONObject {
        val result = td().call(
            "getCommands",
            JSONObject()
                .put("scope", commandScope(request.jsonObject("scope")))
                .put("language_code", request.string("language_code").orEmpty())
        )
        val commands = JSONArray()
        val raw = result.optJSONArray("commands") ?: JSONArray()
        for (index in 0 until raw.length()) {
            val item = raw.optJSONObject(index) ?: continue
            commands.put(
                JSONObject()
                    .put("command", item.optString("command"))
                    .put("description", item.optString("description"))
            )
        }
        return JSONObject().put("ok", true).put("result", commands)
    }

    private fun commandScope(scope: JSONObject?): JSONObject {
        return when (val type = scope?.optString("type").orEmpty()) {
            "all_private_chats" -> JSONObject().put("@type", "botCommandScopeAllPrivateChats")
            "all_group_chats" -> JSONObject().put("@type", "botCommandScopeAllGroupChats")
            "all_chat_administrators" ->
                JSONObject().put("@type", "botCommandScopeAllChatAdministrators")

            "chat" -> JSONObject()
                .put("@type", "botCommandScopeChat")
                .put("chat_id", scope?.optLong("chat_id", 0L) ?: 0L)

            "chat_administrators" -> JSONObject()
                .put("@type", "botCommandScopeChatAdministrators")
                .put("chat_id", scope?.optLong("chat_id", 0L) ?: 0L)

            "chat_member" -> JSONObject()
                .put("@type", "botCommandScopeChatMember")
                .put("chat_id", scope?.optLong("chat_id", 0L) ?: 0L)
                .put("user_id", scope?.optLong("user_id", 0L) ?: 0L)

            else -> JSONObject().put("@type", "botCommandScopeDefault")
        }
    }

    // ------------------------------------------------------------ chat admin

    private suspend fun setChatTitle(request: BotApiRequest): JSONObject {
        val title = request.string("title")?.trim().orEmpty()
        if (title.isEmpty()) throw BotApiException(400, "Bad Request: title is required")
        td().call(
            "setChatTitle",
            JSONObject().put("chat_id", chatId(request)).put("title", title)
        )
        return ok()
    }

    private suspend fun setChatDescription(request: BotApiRequest): JSONObject {
        val description = request.string("description").orEmpty()
        td().call(
            "setChatDescription",
            JSONObject().put("chat_id", chatId(request)).put("description", description)
        )
        return ok()
    }

    private suspend fun pinChatMessage(request: BotApiRequest): JSONObject {
        val messageId = request.long("message_id")
            ?: throw BotApiException(400, "Bad Request: message_id is required")
        td().call(
            "pinChatMessage",
            JSONObject()
                .put("chat_id", chatId(request))
                .put("message_id", messageId shl 20)
                .put("disable_notification", request.bool("disable_notification") ?: false)
                .put("only_for_self", false)
        )
        return ok()
    }

    private suspend fun unpinChatMessage(request: BotApiRequest): JSONObject {
        val messageId = request.long("message_id")
            ?: throw BotApiException(400, "Bad Request: message_id is required")
        td().call(
            "unpinChatMessage",
            JSONObject()
                .put("chat_id", chatId(request))
                .put("message_id", messageId shl 20)
        )
        return ok()
    }

    private suspend fun unpinAllChatMessages(request: BotApiRequest): JSONObject {
        td().call("unpinAllChatMessages", JSONObject().put("chat_id", chatId(request)))
        return ok()
    }

    // ----------------------------------------------------------- forum topics

    private fun topicIdOf(request: BotApiRequest): Int {
        val threadId = request.long("message_thread_id")
            ?: throw BotApiException(400, "Bad Request: message_thread_id is required")
        return threadId.toInt()
    }

    private suspend fun createForumTopic(request: BotApiRequest): JSONObject {
        val name = request.string("name")?.trim().orEmpty()
        if (name.isEmpty()) throw BotApiException(400, "Bad Request: name is required")
        val color = request.int("icon_color") ?: 0x6FB9F0
        val info = td().call(
            "createForumTopic",
            JSONObject()
                .put("chat_id", chatId(request))
                .put("name", name)
                .put("is_name_implicit", false)
                .put(
                    "icon",
                    JSONObject()
                        .put("@type", "forumTopicIcon")
                        .put("color", color)
                        .put("custom_emoji_id", 0L)
                )
        )
        return JSONObject().put("ok", true).put("result", forumTopic(info))
    }

    private fun forumTopic(info: JSONObject): JSONObject {
        val icon = info.optJSONObject("icon")
        val out = JSONObject()
            .put("message_thread_id", info.optInt("forum_topic_id"))
            .put("name", info.optString("name"))
            .put("icon_color", icon?.optInt("color") ?: 0)
        val emoji = icon?.optLong("custom_emoji_id", 0L) ?: 0L
        if (emoji != 0L) out.put("icon_custom_emoji_id", emoji.toString())
        return out
    }

    private suspend fun editForumTopic(request: BotApiRequest): JSONObject {
        val emoji = request.string("icon_custom_emoji_id")?.toLongOrNull()
        td().call(
            "editForumTopic",
            JSONObject()
                .put("chat_id", chatId(request))
                .put("forum_topic_id", topicIdOf(request))
                .put("name", request.string("name").orEmpty())
                .put("edit_icon_custom_emoji", emoji != null)
                .put("icon_custom_emoji_id", emoji ?: 0L)
        )
        return ok()
    }

    private suspend fun toggleForumTopic(request: BotApiRequest, closed: Boolean): JSONObject {
        td().call(
            "toggleForumTopicIsClosed",
            JSONObject()
                .put("chat_id", chatId(request))
                .put("forum_topic_id", topicIdOf(request))
                .put("is_closed", closed)
        )
        return ok()
    }

    private suspend fun deleteForumTopic(request: BotApiRequest): JSONObject {
        td().call(
            "deleteForumTopic",
            JSONObject()
                .put("chat_id", chatId(request))
                .put("forum_topic_id", topicIdOf(request))
        )
        return ok()
    }

    private suspend fun getForumTopicIconStickers(): JSONObject {
        val stickers = td().call("getForumTopicDefaultIcons", JSONObject(), 30_000L)
        val list = stickers.optJSONArray("stickers") ?: JSONArray()
        val out = JSONArray()
        for (index in 0 until list.length()) {
            val item = list.optJSONObject(index) ?: continue
            val file = item.optJSONObject("sticker") ?: JSONObject()
            val sticker = JSONObject()
                .put("file_id", BotApiMapper.fileId(file))
                .put("file_unique_id", BotApiMapper.fileUniqueId(file))
                .put("type", "custom_emoji")
                .put("width", item.optInt("width"))
                .put("height", item.optInt("height"))
                .put("is_animated", false)
                .put("is_video", false)
            item.optString("emoji").takeIf { it.isNotBlank() }?.let { sticker.put("emoji", it) }
            out.put(sticker)
        }
        return JSONObject().put("ok", true).put("result", out)
    }

    // ----------------------------------------------------------- chat members

    private suspend fun chatMember(member: JSONObject): JSONObject {
        val sender = member.optJSONObject("member_id")
        val out = JSONObject()
        when (sender?.optString("@type")) {
            "messageSenderUser" -> out.put("user", mapper().user(sender.optLong("user_id")))
            "messageSenderChat" -> out.put("user", mapper().chat(sender.optLong("chat_id")))
            else -> out.put(
                "user",
                JSONObject().put("id", 0L).put("is_bot", false).put("first_name", "")
            )
        }
        val status = member.optJSONObject("status")
        when (status?.optString("@type")) {
            "chatMemberStatusCreator" -> {
                out.put("status", "creator")
                out.put("is_anonymous", status.optBoolean("is_anonymous", false))
            }

            "chatMemberStatusAdministrator" -> {
                out.put("status", "administrator")
                out.put("can_be_edited", status.optBoolean("can_be_edited", false))
            }

            "chatMemberStatusRestricted" -> {
                out.put("status", "restricted")
                out.put("is_member", status.optBoolean("is_member", true))
                status.optInt("restricted_until_date", 0).takeIf { it > 0 }
                    ?.let { out.put("until_date", it) }
            }

            "chatMemberStatusBanned" -> {
                out.put("status", "kicked")
                status.optInt("banned_until_date", 0).takeIf { it > 0 }
                    ?.let { out.put("until_date", it) }
            }

            "chatMemberStatusLeft" -> out.put("status", "left")
            else -> out.put("status", "member")
        }
        return out
    }

    private suspend fun getChatMember(request: BotApiRequest): JSONObject {
        val userId = request.long("user_id")
            ?: throw BotApiException(400, "Bad Request: user_id is required")
        val member = td().call(
            "getChatMember",
            JSONObject()
                .put("chat_id", chatId(request))
                .put(
                    "member_id",
                    JSONObject().put("@type", "messageSenderUser").put("user_id", userId)
                )
        )
        return JSONObject().put("ok", true).put("result", chatMember(member))
    }

    private suspend fun getChatAdministrators(request: BotApiRequest): JSONObject {
        val admins = td().call(
            "getChatAdministrators",
            JSONObject().put("chat_id", chatId(request))
        )
        val list = admins.optJSONArray("administrators") ?: JSONArray()
        val out = JSONArray()
        for (index in 0 until list.length()) {
            val item = list.optJSONObject(index) ?: continue
            val member = JSONObject()
                .put("user", mapper().user(item.optLong("user_id")))
                .put("status", if (item.optBoolean("is_owner", false)) "creator" else "administrator")
            item.optString("custom_title").takeIf { it.isNotBlank() }
                ?.let { member.put("custom_title", it) }
            if (item.optBoolean("is_anonymous", false)) member.put("is_anonymous", true)
            out.put(member)
        }
        return JSONObject().put("ok", true).put("result", out)
    }

    private suspend fun getUserProfilePhotos(request: BotApiRequest): JSONObject {
        val userId = request.long("user_id")
            ?: throw BotApiException(400, "Bad Request: user_id is required")
        val offset = (request.int("offset") ?: 0).coerceAtLeast(0)
        val limit = (request.int("limit") ?: 100).coerceIn(1, 100)
        val result = td().call(
            "getUserProfilePhotos",
            JSONObject()
                .put("user_id", userId)
                .put("offset", offset)
                .put("limit", limit)
        )
        val photos = result.optJSONArray("photos") ?: JSONArray()
        val outPhotos = JSONArray()
        for (index in 0 until photos.length()) {
            val chatPhoto = photos.optJSONObject(index) ?: continue
            val sizes = chatPhoto.optJSONArray("sizes") ?: JSONArray()
            val mapped = JSONArray()
            for (sizeIndex in 0 until sizes.length()) {
                val size = sizes.optJSONObject(sizeIndex) ?: continue
                val file = size.optJSONObject("photo") ?: JSONObject()
                mapped.put(
                    JSONObject()
                        .put("file_id", BotApiMapper.fileId(file))
                        .put("file_unique_id", BotApiMapper.fileUniqueId(file))
                        .put("width", size.optInt("width"))
                        .put("height", size.optInt("height"))
                        .put("file_size", BotApiMapper.fileSize(file))
                )
            }
            outPhotos.put(mapped)
        }
        return JSONObject().put(
            "ok",
            true
        ).put(
            "result",
            JSONObject()
                .put("total_count", result.optInt("total_count"))
                .put("photos", outPhotos)
        )
    }

    // ------------------------------------------------------ content senders

    private suspend fun sendContent(request: BotApiRequest, content: JSONObject): JSONObject {
        val chatId = chatId(request)
        val sent = td().call(
            "sendMessage",
            JSONObject()
                .put("chat_id", chatId)
                .put("topic_id", td().messageTopic(chatId, request.long("message_thread_id")))
                .put("reply_to", JSONObject.NULL)
                .put("options", sendOptions(request))
                .put(
                    "reply_markup",
                    ReplyMarkupMapper.map(ReplyMarkupMapper.parse(request.raw("reply_markup")))
                        ?: JSONObject.NULL
                )
                .put("input_message_content", content),
            60_000L
        )
        val finalMessage = td().awaitSentMessage(sent)
        return JSONObject().put("ok", true).put("result", mapper().toMessage(finalMessage))
    }

    private suspend fun sendDice(request: BotApiRequest): JSONObject {
        val emoji = request.string("emoji")?.trim().orEmpty().ifBlank { "🎲" }
        val content = JSONObject()
            .put("@type", "inputMessageDice")
            .put("emoji", emoji)
            .put("clear_draft", false)
        return sendContent(request, content)
    }

    private fun locationOf(request: BotApiRequest): JSONObject {
        val latitude = request.string("latitude")?.trim()?.toDoubleOrNull()
            ?: throw BotApiException(400, "Bad Request: latitude is required")
        val longitude = request.string("longitude")?.trim()?.toDoubleOrNull()
            ?: throw BotApiException(400, "Bad Request: longitude is required")
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) {
            throw BotApiException(400, "Bad Request: location is invalid")
        }
        val accuracy = request.string("horizontal_accuracy")?.trim()?.toDoubleOrNull() ?: 0.0
        return JSONObject()
            .put("@type", "location")
            .put("latitude", latitude)
            .put("longitude", longitude)
            .put("horizontal_accuracy", accuracy)
    }

    private suspend fun sendLocation(request: BotApiRequest): JSONObject {
        val content = JSONObject()
            .put("@type", "inputMessageLocation")
            .put("location", locationOf(request))
        return sendContent(request, content)
    }

    private suspend fun sendVenue(request: BotApiRequest): JSONObject {
        val title = request.string("title")?.trim().orEmpty()
        if (title.isEmpty()) throw BotApiException(400, "Bad Request: title is required")
        val address = request.string("address")?.trim().orEmpty()
        if (address.isEmpty()) throw BotApiException(400, "Bad Request: address is required")
        val venue = JSONObject()
            .put("@type", "venue")
            .put("location", locationOf(request))
            .put("title", title)
            .put("address", address)
            .put("provider", "")
            .put("id", request.string("foursquare_id").orEmpty())
            .put("type", request.string("foursquare_type").orEmpty())
        val content = JSONObject()
            .put("@type", "inputMessageVenue")
            .put("venue", venue)
        return sendContent(request, content)
    }

    private suspend fun sendContact(request: BotApiRequest): JSONObject {
        val phone = request.string("phone_number")?.trim().orEmpty()
        if (phone.isEmpty()) throw BotApiException(400, "Bad Request: phone_number is required")
        val firstName = request.string("first_name")?.trim().orEmpty()
        if (firstName.isEmpty()) throw BotApiException(400, "Bad Request: first_name is required")
        val contact = JSONObject()
            .put("@type", "contact")
            .put("phone_number", phone)
            .put("first_name", firstName)
            .put("last_name", request.string("last_name").orEmpty())
            .put("vcard", request.string("vcard").orEmpty())
            .put("user_id", 0L)
        val content = JSONObject()
            .put("@type", "inputMessageContact")
            .put("contact", contact)
        return sendContent(request, content)
    }

    /** Maps a raw TDLib Message into the Bot API Message shape (used by the send endpoints). */
    suspend fun mapMessage(raw: JSONObject): JSONObject = mapper().toMessage(raw)

    // --------------------------------------------------------------- helpers

    private fun chatId(request: BotApiRequest): Long =
        request.long("chat_id")
            ?: throw BotApiException(400, "Bad Request: chat_id is required")

    private fun ok(): JSONObject = JSONObject().put("ok", true).put("result", true)

    private fun updateType(payload: JSONObject): String =
        payload.keys().asSequence().firstOrNull().orEmpty()

    private fun td(): TdClient =
        tdProvider() ?: throw BotApiException(503, "Service Unavailable: TDLib is not connected")

    @Synchronized
    private fun mapper(): BotApiMapper {
        val client = td()
        val current = mapper
        if (current != null && mapperClient === client) return current
        return BotApiMapper(client).also {
            mapperClient = client
            mapper = it
        }
    }

    companion object {
        private val SECRET_TOKEN = Regex("[A-Za-z0-9_-]{1,256}")
    }
}
