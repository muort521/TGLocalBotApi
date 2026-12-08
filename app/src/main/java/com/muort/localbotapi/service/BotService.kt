package com.muort.localbotapi.service

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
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

        const val EXTRA_CREDENTIAL_ID = "credential_id"
        const val EXTRA_BOT_ID = "bot_id"
        const val EXTRA_CHAT_ID = "chat_id"
        const val EXTRA_THREAD_ID = "thread_id"
        const val EXTRA_MESSAGE_IDS = "message_ids"
        const val EXTRA_SEND_REQUEST = "send_request"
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
        BotRuntime.serviceState.value = BotRuntime.ServiceState.RUNNING
        BotRuntime.setStatus(getString(R.string.status_connected))
        updateNotification(
            getString(R.string.notification_title_server),
            getString(R.string.notification_text_running, config.portNumber)
        )
        BotRuntime.log("Active target switched to ${target.credential.label} / ${target.bot.label} / ${target.chat.label} / ${target.thread.label}")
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
            val loaded = client.loadHistory(
                chatRaw = target.chat.chatId,
                threadId = target.thread.threadId,
                limit = 60
            )
            val stored = messageStore.load(
                target.sessionKey,
                loaded.chatId,
                target.thread.threadId
            )
            val recent = runCatching {
                BotApiHistory.fetchRecent(
                    token = config.botToken,
                    chatId = loaded.chatId,
                    threadId = target.thread.threadId
                )
            }.getOrElse { error ->
                BotRuntime.log("Bot API history unavailable: ${error.message}")
                emptyList()
            }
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
                loaded.messages
            )
            val rawCount = (stored + visibleRecent + visibleLoaded).size
            val merged = (stored + visibleRecent + visibleLoaded)
                .distinctBy { it.dedupeKey }
                .sortedWith(compareBy({ it.date }, { it.id }))
            // Persist imported updates too, otherwise the visible history
            // disappears once getUpdates no longer returns the same window.
            // Deduplicate by content identity because Bot API and TDLib can
            // expose the same channel post with different transport ids.
            val knownKeys = stored.map { it.dedupeKey }.toMutableSet()
            (visibleLoaded + visibleRecent)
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
                    messages = merged,
                    notice = notice
                )
            )
            BotRuntime.log(
                "History ready: ${merged.size} messages " +
                    "(TDLib ${visibleLoaded.size}, cache ${stored.size}, Bot API ${visibleRecent.size}, " +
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
