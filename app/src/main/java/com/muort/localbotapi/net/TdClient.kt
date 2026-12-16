package com.muort.localbotapi.net

import android.content.Context
import android.os.Build
import com.muort.localbotapi.BuildConfig
import com.muort.localbotapi.botapi.BotApiInbox
import com.muort.localbotapi.config.BotConfig
import com.muort.localbotapi.config.ProxyMode
import com.muort.localbotapi.core.BotRuntime
import com.muort.localbotapi.data.LiveChatMessage
import com.muort.localbotapi.data.LoadedHistory
import com.muort.localbotapi.data.TelegramMessage
import io.github.up9cloud.td.JsonClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class TdException(val code: Int, message: String) : Exception(message)

/**
 * Small Kotlin wrapper around TDLib's JSON interface.
 *
 * The app talks MTProto directly through TDLib, so api_id/api_hash are really used
 * and uploads are no longer limited to the cloud Bot API's 50 MB.
 */
class TdClient(
    private val context: Context,
    private val config: BotConfig,
    private val sessionKey: String? = null,
    private val onUploadProgress: (Float?) -> Unit = {}
) {
    private val clientPointer: Long
    private val storageRoot: File
    private val running = AtomicBoolean(true)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()
    private val messageWaiters = ConcurrentHashMap<Long, CompletableDeferred<Unit>>()
    private val completedMessages = ConcurrentHashMap.newKeySet<Long>()
    private val completedMessageBodies = ConcurrentHashMap<Long, JSONObject>()
    private val failedMessages = ConcurrentHashMap<Long, TdException>()
    private val uploadProgress = ConcurrentHashMap<Int, Pair<Long, Long>>()
    private val ready = CompletableDeferred<Boolean>()
    private val closed = CompletableDeferred<Unit>()
    private val destroyed = AtomicBoolean(false)
    private val chatCache = ConcurrentHashMap<String, ChatTarget>()
    private val senderInfo = ConcurrentHashMap<String, SenderInfo>()
    private val adminCache = ConcurrentHashMap<Long, Set<Long>>()
    private val avatarRequested = ConcurrentHashMap.newKeySet<Int>()
    private val liveQueue = Channel<JSONObject>(Channel.UNLIMITED)
    private val liveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val receiveThread: Thread

    private data class ChatTarget(val id: Long, val isForum: Boolean)

    @Volatile private var authorized = false
    @Volatile private var stopped = false
    @Volatile private var paramsSent = false
    @Volatile private var tokenSent = false
    @Volatile private var proxySent = false
    @Volatile private var lastError: String? = null

    init {
        storageRoot = prepareStorage()
        clientPointer = try {
            JsonClient.td_json_client_create()
        } catch (t: Throwable) {
            throw TdException(-1, "TDLib native library could not be loaded: ${t.message}")
        }
        if (clientPointer == 0L) {
            throw TdException(-1, "TDLib client could not be created")
        }
        receiveThread = Thread({ receiveLoop() }, "tdlib-receive")
        liveScope.launch {
            for (message in liveQueue) {
                val parsed = runCatching { toTelegramMessage(message) }.getOrNull() ?: continue
                requestAvatarDownload(parsed)
                val enriched = if (!parsed.isOutgoing && parsed.senderId != null && parsed.chatId != 0L) {
                    val admins = chatAdminUserIds(parsed.chatId)
                    if (parsed.senderId in admins) parsed.copy(senderIsAdmin = true) else parsed
                } else {
                    parsed
                }
                BotRuntime.liveMessages.tryEmit(
                    LiveChatMessage(sessionKey = sessionKey.orEmpty(), message = enriched)
                )
            }
        }
    }

    val isReady: Boolean get() = authorized && !stopped

    fun start() {
        if (!receiveThread.isAlive) receiveThread.start()
    }

    suspend fun awaitReady(timeoutMillis: Long = 90_000L): Boolean {
        return withTimeoutOrNull(timeoutMillis) { ready.await() } ?: false
    }

    fun lastError(): String? = lastError

    /**
     * Rebuilds the local TDLib database when the bot identity changes. Otherwise an old
     * authorized session would silently ignore a newly entered bot token.
     */
    private fun prepareStorage(): File {
        val identity = "${config.apiId.trim()}:${config.apiHash.trim()}:${config.botToken.trim()}"
        val root = if (sessionKey.isNullOrBlank()) {
            File(context.filesDir, "tdlib")
        } else {
            File(context.filesDir, "tdlib_sessions/${sanitizeSessionKey(sessionKey)}")
        }

        if (!sessionKey.isNullOrBlank()) {
            migrateLegacyStorage(root, identity)
        }
        root.mkdirs()

        val marker = File(root, ".identity")
        val oldIdentity = runCatching { marker.readText() }.getOrNull()
        if (oldIdentity != null && oldIdentity != identity) {
            // Same bot profile but the token/api credentials changed: the old TDLib
            // authorization is no longer valid and must not be reused.
            root.deleteRecursively()
            root.mkdirs()
        }
        runCatching { marker.writeText(identity) }
        return root
    }

    private fun migrateLegacyStorage(root: File, identity: String) {
        if (root.exists()) return
        val legacyRoot = File(context.filesDir, "tdlib")
        val legacyMarker = File(context.filesDir, "tdlib.identity")
        if (!legacyRoot.exists() || !legacyMarker.exists()) return
        val oldIdentity = runCatching { legacyMarker.readText() }.getOrNull()
        if (oldIdentity != identity) return

        root.parentFile?.mkdirs()
        val moved = runCatching { legacyRoot.renameTo(root) }.getOrDefault(false)
        if (!moved) {
            runCatching {
                legacyRoot.copyRecursively(root, overwrite = true)
                legacyRoot.deleteRecursively()
                legacyMarker.delete()
            }
        } else {
            runCatching { legacyMarker.delete() }
        }
    }

    private fun sanitizeSessionKey(value: String): String =
        value.replace(Regex("[^A-Za-z0-9._-]"), "_")

    private fun receiveLoop() {
        while (running.get()) {
            val raw = try {
                JsonClient.td_json_client_receive(clientPointer, 1.0)
            } catch (t: Throwable) {
                if (!stopped) {
                    lastError = t.message ?: "TDLib receive failed"
                    BotRuntime.log("TDLib receive error: ${t.message}")
                }
                break
            } ?: continue

            val json = runCatching { JSONObject(raw) }.getOrNull() ?: continue
            val extra = json.optString("@extra")
            if (extra.isNotEmpty()) {
                pending.remove(extra)?.complete(json)
                continue
            }
            handleUpdate(json)
        }
    }

    private fun handleUpdate(json: JSONObject) {
        if (config.botToken.isNotBlank() && BotApiInbox.isRelevant(json)) {
            BotApiInbox.offer(context, config.botToken.trim(), this, json)
        }
        when (json.optString("@type")) {
            "updateAuthorizationState" -> {
                val state = json.optJSONObject("authorization_state")?.optString("@type").orEmpty()
                handleAuthorizationState(state)
            }

            "updateNewMessage", "updateNewChannelMessage" -> {
                json.optJSONObject("message")?.let { liveQueue.trySend(it) }
            }

            "updateMessageSendSucceeded" -> {
                val oldId = json.optLong("old_message_id", 0L)
                val sent = json.optJSONObject("message")
                if (oldId != 0L) {
                    if (sent != null) completedMessageBodies[oldId] = sent
                    completedMessages.add(oldId)
                    messageWaiters.remove(oldId)?.complete(Unit)
                    failedMessages.remove(oldId)
                }
                // Bots don't receive updateNewMessage for their own outgoing
                // messages, so feed the completed message into the live stream.
                sent?.let { liveQueue.trySend(it) }
            }

            "updateMessageSendFailed" -> {
                val oldId = json.optLong("old_message_id", 0L)
                if (oldId != 0L) {
                    val error = json.optJSONObject("error")
                    val exception = TdException(
                        error?.optInt("code", -1) ?: -1,
                        error?.optString("message").orEmpty().ifBlank { "Message send failed" }
                    )
                    failedMessages[oldId] = exception
                    messageWaiters.remove(oldId)?.completeExceptionally(exception)
                }
            }

            "updateFile" -> {
                val file = json.optJSONObject("file") ?: return
                val id = file.optInt("id", 0)
                if (id == 0) return
                val local = file.optJSONObject("local")
                if (local != null && local.optBoolean("is_downloading_completed", false)) {
                    val path = local.optString("path")
                    if (path.isNotBlank()) BotRuntime.publishMediaPath("td:$id", path)
                }
                val remote = file.optJSONObject("remote")
                if (remote != null) {
                    val active = remote.optBoolean("is_uploading_active", false)
                    if (active) {
                        val total = file.optLong("size", 0L)
                            .takeIf { it > 0L }
                            ?: file.optLong("expected_size", 0L)
                        val uploaded = remote.optLong("uploaded_size", 0L)
                        if (total > 0L) uploadProgress[id] = uploaded to total
                    } else {
                        uploadProgress.remove(id)
                    }
                    publishUploadProgress()
                }
            }

            "error" -> {
                val code = json.optInt("code", -1)
                val message = json.optString("message").orEmpty().ifBlank { "TDLib error" }
                lastError = message
                BotRuntime.log("TDLib error $code: $message")
                if (!authorized && !ready.isCompleted) {
                    BotRuntime.setStatus(message)
                    if (code == 400 || code == 401 || code == 403 || code == 404) {
                        ready.complete(false)
                    }
                }
            }
        }
    }

    private fun handleAuthorizationState(state: String) {
        when (state) {
            "authorizationStateWaitTdlibParameters" -> sendTdlibParameters()
            "authorizationStateWaitPhoneNumber" -> {
                if (!tokenSent) {
                    tokenSent = true
                    sendProxyIfNeeded()
                    if (config.botToken.trim().isEmpty()) {
                        lastError = "Bot token is empty"
                        BotRuntime.log(lastError!!)
                    } else {
                        sendRaw(
                            JSONObject()
                                .put("@type", "checkAuthenticationBotToken")
                                .put("token", config.botToken.trim())
                        )
                    }
                }
            }

            "authorizationStateReady" -> {
                authorized = true
                ready.complete(true)
                BotRuntime.log("TDLib authorized as a bot")
            }

            "authorizationStateClosed" -> {
                authorized = false
                stopped = true
                ready.complete(false)
                closed.complete(Unit)
                running.set(false)
            }

            "authorizationStateClosing", "authorizationStateLoggingOut" -> Unit
            else -> {
                if (state.isNotBlank()) {
                    BotRuntime.log("TDLib auth state: $state")
                }
            }
        }
    }

    private fun sendTdlibParameters() {
        if (paramsSent) return
        paramsSent = true

        val database = File(storageRoot, "database").apply { mkdirs() }
        val files = File(storageRoot, "files").apply { mkdirs() }
        val apiId = config.apiIdNumber
        if (apiId == null) {
            lastError = "api_id is invalid"
            BotRuntime.log(lastError!!)
        }

        val request = JSONObject()
            .put("@type", "setTdlibParameters")
            .put("use_test_dc", false)
            .put("database_directory", database.absolutePath)
            .put("files_directory", files.absolutePath)
            .put("database_encryption_key", "")
            .put("use_file_database", true)
            .put("use_chat_info_database", true)
            .put("use_message_database", true)
            .put("use_secret_chats", false)
            .put("api_id", apiId ?: 0)
            .put("api_hash", config.apiHash.trim())
            .put("system_language_code", "en")
            .put("device_model", Build.MODEL ?: "Android")
            .put("system_version", "Android ${Build.VERSION.RELEASE}")
            .put("application_version", BuildConfig.VERSION_NAME)
        sendRaw(request)
    }

    private fun sendProxyIfNeeded() {
        if (proxySent) return
        proxySent = true
        if (config.proxyMode == ProxyMode.NONE) return

        val type = if (config.proxyMode == ProxyMode.SOCKS5) {
            JSONObject()
                .put("@type", "proxyTypeSocks5")
                .put("username", config.proxyUser)
                .put("password", config.proxyPassword)
        } else {
            JSONObject()
                .put("@type", "proxyTypeHttp")
                .put("username", config.proxyUser)
                .put("password", config.proxyPassword)
                .put("http_only", false)
        }
        val proxy = JSONObject()
            .put("@type", "proxy")
            .put("server", config.proxyHost)
            .put("port", config.proxyPortNumber)
            .put("type", type)
        sendRaw(
            JSONObject()
                .put("@type", "addProxy")
                .put("proxy", proxy)
                .put("enable", true)
                .put("comment", "")
        )
    }

    private fun sendRaw(json: JSONObject) {
        if (stopped) return
        try {
            JsonClient.td_json_client_send(clientPointer, json.toString())
        } catch (t: Throwable) {
            lastError = t.message ?: "TDLib send failed"
            BotRuntime.log("TDLib send error: ${t.message}")
        }
    }

    private suspend fun request(body: JSONObject, timeoutMillis: Long = 30_000L): JSONObject {
        if (stopped) throw TdException(-1, "TDLib is closed")
        val extra = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<JSONObject>()
        pending[extra] = deferred
        body.put("@extra", extra)
        sendRaw(body)

        val response = withTimeoutOrNull(timeoutMillis) { deferred.await() }
            ?: throw TdException(-1, "TDLib request timed out: ${body.optString("@type")}")
        pending.remove(extra)
        if (response.optString("@type") == "error") {
            throw TdException(
                response.optInt("code", -1),
                response.optString("message").orEmpty().ifBlank { "TDLib error" }
            )
        }
        return response
    }

    private suspend fun awaitMessage(messageId: Long) {
        if (messageId == 0L) return
        failedMessages[messageId]?.let { throw it }
        if (completedMessages.contains(messageId)) return

        val waiter = CompletableDeferred<Unit>()
        val previous = messageWaiters.putIfAbsent(messageId, waiter)
        if (previous == null) {
            try {
                if (completedMessages.contains(messageId)) {
                    waiter.complete(Unit)
                } else {
                    waiter.await()
                }
            } finally {
                messageWaiters.remove(messageId)
            }
        } else {
            previous.await()
        }
        failedMessages[messageId]?.let { throw it }
    }

    suspend fun resolveChat(raw: String): Long = resolveTarget(raw).id

    /**
     * Resolves a Bot API `message_thread_id` into a TDLib MessageTopic for [chatId]:
     * forum topics become messageTopicForum, everything else messageTopicThread.
     */
    suspend fun messageTopic(chatId: Long?, threadId: Long?): Any {
        if (chatId == null || threadId == null || threadId <= 0L) return JSONObject.NULL
        val target = try {
            resolveTarget(chatId.toString())
        } catch (_: Exception) {
            return JSONObject.NULL
        }
        return topicId(threadId, target.isForum)
    }

    /**
     * TDLib returns freshly forwarded/copied messages with a temporary local id; the final
     * server message arrives via updateMessageSendSucceeded. Blocks until then.
     */
    suspend fun awaitSentMessage(message: JSONObject): JSONObject {
        val tempId = message.optLong("id", 0L)
        if (tempId == 0L) return message
        awaitMessage(tempId)
        return completedMessageBodies.remove(tempId) ?: message
    }

    /**
     * Reads real Telegram history for the requested chat/thread.
     *
     * Forum topics use getForumTopicHistory; comment threads use
     * getMessageThreadHistory. Both have fallbacks so an older TDLib build can
     * still show whatever is available from getChatHistory.
     */
    suspend fun loadHistory(chatRaw: String, threadId: Long?, limit: Int = 60): LoadedHistory {
        val chat = resolveTarget(chatRaw)
        val raw = try {
            fetchMessages(chat, threadId, limit.coerceIn(1, 100))
        } catch (e: TdException) {
            BotRuntime.log("TDLib history unavailable: ${e.message}")
            return LoadedHistory(chat.id, emptyList(), restricted = true)
        }
        val messages = raw
            .sortedBy { it.optLong("id", 0L) }
            .map { toTelegramMessage(it) }
        return LoadedHistory(chat.id, messages)
    }

    private suspend fun fetchMessages(
        chat: ChatTarget,
        threadId: Long?,
        limit: Int
    ): List<JSONObject> {
        val requestBase = JSONObject()
            .put("chat_id", chat.id)
            .put("from_message_id", 0L)
            .put("offset", 0)
            .put("limit", limit)

        if (threadId != null && chat.isForum) {
            try {
                val result = request(
                    JSONObject(requestBase.toString())
                        .put("@type", "getForumTopicHistory")
                        .put("forum_topic_id", threadId),
                    30_000L
                )
                val messages = result.optJSONArray("messages").orEmptyObjects()
                if (messages.isNotEmpty()) {
                    BotRuntime.log("Loaded ${messages.size} forum topic messages (topic $threadId)")
                    return messages
                }
            } catch (e: TdException) {
                BotRuntime.log("getForumTopicHistory failed: ${e.message}")
            }
        }

        if (threadId != null) {
            try {
                val result = request(
                    JSONObject(requestBase.toString())
                        .put("@type", "getMessageThreadHistory")
                        .put("message_id", threadId),
                    30_000L
                )
                val messages = result.optJSONArray("messages").orEmptyObjects()
                if (messages.isNotEmpty()) {
                    BotRuntime.log("Loaded ${messages.size} message thread messages (thread $threadId)")
                    return messages
                }
            } catch (e: TdException) {
                BotRuntime.log("getMessageThreadHistory failed: ${e.message}")
            }
        }

        // Bot sessions cannot use getChatHistory/searchChatMessages, but try
        // both before falling back to an empty live-only stream. Some TDLib
        // builds expose search even when direct history is blocked.
        try {
            val search = JSONObject()
                .put("@type", "searchChatMessages")
                .put("chat_id", chat.id)
                .put("query", "")
                .put("from_message_id", 0L)
                .put("offset", 0)
                .put("limit", limit)
                .put("filter", JSONObject.NULL)
                .put("message_thread_id", threadId ?: 0L)
            val result = request(search, 30_000L)
            val messages = result.optJSONArray("messages").orEmptyObjects()
            if (messages.isNotEmpty()) {
                BotRuntime.log("Loaded ${messages.size} messages through searchChatMessages")
                return messages
            }
        } catch (e: TdException) {
            BotRuntime.log("searchChatMessages failed: ${e.message}")
        }

        try {
            val result = request(
                JSONObject(requestBase.toString())
                    .put("@type", "getChatHistory")
                    .put("only_local", true),
                30_000L
            )
            val messages = result.optJSONArray("messages").orEmptyObjects()
            if (messages.isNotEmpty()) {
                BotRuntime.log("Loaded ${messages.size} local-only chat history messages")
                return messages
            }
        } catch (e: TdException) {
            BotRuntime.log("Local-only getChatHistory failed: ${e.message}")
        }

        val result = request(
            JSONObject(requestBase.toString()).put("@type", "getChatHistory"),
            30_000L
        )
        val all = result.optJSONArray("messages").orEmptyObjects()
        val filtered = if (threadId != null) {
            all.filter { it.optLong("message_thread_id", 0L) == threadId }
        } else if (chat.isForum) {
            // The main thread of a forum is the General topic (topic id 1).
            all.filter {
                val thread = it.optLong("message_thread_id", 0L)
                thread == 0L || thread == 1L
            }
        } else {
            all
        }
        BotRuntime.log("Loaded ${filtered.size} chat history messages (chat ${chat.id})")
        return filtered
    }

    private fun JSONArray?.orEmptyObjects(): List<JSONObject> {
        if (this == null) return emptyList()
        val result = ArrayList<JSONObject>(length())
        for (index in 0 until length()) {
            optJSONObject(index)?.let(result::add)
        }
        return result
    }

    private suspend fun toTelegramMessage(message: JSONObject): TelegramMessage {
        val sender = resolveSender(message)
        return TelegramMessage.fromJson(
            message,
            sender.name,
            sender.username,
            sender.avatarFileId,
            sender.avatarPath
        )
    }

    /** Public wrapper so the service can cache an edited message with its sender intact. */
    suspend fun describeMessage(message: JSONObject): TelegramMessage = toTelegramMessage(message)

    /**
     * Ensures a TDLib file is on local disk. With [synchronous] = true TDLib blocks the
     * request until the download finishes and returns the File object with local.path.
     */
    suspend fun downloadFile(
        fileId: Int,
        synchronous: Boolean = true,
        timeoutMillis: Long = 600_000L
    ): JSONObject {
        val result = request(
            JSONObject()
                .put("@type", "downloadFile")
                .put("file_id", fileId)
                .put("priority", 32)
                .put("offset", 0)
                .put("limit", 0)
                .put("synchronous", synchronous),
            timeoutMillis
        )
        val local = result.optJSONObject("local")
        val path = local?.optString("path").orEmpty()
        if (local?.optBoolean("is_downloading_completed", false) == true && path.isNotBlank()) {
            BotRuntime.publishMediaPath("td:$fileId", path)
        }
        return result
    }

    /** Starts a best-effort background download for a sender avatar (small file). */
    private fun requestAvatarDownload(message: TelegramMessage) {
        if (!message.senderAvatarPath.isNullOrBlank()) return
        val fileId = message.senderAvatarFileKey
            ?.removePrefix("td:")
            ?.toIntOrNull()
            ?: return
        val key = "td:$fileId"
        if (BotRuntime.mediaPaths.value.containsKey(key)) return
        if (!avatarRequested.add(fileId)) return
        liveScope.launch {
            runCatching { downloadFile(fileId, synchronous = true, timeoutMillis = 30_000L) }
                .onFailure {
                    avatarRequested.remove(fileId)
                    BotRuntime.log("Avatar download failed ($fileId): ${it.message}")
                }
        }
    }

    /** Edits the text of an existing message in place (TDLib message id, not Bot API id). */
    suspend fun editMessageText(chatId: Long, messageId: Long, text: String): JSONObject {
        val formatted = JSONObject()
            .put("@type", "formattedText")
            .put("text", text)
            .put("entities", JSONArray())
        val content = JSONObject()
            .put("@type", "inputMessageText")
            .put("text", formatted)
            .put("link_preview_options", JSONObject.NULL)
            .put("clear_draft", false)
        return request(
            JSONObject()
                .put("@type", "editMessageText")
                .put("chat_id", chatId)
                .put("message_id", messageId)
                .put("reply_markup", JSONObject.NULL)
                .put("input_message_content", content),
            60_000L
        )
    }

    /** Deletes messages for everyone when [revoke] is true. */
    suspend fun deleteMessages(chatId: Long, messageIds: List<Long>, revoke: Boolean = true) {
        val ids = JSONArray()
        messageIds.forEach { ids.put(it) }
        request(
            JSONObject()
                .put("@type", "deleteMessages")
                .put("chat_id", chatId)
                .put("message_ids", ids)
                .put("revoke", revoke),
            60_000L
        )
    }

    private suspend fun resolveSender(message: JSONObject): SenderInfo {
        val signature = message.optString("author_signature").trim()
        if (signature.isNotEmpty()) return SenderInfo(signature, null)

        val sender = message.optJSONObject("sender_id") ?: return SenderInfo("", null)
        val type = sender.optString("@type")
        val id = when (type) {
            "messageSenderUser" -> sender.optLong("user_id", 0L)
            "messageSenderChat" -> sender.optLong("chat_id", 0L)
            else -> 0L
        }
        if (id == 0L) return SenderInfo("", null)
        val cacheKey = "$type:$id"
        senderInfo[cacheKey]?.let { return it }

        val info = when (type) {
            "messageSenderUser" -> fetchUserSenderInfo(id)
            "messageSenderChat" -> fetchChatSenderInfo(id)
            else -> SenderInfo("", null)
        }
        if (info.name.isNotBlank() || info.username != null) senderInfo[cacheKey] = info
        return info
    }

    private suspend fun fetchUserSenderInfo(id: Long): SenderInfo {
        val user = try {
            request(
                JSONObject()
                    .put("@type", "getUser")
                    .put("user_id", id),
                15_000L
            )
        } catch (_: TdException) {
            null
        }
        val first = user?.optString("first_name").orEmpty().trim()
        val last = user?.optString("last_name").orEmpty().trim()
        val username = user?.optJSONObject("usernames")
            ?.optJSONArray("active_usernames")
            ?.optString(0)
            .orEmpty()
            .trim()
            .trimStart('@')
            .ifBlank { null }
        val name = listOf(first, last).filter { it.isNotEmpty() }.joinToString(" ")
            .ifBlank { username.orEmpty() }
        val (avatarId, avatarPath) = avatarFromFile(
            user?.optJSONObject("profile_photo")?.optJSONObject("small")
        )
        return SenderInfo(name, username, avatarId, avatarPath)
    }

    private suspend fun fetchChatSenderInfo(id: Long): SenderInfo {
        val chat = try {
            request(
                JSONObject()
                    .put("@type", "getChat")
                    .put("chat_id", id),
                15_000L
            )
        } catch (_: TdException) {
            null
        }
        val username = chat?.optString("username").orEmpty().trim()
            .trimStart('@').ifBlank { null }
        val name = chat?.optString("title").orEmpty().trim()
            .ifBlank { username.orEmpty() }
        val (avatarId, avatarPath) = avatarFromFile(
            chat?.optJSONObject("photo")?.optJSONObject("small")
        )
        return SenderInfo(name, username, avatarId, avatarPath)
    }

    private fun avatarFromFile(file: JSONObject?): Pair<Int, String?> {
        if (file == null) return 0 to null
        val id = file.optInt("id", 0)
        if (id <= 0) return 0 to null
        val local = file.optJSONObject("local")
        val path = if (local?.optBoolean("is_downloading_completed", false) == true) {
            local.optString("path").takeIf { it.isNotBlank() }
        } else {
            null
        }
        return id to path
    }

    /** Returns the currently authorized bot's own profile (name, username and avatar). */
    suspend fun botProfile(): BotProfileInfo? {
        val me = runCatching {
            request(JSONObject().put("@type", "getMe"), 15_000L)
        }.getOrNull() ?: return null
        val id = me.optLong("id", 0L)
        val first = me.optString("first_name").trim()
        val last = me.optString("last_name").trim()
        val username = me.optJSONObject("usernames")
            ?.optJSONArray("active_usernames")
            ?.optString(0)
            .orEmpty()
            .trim()
            .trimStart('@')
            .ifBlank { me.optString("username").trim().trimStart('@') }
            .ifBlank { null }
        val name = listOf(first, last).filter { it.isNotEmpty() }.joinToString(" ")
            .ifBlank { username.orEmpty() }
        val (avatarId, avatarPath) = avatarFromFile(
            me.optJSONObject("profile_photo")?.optJSONObject("small")
        )
        val info = SenderInfo(name, username, avatarId, avatarPath)
        if (id != 0L && (name.isNotBlank() || username != null)) {
            senderInfo["messageSenderUser:$id"] = info
        }
        return BotProfileInfo(
            id = id,
            name = name,
            username = username,
            avatarFileKey = tdFileKey(avatarId),
            avatarPath = avatarPath,
            avatarFileId = avatarId
        )
    }

    /**
     * Resolves the real avatar of the selected chat or forum topic. For a topic the
     * topic icon takes precedence over the group photo, matching Telegram's own UI.
     */
    suspend fun conversationAvatar(chatRaw: String, threadId: Long?): ConversationAvatarInfo? {
        val chat = resolveTarget(chatRaw)
        val chatObject = runCatching {
            request(
                JSONObject()
                    .put("@type", "getChat")
                    .put("chat_id", chat.id),
                15_000L
            )
        }.getOrNull()
        val title = chatObject?.optString("title").orEmpty().trim()
        val (avatarId, avatarPath) = avatarFromFile(
            chatObject?.optJSONObject("photo")?.optJSONObject("small")
        )
        val isTopic = threadId != null && threadId > 0L && chat.isForum
        if (!isTopic) {
            return ConversationAvatarInfo(
                chatTitle = title,
                avatarFileKey = tdFileKey(avatarId),
                avatarPath = avatarPath,
                avatarFileId = avatarId,
                isTopic = false,
                topicTitle = null,
                topicIconColor = null,
                topicIconEmoji = null,
                topicAvatarFileKey = null,
                topicAvatarPath = null,
                topicAvatarFileId = 0
            )
        }

        val topic = fetchForumTopic(chat.id, threadId!!)
        val info = topic?.optJSONObject("info")
        val icon = info?.optJSONObject("icon")
        val topicTitle = info?.optString("name").orEmpty().trim().ifBlank { null }
        val topicColor = icon?.optInt("color", 0)?.takeIf { it != 0 }
        val customEmojiId = icon?.optLong("custom_emoji_id", 0L) ?: 0L
        var emoji: String? = null
        var topicFileId = 0
        var topicPath: String? = null
        if (customEmojiId != 0L) {
            val sticker = runCatching {
                request(
                    JSONObject()
                        .put("@type", "getCustomEmojiStickers")
                        .put("custom_emoji_ids", JSONArray().put(customEmojiId)),
                    15_000L
                )
            }.getOrNull()
                ?.optJSONArray("stickers")
                ?.optJSONObject(0)
            if (sticker != null) {
                emoji = sticker.optString("emoji").trim().ifBlank { null }
                val fromThumb = avatarFromFile(
                    sticker.optJSONObject("thumbnail")?.optJSONObject("file")
                )
                if (fromThumb.first > 0) {
                    topicFileId = fromThumb.first
                    topicPath = fromThumb.second
                } else if (!sticker.optBoolean("is_animated", false) &&
                    !sticker.optBoolean("is_video", false)
                ) {
                    val fromSticker = avatarFromFile(sticker.optJSONObject("sticker"))
                    topicFileId = fromSticker.first
                    topicPath = fromSticker.second
                }
            }
        }
        return ConversationAvatarInfo(
            chatTitle = title,
            avatarFileKey = tdFileKey(avatarId),
            avatarPath = avatarPath,
            avatarFileId = avatarId,
            isTopic = true,
            topicTitle = topicTitle,
            topicIconColor = topicColor,
            topicIconEmoji = emoji,
            topicAvatarFileKey = tdFileKey(topicFileId),
            topicAvatarPath = topicPath,
            topicAvatarFileId = topicFileId
        )
    }

    private suspend fun fetchForumTopic(chatId: Long, topicId: Long): JSONObject? {
        val direct = runCatching {
            request(
                JSONObject()
                    .put("@type", "getForumTopic")
                    .put("chat_id", chatId)
                    .put("forum_topic_id", topicId.toInt()),
                15_000L
            )
        }.onFailure {
            BotRuntime.log("getForumTopic failed: ${it.message}")
        }.getOrNull()
        if (direct?.optJSONObject("info") != null) return direct

        val byIds = runCatching {
            request(
                JSONObject()
                    .put("@type", "getForumTopicsByID")
                    .put("chat_id", chatId)
                    .put("forum_topic_ids", JSONArray().put(topicId.toInt())),
                15_000L
            )
        }.onFailure {
            BotRuntime.log("getForumTopicsByID failed: ${it.message}")
        }.getOrNull()
        return byIds?.optJSONArray("topics")?.optJSONObject(0)
    }

    /**
     * Fetches a message from TDLib's local database. Used to re-resolve current
     * file ids after a TDLib restart, because persisted `td:` ids can become stale.
     */
    suspend fun getMessage(chatId: Long, messageId: Long): JSONObject? {
        return runCatching {
            request(
                JSONObject()
                    .put("@type", "getMessage")
                    .put("chat_id", chatId)
                    .put("message_id", messageId),
                15_000L
            )
        }.getOrElse {
            BotRuntime.log("TDLib getMessage failed: ${it.message}")
            null
        }?.takeIf { it.optLong("id", 0L) != 0L }
    }

    /** Returns the sender's avatar file key/path for a user id (cached across calls). */
    suspend fun senderAvatar(userId: Long): SenderAvatar? {
        val key = "messageSenderUser:$userId"
        val info = senderInfo[key] ?: fetchUserSenderInfo(userId).also { fetched ->
            if (fetched.name.isNotBlank() || fetched.username != null) senderInfo[key] = fetched
        }
        if (info.avatarFileId <= 0) return null
        return SenderAvatar(tdFileKey(info.avatarFileId), info.avatarPath, info.avatarFileId)
    }

    /** Returns TDLib's local path for a file when it is already cached on disk. */
    suspend fun cachedFilePath(fileId: Int): String? {
        val file = runCatching {
            request(
                JSONObject()
                    .put("@type", "getFile")
                    .put("file_id", fileId),
                10_000L
            )
        }.getOrNull() ?: return null
        return avatarFromFile(file).second?.takeIf { File(it).isFile }
    }

    private fun tdFileKey(fileId: Int): String? = if (fileId > 0) "td:$fileId" else null

    data class SenderAvatar(val fileKey: String?, val path: String?, val fileId: Int)

    data class BotProfileInfo(
        val id: Long,
        val name: String,
        val username: String?,
        val avatarFileKey: String?,
        val avatarPath: String?,
        val avatarFileId: Int
    )

    data class ConversationAvatarInfo(
        val chatTitle: String,
        val avatarFileKey: String?,
        val avatarPath: String?,
        val avatarFileId: Int,
        val isTopic: Boolean,
        val topicTitle: String?,
        val topicIconColor: Int?,
        val topicIconEmoji: String?,
        val topicAvatarFileKey: String?,
        val topicAvatarPath: String?,
        val topicAvatarFileId: Int
    )

    private data class SenderInfo(
        val name: String,
        val username: String?,
        val avatarFileId: Int = 0,
        val avatarPath: String? = null
    )

    private suspend fun resolveTarget(raw: String): ChatTarget {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) throw TdException(-1, "Chat ID is empty")

        // Bot API 和 TDLib 的超级群/频道 ID 都是 -100... 形式，但 TDLib 不会像
        // 官方 Bot API 那样自动把任意数字 ID 解析成 chat。机器人账号调用 getChat
        // 会走网络，先把目标 chat 载入本地数据库，否则 sendMessage 会直接返回
        // CHAT_NOT_FOUND。
        trimmed.toLongOrNull()?.let { numeric ->
            chatCache["id:$numeric"]?.let { return it }
            val chat = try {
                request(
                    JSONObject()
                        .put("@type", "getChat")
                        .put("chat_id", numeric),
                    30_000L
                )
            } catch (e: TdException) {
                if (e.code == 400 || e.message?.contains("Chat not found", ignoreCase = true) == true) {
                    throw TdException(
                        400,
                        "目标会话不可见（$numeric）。请确认 bot 已加入该群/频道并拥有发言权限；" +
                            "公开群/频道可把 Chat ID 改成 @username 再试"
                    )
                }
                throw e
            }
            val id = chat.optLong("id", 0L).takeIf { it != 0L } ?: numeric
            val target = ChatTarget(id, isForumChat(chat))
            chatCache["id:$numeric"] = target
            return target
        }

        val username = trimmed.removePrefix("@").removePrefix("https://t.me/").trim('/')
        if (username.isEmpty()) throw TdException(-1, "Chat ID is invalid")
        chatCache[username]?.let { return it }
        val chat = request(
            JSONObject()
                .put("@type", "searchPublicChat")
                .put("username", username),
            30_000L
        )
        val id = chat.optLong("id", 0L)
        if (id == 0L) throw TdException(-1, "Chat @$username was not found")
        val target = ChatTarget(id, isForumChat(chat))
        chatCache[username] = target
        return target
    }

    /**
     * TDLib 的 messageTopicThread 只用于频道/超级群的“评论串”，
     * 论坛话题必须使用 messageTopicForum + forum_topic_id。否则 TDLib 会把
     * 话题 ID 当成 message id，报 Invalid message thread identifier specified。
     */
    private suspend fun isForumChat(chat: JSONObject): Boolean {
        val type = chat.optJSONObject("type") ?: return false
        if (type.optString("@type") != "chatTypeSupergroup") return false
        val supergroupId = type.optLong("supergroup_id", 0L)
        if (supergroupId == 0L) return false
        return try {
            val supergroup = request(
                JSONObject()
                    .put("@type", "getSupergroup")
                    .put("supergroup_id", supergroupId),
                30_000L
            )
            supergroup.optBoolean("is_forum", false)
        } catch (_: TdException) {
            false
        }
    }

    suspend fun parseFormattedText(text: String, parseMode: String): JSONObject {
        val mode = when (parseMode.trim().uppercase()) {
            "HTML" -> JSONObject().put("@type", "textParseModeHTML")
            // Legacy "Markdown" and "MarkdownV2" are different grammars in Telegram.
            "MARKDOWN" -> JSONObject()
                .put("@type", "textParseModeMarkdown")
                .put("version", 1)
            "MARKDOWNV2", "MD" -> JSONObject()
                .put("@type", "textParseModeMarkdown")
                .put("version", 2)
            else -> null
        }
        if (mode == null) {
            return JSONObject()
                .put("@type", "formattedText")
                .put("text", text)
                .put("entities", JSONArray())
        }
        if (parseMode.isNotBlank() && parseMode.trim().uppercase() !in KNOWN_PARSE_MODES) {
            throw TdException(400, "Bad Request: unsupported parse_mode")
        }
        return try {
            request(
                JSONObject()
                    .put("@type", "parseTextEntities")
                    .put("text", text)
                    .put("parse_mode", mode),
                30_000L
            )
        } catch (e: TdException) {
            val detail = e.message.orEmpty()
            throw TdException(
                e.code,
                "Bad Request: can't parse entities: " + detail.substringAfter("Can't parse", detail)
            )
        }
    }

    private fun replyObject(replyToMessageId: Long?): Any {
        return if (replyToMessageId != null && replyToMessageId > 0L) {
            JSONObject()
                .put("@type", "inputMessageReplyToMessage")
                // Bot API message ids are server ids; TDLib packs local bits below bit 20.
                .put("message_id", replyToMessageId shl 20)
                .put("quote", JSONObject.NULL)
                .put("checklist_task_id", 0)
                .put("poll_option_id", "")
        } else {
            JSONObject.NULL
        }
    }

    suspend fun sendMessage(
        chatId: String,
        threadId: Long?,
        content: JSONObject,
        disableNotification: Boolean,
        protectContent: Boolean,
        replyToMessageId: Long? = null,
        replyMarkup: JSONObject? = null
    ): JSONObject {
        val target = resolveTarget(chatId)
        val request = JSONObject()
            .put("@type", "sendMessage")
            .put("chat_id", target.id)
            .put("topic_id", topicId(threadId, target.isForum))
            .put("reply_to", replyObject(replyToMessageId))
            .put("options", sendOptions(disableNotification, protectContent))
            .put("reply_markup", replyMarkup ?: JSONObject.NULL)
            .put("input_message_content", content)
        val result = request(request, 600_000L)
        val messageId = result.optLong("id", 0L)
        awaitMessage(messageId)
        // TDLib's sendMessage returns the local (yet-unsent) message with a temporary
        // id; updateMessageSendSucceeded carries the final server message.
        val finalMessage = completedMessageBodies.remove(messageId) ?: result
        BotRuntime.log(
            "TDLib sendMessage chat=${target.id} forum=${target.isForum} " +
                "requestedTopic=${threadId ?: 0} id=${finalMessage.optLong("id", 0L)} " +
                "resultTopic=${topicSummary(finalMessage)}"
        )
        return finalMessage
    }

    suspend fun sendAlbum(
        chatId: String,
        threadId: Long?,
        contents: List<JSONObject>,
        disableNotification: Boolean,
        protectContent: Boolean,
        replyToMessageId: Long? = null
    ): JSONArray {
        require(contents.size in 2..10) { "A media group must contain 2 to 10 items" }
        val target = resolveTarget(chatId)
        val array = JSONArray()
        contents.forEach { array.put(it) }
        val request = JSONObject()
            .put("@type", "sendMessageAlbum")
            .put("chat_id", target.id)
            .put("topic_id", topicId(threadId, target.isForum))
            .put("reply_to", replyObject(replyToMessageId))
            .put("options", sendOptions(disableNotification, protectContent))
            .put("input_message_contents", array)
        val result = request(request, 600_000L)
        val resultMessages = result.optJSONArray("messages") ?: JSONArray()
        val messages = JSONArray()
        for (index in 0 until resultMessages.length()) {
            val message = resultMessages.optJSONObject(index) ?: continue
            val oldId = message.optLong("id", 0L)
            awaitMessage(oldId)
            messages.put(completedMessageBodies.remove(oldId) ?: message)
        }
        BotRuntime.log(
            "TDLib sendAlbum chat=${target.id} forum=${target.isForum} " +
                "requestedTopic=${threadId ?: 0} items=${contents.size} returned=${messages.length()} " +
                "resultTopics=${(0 until messages.length()).joinToString(",") { index ->
                    messages.optJSONObject(index)?.let { topicSummary(it) } ?: "?"
                }}"
        )
        return messages
    }

    suspend fun getMe(): JSONObject = request(JSONObject().put("@type", "getMe"), 30_000L)

    /** Returns the user ids of chat administrators; cached per chat for badge rendering. */
    suspend fun chatAdminUserIds(chatId: Long, force: Boolean = false): Set<Long> {
        if (chatId == 0L) return emptySet()
        if (!force) adminCache[chatId]?.let { return it }
        return try {
            val result = request(
                JSONObject()
                    .put("@type", "getChatAdministrators")
                    .put("chat_id", chatId),
                15_000L
            )
            val admins = result.optJSONArray("administrators")
            val ids = mutableSetOf<Long>()
            if (admins != null) {
                for (index in 0 until admins.length()) {
                    val item = admins.optJSONObject(index) ?: continue
                    val userId = item.optLong("user_id", 0L)
                    if (userId != 0L) ids.add(userId)
                }
            }
            adminCache[chatId] = ids
            ids
        } catch (e: Exception) {
            BotRuntime.log("getChatAdministrators failed: ${e.message}")
            emptySet()
        }
    }

    /**
     * Sends an arbitrary TDLib request. The Bot API layer uses this for everything that
     * the send-oriented helpers above do not cover (`getChat`, `getUser`, `getMessage`,
     * `editMessageText`, `deleteMessages`, ...).
     */
    suspend fun call(
        type: String,
        params: JSONObject = JSONObject(),
        timeoutMillis: Long = 30_000L
    ): JSONObject = request(JSONObject(params.toString()).put("@type", type), timeoutMillis)

    private fun topicId(threadId: Long?, isForum: Boolean): Any {
        if (threadId == null || threadId <= 0L) return JSONObject.NULL
        return if (isForum) {
            JSONObject()
                .put("@type", "messageTopicForum")
                .put("forum_topic_id", threadId.toInt())
        } else {
            JSONObject()
                .put("@type", "messageTopicThread")
                .put("message_thread_id", threadId)
        }
    }

    private fun topicSummary(message: JSONObject): String {
        val topic = message.optJSONObject("topic_id") ?: return "none"
        val type = topic.optString("@type")
        val value = if (type == "messageTopicForum") {
            topic.optLong("forum_topic_id", 0L)
        } else {
            topic.optLong("message_thread_id", 0L)
        }
        return "$type:$value"
    }

    private fun sendOptions(disableNotification: Boolean, protectContent: Boolean): JSONObject {
        return JSONObject()
            .put("@type", "messageSendOptions")
            .put("suggested_post_info", JSONObject.NULL)
            .put("disable_notification", disableNotification)
            .put("from_background", false)
            .put("protect_content", protectContent)
            .put("allow_paid_broadcast", false)
            .put("paid_message_star_count", 0)
            .put("update_order_of_installed_sticker_sets", false)
            .put("scheduling_state", JSONObject.NULL)
            .put("effect_id", 0)
            .put("sending_id", 0)
            .put("only_preview", false)
    }

    private fun publishUploadProgress() {
        val active = uploadProgress.values
        if (active.isEmpty()) {
            BotRuntime.progress.value = null
            onUploadProgress(null)
            return
        }
        val total = active.sumOf { it.second }
        val uploaded = active.sumOf { it.first }
        val value = if (total > 0L) {
            (uploaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }
        BotRuntime.progress.value = value
        onUploadProgress(value)
    }

    suspend fun close() {
        if (!destroyed.compareAndSet(false, true)) return
        if (!stopped) {
            try {
                JsonClient.td_json_client_send(clientPointer, "{\"@type\":\"close\"}")
            } catch (_: Exception) {
            }
            stopped = true
            withTimeoutOrNull(5_000L) { closed.await() }
        }
        running.set(false)
        runCatching { receiveThread.join(2_000L) }
        liveQueue.close()
        liveScope.cancel()
        pending.values.forEach {
            it.completeExceptionally(TdException(-1, "TDLib closed"))
        }
        pending.clear()
        messageWaiters.values.forEach {
            it.completeExceptionally(TdException(-1, "TDLib closed"))
        }
        messageWaiters.clear()
        runCatching { JsonClient.td_json_client_destroy(clientPointer) }
    }

    companion object {
        val KNOWN_PARSE_MODES = setOf("HTML", "MARKDOWN", "MARKDOWNV2", "MD")
    }
}
