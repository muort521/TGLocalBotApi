package com.muort.localbotapi.service

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import com.muort.localbotapi.R
import com.muort.localbotapi.config.BotConfig
import com.muort.localbotapi.config.ConfigStore
import com.muort.localbotapi.core.BotRuntime
import com.muort.localbotapi.core.NotificationHelper
import com.muort.localbotapi.net.TdClient
import com.muort.localbotapi.server.LocalBotServer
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

class BotService : Service() {

    companion object {
        const val ACTION_START = "com.muort.localbotapi.action.START"
        const val ACTION_STOP = "com.muort.localbotapi.action.STOP"
        const val ACTION_SEND = "com.muort.localbotapi.action.SEND"
        const val ACTION_RESTART = "com.muort.localbotapi.action.RESTART"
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

    override fun onCreate() {
        super.onCreate()
        store = ConfigStore(this)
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

            ACTION_SEND -> {
                ensureForeground(
                    getString(R.string.notification_title_sending),
                    getString(R.string.notification_text_scanning)
                )
                scope.launch {
                    var activeClient: TdClient? = null
                    serviceMutex.withLock {
                        activeClient = ensureTdClientInternal(store.load())
                    }
                    if (activeClient != null) {
                        performSend(activeClient!!)
                    }
                    if (server == null) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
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
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun startServerInternal() {
        if (server != null) {
            BotRuntime.serviceState.value = BotRuntime.ServiceState.RUNNING
            updateNotification(
                getString(R.string.notification_title_server),
                getString(R.string.notification_text_running, store.load().portNumber)
            )
            return
        }

        val config = store.load()
        val validationError = validate(config)
        if (validationError != null) {
            failService(validationError)
            return
        }

        BotRuntime.serviceState.value = BotRuntime.ServiceState.CONNECTING
        BotRuntime.setStatus(getString(R.string.status_connecting))
        updateNotification(
            getString(R.string.notification_title_server),
            getString(R.string.notification_text_connecting)
        )

        val client = ensureTdClientInternal(config)
        if (client == null) {
            failService(tdClient?.lastError() ?: getString(R.string.error_tdlib_start))
            return
        }

        val host = if (config.bindLan) "0.0.0.0" else "127.0.0.1"
        val port = config.portNumber
        try {
            val newServer = LocalBotServer(
                hostname = host,
                port = port,
                context = this,
                configProvider = { store.load() },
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

    private suspend fun ensureTdClientInternal(config: BotConfig): TdClient? {
        val key = "${config.apiId.trim()}|${config.apiHash.trim()}|${config.botToken.trim()}"
        val existing = tdClient
        if (existing != null && tdKey == key && existing.isReady) return existing

        existing?.let {
            runCatching { it.close() }
        }
        tdClient = null
        tdKey = null
        lastProgressPercent = -1

        BotRuntime.serviceState.value = BotRuntime.ServiceState.CONNECTING
        BotRuntime.setStatus(getString(R.string.status_connecting))
        BotRuntime.progress.value = null

        val client = try {
            TdClient(this, config) { progress ->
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

        tdClient = client
        tdKey = key
        BotRuntime.serviceState.value = BotRuntime.ServiceState.RUNNING
        BotRuntime.setStatus(getString(R.string.status_connected))
        updateNotification(
            getString(R.string.notification_title_server),
            getString(R.string.notification_text_connected)
        )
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

        BotRuntime.progress.value = null
        BotRuntime.serviceState.value = BotRuntime.ServiceState.STOPPED
        BotRuntime.setStatus(getString(R.string.status_stopped))
        BotRuntime.log("Service stopped")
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
