package com.muort.localbotapi.service

import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import androidx.core.app.NotificationManagerCompat
import com.muort.localbotapi.R
import com.muort.localbotapi.config.ActiveSelection
import com.muort.localbotapi.config.AppConfigV2
import com.muort.localbotapi.config.BotConfig
import com.muort.localbotapi.config.ConfigStore
import com.muort.localbotapi.config.ResolvedTarget
import com.muort.localbotapi.core.BotRuntime
import com.muort.localbotapi.core.NotificationHelper
import com.muort.localbotapi.data.ChatHistorySnapshot
import com.muort.localbotapi.data.ChatJournal
import com.muort.localbotapi.data.MessageStore
import com.muort.localbotapi.data.TelegramMessage
import com.muort.localbotapi.net.BotApiHistory
import com.muort.localbotapi.net.TdClient
import com.muort.localbotapi.server.LocalBotServer
import com.muort.localbotapi.work.ManualSender
import com.muort.localbotapi.work.WorkDir
import com.muort.localbotapi.work.WorkDirSender
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class BotService : Service() {

    companion object {
        const val ACTION_START = "com.muort.localbotapi.action.START"
        const val ACTION_STOP = "com.muort.localbotapi.action.STOP"
        const val ACTION_SEND = "com.muort.localbotapi.action.SEND"
        const val ACTION_RESTART = "com.muort.localbotapi.action.RESTART"
        const val ACTION_SELECT_TARGET = "com.muort.localbotapi.action.SELECT_TARGET"
        const val ACTION_LOAD_HISTORY = "com.muort.localbotapi.action.LOAD_HISTORY"
        const val ACTION_CLEAR_HISTORY = "com.muort.localbotapi.action.CLEAR_HISTORY"
        const val ACTION_HIDE_MESSAGES = "com.muort.localbotapi.action.HIDE_MESSAGES"
        const val ACTION_EDIT_MESSAGE = "com.muort.localbotapi.action.EDIT_MESSAGE"
        const val ACTION_DELETE_MESSAGE = "com.muort.localbotapi.action.DELETE_MESSAGE"
        const val ACTION_DOWNLOAD_MEDIA = "com.muort.localbotapi.action.DOWNLOAD_MEDIA"
        const val ACTION_LOAD_MEDIA = "com.muort.localbotapi.action.LOAD_MEDIA"
        const val ACTION_PRESS_CALLBACK = "com.muort.localbotapi.action.PRESS_CALLBACK"

        const val EXTRA_CREDENTIAL_ID = "credential_id"
        const val EXTRA_BOT_ID = "bot_id"
        const val EXTRA_CHAT_ID = "chat_id"
        const val EXTRA_THREAD_ID = "thread_id"
        const val EXTRA_MESSAGE_IDS = "message_ids"
        const val EXTRA_SEND_REQUEST = "send_request"
        const val EXTRA_NUMERIC_CHAT_ID = "numeric_chat_id"
        const val EXTRA_MESSAGE_ID = "message_id"
        const val EXTRA_MESSAGE_TEXT = "message_text"
        const val EXTRA_FILE_KEY = "file_key"
        const val EXTRA_FILE_NAME = "file_name"
        const val EXTRA_MIME_TYPE = "mime_type"
        const val EXTRA_MATCH_KEY = "match_key"
        const val EXTRA_CALLBACK_DATA = "callback_data"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val serviceMutex = Mutex()
    private val sendMutex = Mutex()

    @Volatile
    private var server: LocalBotServer? = null

    @Volatile
    private var tdClient: TdClient? = null

    @Volatile
    private var tdKey: String? = null

    @Volatile
    private var lastProgressPercent: Int = -1

    private lateinit var store: ConfigStore
    private lateinit var messageStore: MessageStore

    override fun onCreate() {
        super.onCreate()
        store = ConfigStore(this)
        messageStore = MessageStore(this)
        scope.launch {
            BotRuntime.liveMessages.collect { live ->
                messageStore.append(live.sessionKey, live.message)
            }
        }
        BotRuntime.serviceActive.value = true
        BotRuntime.serviceState.value = BotRuntime.ServiceState.CONNECTING
        ensureForeground(
            getString(R.string.notification_title_server),
            getString(R.string.notification_text_idle)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action ?: ACTION_START) {
            ACTION_STOP -> {
                scope.launch {
                    serviceMutex.withLock { stopInternal() }
                    BotRuntime.serviceActive.value = false
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return START_NOT_STICKY
            }

            ACTION_LOAD_HISTORY -> {
                ensureForeground(
                    getString(R.string.notification_title_server),
                    getString(R.string.notification_text_idle)
                )
                scope.launch { loadHistoryInternal(intent) }
                return START_NOT_STICKY
            }

            ACTION_CLEAR_HISTORY -> {
                ensureForeground(
                    getString(R.string.notification_title_server),
                    getString(R.string.notification_text_idle)
                )
                scope.launch { clearHistoryInternal(intent) }
                return START_NOT_STICKY
            }

            ACTION_HIDE_MESSAGES -> {
                ensureForeground(
                    getString(R.string.notification_title_server),
                    getString(R.string.notification_text_idle)
                )
                scope.launch { hideMessagesInternal(intent) }
                return START_NOT_STICKY
            }

            ACTION_EDIT_MESSAGE -> {
                ensureForeground(
                    getString(R.string.notification_title_server),
                    getString(R.string.notification_text_idle)
                )
                scope.launch { editMessageInternal(intent) }
                return START_NOT_STICKY
            }

            ACTION_DELETE_MESSAGE -> {
                ensureForeground(
                    getString(R.string.notification_title_server),
                    getString(R.string.notification_text_idle)
                )
                scope.launch { deleteMessageInternal(intent) }
                return START_NOT_STICKY
            }

            ACTION_DOWNLOAD_MEDIA -> {
                ensureForeground(
                    getString(R.string.notification_title_server),
                    getString(R.string.notification_text_idle)
                )
                scope.launch { downloadMediaInternal(intent) }
                return START_NOT_STICKY
            }

            ACTION_LOAD_MEDIA -> {
                ensureForeground(
                    getString(R.string.notification_title_server),
                    getString(R.string.notification_text_idle)
                )
                scope.launch { loadMediaInternal(intent) }
                return START_NOT_STICKY
            }

            ACTION_PRESS_CALLBACK -> {
                ensureForeground(
                    getString(R.string.notification_title_server),
                    getString(R.string.notification_text_idle)
                )
                scope.launch { pressCallbackInternal(intent) }
                return START_NOT_STICKY
            }

            ACTION_SEND -> {
                ensureForeground(
                    getString(R.string.notification_title_sending),
                    getString(R.string.notification_text_scanning)
                )
                val requestJson = intent?.getStringExtra(EXTRA_SEND_REQUEST)
                scope.launch {
                    if (!requestJson.isNullOrBlank()) {
                        performManualSend(requestJson)
                    } else {
                        var activeClient: TdClient? = null
                        serviceMutex.withLock {
                            val app = store.loadApp()
                            val target = app.resolveTarget()
                            activeClient = if (target != null) {
                                ensureTdClientInternal(
                                    app.toRuntimeConfig(target),
                                    target.sessionKey
                                )
                            } else {
                                null
                            }
                        }
                        if (activeClient != null) {
                            performSend(activeClient!!)
                        }
                    }
                    if (server == null) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }

            ACTION_SELECT_TARGET -> {
                scope.launch {
                    serviceMutex.withLock {
                        sendMutex.withLock {
                            selectTargetInternal(intent)
                        }
                    }
                }
                return START_NOT_STICKY
            }

            ACTION_RESTART -> {
                ensureForeground(
                    getString(R.string.notification_title_server),
                    getString(R.string.notification_text_connecting)
                )
                scope.launch {
                    serviceMutex.withLock {
                        stopInternal()
                        startServerInternal()
                    }
                }
            }

            else -> {
                ensureForeground(
                    getString(R.string.notification_title_server),
                    getString(R.string.notification_text_connecting)
                )
                scope.launch {
                    serviceMutex.withLock { startServerInternal() }
                }
            }
        }
        return if (intent?.action == ACTION_STOP || intent?.action == ACTION_SEND) {
            START_NOT_STICKY
        } else {
            START_STICKY
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        runBlocking {
            withTimeoutOrNull(3_000L) {
                serviceMutex.withLock { stopInternal() }
            }
        }
        BotRuntime.serviceActive.value = false
        BotRuntime.serviceState.value = BotRuntime.ServiceState.STOPPED
        BotRuntime.activeTarget.value = null
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun startServerInternal() {
        val app = store.loadApp()
        val target = app.resolveTarget()
        if (target == null) {
            failService(getString(R.string.error_no_target))
            return
        }
        val config = app.toRuntimeConfig(target)
        val validationError = validate(config)
        if (validationError != null) {
            failService(validationError)
            return
        }

        val client = ensureTdClientInternal(config, target.sessionKey)
        if (client == null) {
            failService(tdClient?.lastError() ?: getString(R.string.error_tdlib_start))
            return
        }
        BotRuntime.activeTarget.value = target
        scope.launch { refreshBotProfile(client, target) }
        scope.launch { refreshConversationProfile(client, target) }

        if (server != null && tdClient?.isReady == true && tdKey == target.sessionKey) {
            BotRuntime.serviceState.value = BotRuntime.ServiceState.RUNNING
            updateNotification(
                getString(R.string.notification_title_server),
                getString(R.string.notification_text_running, config.portNumber)
            )
            return
        }

        BotRuntime.serviceState.value = BotRuntime.ServiceState.RUNNING
        BotRuntime.setStatus(getString(R.string.status_connecting))
        updateNotification(
            getString(R.string.notification_title_server),
            getString(R.string.notification_text_connecting)
        )

        val host = if (config.bindLan) "0.0.0.0" else "127.0.0.1"
        val port = config.portNumber
        try {
            val newServer = LocalBotServer(
                hostname = host,
                port = port,
                context = this,
                configProvider = { store.load() },
                appConfigProvider = { store.loadApp() },
                workDirProvider = { WorkDir(this, store.load()) },
                tdProvider = { tdClient },
                sendWorkingDir = { sendNowBlocking() }
            )
            newServer.start(10000, false)
            newServer.startWorker()
            server = newServer
            BotRuntime.serverRunning.value = true
            BotRuntime.serviceState.value = BotRuntime.ServiceState.RUNNING
            BotRuntime.setStatus(getString(R.string.status_listening, host, port))
            BotRuntime.log("Local Bot API listening on http://$host:$port (TDLib MTProto, 2 GB mode)")
            updateNotification(
                getString(R.string.notification_title_server),
                getString(R.string.notification_text_running, port)
            )
        } catch (e: Exception) {
            server = null
            failService(e.message ?: "Failed to start the local HTTP server")
        }
    }

    private suspend fun selectTargetInternal(intent: Intent?) {
        val selection = ActiveSelection(
            credentialId = intent?.getStringExtra(EXTRA_CREDENTIAL_ID)?.takeIf { it.isNotBlank() },
            botId = intent?.getStringExtra(EXTRA_BOT_ID)?.takeIf { it.isNotBlank() },
            chatId = intent?.getStringExtra(EXTRA_CHAT_ID)?.takeIf { it.isNotBlank() },
            threadId = intent?.getStringExtra(EXTRA_THREAD_ID)?.takeIf { it.isNotBlank() }
        )
        if (!selection.isComplete) {
            BotRuntime.setStatus(getString(R.string.error_no_target))
            return
        }

        val app = store.loadApp()
        val nextApp = app.withSelection(selection)
        val target = nextApp.resolveTarget()
        if (target == null) {
            BotRuntime.setStatus(getString(R.string.error_no_target))
            return
        }

        if (!BotRuntime.serviceActive.value) {
            store.saveApp(nextApp)
            BotRuntime.activeTarget.value = target
            BotRuntime.setStatus(getString(R.string.status_connected))
            return
        }

        if (tdClient?.isReady == true && tdKey == target.sessionKey) {
            store.saveApp(nextApp)
            BotRuntime.activeTarget.value = target
            tdClient?.let { readyClient ->
                scope.launch { refreshConversationProfile(readyClient, target) }
            }
            BotRuntime.serviceState.value = BotRuntime.ServiceState.RUNNING
            BotRuntime.setStatus(getString(R.string.status_connected))
            return
        }

        val config = nextApp.toRuntimeConfig(target)
        val error = validate(config)
        if (error != null) {
            BotRuntime.serviceState.value = BotRuntime.ServiceState.ERROR
            BotRuntime.setStatus(error)
            return
        }

        BotRuntime.serviceState.value = BotRuntime.ServiceState.CONNECTING
        BotRuntime.setStatus(getString(R.string.status_switching, target.bot.label.ifBlank { target.bot.username ?: "Bot" }))
        updateNotification(
            getString(R.string.notification_title_server),
            getString(R.string.notification_text_connecting)
        )

        val newClient = createTdClientInternal(config, target.sessionKey)
        if (newClient == null) {
            val reason = tdClient?.lastError() ?: getString(R.string.error_tdlib_start)
            BotRuntime.log("Target switch failed: $reason")
            val previous = BotRuntime.activeTarget.value
            if (previous != null) {
                store.saveApp(store.loadApp().withSelection(previous.selection()))
                BotRuntime.activeTarget.value = previous
            }
            BotRuntime.serviceState.value = if (tdClient?.isReady == true) {
                BotRuntime.ServiceState.RUNNING
            } else {
                BotRuntime.ServiceState.ERROR
            }
            BotRuntime.setStatus(getString(R.string.status_switch_failed, reason))
            return
        }

        runCatching { tdClient?.close() }
        tdClient = newClient
        tdKey = target.sessionKey
        store.saveApp(nextApp)
        BotRuntime.activeTarget.value = target
        scope.launch { refreshBotProfile(newClient, target) }
        scope.launch { refreshConversationProfile(newClient, target) }
        BotRuntime.serviceState.value = BotRuntime.ServiceState.RUNNING
        BotRuntime.setStatus(getString(R.string.status_connected))
        updateNotification(
            getString(R.string.notification_title_server),
            getString(R.string.notification_text_running, config.portNumber)
        )
        BotRuntime.log("Active target switched to ${target.credential.label} / ${target.bot.label} / ${target.chat.label} / ${target.thread.label}")
    }

    /** Fetches the active bot's display name and avatar so the header and bubbles can render it. */
    private suspend fun refreshBotProfile(client: TdClient, target: ResolvedTarget) {
        val fallbackName = target.bot.label.ifBlank { target.bot.username.orEmpty() }
        val fallback = BotRuntime.BotProfile(
            name = fallbackName,
            username = target.bot.username
        )
        val info = runCatching { client.botProfile() }.getOrNull()
        if (info == null) {
            val current = BotRuntime.botProfile.value
            if (current.name.isBlank() && current.username == null) {
                BotRuntime.botProfile.value = fallback
            }
            return
        }
        var path = info.avatarPath
        if (info.avatarFileId > 0 && path.isNullOrBlank()) {
            runCatching {
                client.downloadFile(info.avatarFileId, synchronous = true, timeoutMillis = 30_000L)
            }
            path = info.avatarFileKey?.let { BotRuntime.mediaPaths.value[it] }
                ?: runCatching { client.cachedFilePath(info.avatarFileId) }.getOrNull()
        }
        BotRuntime.botProfile.value = BotRuntime.BotProfile(
            id = info.id,
            name = info.name.ifBlank { fallbackName },
            username = info.username ?: target.bot.username,
            avatarFileKey = info.avatarFileKey,
            avatarPath = path ?: info.avatarPath
        )
    }

    /** Fetches the real photo/icon of the selected chat or forum topic for the header. */
    private suspend fun refreshConversationProfile(client: TdClient, target: ResolvedTarget) {
        val targetKey = target.uiKey
        if (BotRuntime.activeTarget.value?.uiKey != targetKey) return
        val fallbackChatTitle = target.chat.label
            .ifBlank { target.chat.username.orEmpty() }
            .ifBlank {
                target.chat.chatId
                    .removePrefix("-100")
                    .removePrefix("-")
                    .ifBlank { target.chat.chatId }
            }
        val isTopicFallback = target.chat.isForum && target.thread.threadId != null
        val fallbackTopicTitle = if (isTopicFallback) {
            target.thread.label.ifBlank { target.thread.threadId?.toString().orEmpty() }
        } else {
            null
        }
        fun publish(profile: BotRuntime.ConversationProfile) {
            if (BotRuntime.activeTarget.value?.uiKey == targetKey) {
                BotRuntime.conversationProfile.value = profile
            }
        }
        publish(
            BotRuntime.ConversationProfile(
                targetKey = targetKey,
                chatTitle = fallbackChatTitle,
                isTopic = isTopicFallback,
                topicTitle = fallbackTopicTitle
            )
        )
        val info = runCatching {
            client.conversationAvatar(target.chat.chatId, target.thread.threadId)
        }.onFailure {
            BotRuntime.log("Conversation avatar lookup failed: ${it.message}")
        }.getOrNull() ?: return
        val withInfo = BotRuntime.ConversationProfile(
            targetKey = targetKey,
            chatTitle = info.chatTitle.ifBlank { fallbackChatTitle },
            avatarFileKey = info.avatarFileKey,
            avatarPath = info.avatarPath,
            isTopic = info.isTopic,
            topicTitle = info.topicTitle ?: fallbackTopicTitle,
            topicIconColor = info.topicIconColor,
            topicIconEmoji = info.topicIconEmoji,
            topicAvatarFileKey = info.topicAvatarFileKey,
            topicAvatarPath = info.topicAvatarPath
        )
        publish(withInfo)
        val chatPath = if (info.isTopic) {
            info.avatarPath
        } else {
            resolveAvatarFile(client, info.avatarFileId, info.avatarFileKey, info.avatarPath)
        }
        val topicPath = if (info.isTopic) {
            resolveAvatarFile(
                client,
                info.topicAvatarFileId,
                info.topicAvatarFileKey,
                info.topicAvatarPath
            )
        } else {
            null
        }
        publish(withInfo.copy(avatarPath = chatPath, topicAvatarPath = topicPath))
    }

    private suspend fun resolveAvatarFile(
        client: TdClient,
        fileId: Int,
        fileKey: String?,
        existingPath: String?
    ): String? {
        existingPath?.takeIf { it.isNotBlank() && File(it).isFile }?.let { return it }
        if (fileId <= 0) return null
        runCatching {
            client.downloadFile(fileId, synchronous = true, timeoutMillis = 20_000L)
        }.onFailure {
            BotRuntime.log("Conversation avatar download failed ($fileId): ${it.message}")
        }
        return fileKey?.let { BotRuntime.mediaPaths.value[it] }
            ?.takeIf { File(it).isFile }
            ?: runCatching { client.cachedFilePath(fileId) }.getOrNull()
            ?: existingPath
    }

    private suspend fun ensureTdClientInternal(config: BotConfig, key: String): TdClient? {
        val existing = tdClient
        if (existing != null && tdKey == key && existing.isReady) return existing

        val newClient = createTdClientInternal(config, key) ?: return null
        existing?.let { runCatching { it.close() } }
        tdClient = newClient
        tdKey = key
        BotRuntime.serviceState.value = BotRuntime.ServiceState.RUNNING
        BotRuntime.setStatus(getString(R.string.status_connected))
        updateNotification(
            getString(R.string.notification_title_server),
            getString(R.string.notification_text_connected)
        )
        return newClient
    }

    private suspend fun createTdClientInternal(config: BotConfig, key: String): TdClient? {
        lastProgressPercent = -1
        BotRuntime.serviceState.value = BotRuntime.ServiceState.CONNECTING
        BotRuntime.setStatus(getString(R.string.status_connecting))
        BotRuntime.progress.value = null

        val client = try {
            TdClient(this, config, sessionKey = key) { progress ->
                BotRuntime.progress.value = progress
                if (progress != null) {
                    val percent = (progress * 100f).toInt().coerceIn(0, 100)
                    if (percent != lastProgressPercent && percent % 5 == 0) {
                        lastProgressPercent = percent
                        updateNotification(
                            getString(R.string.notification_title_sending),
                            getString(R.string.notification_text_uploading, percent)
                        )
                    }
                }
            }
        } catch (e: Exception) {
            BotRuntime.log("Cannot create TDLib client: ${e.message}")
            BotRuntime.serviceState.value = BotRuntime.ServiceState.ERROR
            BotRuntime.setStatus(getString(R.string.status_send_failed, e.message ?: "TDLib error"))
            return null
        }

        client.start()
        val ready = client.awaitReady(90_000L)
        if (!ready) {
            val reason = client.lastError() ?: getString(R.string.error_tdlib_start)
            BotRuntime.log("TDLib did not become ready: $reason")
            runCatching { client.close() }
            BotRuntime.serviceState.value = BotRuntime.ServiceState.ERROR
            BotRuntime.setStatus(getString(R.string.status_send_failed, reason))
            return null
        }
        return client
    }

    private fun validate(config: BotConfig): String? {
        if (!config.hasCredentials) return getString(R.string.error_credentials_required)
        if (config.chatId.isBlank()) return getString(R.string.error_chat_missing)
        if (config.port.toIntOrNull() !in 1024..65535) return getString(R.string.error_port)
        return null
    }

    private fun failService(message: String) {
        BotRuntime.serviceState.value = BotRuntime.ServiceState.ERROR
        BotRuntime.serverRunning.value = false
        BotRuntime.setStatus(message)
        BotRuntime.log("Service error: $message")
        updateNotification(
            getString(R.string.notification_title_server),
            getString(R.string.notification_text_error, message)
        )
    }

    private suspend fun stopInternal() {
        try {
            server?.stopWorker()
            server?.stop()
        } catch (_: Exception) {
        }
        server = null
        BotRuntime.serverRunning.value = false

        tdClient?.let {
            runCatching { it.close() }
        }
        tdClient = null
        tdKey = null
        BotRuntime.activeTarget.value = null

        BotRuntime.progress.value = null
        BotRuntime.serviceState.value = BotRuntime.ServiceState.STOPPED
        BotRuntime.setStatus(getString(R.string.status_stopped))
        BotRuntime.log("Service stopped")
    }

    private suspend fun clearHistoryInternal(intent: Intent?) {
        val selection = selectionFromIntent(intent)
        val app = store.loadApp()
        val target = app.resolveTarget()
        if (target == null || !target.selectionMatches(selection)) {
            BotRuntime.log("Clear history ignored: target changed")
            return
        }
        val chatId = target.chat.chatId.toLongOrNull() ?: 0L
        if (chatId == 0L) {
            BotRuntime.log("Clear history ignored: invalid chat id")
            return
        }
        messageStore.clear(target.sessionKey, chatId, target.thread.threadId)
        BotRuntime.historySnapshots.tryEmit(
            ChatHistorySnapshot(
                targetKey = target.uiKey,
                chatId = chatId,
                messages = emptyList()
            )
        )
        BotRuntime.log("Local chat history cleared")
    }

    private suspend fun hideMessagesInternal(intent: Intent?) {
        val selection = selectionFromIntent(intent)
        val ids = intent?.getStringExtra(EXTRA_MESSAGE_IDS)
            ?.split(',')
            ?.mapNotNull { it.trim().toLongOrNull() }
            ?.toSet()
            .orEmpty()
        if (ids.isEmpty()) return
        val app = store.loadApp()
        val target = app.resolveTarget()
        if (target == null || !target.selectionMatches(selection)) {
            BotRuntime.log("Delete messages ignored: target changed")
            return
        }
        val chatId = target.chat.chatId.toLongOrNull() ?: 0L
        if (chatId == 0L) return
        messageStore.hide(target.sessionKey, chatId, target.thread.threadId, ids)
        BotRuntime.log("Deleted ${ids.size} local message(s)")
        loadHistoryInternal(intent)
    }

    private suspend fun activeTdClient(): TdClient? {
        tdClient?.takeIf { it.isReady }?.let { return it }
        return serviceMutex.withLock {
            tdClient?.takeIf { it.isReady } ?: run {
                val app = store.loadApp()
                val target = app.resolveTarget() ?: return@withLock null
                ensureTdClientInternal(app.toRuntimeConfig(target), target.sessionKey)
            }
        }
    }

    private fun numericChatId(intent: Intent?, target: ResolvedTarget): Long {
        val fromExtra = intent?.getLongExtra(EXTRA_NUMERIC_CHAT_ID, 0L) ?: 0L
        if (fromExtra != 0L) return fromExtra
        return target.chat.chatId.trim().toLongOrNull() ?: 0L
    }

    /** Replaces the text of an outgoing bot message in place (TDLib editMessageText). */
    private suspend fun editMessageInternal(intent: Intent?) {
        val selection = selectionFromIntent(intent)
        val app = store.loadApp()
        val target = app.resolveTarget()
        if (target == null || !target.selectionMatches(selection)) {
            BotRuntime.log("Edit message ignored: target changed")
            return
        }
        val chatId = numericChatId(intent, target)
        val messageId = intent?.getLongExtra(EXTRA_MESSAGE_ID, 0L) ?: 0L
        val newText = intent?.getStringExtra(EXTRA_MESSAGE_TEXT).orEmpty().trim()
        if (chatId == 0L || messageId == 0L) return
        if (newText.isEmpty()) {
            BotRuntime.notice(getString(R.string.chat_edit_empty))
            return
        }
        try {
            val client = activeTdClient()
                ?: throw IllegalStateException(tdClient?.lastError() ?: "TDLib is not ready")
            val edited = client.editMessageText(chatId, toTdMessageId(messageId), newText)
            runCatching {
                val described = client.describeMessage(edited).copy(
                    chatId = chatId,
                    threadId = target.thread.threadId?.takeIf { it > 1L }
                )
                messageStore.update(target.sessionKey, described)
            }.onFailure { BotRuntime.log("Cache update after edit failed: ${it.message}") }
            BotRuntime.log("Message edited: $messageId")
            BotRuntime.notice(getString(R.string.chat_edit_done))
            loadHistoryInternal(intent)
        } catch (e: Exception) {
            val reason = e.message ?: "Unknown error"
            BotRuntime.log("Edit message failed: $reason")
            BotRuntime.notice(getString(R.string.chat_edit_failed, reason))
        }
    }

    /** Recalls (deletes for everyone) one message. */
    private suspend fun deleteMessageInternal(intent: Intent?) {
        val selection = selectionFromIntent(intent)
        val app = store.loadApp()
        val target = app.resolveTarget()
        if (target == null || !target.selectionMatches(selection)) {
            BotRuntime.log("Withdraw ignored: target changed")
            return
        }
        val chatId = numericChatId(intent, target)
        val messageId = intent?.getLongExtra(EXTRA_MESSAGE_ID, 0L) ?: 0L
        val matchKey = intent?.getStringExtra(EXTRA_MATCH_KEY)
        if (chatId == 0L || messageId == 0L) return
        try {
            val client = activeTdClient()
                ?: throw IllegalStateException(tdClient?.lastError() ?: "TDLib is not ready")
            client.deleteMessages(chatId, listOf(toTdMessageId(messageId)), revoke = true)
            messageStore.hideMatching(
                target.sessionKey,
                chatId,
                target.thread.threadId,
                messageId,
                matchKey
            )
            BotRuntime.log("Message withdrawn: $messageId")
            BotRuntime.notice(getString(R.string.chat_withdraw_done))
            loadHistoryInternal(intent)
        } catch (e: Exception) {
            val reason = e.message ?: "Unknown error"
            BotRuntime.log("Withdraw failed: $reason")
            BotRuntime.notice(getString(R.string.chat_withdraw_failed, reason))
        }
    }

    /** Bot API / cached history uses the short server id; TDLib expects it shifted into the local id space. */
    private fun toTdMessageId(raw: Long): Long =
        if (raw in 1L until (1L shl 20)) raw shl 20 else raw

    /** Turns a UI tap on an inline keyboard button into a Bot API callback_query update. */
    private suspend fun pressCallbackInternal(intent: Intent?) {
        val selection = selectionFromIntent(intent)
        val app = store.loadApp()
        val target = app.resolveTarget()
        if (target == null || !target.selectionMatches(selection)) {
            BotRuntime.log("Callback ignored: target changed")
            return
        }
        val config = app.toRuntimeConfig(target)
        val token = config.botToken.trim()
        if (token.isBlank()) return
        val chatId = numericChatId(intent, target)
        val rawMessageId = intent?.getLongExtra(EXTRA_MESSAGE_ID, 0L) ?: 0L
        val data = intent?.getStringExtra(EXTRA_CALLBACK_DATA).orEmpty()
        val messageText = intent?.getStringExtra(EXTRA_MESSAGE_TEXT).orEmpty()
        val cloudMessageId = if (rawMessageId >= (1L shl 20)) rawMessageId ushr 20 else rawMessageId
        val me = runCatching { activeTdClient()?.getMe() }.getOrNull()
        val from = JSONObject().apply {
            put("id", me?.optLong("id", 0L)?.takeIf { it != 0L } ?: 0L)
            put("is_bot", true)
            put("first_name", me?.optString("first_name").orEmpty().ifBlank { "Bot" })
            me?.optString("username").orEmpty().takeIf { it.isNotBlank() }?.let { put("username", it) }
        }
        val message = JSONObject()
            .put("message_id", cloudMessageId)
            .put("date", System.currentTimeMillis() / 1000L)
            .put("chat", JSONObject().put("id", chatId).put("type", if (chatId < 0) "supergroup" else "private"))
            .put("from", from)
            .put("text", messageText)
        val callbackId = com.muort.localbotapi.botapi.CallbackRegistry.register(
            token,
            chatId,
            cloudMessageId
        )
        val callbackQuery = JSONObject()
            .put("id", callbackId)
            .put("from", from)
            .put("message", message)
            .put("chat_instance", chatId.toString())
            .put("data", data)
        val payload = JSONObject().put("callback_query", callbackQuery)
        com.muort.localbotapi.botapi.UpdateQueue.get(this).append(token, payload)
        BotRuntime.log("Callback query queued: id=$callbackId message=$cloudMessageId data=$data")
        BotRuntime.notice(getString(R.string.chat_callback_sent))
    }

    /**
     * Resolves a file key to a local path; when a stale `td:` id or the cloud
     * 20 MB `tg:` limit fails, asks TDLib for the message again to get the
     * current large-file id (`td:`) and retries through MTProto.
     */
    private suspend fun fetchFileToLocalResolved(
        fileKey: String,
        chatId: Long,
        messageId: Long,
        timeoutMillis: Long
    ): String {
        try {
            return fetchFileToLocal(fileKey, timeoutMillis)
        } catch (e: Exception) {
            val reason = e.message.orEmpty()
            if (chatId == 0L || messageId == 0L) throw e
            val client = activeTdClient() ?: throw e
            val raw = client.getMessage(chatId, toTdMessageId(messageId))
            val fileIds = TelegramMessage.extractFileIds(raw?.optJSONObject("content"))
            val tdFileId = fileIds.first.takeIf { it > 0 } ?: fileIds.second.takeIf { it > 0 }
            if (tdFileId == null) throw e
            BotRuntime.log("Retrying media via TDLib message: td:$tdFileId (after $reason)")
            return fetchFileToLocal("td:$tdFileId", timeoutMillis)
        }
    }

    /** Resolves any file key ("td:<id>" or "tg:<file_id>") into a local file path. */
    private suspend fun fetchFileToLocal(fileKey: String, timeoutMillis: Long = 600_000L): String {
        return when {
            fileKey.startsWith("td:") -> {
                val fileId = fileKey.removePrefix("td:").toIntOrNull()
                    ?: throw IllegalStateException("Invalid TDLib file id")
                val client = activeTdClient()
                    ?: throw IllegalStateException(tdClient?.lastError() ?: "TDLib is not ready")
                val result = client.downloadFile(fileId, synchronous = true, timeoutMillis = timeoutMillis)
                val local = result.optJSONObject("local")
                val path = local?.optString("path").orEmpty()
                    .ifBlank { BotRuntime.mediaPaths.value[fileKey].orEmpty() }
                if (path.isBlank() || local?.optBoolean("is_downloading_completed", false) != true) {
                    throw IllegalStateException("download did not complete")
                }
                BotRuntime.publishMediaPath(fileKey, path)
                path
            }

            fileKey.startsWith("tg:") -> downloadCloudFile(fileKey.removePrefix("tg:"))

            else -> throw IllegalStateException("Unknown file key")
        }
    }

    /** Downloads a cloud Bot API file (getFile + /file/bot<token>/<path>), limited to 20 MB by Telegram. */
    private fun downloadCloudFile(fileId: String): String {
        val config = store.load()
        val token = config.botToken.trim()
        if (token.isBlank()) throw IllegalStateException("Bot token is missing")
        val getFileUrl = URL(
            "https://api.telegram.org/bot$token/getFile?file_id=" +
                URLEncoder.encode(fileId, "UTF-8")
        )
        val metaConnection = (getFileUrl.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20_000
            readTimeout = 30_000
            setRequestProperty("Accept", "application/json")
        }
        val metaBody = try {
            val code = metaConnection.responseCode
            (if (code in 200..299) metaConnection.inputStream else metaConnection.errorStream)
                ?.bufferedReader()
                ?.use { it.readText() }
                .orEmpty()
        } finally {
            metaConnection.disconnect()
        }
        val meta = runCatching { JSONObject(metaBody) }.getOrNull()
            ?: throw IllegalStateException("getFile returned an invalid response")
        if (!meta.optBoolean("ok", false)) {
            val description = meta.optString("description").ifBlank { "getFile failed" }
            throw IllegalStateException(description)
        }
        val filePath = meta.optJSONObject("result")?.optString("file_path").orEmpty()
        if (filePath.isBlank()) throw IllegalStateException("getFile returned no file_path")
        val fileUrl = URL("https://api.telegram.org/file/bot$token/$filePath")
        val connection = (fileUrl.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20_000
            readTimeout = 120_000
        }
        val destDir = File(filesDir, "media_cache").apply { mkdirs() }
        val suffix = filePath.substringAfterLast('/').take(80).ifBlank { "file" }
        val dest = File(destDir, "${fileId.hashCode().toUInt().toString(16)}_$suffix")
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("File download failed with HTTP $code")
            }
            connection.inputStream.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
        } finally {
            connection.disconnect()
        }
        BotRuntime.publishMediaPath("tg:$fileId", dest.absolutePath)
        return dest.absolutePath
    }

    /** Downloads a full media file and copies it to the public Downloads folder. */
    private suspend fun downloadMediaInternal(intent: Intent?) {
        val fileKey = intent?.getStringExtra(EXTRA_FILE_KEY).orEmpty()
        if (fileKey.isBlank()) {
            BotRuntime.notice(getString(R.string.chat_download_unavailable))
            return
        }
        val chatId = intent?.getLongExtra(EXTRA_NUMERIC_CHAT_ID, 0L) ?: 0L
        val messageId = intent?.getLongExtra(EXTRA_MESSAGE_ID, 0L) ?: 0L
        val requestedName = intent?.getStringExtra(EXTRA_FILE_NAME).orEmpty().trim()
        val mime = intent?.getStringExtra(EXTRA_MIME_TYPE)?.trim().orEmpty()
        try {
            val startLabel = requestedName.ifBlank { "file" }
            BotRuntime.notice(getString(R.string.chat_download_started, startLabel))
            BotRuntime.log("Media download requested: $fileKey")
            val path = fetchFileToLocalResolved(fileKey, chatId, messageId, 1_800_000L)
            BotRuntime.publishMediaPath(fileKey, path)
            val source = File(path)
            if (!source.isFile) throw IllegalStateException("downloaded file is missing")
            val fileName = requestedName.ifBlank { source.name }
            val savedTo = saveToDownloads(source, fileName, mime.ifBlank { null })
            BotRuntime.log("Media saved: $fileKey -> $savedTo")
            BotRuntime.notice(getString(R.string.chat_download_done, savedTo))
        } catch (e: Exception) {
            val reason = e.message ?: "Unknown error"
            BotRuntime.log("Media download failed: $reason")
            BotRuntime.notice(getString(R.string.chat_download_failed, reason))
        }
    }

    /**
     * Loads one media file into the app's internal cache on demand (no copy to Downloads).
     * The chat timeline observes [BotRuntime.mediaPaths] and renders/plays it when ready.
     */
    private suspend fun loadMediaInternal(intent: Intent?) {
        val fileKey = intent?.getStringExtra(EXTRA_FILE_KEY).orEmpty()
        if (fileKey.isBlank()) return
        if (BotRuntime.mediaPaths.value.containsKey(fileKey)) return
        val chatId = intent?.getLongExtra(EXTRA_NUMERIC_CHAT_ID, 0L) ?: 0L
        val messageId = intent?.getLongExtra(EXTRA_MESSAGE_ID, 0L) ?: 0L
        BotRuntime.log("Media load requested: $fileKey")
        try {
            val path = fetchFileToLocalResolved(fileKey, chatId, messageId, 1_200_000L)
            BotRuntime.publishMediaPath(fileKey, path)
            BotRuntime.log("Media loaded: $fileKey")
        } catch (e: Exception) {
            val reason = e.message ?: "Unknown error"
            BotRuntime.log("Media load failed ($fileKey): $reason")
            BotRuntime.publishMediaFailed(fileKey)
            BotRuntime.notice(getString(R.string.chat_download_failed, reason))
        }
    }

    private fun saveToDownloads(source: File, displayName: String, mime: String?): String {
        val safeName = displayName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .ifBlank { source.name }
        val resolvedMime = mime ?: guessMime(safeName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, resolvedMime)
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/LocalBotApi"
                )
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore insert failed")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    source.inputStream().use { input -> input.copyTo(out) }
                } ?: throw IllegalStateException("Cannot open Downloads output stream")
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            return "${Environment.DIRECTORY_DOWNLOADS}/LocalBotApi/$safeName"
        }
        @Suppress("DEPRECATION")
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "LocalBotApi"
        ).apply { mkdirs() }
        val dest = File(dir, safeName)
        source.copyTo(dest, overwrite = true)
        return dest.absolutePath
    }

    private fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "ogg" -> "audio/ogg"
        "pdf" -> "application/pdf"
        "apk" -> "application/vnd.android.package-archive"
        "zip" -> "application/zip"
        "txt" -> "text/plain"
        else -> "application/octet-stream"
    }

    private fun selectionFromIntent(intent: Intent?): ActiveSelection = ActiveSelection(
        credentialId = intent?.getStringExtra(EXTRA_CREDENTIAL_ID)?.takeIf { it.isNotBlank() },
        botId = intent?.getStringExtra(EXTRA_BOT_ID)?.takeIf { it.isNotBlank() },
        chatId = intent?.getStringExtra(EXTRA_CHAT_ID)?.takeIf { it.isNotBlank() },
        threadId = intent?.getStringExtra(EXTRA_THREAD_ID)?.takeIf { it.isNotBlank() }
    )

    private suspend fun loadHistoryInternal(intent: Intent?) {
        val selection = selectionFromIntent(intent)
        val app = store.loadApp()
        val target = app.resolveTarget()
        if (target == null) {
            BotRuntime.log("History request ignored: no active target")
            return
        }
        val key = target.uiKey
        if (!target.selectionMatches(selection)) {
            BotRuntime.historySnapshots.tryEmit(
                ChatHistorySnapshot(
                    targetKey = key,
                    chatId = 0L,
                    messages = emptyList(),
                    error = "Target changed before history could be loaded"
                )
            )
            return
        }

        try {
            val config = app.toRuntimeConfig(target)
            if (!config.hasCredentials) throw IllegalStateException(getString(R.string.error_credentials_required))
            if (config.chatId.isBlank()) throw IllegalStateException(getString(R.string.error_chat_missing))

            val client = serviceMutex.withLock {
                ensureTdClientInternal(config, target.sessionKey)
            } ?: throw IllegalStateException(
                tdClient?.lastError() ?: getString(R.string.error_tdlib_start)
            )
            BotRuntime.activeTarget.value = target
            scope.launch { refreshConversationProfile(client, target) }
            val loaded = client.loadHistory(
                chatRaw = target.chat.chatId,
                threadId = target.thread.threadId,
                limit = 60
            )
            val adminIds = runCatching { client.chatAdminUserIds(loaded.chatId) }
                .getOrElse { emptySet() }
            val avatarCache = HashMap<Long, TdClient.SenderAvatar?>()
            suspend fun enrich(message: TelegramMessage): TelegramMessage {
                var out = message
                val admin = out.senderIsAdmin ||
                    (out.senderId != null && out.senderId in adminIds)
                if (admin != out.senderIsAdmin) out = out.copy(senderIsAdmin = admin)
                val sid = out.senderId
                if (!out.isOutgoing && !out.isService && sid != null && sid > 0L &&
                    (out.senderKind == null || out.senderKind == "messageSenderUser") &&
                    (out.senderAvatarFileKey.isNullOrBlank() || out.senderAvatarPath.isNullOrBlank())
                ) {
                    if (!avatarCache.containsKey(sid)) {
                        avatarCache[sid] = runCatching { client.senderAvatar(sid) }.getOrNull()
                    }
                    val avatar = avatarCache[sid]
                    if (avatar != null && !avatar.fileKey.isNullOrBlank()) {
                        out = out.copy(
                            senderAvatarFileKey = out.senderAvatarFileKey ?: avatar.fileKey,
                            senderAvatarPath = out.senderAvatarPath ?: avatar.path
                        )
                    }
                }
                return out
            }
            val stored = messageStore.load(
                target.sessionKey,
                loaded.chatId,
                target.thread.threadId
            ).map { enrich(it) }
            val recent = runCatching {
                BotApiHistory.fetchRecent(
                    token = config.botToken,
                    chatId = loaded.chatId,
                    threadId = target.thread.threadId
                )
            }.getOrElse { error ->
                BotRuntime.log("Bot API history unavailable: ${error.message}")
                emptyList()
            }.map { enrich(it) }
            val visibleRecent = messageStore.visible(
                target.sessionKey,
                loaded.chatId,
                target.thread.threadId,
                recent
            )
            val visibleLoaded = messageStore.visible(
                target.sessionKey,
                loaded.chatId,
                target.thread.threadId,
                loaded.messages.map { enrich(it) }
            )
            // An in-place edit changes the text, so the stale Bot API update for the
            // same post no longer collapses by dedupeKey; drop it explicitly.
            val editedKeys = visibleLoaded
                .asSequence()
                .filter { it.isEdited }
                .map { it.editMatchKey }
                .toSet()
            val visibleRecentFiltered = visibleRecent.filterNot { it.editMatchKey in editedKeys }
            val rawCount = (stored + visibleRecentFiltered + visibleLoaded).size
            // Merge copies of the same post across TDLib, local cache and Bot API.
            // A cloud Bot API copy only has a 20 MB-limited `tg:` file id, while the
            // TDLib/local copy carries the `td:` file id that can download large files;
            // always keep the TDLib media keys and fill any missing metadata from peers.
            val merged = (visibleLoaded + stored + visibleRecentFiltered)
                .groupBy { it.dedupeKey }
                .values
                .map { copies ->
                    val primary = copies.firstOrNull { it.hasTdMedia } ?: copies.first()
                    val mediaSource = copies.firstOrNull { it.mediaFileKey?.startsWith("td:") == true }
                        ?: copies.firstOrNull { !it.mediaFileKey.isNullOrBlank() }
                    val previewSource = copies.firstOrNull { it.previewFileKey?.startsWith("td:") == true }
                        ?: copies.firstOrNull { !it.previewFileKey.isNullOrBlank() }
                    primary.copy(
                        previewFileKey = previewSource?.previewFileKey ?: primary.previewFileKey,
                        previewPath = primary.previewPath?.takeIf { it.isNotBlank() }
                            ?: previewSource?.previewPath,
                        mediaFileKey = mediaSource?.mediaFileKey ?: primary.mediaFileKey,
                        mediaPath = primary.mediaPath?.takeIf { it.isNotBlank() }
                            ?: mediaSource?.mediaPath,
                        mediaSize = if (primary.mediaSize > 0) primary.mediaSize
                            else (mediaSource?.mediaSize ?: 0L),
                        mediaWidth = if (primary.mediaWidth > 0) primary.mediaWidth
                            else (mediaSource?.mediaWidth ?: 0),
                        mediaHeight = if (primary.mediaHeight > 0) primary.mediaHeight
                            else (mediaSource?.mediaHeight ?: 0),
                        mediaDuration = if (primary.mediaDuration > 0) primary.mediaDuration
                            else (mediaSource?.mediaDuration ?: 0),
                        mediaMime = primary.mediaMime?.takeIf { it.isNotBlank() }
                            ?: mediaSource?.mediaMime,
                        mediaName = primary.mediaName?.takeIf { it.isNotBlank() }
                            ?: mediaSource?.mediaName
                    )
                }
                .sortedWith(compareBy({ it.date }, { it.id }))
            val hydrated = rehydrateTdMedia(client, merged)
            seedCloudMediaFromTd(client, hydrated)
            seedCachedMedia(client, hydrated)
            // Persist imported updates too, otherwise the visible history
            // disappears once getUpdates no longer returns the same window.
            // Deduplicate by content identity because Bot API and TDLib can
            // expose the same channel post with different transport ids.
            val knownKeys = stored.map { it.dedupeKey }.toMutableSet()
            (visibleLoaded + visibleRecentFiltered)
                .distinctBy { it.dedupeKey }
                .forEach { message ->
                    if (knownKeys.add(message.dedupeKey)) {
                        messageStore.append(target.sessionKey, message)
                    }
                }
            val notice = if (loaded.restricted) {
                getString(R.string.chat_history_notice_bot)
            } else {
                null
            }
            BotRuntime.historySnapshots.tryEmit(
                ChatHistorySnapshot(
                    targetKey = key,
                    chatId = loaded.chatId,
                    messages = hydrated,
                    notice = notice
                )
            )
            BotRuntime.log(
                "History ready: ${merged.size} messages " +
                    "(TDLib ${visibleLoaded.size}, cache ${stored.size}, Bot API ${visibleRecentFiltered.size}, " +
                    "duplicates collapsed ${rawCount - merged.size})"
            )
        } catch (e: Exception) {
            val message = e.message ?: "History load failed"
            BotRuntime.log("History load failed: $message")
            BotRuntime.historySnapshots.tryEmit(
                ChatHistorySnapshot(
                    targetKey = key,
                    chatId = 0L,
                    messages = emptyList(),
                    error = message
                )
            )
        }
    }

    /**
     * TDLib `file.id` values saved in the local JSONL cache can be stale or even
     * collide with another message's file after a restart. Re-read every message
     * that carries `td:` keys from TDLib and replace them with the file ids and
     * completed local paths from the current session before seeding media paths.
     */
    private suspend fun rehydrateTdMedia(
        client: TdClient,
        messages: List<TelegramMessage>
    ): List<TelegramMessage> {
        var updatedCount = 0
        val result = messages.map { message ->
            if (!message.hasTdMedia || message.chatId == 0L || message.id == 0L) {
                return@map message
            }
            val raw = client.getMessage(message.chatId, toTdMessageId(message.id))
                ?: return@map message
            val content = raw.optJSONObject("content") ?: return@map message
            val media = TelegramMessage.extractContentMedia(content)
            if (media.mediaFileId <= 0 && media.previewFileId <= 0 &&
                media.mediaPath.isNullOrBlank() && media.previewPath.isNullOrBlank()
            ) {
                return@map message
            }
            if (media.contentType.isNotBlank() && media.contentType != "other" &&
                message.contentType.isNotBlank() && media.contentType != message.contentType
            ) {
                BotRuntime.log(
                    "Skip TDLib media rehydrate type mismatch: ${message.id} " +
                        "${message.contentType} -> ${media.contentType}"
                )
                return@map message
            }
            val updated = message.copy(
                previewFileKey = TelegramMessage.tdFileKey(media.previewFileId)
                    ?: message.previewFileKey,
                previewPath = media.previewPath?.takeIf { File(it).isFile }
                    ?: message.previewPath,
                mediaFileKey = TelegramMessage.tdFileKey(media.mediaFileId)
                    ?: message.mediaFileKey,
                mediaPath = media.mediaPath?.takeIf { File(it).isFile }
                    ?: message.mediaPath
            )
            if (updated.previewFileKey != message.previewFileKey ||
                updated.mediaFileKey != message.mediaFileKey ||
                updated.previewPath != message.previewPath ||
                updated.mediaPath != message.mediaPath
            ) {
                updatedCount++
                BotRuntime.log(
                    "TDLib media rehydrated: ${message.id} " +
                        "${message.mediaFileKey}/${message.previewFileKey} -> " +
                        "${updated.mediaFileKey}/${updated.previewFileKey}" +
                        if (!updated.mediaPath.isNullOrBlank()) " (cached)" else ""
                )
            }
            updated
        }
        BotRuntime.log("TDLib media rehydration done: $updatedCount updated")
        return result
    }

    /**
     * History loaded from cloud Bot API stores only `tg:<file_id>` keys, even
     * when the file itself was fetched through TDLib into the TDLib cache
     * (large videos). Resolve those messages once via TDLib `getMessage` and
     * publish its completed local path under the original cloud keys.
     */
    private suspend fun seedCloudMediaFromTd(
        client: TdClient,
        messages: List<TelegramMessage>
    ) {
        var restored = 0
        for (message in messages) {
            val mediaKey = message.mediaFileKey?.takeIf { it.startsWith("tg:") }
            val previewKey = message.previewFileKey?.takeIf { it.startsWith("tg:") }
            if (mediaKey == null && previewKey == null) continue
            if (message.chatId == 0L || message.id == 0L) continue
            val mediaReady = mediaKey == null ||
                File(BotRuntime.mediaPaths.value[mediaKey].orEmpty()).isFile ||
                File(message.mediaPath.orEmpty()).isFile
            val previewReady = previewKey == null ||
                File(BotRuntime.mediaPaths.value[previewKey].orEmpty()).isFile ||
                File(message.previewPath.orEmpty()).isFile
            if (mediaReady && previewReady) continue
            val raw = client.getMessage(message.chatId, toTdMessageId(message.id))
                ?: continue
            val content = raw.optJSONObject("content") ?: continue
            val td = TelegramMessage.extractContentMedia(content)
            if (td.contentType.isNotBlank() && td.contentType != "other" &&
                message.contentType.isNotBlank() && td.contentType != message.contentType
            ) {
                continue
            }
            val tdMediaPath = td.mediaPath?.takeIf { File(it).isFile }
                ?: td.mediaFileId.takeIf { it > 0 }?.let { fileId ->
                    runCatching { client.cachedFilePath(fileId) }.getOrNull()
                }
            val tdPreviewPath = td.previewPath?.takeIf { File(it).isFile }
                ?: td.previewFileId.takeIf { it > 0 }?.let { fileId ->
                    runCatching { client.cachedFilePath(fileId) }.getOrNull()
                }
            var changed = false
            if (mediaKey != null && !mediaReady && !tdMediaPath.isNullOrBlank()) {
                BotRuntime.publishMediaPath(mediaKey, tdMediaPath)
                changed = true
            }
            if (previewKey != null && !previewReady && !tdPreviewPath.isNullOrBlank()) {
                BotRuntime.publishMediaPath(previewKey, tdPreviewPath)
                changed = true
            }
            if (changed) {
                restored++
                BotRuntime.log("Cloud media restored via TDLib: ${message.id} (cached)")
            }
        }
        BotRuntime.log("Cloud media rehydration done: $restored updated")
    }

    /**
     * Restores media/avatar paths that already exist on disk so cached files render
     * immediately after a restart instead of falling back to "tap to load".
     */
    private suspend fun seedCachedMedia(client: TdClient, messages: List<TelegramMessage>) {
        val cacheDir = File(filesDir, "media_cache")
        val cacheFiles = cacheDir.listFiles()?.filter { it.isFile }.orEmpty()
        val persisted = HashMap<String, String>()
        fun remember(key: String?, path: String?) {
            val k = key?.takeIf { it.isNotBlank() } ?: return
            val p = path?.takeIf { it.isNotBlank() } ?: return
            if (File(p).isFile) persisted.putIfAbsent(k, p)
        }
        messages.forEach { message ->
            remember(message.previewFileKey, message.previewPath)
            remember(message.mediaFileKey, message.mediaPath)
            remember(message.senderAvatarFileKey, message.senderAvatarPath)
        }
        persisted.forEach { (key, path) -> BotRuntime.publishMediaPath(key, path) }

        val keys = LinkedHashSet<String>()
        val avatarKeys = HashSet<String>()
        messages.forEach { message ->
            message.previewFileKey?.takeIf { it.isNotBlank() }?.let(keys::add)
            message.mediaFileKey?.takeIf { it.isNotBlank() }?.let(keys::add)
            message.senderAvatarFileKey?.takeIf { it.isNotBlank() }?.let {
                keys.add(it)
                avatarKeys.add(it)
            }
        }
        val avatarDownloads = LinkedHashSet<Int>()
        for (key in keys) {
            if (BotRuntime.mediaPaths.value.containsKey(key)) continue
            when {
                key.startsWith("tg:") -> {
                    val fileId = key.removePrefix("tg:")
                    val prefix = fileId.hashCode().toUInt().toString(16) + "_"
                    val cached = cacheFiles.firstOrNull { it.name.startsWith(prefix) }
                    if (cached != null) BotRuntime.publishMediaPath(key, cached.absolutePath)
                }
                key.startsWith("td:") -> {
                    val fileId = key.removePrefix("td:").toIntOrNull() ?: continue
                    val path = runCatching { client.cachedFilePath(fileId) }.getOrNull()
                    if (!path.isNullOrBlank()) {
                        BotRuntime.publishMediaPath(key, path)
                        BotRuntime.log("Cached media restored: $key")
                    } else if (key in avatarKeys) {
                        avatarDownloads.add(fileId)
                    }
                }
            }
        }
        avatarDownloads.forEach { fileId ->
            scope.launch {
                runCatching { client.downloadFile(fileId, synchronous = true, timeoutMillis = 30_000L) }
                    .onFailure { BotRuntime.log("Avatar download failed ($fileId): ${it.message}") }
            }
        }
    }

    private suspend fun performSend(client: TdClient) {
        sendMutex.withLock {
            BotRuntime.busy.value = true
            try {
                val config = store.load()
                val sender = WorkDirSender(this@BotService, config, client) { progress ->
                    BotRuntime.setStatus(progress)
                    updateNotification(getString(R.string.notification_title_sending), progress)
                }
                updateNotification(
                    getString(R.string.notification_title_sending),
                    getString(R.string.notification_text_scanning)
                )
                val summary = sender.sendAll()
                val resultText = if (summary.textMessage) {
                    getString(R.string.status_text_only)
                } else {
                    getString(R.string.status_send_done, summary.files, summary.albums)
                }
                BotRuntime.setStatus(resultText)
                BotRuntime.log(resultText)
                if (server != null) {
                    updateNotification(
                        getString(R.string.notification_title_server),
                        getString(R.string.notification_text_running, store.load().portNumber)
                    )
                } else {
                    updateNotification(getString(R.string.notification_title_server), resultText)
                }
            } catch (e: Exception) {
                BotRuntime.log("Send failed: ${e.message}")
                BotRuntime.setStatus(getString(R.string.status_send_failed, e.message ?: "unknown error"))
                updateNotification(
                    getString(R.string.notification_title_server),
                    getString(R.string.notification_text_error, e.message ?: "unknown error")
                )
            } finally {
                BotRuntime.busy.value = false
                BotRuntime.progress.value = null
            }
        }
    }

    private suspend fun performManualSend(raw: String) {
        val request = try {
            SendRequest.fromJson(raw)
        } catch (e: Exception) {
            BotRuntime.setStatus(getString(R.string.status_send_failed, e.message ?: "Invalid request"))
            return
        }

        sendMutex.withLock {
            BotRuntime.busy.value = true
            try {
                val app = store.loadApp()
                val target = app.resolveTarget()
                    ?: throw IllegalStateException(getString(R.string.error_no_target))

                val active = target.selectionMatches(request.target)
                if (!active) {
                    throw IllegalStateException(getString(R.string.error_target_changed))
                }

                val config = app.toRuntimeConfig(target)
                validate(config)?.let { throw IllegalStateException(it) }

                val client = if (tdClient?.isReady == true && tdKey == target.sessionKey) {
                    tdClient!!
                } else {
                    ensureTdClientInternal(config, target.sessionKey)
                        ?: throw IllegalStateException(
                            tdClient?.lastError() ?: getString(R.string.error_tdlib_start)
                        )
                }
                BotRuntime.activeTarget.value = target

                val sender = ManualSender(this@BotService, config, client, target)
                val summary = sender.send(request) { progress ->
                    BotRuntime.setStatus(progress)
                    updateNotification(getString(R.string.notification_title_sending), progress)
                }

                ChatJournal.append(this@BotService, target, request, "sent")
                val resultText = if (summary.textMessage && summary.files == 0) {
                    getString(R.string.status_text_only)
                } else {
                    getString(R.string.status_send_done, summary.files, summary.albums)
                }
                BotRuntime.setStatus(resultText)
                BotRuntime.log(resultText)
                if (server != null) {
                    updateNotification(
                        getString(R.string.notification_title_server),
                        getString(R.string.notification_text_running, config.portNumber)
                    )
                } else {
                    updateNotification(getString(R.string.notification_title_server), resultText)
                }
            } catch (e: Exception) {
                val message = e.message ?: "unknown error"
                BotRuntime.log("Manual send failed: $message")
                BotRuntime.setStatus(getString(R.string.status_send_failed, message))
                updateNotification(
                    getString(R.string.notification_title_server),
                    getString(R.string.notification_text_error, message)
                )
                val app = store.loadApp()
                app.resolveTarget()?.let { target ->
                    ChatJournal.append(this@BotService, target, request, "failed", message)
                }
            } finally {
                request.items.filter { it.source == "staged" }.forEach { item ->
                    runCatching { File(item.path).parentFile?.deleteRecursively() }
                }
                BotRuntime.busy.value = false
                BotRuntime.progress.value = null
            }
        }
    }

    private fun ResolvedTarget.selectionMatches(other: ActiveSelection): Boolean {
        if (!other.isComplete) return true
        return other.credentialId == credential.id &&
            other.botId == bot.id &&
            other.chatId == chat.id &&
            other.threadId == thread.id
    }

    private fun sendNowBlocking(): JSONObject = runBlocking {
        sendMutex.withLock {
            BotRuntime.busy.value = true
            try {
                val config = store.load()
                val client = tdClient
                    ?: throw IllegalStateException("TDLib is not connected")
                val sender = WorkDirSender(this@BotService, config, client) { progress ->
                    BotRuntime.setStatus(progress)
                }
                val summary = sender.sendAll()
                JSONObject()
                    .put("ok", true)
                    .put("files", summary.files)
                    .put("albums", summary.albums)
                    .put("text_message", summary.textMessage)
            } finally {
                BotRuntime.busy.value = false
                BotRuntime.progress.value = null
            }
        }
    }

    private fun ensureForeground(title: String, text: String) {
        val notification = NotificationHelper.serviceNotification(this, title, text)
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                startForeground(
                    NotificationHelper.SERVICE_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                startForeground(
                    NotificationHelper.SERVICE_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            }
            else -> {
                startForeground(NotificationHelper.SERVICE_NOTIFICATION_ID, notification)
            }
        }
    }

    private fun updateNotification(title: String, text: String) {
        try {
            NotificationManagerCompat.from(this).notify(
                NotificationHelper.SERVICE_NOTIFICATION_ID,
                NotificationHelper.serviceNotification(this, title, text)
            )
        } catch (_: SecurityException) {
        }
    }
}
