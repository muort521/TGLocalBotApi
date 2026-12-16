package com.muort.localbotapi.botapi

import android.content.Context
import android.util.Base64
import com.muort.localbotapi.config.BotConfig
import com.muort.localbotapi.core.BotRuntime
import com.muort.localbotapi.net.SendTarget
import com.muort.localbotapi.net.TdClient
import com.muort.localbotapi.net.TdException
import com.muort.localbotapi.net.TdSender
import com.muort.localbotapi.net.AlbumItem
import com.muort.localbotapi.net.UploadFile
import com.muort.localbotapi.net.toSendTarget
import com.muort.localbotapi.work.MediaKind
import com.muort.localbotapi.work.MediaMetaReader
import com.muort.localbotapi.work.MediaTypes
import com.muort.localbotapi.work.WorkDir
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.ConcurrentHashMap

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
    private val tdProvider: () -> TdClient?,
    private val workDirProvider: (() -> WorkDir)? = null
) {
    private val appContext = context.applicationContext
    private val queue = UpdateQueue.get(context)
    private val webhooks = WebhookStore(context)
    private val updateLocks = ConcurrentHashMap<String, Mutex>()
    private val activePolls = ConcurrentHashMap<String, Boolean>()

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
            "answerCallbackQuery" -> answerCallbackQuery(bot, request)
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
            "sendMessage" -> sendMessage(request)
            "sendPhoto" -> sendMedia(request, MediaKind.PHOTO)
            "sendDocument" -> sendMedia(request, MediaKind.DOCUMENT)
            "sendVideo" -> sendMedia(request, MediaKind.VIDEO)
            "sendAudio" -> sendMedia(request, MediaKind.AUDIO)
            "sendVoice" -> sendMedia(request, MediaKind.VOICE)
            "sendVideoNote" -> sendMedia(request, MediaKind.VIDEO_NOTE)
            "sendAnimation" -> sendMedia(request, MediaKind.ANIMATION)
            "sendMediaGroup" -> sendMediaGroup(request)
            "sendPoll" -> sendPoll(request)
            "sendSticker" -> sendSticker(request)
            "stopPoll" -> stopPoll(request)
            "sendInvoice" -> sendInvoice(request)
            "answerShippingQuery" -> answerShippingQuery(request)
            "answerPreCheckoutQuery" -> answerPreCheckoutQuery(request)
            "refundStarPayment" -> refundStarPayment(request)
            "answerInlineQuery" -> answerInlineQuery(request)
            "answerWebAppQuery" -> answerWebAppQuery(request)
            "banChatMember", "kickChatMember" -> banChatMember(request)
            "unbanChatMember" -> unbanChatMember(request)
            "restrictChatMember" -> restrictChatMember(request)
            "promoteChatMember" -> promoteChatMember(request)
            "setChatPermissions" -> setChatPermissions(request)
            "leaveChat" -> leaveChat(request)
            "exportChatInviteLink" -> exportChatInviteLink(request)
            "createChatInviteLink" -> createChatInviteLink(request)
            "editChatInviteLink" -> editChatInviteLink(request)
            "revokeChatInviteLink" -> revokeChatInviteLink(request)
            "approveChatJoinRequest" -> processChatJoinRequest(request, approve = true)
            "declineChatJoinRequest" -> processChatJoinRequest(request, approve = false)
            else -> null
        }
    }

    // ---------------------------------------------------------------- updates

    private suspend fun getUpdates(bot: String, request: BotApiRequest): JSONObject {
        if (activePolls.putIfAbsent(bot, true) != null) {
            throw BotApiException(
                409,
                "Conflict: terminated by other getUpdates request; make sure that only one bot instance is running"
            )
        }
        try {
            val lock = updateLocks.computeIfAbsent(bot) { Mutex() }
            return lock.withLock { getUpdatesLocked(bot, request) }
        } finally {
            activePolls.remove(bot)
        }
    }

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
        val formatted = BotApiText.formattedText(
            td(),
            text,
            request.string("parse_mode"),
            request.array("entities")
        )
        val content = JSONObject()
            .put("@type", "inputMessageText")
            .put("text", formatted)
            .put("link_preview_options", linkPreviewOptions(request) ?: JSONObject.NULL)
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
        val formatted = BotApiText.formattedText(
            td(),
            caption,
            request.string("parse_mode"),
            request.array("caption_entities")
        )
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
                .put("show_caption_above_media", request.bool("show_caption_above_media") ?: false)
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

    private suspend fun answerCallbackQuery(botKey: String, request: BotApiRequest): JSONObject {
        val rawId = request.string("callback_query_id")
            ?: throw BotApiException(400, "Bad Request: callback_query_id is required")
        val text = request.string("text").orEmpty()
        val showAlert = request.bool("show_alert") ?: false
        val url = request.string("url").orEmpty()

        // Taps inside the in-app chat are synthesized by BotService and answered here;
        // forward the bot's toast/alert back to the timeline UI.
        val local = CallbackRegistry.complete(
            botKey,
            rawId,
            CallbackRegistry.Answer(text, showAlert, url)
        )
        if (local != null) {
            BotRuntime.log("answerCallbackQuery delivered to in-app UI: id=$rawId text=${text.take(80)} alert=$showAlert")
            BotRuntime.callbackAnswer(text, showAlert, url)
            return ok()
        }

        // Otherwise it is a real Telegram callback query; TDLib expects its numeric id.
        val id = rawId.toLongOrNull()
            ?: throw BotApiException(
                400,
                "Bad Request: query is too old and response timeout expired or query ID is invalid"
            )
        td().call(
            "answerCallbackQuery",
            JSONObject()
                .put("callback_query_id", id)
                .put("text", text)
                .put("show_alert", showAlert)
                .put("url", url)
                .put("cache_time", (request.int("cache_time") ?: 0).coerceAtLeast(0))
        )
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
        mapper().invalidateChat(chatId(request))
        return ok()
    }

    private suspend fun setChatDescription(request: BotApiRequest): JSONObject {
        val description = request.string("description").orEmpty()
        td().call(
            "setChatDescription",
            JSONObject().put("chat_id", chatId(request)).put("description", description)
        )
        mapper().invalidateChat(chatId(request))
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

    // ------------------------------------------------------------- rich sending

    private fun mediaResolver(): BotApiMediaResolver =
        BotApiMediaResolver(appContext, configProvider(), td(), workDirProvider)

    private fun sender(): TdSender = TdSender(appContext, configProvider(), td())

    private fun targetOf(request: BotApiRequest): SendTarget {
        val base = configProvider().toSendTarget()
        return base.copy(
            chatId = chatId(request).toString(),
            threadId = request.long("message_thread_id"),
            parseMode = request.string("parse_mode") ?: base.parseMode,
            disableNotification = request.bool("disable_notification") ?: base.disableNotification,
            protectContent = request.bool("protect_content") ?: base.protectContent
        )
    }

    private fun replyMarkupOf(request: BotApiRequest): JSONObject? =
        ReplyMarkupMapper.map(ReplyMarkupMapper.parse(request.raw("reply_markup")))

    private fun botReplyMarkup(request: BotApiRequest): JSONObject? =
        request.jsonObject("reply_markup")
            ?: request.string("reply_markup")?.let { raw ->
                runCatching { JSONObject(raw) }.getOrNull()
            }

    private fun replyToOf(request: BotApiRequest): Long? {
        request.long("reply_to_message_id")?.takeIf { it > 0L }?.let { return it }
        return request.jsonObject("reply_parameters")
            ?.optLong("message_id", 0L)
            ?.takeIf { it > 0L }
    }

    private fun linkPreviewOptions(request: BotApiRequest): JSONObject? {
        val raw = request.jsonObject("link_preview_options")
        if (raw != null) {
            return JSONObject()
                .put("@type", "linkPreviewOptions")
                .put("is_disabled", raw.optBoolean("is_disabled", false))
                .put("url", raw.optString("url"))
                .put("force_small_media", raw.optBoolean("force_small_media", false))
                .put("force_large_media", raw.optBoolean("force_large_media", false))
                .put("show_above_text", raw.optBoolean("show_above_text", false))
        }
        val legacy = request.bool("disable_web_page_preview") ?: return null
        return JSONObject()
            .put("@type", "linkPreviewOptions")
            .put("is_disabled", legacy)
            .put("url", "")
            .put("force_small_media", false)
            .put("force_large_media", false)
            .put("show_above_text", false)
    }

    private fun emptyFormattedText(): JSONObject = JSONObject()
        .put("@type", "formattedText")
        .put("text", "")
        .put("entities", JSONArray())

    private fun linkPreviewFromJson(raw: JSONObject?): Any {
        if (raw == null) return JSONObject.NULL
        return JSONObject()
            .put("@type", "linkPreviewOptions")
            .put("is_disabled", raw.optBoolean("is_disabled", false))
            .put("url", raw.optString("url"))
            .put("force_small_media", raw.optBoolean("force_small_media", false))
            .put("force_large_media", raw.optBoolean("force_large_media", false))
            .put("show_above_text", raw.optBoolean("show_above_text", false))
    }

    private suspend fun sendMessage(request: BotApiRequest): JSONObject {
        val text = request.string("text")
            ?: throw BotApiException(400, "Bad Request: text is required")
        if (text.isEmpty()) throw BotApiException(400, "Bad Request: message text is empty")
        if (text.length > 4096) {
            throw BotApiException(400, "Bad Request: message is too long")
        }
        val formatted = BotApiText.formattedText(
            td(),
            text,
            request.string("parse_mode"),
            request.array("entities")
        )
        val content = JSONObject()
            .put("@type", "inputMessageText")
            .put("text", formatted)
            .put("link_preview_options", linkPreviewOptions(request) ?: JSONObject.NULL)
            .put("clear_draft", false)
        return sendContent(request, content)
    }

    private suspend fun sendMedia(request: BotApiRequest, kind: MediaKind): JSONObject {
        val partName = mediaPartName(kind)
        val value = request.string(partName) ?: request.string("file_path")
        val resolved = mediaResolver().resolve(
            request = request,
            partName = partName,
            value = value,
            defaultName = defaultMediaName(kind),
            mimeOverride = request.string("mime_type")
        )
        try {
            val caption = formattedCaptionFromRequest(request)
            val message = sender().sendSingleFormatted(
                kind = kind,
                upload = resolved.upload,
                caption = caption,
                target = targetOf(request),
                replyMarkup = replyMarkupOf(request),
                replyToMessageId = replyToOf(request),
                showCaptionAbove = request.bool("show_caption_above_media") ?: false,
                hasSpoiler = request.bool("has_spoiler") ?: false,
                disableContentTypeDetection = request.bool("disable_content_type_detection") ?: false,
                remoteFileId = resolved.tdFileId,
                metaOverride = resolved.meta
            )
            val mapped = mapper().toMessage(message)
            if (mapped.opt("reply_markup") == null || mapped.isNull("reply_markup")) {
                botReplyMarkup(request)?.let { mapped.put("reply_markup", it) }
            }
            return JSONObject().put("ok", true).put("result", mapped)
        } finally {
            resolved.cleanup()
        }
    }

    private suspend fun formattedCaptionFromRequest(request: BotApiRequest): JSONObject? =
        formattedCaption(
            textPresent = request.has("caption"),
            text = request.string("caption") ?: "",
            parseMode = request.string("parse_mode"),
            entities = request.array("caption_entities"),
            fieldLabel = "caption"
        )

    private suspend fun formattedCaption(
        textPresent: Boolean,
        text: String,
        parseMode: String?,
        entities: JSONArray?,
        fieldLabel: String
    ): JSONObject? {
        if (!textPresent && entities == null) return null
        if (text.length > 1024) {
            throw BotApiException(400, "Bad Request: $fieldLabel is too long")
        }
        if (text.isEmpty() && (entities == null || entities.length() == 0)) return null
        return BotApiText.formattedText(td(), text, parseMode, entities)
    }

    private suspend fun sendMediaGroup(request: BotApiRequest): JSONObject {
        val media = request.array("media")
            ?: throw BotApiException(400, "Bad Request: media is required")
        if (media.length() !in 2..10) {
            throw BotApiException(400, "Bad Request: a media group must contain 2 to 10 items")
        }
        val target = targetOf(request)
        val resolver = mediaResolver()
        val items = ArrayList<AlbumItem>()
        val cleanups = ArrayList<() -> Unit>()
        try {
            for (index in 0 until media.length()) {
                val item = media.optJSONObject(index)
                    ?: throw BotApiException(400, "Bad Request: media[$index] is invalid")
                val type = item.optString("type").trim().lowercase()
                val kind = kindForAlbumType(type)
                val mediaValue = item.optString("media").trim()
                if (mediaValue.isEmpty()) {
                    throw BotApiException(400, "Bad Request: media[$index].media is required")
                }
                val attachField = if (mediaValue.startsWith("attach://")) {
                    mediaValue.removePrefix("attach://")
                } else {
                    "media"
                }
                val itemName = item.optString("file_name").takeIf { it.isNotBlank() }
                val resolved = resolver.resolve(
                    request = request,
                    partName = attachField,
                    value = mediaValue,
                    defaultName = defaultAlbumName(kind, index.toString()),
                    fileNames = if (itemName != null) mapOf(attachField to itemName) else emptyMap(),
                    mimeOverride = item.optString("mime_type").takeIf { it.isNotBlank() }
                )
                cleanups.add(resolved.cleanup)
                val caption = formattedCaption(
                    textPresent = item.has("caption") && !item.isNull("caption"),
                    text = item.optString("caption"),
                    parseMode = item.optString("parse_mode").takeIf { it.isNotBlank() }
                        ?: request.string("parse_mode"),
                    entities = item.optJSONArray("caption_entities"),
                    fieldLabel = "caption"
                )
                items.add(
                    AlbumItem(
                        upload = resolved.upload,
                        kind = kind,
                        caption = caption,
                        showCaptionAbove = item.optBoolean(
                            "show_caption_above_media",
                            request.bool("show_caption_above_media") ?: false
                        ),
                        hasSpoiler = item.optBoolean("has_spoiler", false),
                        disableContentTypeDetection = item.optBoolean(
                            "disable_content_type_detection",
                            false
                        ),
                        remoteFileId = resolved.tdFileId,
                        metaOverride = resolved.meta
                    )
                )
            }
            val messages = sender().sendAlbumFormatted(items, target, replyToOf(request))
            val result = JSONArray()
            for (index in 0 until messages.length()) {
                val raw = messages.optJSONObject(index) ?: continue
                result.put(mapper().toMessage(raw))
            }
            return JSONObject().put("ok", true).put("result", result)
        } finally {
            cleanups.forEach { it() }
        }
    }

    private suspend fun sendPoll(request: BotApiRequest): JSONObject {
        val question = request.string("question")?.trim().orEmpty()
        if (question.isEmpty() || question.length > 300) {
            throw BotApiException(400, "Bad Request: poll question must be 1-300 characters")
        }
        val rawOptions = request.array("options")
            ?: throw BotApiException(400, "Bad Request: poll options are required")
        if (rawOptions.length() !in 2..10) {
            throw BotApiException(400, "Bad Request: a poll must have 2-10 options")
        }
        val questionFormatted = BotApiText.formattedText(
            td(),
            question,
            request.string("parse_mode"),
            request.array("question_entities")
        )
        val options = JSONArray()
        val optionTexts = ArrayList<String>()
        for (index in 0 until rawOptions.length()) {
            val optionValue = rawOptions.opt(index)
            val optionObject = optionValue as? JSONObject
            val text = when (optionValue) {
                is JSONObject -> optionObject?.optString("text").orEmpty()
                else -> optionValue?.toString().orEmpty()
            }.trim()
            if (text.isEmpty() || text.length > 100) {
                throw BotApiException(400, "Bad Request: poll option $index must be 1-100 characters")
            }
            val formatted = if (optionObject != null) {
                BotApiText.formattedText(
                    td(),
                    text,
                    optionObject.optString("text_parse_mode").takeIf { it.isNotBlank() },
                    optionObject.optJSONArray("text_entities")
                )
            } else {
                JSONObject().put("@type", "formattedText").put("text", text).put("entities", JSONArray())
            }
            optionTexts.add(text)
            options.put(
                JSONObject()
                    .put("@type", "inputPollOption")
                    .put("text", formatted)
                    .put("media", JSONObject.NULL)
            )
        }

        val type = request.string("type")?.trim()?.lowercase().orEmpty().ifBlank { "regular" }
        if (type != "regular" && type != "quiz") {
            throw BotApiException(400, "Bad Request: poll type must be regular or quiz")
        }
        val isQuiz = type == "quiz"
        val pollType = if (isQuiz) {
            val correct = request.int("correct_option_id")
                ?: throw BotApiException(400, "Bad Request: correct_option_id is required for quiz")
            if (correct !in 0 until options.length()) {
                throw BotApiException(400, "Bad Request: correct_option_id is out of range")
            }
            val explanationText = request.string("explanation").orEmpty()
            if (explanationText.length > 200) {
                throw BotApiException(400, "Bad Request: explanation is too long")
            }
            val explanation = BotApiText.formattedText(
                td(),
                explanationText,
                request.string("explanation_parse_mode"),
                request.array("explanation_entities")
            )
            JSONObject()
                .put("@type", "inputPollTypeQuiz")
                .put("correct_option_ids", JSONArray().put(correct))
                .put("explanation", explanation)
                .put("explanation_media", JSONObject.NULL)
        } else {
            JSONObject()
                .put("@type", "inputPollTypeRegular")
                .put("allow_adding_options", false)
        }

        val openPeriod = request.int("open_period") ?: 0
        val closeDateLong = request.long("close_date") ?: 0L
        if (openPeriod > 0 && closeDateLong > 0L) {
            throw BotApiException(
                400,
                "Bad Request: open_period and close_date cannot be used together"
            )
        }
        if (openPeriod !in 0..600) {
            throw BotApiException(400, "Bad Request: open_period must be 5-600 seconds")
        }
        val content = JSONObject()
            .put("@type", "inputMessagePoll")
            .put("question", questionFormatted)
            .put("options", options)
            .put("description", emptyFormattedText())
            .put("media", JSONObject.NULL)
            .put("is_anonymous", request.bool("is_anonymous") ?: true)
            .put("allows_multiple_answers", if (isQuiz) false else request.bool("allows_multiple_answers") ?: false)
            .put("allows_revoting", request.bool("allows_revoting") ?: false)
            .put("members_only", false)
            .put("country_codes", JSONArray())
            .put("shuffle_options", request.bool("shuffle_options") ?: false)
            .put("hide_results_until_closes", request.bool("hide_results") ?: false)
            .put("type", pollType)
            .put("open_period", openPeriod)
            .put("close_date", closeDateLong.toInt())
            .put("is_closed", false)
        return sendContent(request, content)
    }

    private suspend fun stopPoll(request: BotApiRequest): JSONObject {
        val messageId = request.long("message_id")
            ?: throw BotApiException(400, "Bad Request: message_id is required")
        val chatId = chatId(request)
        td().call(
            "stopPoll",
            JSONObject()
                .put("chat_id", chatId)
                .put("message_id", messageId shl 20)
                .put("reply_markup", replyMarkupOf(request) ?: JSONObject.NULL)
        )
        val raw = runCatching {
            td().call(
                "getMessage",
                JSONObject().put("chat_id", chatId).put("message_id", messageId shl 20)
            )
        }.getOrNull()
        val mapped = raw?.let { mapper().toMessage(it) }
        val poll = mapped?.optJSONObject("poll")
        return JSONObject().put("ok", true).put("result", poll ?: JSONObject.NULL)
    }

    private suspend fun sendSticker(request: BotApiRequest): JSONObject {
        val value = request.string("sticker")
        val resolved = mediaResolver().resolve(
            request = request,
            partName = "sticker",
            value = value,
            defaultName = "sticker.webp",
            mimeOverride = request.string("mime_type")
        )
        try {
            var width = request.int("sticker_width") ?: request.int("width") ?: 0
            var height = request.int("sticker_height") ?: request.int("height") ?: 0
            if (width <= 0 || height <= 0) {
                val path = resolved.upload.localPath
                if (path != null) {
                    val probe = runCatching {
                        MediaMetaReader.read(path, MediaKind.PHOTO)
                    }.getOrNull()
                    if (probe != null) {
                        if (width <= 0) width = probe.width
                        if (height <= 0) height = probe.height
                    }
                }
            }
            val message = sender().sendSticker(
                upload = resolved.upload,
                width = width.takeIf { it > 0 } ?: 512,
                height = height.takeIf { it > 0 } ?: 512,
                emoji = request.string("emoji").orEmpty(),
                target = targetOf(request),
                replyMarkup = replyMarkupOf(request),
                replyToMessageId = replyToOf(request),
                remoteFileId = resolved.tdFileId
            )
            return JSONObject().put("ok", true).put("result", mapper().toMessage(message))
        } finally {
            resolved.cleanup()
        }
    }

    private suspend fun sendInvoice(request: BotApiRequest): JSONObject {
        val title = request.string("title")?.trim().orEmpty()
        val description = request.string("description")?.trim().orEmpty()
        val payload = request.string("payload").orEmpty()
        val currency = request.string("currency")?.trim().orEmpty()
        val prices = request.array("prices")
        if (title.isEmpty()) throw BotApiException(400, "Bad Request: title is required")
        if (description.isEmpty()) throw BotApiException(400, "Bad Request: description is required")
        if (currency.isEmpty()) throw BotApiException(400, "Bad Request: currency is required")
        if (prices == null || prices.length() == 0) {
            throw BotApiException(400, "Bad Request: prices are required")
        }
        val priceParts = JSONArray()
        for (index in 0 until prices.length()) {
            val item = prices.optJSONObject(index) ?: continue
            val label = item.optString("label")
            val amount = item.optLong("amount", 0L)
            if (label.isBlank() || amount < 0L) {
                throw BotApiException(400, "Bad Request: prices[$index] is invalid")
            }
            priceParts.put(
                JSONObject()
                    .put("@type", "labeledPricePart")
                    .put("label", label)
                    .put("amount", amount)
            )
        }
        val suggested = JSONArray()
        request.array("suggested_tip_amounts")?.let { arr ->
            for (i in 0 until arr.length()) suggested.put(arr.optLong(i, 0L))
        }
        val invoice = JSONObject()
            .put("@type", "invoice")
            .put("currency", currency)
            .put("price_parts", priceParts)
            .put("subscription_period", 0)
            .put("max_tip_amount", request.long("max_tip_amount") ?: 0L)
            .put("suggested_tip_amounts", suggested)
            .put("recurring_payment_terms_of_service_url", "")
            .put("terms_of_service_url", "")
            .put("is_test", true)
            .put("need_name", request.bool("need_name") ?: false)
            .put("need_phone_number", request.bool("need_phone_number") ?: false)
            .put("need_email_address", request.bool("need_email") ?: false)
            .put("need_shipping_address", request.bool("need_shipping_address") ?: false)
            .put("send_phone_number_to_provider", request.bool("send_phone_number_to_provider") ?: false)
            .put("send_email_address_to_provider", request.bool("send_email_address_to_provider") ?: false)
            .put("is_flexible", request.bool("is_flexible") ?: false)
        val content = JSONObject()
            .put("@type", "inputMessageInvoice")
            .put("invoice", invoice)
            .put("title", title)
            .put("description", description)
            .put("photo_url", request.string("photo_url").orEmpty())
            .put("photo_size", request.int("photo_size") ?: 0)
            .put("photo_width", request.int("photo_width") ?: 0)
            .put("photo_height", request.int("photo_height") ?: 0)
            .put("payload", Base64.encodeToString(payload.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
            .put("provider_token", request.string("provider_token").orEmpty())
            .put("provider_data", request.string("provider_data").orEmpty())
            .put("start_parameter", request.string("start_parameter").orEmpty())
            .put("paid_media", JSONObject.NULL)
            .put("paid_media_caption", emptyFormattedText())
        return sendContent(request, content)
    }

    private suspend fun answerShippingQuery(request: BotApiRequest): JSONObject {
        val id = request.long("shipping_query_id") ?: run {
            if (request.has("shipping_query_id")) {
                throw BotApiException(400, QUERY_TOO_OLD)
            }
            throw BotApiException(400, "Bad Request: shipping_query_id is required")
        }
        val okAnswer = request.bool("ok")
            ?: throw BotApiException(400, "Bad Request: ok is required")
        val options = JSONArray()
        if (okAnswer) {
            val raw = request.array("shipping_options")
                ?: throw BotApiException(400, "Bad Request: shipping_options is required")
            for (index in 0 until raw.length()) {
                val item = raw.optJSONObject(index) ?: continue
                val prices = JSONArray()
                item.optJSONArray("prices")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val price = arr.optJSONObject(i) ?: continue
                        prices.put(
                            JSONObject()
                                .put("@type", "labeledPricePart")
                                .put("label", price.optString("label"))
                                .put("amount", price.optLong("amount", 0L))
                        )
                    }
                }
                options.put(
                    JSONObject()
                        .put("@type", "shippingOption")
                        .put("id", item.optString("id"))
                        .put("title", item.optString("title"))
                        .put("price_parts", prices)
                )
            }
        } else if (request.string("error_message").isNullOrBlank()) {
            throw BotApiException(400, "Bad Request: error_message is required when ok is false")
        }
        td().call(
            "answerShippingQuery",
            JSONObject()
                .put("shipping_query_id", id)
                .put("shipping_options", options)
                .put("error_message", if (okAnswer) "" else request.string("error_message").orEmpty())
        )
        return ok()
    }

    private suspend fun answerPreCheckoutQuery(request: BotApiRequest): JSONObject {
        val id = request.long("pre_checkout_query_id") ?: run {
            if (request.has("pre_checkout_query_id")) {
                throw BotApiException(400, QUERY_TOO_OLD)
            }
            throw BotApiException(400, "Bad Request: pre_checkout_query_id is required")
        }
        val okAnswer = request.bool("ok")
            ?: throw BotApiException(400, "Bad Request: ok is required")
        val error = request.string("error_message").orEmpty()
        if (!okAnswer && error.isBlank()) {
            throw BotApiException(400, "Bad Request: error_message is required when ok is false")
        }
        td().call(
            "answerPreCheckoutQuery",
            JSONObject()
                .put("pre_checkout_query_id", id)
                .put("error_message", if (okAnswer) "" else error)
        )
        return ok()
    }

    private suspend fun refundStarPayment(request: BotApiRequest): JSONObject {
        val userId = request.long("user_id")
            ?: throw BotApiException(400, "Bad Request: user_id is required")
        val chargeId = request.string("telegram_payment_charge_id")?.trim().orEmpty()
        if (chargeId.isEmpty()) {
            throw BotApiException(400, "Bad Request: telegram_payment_charge_id is required")
        }
        td().call(
            "refundStarPayment",
            JSONObject()
                .put("user_id", userId)
                .put("telegram_payment_charge_id", chargeId)
        )
        return ok()
    }

    // --------------------------------------------------------------- inline

    private suspend fun answerInlineQuery(request: BotApiRequest): JSONObject {
        val queryId = request.long("inline_query_id") ?: run {
            if (request.has("inline_query_id")) {
                throw BotApiException(400, QUERY_TOO_OLD)
            }
            throw BotApiException(400, "Bad Request: inline_query_id is required")
        }
        val rawResults = request.array("results")
            ?: throw BotApiException(400, "Bad Request: results is required")
        if (rawResults.length() > 50) {
            throw BotApiException(400, "Bad Request: too many results (max 50)")
        }
        val results = JSONArray()
        for (index in 0 until rawResults.length()) {
            val item = rawResults.optJSONObject(index)
                ?: throw BotApiException(400, "Bad Request: results[$index] is invalid")
            results.put(inputInlineResult(item))
        }
        val button = request.jsonObject("button")?.let { inputInlineButton(it) }
        td().call(
            "answerInlineQuery",
            JSONObject()
                .put("inline_query_id", queryId)
                .put("is_personal", request.bool("is_personal") ?: false)
                .put("button", button ?: JSONObject.NULL)
                .put("results", results)
                .put("cache_time", (request.int("cache_time") ?: 300).coerceAtLeast(0))
                .put("next_offset", request.string("next_offset").orEmpty())
        )
        return ok()
    }

    private suspend fun answerWebAppQuery(request: BotApiRequest): JSONObject {
        val queryId = request.string("web_app_query_id")?.trim().orEmpty()
        if (queryId.isEmpty()) {
            throw BotApiException(400, "Bad Request: web_app_query_id is required")
        }
        val item = request.jsonObject("result")
            ?: throw BotApiException(400, "Bad Request: result is required")
        val response = td().call(
            "answerWebAppQuery",
            JSONObject()
                .put("web_app_query_id", queryId)
                .put("result", inputInlineResult(item))
        )
        return JSONObject().put("ok", true).put("result", response.optString("inline_message_id"))
    }

    private fun inputInlineButton(button: JSONObject): JSONObject? {
        val text = button.optString("text").trim()
        if (text.isEmpty()) return null
        val type = when {
            button.has("web_app") -> JSONObject()
                .put("@type", "inlineQueryResultsButtonTypeWebApp")
                .put("url", button.optJSONObject("web_app")?.optString("url").orEmpty())
            else -> JSONObject()
                .put("@type", "inlineQueryResultsButtonTypeStartBot")
                .put("parameter", button.optString("start_parameter"))
        }
        return JSONObject()
            .put("@type", "inlineQueryResultsButton")
            .put("text", text)
            .put("type", type)
    }

    private suspend fun inputMessageContent(content: JSONObject): JSONObject {
        val text = content.optString("message_text").ifBlank { content.optString("text") }
        if (content.has("message_text") || content.has("text")) {
            val formatted = BotApiText.formattedText(
                td(),
                text,
                content.optString("parse_mode").takeIf { it.isNotBlank() },
                content.optJSONArray("entities")
            )
            return JSONObject()
                .put("@type", "inputMessageText")
                .put("text", formatted)
                .put(
                    "link_preview_options",
                    linkPreviewFromJson(content.optJSONObject("link_preview_options"))
                )
                .put("clear_draft", false)
        }
        if (content.has("photo")) {
            val url = content.optString("photo")
            val photo = JSONObject()
                .put("@type", "inputPhoto")
                .put("photo", inputFileRemoteOrId(url))
                .put("thumbnail", JSONObject.NULL)
                .put("video", JSONObject.NULL)
                .put("added_sticker_file_ids", JSONArray())
                .put("width", content.optInt("width", 0))
                .put("height", content.optInt("height", 0))
            val caption = content.optString("caption").takeIf { it.isNotBlank() }?.let {
                BotApiText.formattedText(td(), it, content.optString("parse_mode"), content.optJSONArray("caption_entities"))
            }
            return JSONObject()
                .put("@type", "inputMessagePhoto")
                .put("photo", photo)
                .put("caption", caption ?: JSONObject.NULL)
                .put("show_caption_above_media", false)
                .put("self_destruct_type", JSONObject.NULL)
                .put("has_spoiler", content.optBoolean("has_spoiler", false))
        }
        throw BotApiException(
            400,
            "Bad Request: input_message_content must contain text or photo"
        )
    }

    private fun inputFileRemoteOrId(value: String): JSONObject {
        val fileId = BotApiMapper.decodeFileId(value)
        return if (fileId != null) {
            JSONObject().put("@type", "inputFileId").put("id", fileId)
        } else {
            JSONObject().put("@type", "inputFileRemote").put("id", value)
        }
    }

    private suspend fun inputInlineResult(item: JSONObject): JSONObject {
        val type = item.optString("type").trim().lowercase()
        val id = item.optString("id").trim()
        if (id.isEmpty()) throw BotApiException(400, "Bad Request: inline result id is required")
        val markup = ReplyMarkupMapper.map(item.optJSONObject("reply_markup")) ?: JSONObject.NULL
        val contentObject = item.optJSONObject("input_message_content")
        val fallbackText = item.optString("title").ifBlank { item.optString("description") }
        val inputContent: suspend () -> JSONObject = {
            if (contentObject != null) inputMessageContent(contentObject)
            else {
                val text = when (type) {
                    "article" -> item.optString("url").ifBlank { fallbackText }
                    "photo", "gif", "mpeg4_gif", "video", "document" ->
                        item.optString("photo_url").ifBlank {
                            item.optString("gif_url").ifBlank {
                                item.optString("mpeg4_url").ifBlank {
                                    item.optString("video_url").ifBlank { item.optString("document_url") }
                                }
                            }
                        }.ifBlank { fallbackText }
                    else -> fallbackText
                }
                inputMessageContent(
                    JSONObject().put("text", text.ifBlank { " " })
                )
            }
        }
        return when (type) {
            "article" -> {
                val content = inputContent()
                JSONObject()
                    .put("@type", "inputInlineQueryResultArticle")
                    .put("id", id)
                    .put("url", item.optString("url"))
                    .put("title", item.optString("title"))
                    .put("description", item.optString("description"))
                    .put("thumbnail_url", item.optString("thumbnail_url"))
                    .put("thumbnail_width", item.optInt("thumbnail_width", 0))
                    .put("thumbnail_height", item.optInt("thumbnail_height", 0))
                    .put("reply_markup", markup)
                    .put("input_message_content", content)
            }

            "photo" -> {
                val content = inputContent()
                JSONObject()
                    .put("@type", "inputInlineQueryResultPhoto")
                    .put("id", id)
                    .put("title", item.optString("title"))
                    .put("description", item.optString("description"))
                    .put("thumbnail_url", item.optString("thumbnail_url"))
                    .put("photo_url", item.optString("photo_url"))
                    .put("photo_width", item.optInt("photo_width", 0))
                    .put("photo_height", item.optInt("photo_height", 0))
                    .put("reply_markup", markup)
                    .put("input_message_content", content)
            }

            "gif", "mpeg4_gif", "animation" -> {
                val content = inputContent()
                JSONObject()
                    .put("@type", "inputInlineQueryResultAnimation")
                    .put("id", id)
                    .put("title", item.optString("title"))
                    .put("thumbnail_url", item.optString("thumbnail_url"))
                    .put("thumbnail_mime_type", item.optString("thumbnail_mime_type").ifBlank { "image/jpeg" })
                    .put(
                        "video_url",
                        item.optString("gif_url").ifBlank { item.optString("mpeg4_url").ifBlank { item.optString("animation_url") } }
                    )
                    .put("video_mime_type", item.optString("mime_type").ifBlank { "video/mp4" })
                    .put("video_duration", item.optInt("video_duration", 0))
                    .put("video_width", item.optInt("gif_width", item.optInt("width", 0)))
                    .put("video_height", item.optInt("gif_height", item.optInt("height", 0)))
                    .put("reply_markup", markup)
                    .put("input_message_content", content)
            }

            "video" -> {
                val content = inputContent()
                JSONObject()
                    .put("@type", "inputInlineQueryResultVideo")
                    .put("id", id)
                    .put("title", item.optString("title"))
                    .put("description", item.optString("description"))
                    .put("thumbnail_url", item.optString("thumbnail_url"))
                    .put("video_url", item.optString("video_url"))
                    .put("mime_type", item.optString("mime_type").ifBlank { "video/mp4" })
                    .put("video_width", item.optInt("video_width", 0))
                    .put("video_height", item.optInt("video_height", 0))
                    .put("video_duration", item.optInt("video_duration", 0))
                    .put("reply_markup", markup)
                    .put("input_message_content", content)
            }

            "audio" -> {
                val content = inputContent()
                JSONObject()
                    .put("@type", "inputInlineQueryResultAudio")
                    .put("id", id)
                    .put("title", item.optString("title"))
                    .put("performer", item.optString("performer"))
                    .put("audio_url", item.optString("audio_url"))
                    .put("audio_duration", item.optInt("audio_duration", 0))
                    .put("reply_markup", markup)
                    .put("input_message_content", content)
            }

            "voice" -> {
                val content = inputContent()
                JSONObject()
                    .put("@type", "inputInlineQueryResultVoiceNote")
                    .put("id", id)
                    .put("title", item.optString("title"))
                    .put("voice_note_url", item.optString("voice_note_url"))
                    .put("voice_note_duration", item.optInt("voice_note_duration", 0))
                    .put("reply_markup", markup)
                    .put("input_message_content", content)
            }

            "document" -> {
                val content = inputContent()
                JSONObject()
                    .put("@type", "inputInlineQueryResultDocument")
                    .put("id", id)
                    .put("title", item.optString("title"))
                    .put("description", item.optString("description"))
                    .put("document_url", item.optString("document_url"))
                    .put("mime_type", item.optString("mime_type").ifBlank { "application/octet-stream" })
                    .put("thumbnail_url", item.optString("thumbnail_url"))
                    .put("thumbnail_width", item.optInt("thumbnail_width", 0))
                    .put("thumbnail_height", item.optInt("thumbnail_height", 0))
                    .put("reply_markup", markup)
                    .put("input_message_content", content)
            }

            "sticker" -> {
                val content = inputContent()
                JSONObject()
                    .put("@type", "inputInlineQueryResultSticker")
                    .put("id", id)
                    .put("thumbnail_url", item.optString("thumbnail_url"))
                    .put("sticker_url", item.optString("sticker_file_id"))
                    .put("sticker_width", item.optInt("sticker_width", 512))
                    .put("sticker_height", item.optInt("sticker_height", 512))
                    .put("reply_markup", markup)
                    .put("input_message_content", content)
            }

            "location" -> {
                val content = inputContent()
                JSONObject()
                    .put("@type", "inputInlineQueryResultLocation")
                    .put("id", id)
                    .put("location", locationFromNumbers(item.optDouble("latitude"), item.optDouble("longitude")))
                    .put("live_period", item.optInt("live_period", 0))
                    .put("title", item.optString("title"))
                    .put("thumbnail_url", item.optString("thumbnail_url"))
                    .put("thumbnail_width", item.optInt("thumbnail_width", 0))
                    .put("thumbnail_height", item.optInt("thumbnail_height", 0))
                    .put("reply_markup", markup)
                    .put("input_message_content", content)
            }

            "contact" -> {
                val content = inputContent()
                JSONObject()
                    .put("@type", "inputInlineQueryResultContact")
                    .put("id", id)
                    .put(
                        "contact",
                        JSONObject()
                            .put("@type", "contact")
                            .put("phone_number", item.optString("phone_number"))
                            .put("first_name", item.optString("first_name"))
                            .put("last_name", item.optString("last_name"))
                            .put("vcard", "")
                            .put("user_id", 0L)
                    )
                    .put("thumbnail_url", item.optString("thumbnail_url"))
                    .put("thumbnail_width", item.optInt("thumbnail_width", 0))
                    .put("thumbnail_height", item.optInt("thumbnail_height", 0))
                    .put("reply_markup", markup)
                    .put("input_message_content", content)
            }

            else -> throw BotApiException(
                400,
                "Bad Request: inline result type \"$type\" is not supported"
            )
        }
    }

    private fun locationFromNumbers(latitude: Double, longitude: Double): JSONObject =
        JSONObject()
            .put("@type", "location")
            .put("latitude", latitude)
            .put("longitude", longitude)
            .put("horizontal_accuracy", 0.0)

    // ---------------------------------------------------------- chat admin

    private fun memberIdOf(request: BotApiRequest): JSONObject {
        request.long("user_id")?.let { userId ->
            return JSONObject().put("@type", "messageSenderUser").put("user_id", userId)
        }
        request.long("sender_chat_id")?.let { chatId ->
            return JSONObject().put("@type", "messageSenderChat").put("chat_id", chatId)
        }
        throw BotApiException(400, "Bad Request: user_id is required")
    }

    private fun untilDate(request: BotApiRequest): Int {
        val raw = request.long("until_date") ?: 0L
        if (raw in 1L..29L) return 0
        return raw.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private suspend fun banChatMember(request: BotApiRequest): JSONObject {
        val member = memberIdOf(request)
        val until = untilDate(request)
        td().call(
            "setChatMemberStatus",
            JSONObject()
                .put("chat_id", chatId(request))
                .put("member_id", member)
                .put(
                    "status",
                    JSONObject()
                        .put("@type", "chatMemberStatusBanned")
                        .put("banned_until_date", until)
                )
        )
        return ok()
    }

    private suspend fun unbanChatMember(request: BotApiRequest): JSONObject {
        val member = memberIdOf(request)
        val chatId = chatId(request)
        if (request.bool("only_if_banned") == true) {
            val current = runCatching {
                td().call(
                    "getChatMember",
                    JSONObject().put("chat_id", chatId).put("member_id", member)
                )
            }.getOrNull()
            val status = current?.optJSONObject("status")?.optString("@type")
            if (status != "chatMemberStatusBanned") return ok()
        }
        td().call(
            "setChatMemberStatus",
            JSONObject()
                .put("chat_id", chatId)
                .put("member_id", member)
                .put("status", JSONObject().put("@type", "chatMemberStatusLeft"))
        )
        return ok()
    }

    private fun chatPermissionsOf(raw: JSONObject?): JSONObject {
        val p = raw ?: JSONObject()
        val legacy = p.optBoolean("can_send_messages", false)
        val hasLegacy = p.has("can_send_messages")
        val sendBase = if (hasLegacy) legacy else false
        fun send(name: String): Boolean = p.optBoolean(name, sendBase)
        val basic = if (hasLegacy) legacy else (
            p.optBoolean("can_send_audios", false) ||
                p.optBoolean("can_send_documents", false) ||
                p.optBoolean("can_send_photos", false) ||
                p.optBoolean("can_send_videos", false) ||
                p.optBoolean("can_send_video_notes", false) ||
                p.optBoolean("can_send_voice_notes", false) ||
                p.optBoolean("can_send_polls", false) ||
                p.optBoolean("can_send_other_messages", false)
            )
        return JSONObject()
            .put("@type", "chatPermissions")
            .put("can_send_basic_messages", basic)
            .put("can_send_audios", send("can_send_audios"))
            .put("can_send_documents", send("can_send_documents"))
            .put("can_send_photos", send("can_send_photos"))
            .put("can_send_videos", send("can_send_videos"))
            .put("can_send_video_notes", send("can_send_video_notes"))
            .put("can_send_voice_notes", send("can_send_voice_notes"))
            .put("can_send_polls", send("can_send_polls"))
            .put("can_send_other_messages", send("can_send_other_messages"))
            .put(
                "can_add_link_previews",
                p.optBoolean("can_add_link_previews", p.optBoolean("can_add_web_page_previews", sendBase))
            )
            .put("can_react_to_messages", p.optBoolean("can_react_to_messages", sendBase))
            .put("can_edit_tag", p.optBoolean("can_edit_tag", false))
            .put("can_change_info", p.optBoolean("can_change_info", false))
            .put("can_invite_users", p.optBoolean("can_invite_users", false))
            .put("can_pin_messages", p.optBoolean("can_pin_messages", false))
            .put("can_create_topics", p.optBoolean("can_manage_topics", p.optBoolean("can_create_topics", false)))
    }

    private suspend fun restrictChatMember(request: BotApiRequest): JSONObject {
        val permissions = request.jsonObject("permissions")
            ?: throw BotApiException(400, "Bad Request: permissions is required")
        td().call(
            "setChatMemberStatus",
            JSONObject()
                .put("chat_id", chatId(request))
                .put("member_id", memberIdOf(request))
                .put(
                    "status",
                    JSONObject()
                        .put("@type", "chatMemberStatusRestricted")
                        .put("is_member", true)
                        .put("restricted_until_date", untilDate(request))
                        .put("permissions", chatPermissionsOf(permissions))
                )
        )
        return ok()
    }

    private fun adminRightsOf(raw: JSONObject): JSONObject = JSONObject()
        .put("@type", "chatAdministratorRights")
        .put("can_manage_chat", raw.optBoolean("can_manage_chat", false))
        .put("can_change_info", raw.optBoolean("can_change_info", false))
        .put("can_post_messages", raw.optBoolean("can_post_messages", false))
        .put("can_edit_messages", raw.optBoolean("can_edit_messages", false))
        .put("can_delete_messages", raw.optBoolean("can_delete_messages", false))
        .put("can_invite_users", raw.optBoolean("can_invite_users", false))
        .put("can_restrict_members", raw.optBoolean("can_restrict_members", false))
        .put("can_pin_messages", raw.optBoolean("can_pin_messages", false))
        .put("can_manage_topics", raw.optBoolean("can_manage_topics", false))
        .put("can_promote_members", raw.optBoolean("can_promote_members", false))
        .put("can_manage_video_chats", raw.optBoolean("can_manage_video_chats", false))
        .put("can_post_stories", raw.optBoolean("can_post_stories", false))
        .put("can_edit_stories", raw.optBoolean("can_edit_stories", false))
        .put("can_delete_stories", raw.optBoolean("can_delete_stories", false))
        .put("can_manage_direct_messages", raw.optBoolean("can_manage_direct_messages", false))
        .put("can_manage_tags", raw.optBoolean("can_manage_tags", false))
        .put("can_send_welcome_messages", raw.optBoolean("can_send_welcome_messages", false))
        .put("is_anonymous", raw.optBoolean("is_anonymous", false))

    private suspend fun promoteChatMember(request: BotApiRequest): JSONObject {
        val member = memberIdOf(request)
        val chatId = chatId(request)
        val raw = request.jsonObject("permissions") ?: JSONObject()
        val rights = adminRightsOf(raw)
        val anyRight = rights.keys().asSequence()
            .filter { it.endsWith("_messages") || it.startsWith("can_") || it == "is_anonymous" }
            .any { rights.optBoolean(it, false) }
        val status = if (anyRight) {
            JSONObject()
                .put("@type", "chatMemberStatusAdministrator")
                .put("can_be_edited", false)
                .put("rights", rights)
        } else {
            JSONObject()
                .put("@type", "chatMemberStatusMember")
                .put("member_until_date", 0)
        }
        td().call(
            "setChatMemberStatus",
            JSONObject()
                .put("chat_id", chatId)
                .put("member_id", member)
                .put("status", status)
        )
        val customTitle = request.string("custom_title")
        if (!customTitle.isNullOrBlank()) {
            td().call(
                "setChatAdministratorCustomTitle",
                JSONObject()
                    .put("chat_id", chatId)
                    .put("user_id", request.long("user_id") ?: 0L)
                    .put("custom_title", customTitle.take(16))
            )
        }
        return ok()
    }

    private suspend fun setChatPermissions(request: BotApiRequest): JSONObject {
        val permissions = request.jsonObject("permissions")
            ?: throw BotApiException(400, "Bad Request: permissions is required")
        td().call(
            "setChatPermissions",
            JSONObject()
                .put("chat_id", chatId(request))
                .put("permissions", chatPermissionsOf(permissions))
        )
        return ok()
    }

    private suspend fun leaveChat(request: BotApiRequest): JSONObject {
        td().call("leaveChat", JSONObject().put("chat_id", chatId(request)))
        return ok()
    }

    private fun inviteLinkJson(link: JSONObject): JSONObject {
        val out = JSONObject()
            .put("invite_link", link.optString("invite_link"))
            .put("creates_join_request", link.optBoolean("creates_join_request", false))
            .put("is_primary", link.optBoolean("is_primary", false))
            .put("is_revoked", link.optBoolean("is_revoked", false))
        link.optString("name").takeIf { it.isNotBlank() }?.let { out.put("name", it) }
        link.optLong("expiration_date", 0L).takeIf { it > 0L }?.let { out.put("expire_date", it) }
        link.optInt("member_limit", 0).takeIf { it > 0 }?.let { out.put("member_limit", it) }
        link.optInt("pending_join_request_count", 0).takeIf { it > 0 }?.let {
            out.put("pending_join_request_count", it)
        }
        link.optInt("member_count", 0).takeIf { it > 0 }?.let { out.put("member_count", it) }
        return out
    }

    private suspend fun exportChatInviteLink(request: BotApiRequest): JSONObject {
        val chat = chatId(request)
        val me = runCatching { td().getMe() }.getOrNull()
        val myId = me?.optLong("id", 0L) ?: 0L
        if (myId != 0L) {
            val links = runCatching {
                td().call(
                    "getChatInviteLinks",
                    JSONObject()
                        .put("chat_id", chat)
                        .put("creator_user_id", myId)
                        .put("is_revoked", false)
                        .put("offset_date", 0)
                        .put("offset_invite_link", "")
                        .put("limit", 100)
                )
            }.getOrNull()
            val list = links?.optJSONArray("invite_links")
            if (list != null) {
                for (i in 0 until list.length()) {
                    val link = list.optJSONObject(i) ?: continue
                    if (link.optBoolean("is_primary", false) &&
                        !link.optBoolean("is_revoked", false) &&
                        link.optString("invite_link").isNotBlank()
                    ) {
                        return JSONObject().put("ok", true).put("result", link.optString("invite_link"))
                    }
                }
            }
        }
        val created = td().call(
            "createChatInviteLink",
            JSONObject()
                .put("chat_id", chat)
                .put("name", "")
                .put("expiration_date", 0)
                .put("member_limit", 0)
                .put("creates_join_request", false)
        )
        return JSONObject().put("ok", true).put("result", created.optString("invite_link"))
    }

    private suspend fun createChatInviteLink(request: BotApiRequest): JSONObject {
        val created = td().call(
            "createChatInviteLink",
            JSONObject()
                .put("chat_id", chatId(request))
                .put("name", request.string("name").orEmpty())
                .put("expiration_date", (request.long("expire_date") ?: 0L).toInt())
                .put("member_limit", request.int("member_limit") ?: 0)
                .put("creates_join_request", request.bool("creates_join_request") ?: false)
        )
        return JSONObject().put("ok", true).put("result", inviteLinkJson(created))
    }

    private suspend fun editChatInviteLink(request: BotApiRequest): JSONObject {
        val link = request.string("invite_link")?.trim().orEmpty()
        if (link.isEmpty()) throw BotApiException(400, "Bad Request: invite_link is required")
        val chat = chatId(request)
        val current = runCatching {
            td().call(
                "getChatInviteLink",
                JSONObject().put("chat_id", chat).put("invite_link", link)
            )
        }.getOrNull()
        val edited = td().call(
            "editChatInviteLink",
            JSONObject()
                .put("chat_id", chat)
                .put("invite_link", link)
                .put("name", request.string("name") ?: current?.optString("name").orEmpty())
                .put(
                    "expiration_date",
                    (request.long("expire_date") ?: current?.optLong("expiration_date", 0L) ?: 0L).toInt()
                )
                .put("member_limit", request.int("member_limit") ?: current?.optInt("member_limit", 0) ?: 0)
                .put(
                    "creates_join_request",
                    request.bool("creates_join_request")
                        ?: current?.optBoolean("creates_join_request", false) ?: false
                )
        )
        return JSONObject().put("ok", true).put("result", inviteLinkJson(edited))
    }

    private suspend fun revokeChatInviteLink(request: BotApiRequest): JSONObject {
        val link = request.string("invite_link")?.trim().orEmpty()
        if (link.isEmpty()) throw BotApiException(400, "Bad Request: invite_link is required")
        val response = td().call(
            "revokeChatInviteLink",
            JSONObject().put("chat_id", chatId(request)).put("invite_link", link)
        )
        val list = response.optJSONArray("invite_links") ?: JSONArray()
        var result: JSONObject? = null
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            if (item.optString("invite_link") == link) {
                result = inviteLinkJson(item)
                break
            }
        }
        return JSONObject().put("ok", true).put(
            "result",
            result ?: inviteLinkJson(JSONObject().put("invite_link", link).put("is_revoked", true))
        )
    }

    private suspend fun processChatJoinRequest(request: BotApiRequest, approve: Boolean): JSONObject {
        val userId = request.long("user_id")
            ?: throw BotApiException(400, "Bad Request: user_id is required")
        td().call(
            "processChatJoinRequest",
            JSONObject()
                .put("chat_id", chatId(request))
                .put("user_id", userId)
                .put("approve", approve)
        )
        return ok()
    }

    private fun mediaPartName(kind: MediaKind): String = when (kind) {
        MediaKind.PHOTO -> "photo"
        MediaKind.VIDEO -> "video"
        MediaKind.AUDIO -> "audio"
        MediaKind.VOICE -> "voice"
        MediaKind.VIDEO_NOTE -> "video_note"
        MediaKind.ANIMATION -> "animation"
        MediaKind.DOCUMENT -> "document"
    }

    private fun defaultMediaName(kind: MediaKind): String = when (kind) {
        MediaKind.PHOTO -> "photo.jpg"
        MediaKind.VIDEO -> "video.mp4"
        MediaKind.AUDIO -> "audio.mp3"
        MediaKind.VOICE -> "voice.ogg"
        MediaKind.VIDEO_NOTE -> "video_note.mp4"
        MediaKind.ANIMATION -> "animation.mp4"
        MediaKind.DOCUMENT -> "document.bin"
    }

    private fun defaultAlbumName(kind: MediaKind, suffix: String): String = when (kind) {
        MediaKind.PHOTO -> "photo_$suffix.jpg"
        MediaKind.VIDEO -> "video_$suffix.mp4"
        MediaKind.AUDIO -> "audio_$suffix.mp3"
        MediaKind.DOCUMENT -> "file_$suffix.bin"
        else -> "file_$suffix.bin"
    }

    private fun kindForAlbumType(type: String): MediaKind = when (type) {
        "photo" -> MediaKind.PHOTO
        "video" -> MediaKind.VIDEO
        "audio" -> MediaKind.AUDIO
        "voice" -> MediaKind.VOICE
        "video_note" -> MediaKind.VIDEO_NOTE
        "animation" -> MediaKind.ANIMATION
        else -> MediaKind.DOCUMENT
    }

    private suspend fun sendContent(request: BotApiRequest, content: JSONObject): JSONObject {
        val target = targetOf(request)
        val finalMessage = td().sendMessage(
            target.chatId,
            target.threadId,
            content,
            target.disableNotification,
            target.protectContent,
            replyToOf(request),
            replyMarkupOf(request)
        )
        val mapped = mapper().toMessage(finalMessage)
        if (mapped.opt("reply_markup") == null || mapped.isNull("reply_markup")) {
            botReplyMarkup(request)?.let { mapped.put("reply_markup", it) }
        }
        return JSONObject().put("ok", true).put("result", mapped)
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
        private const val QUERY_TOO_OLD =
            "Bad Request: query is too old and response timeout expired or query ID is invalid"
        private val SECRET_TOKEN = Regex("[A-Za-z0-9_-]{1,256}")
    }
}
