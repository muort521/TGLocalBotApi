package com.muort.localbotapi.core

import com.muort.localbotapi.config.ResolvedTarget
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
