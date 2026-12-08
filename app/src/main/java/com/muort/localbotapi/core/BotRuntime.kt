package com.muort.localbotapi.core

import com.muort.localbotapi.config.ResolvedTarget
import com.muort.localbotapi.data.ChatHistorySnapshot
import com.muort.localbotapi.data.LiveChatMessage
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object BotRuntime {
    private const val MAX_LOGS = 300

    enum class ServiceState { STOPPED, CONNECTING, RUNNING, ERROR }

    val serverRunning = MutableStateFlow(false)
    val serviceActive = MutableStateFlow(false)
    val serviceState = MutableStateFlow(ServiceState.STOPPED)
    val busy = MutableStateFlow(false)
    val progress = MutableStateFlow<Float?>(null)
    val statusText = MutableStateFlow("")
    val logs = MutableStateFlow<List<String>>(emptyList())
    val activeTarget = MutableStateFlow<ResolvedTarget?>(null)

    /** Live Telegram messages emitted by the active TDLib session. */
    val liveMessages = MutableSharedFlow<LiveChatMessage>(
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    /** History pages requested by the UI through [BotService]. */
    val historySnapshots = MutableSharedFlow<ChatHistorySnapshot>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    fun log(message: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        logs.update { current -> (current + "[$stamp] $message").takeLast(MAX_LOGS) }
    }

    fun clearLogs() {
        logs.value = emptyList()
    }

    fun setStatus(message: String) {
        statusText.value = message
    }
}
