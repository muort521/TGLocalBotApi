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

    data class BotProfile(
        val id: Long = 0L,
        val name: String = "",
        val username: String? = null,
        val avatarFileKey: String? = null,
        val avatarPath: String? = null
    )

    /**
     * Avatar identity of the currently selected conversation. Forum topics use the
     * topic icon (color / custom emoji), everything else uses the real chat photo.
     */
    data class ConversationProfile(
        val targetKey: String = "",
        val chatTitle: String = "",
        val avatarFileKey: String? = null,
        val avatarPath: String? = null,
        val isTopic: Boolean = false,
        val topicTitle: String? = null,
        val topicIconColor: Int? = null,
        val topicIconEmoji: String? = null,
        val topicAvatarFileKey: String? = null,
        val topicAvatarPath: String? = null
    )

    val serverRunning = MutableStateFlow(false)
    val serviceActive = MutableStateFlow(false)
    val serviceState = MutableStateFlow(ServiceState.STOPPED)
    val busy = MutableStateFlow(false)
    val progress = MutableStateFlow<Float?>(null)
    val statusText = MutableStateFlow("")
    val logs = MutableStateFlow<List<String>>(emptyList())
    val activeTarget = MutableStateFlow<ResolvedTarget?>(null)
    val botProfile = MutableStateFlow(BotProfile())
    val conversationProfile = MutableStateFlow(ConversationProfile())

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

    /** File key ("td:<id>" / "tg:<file_id>") -> local path once a download completed. */
    val mediaPaths = MutableStateFlow<Map<String, String>>(emptyMap())

    /** File keys whose on-demand load failed (cleared on the next successful load). */
    val mediaFailed = MutableStateFlow<Set<String>>(emptySet())

    /** Short user-facing notices (download finished, edit/delete errors, ...). */
    val notices = MutableSharedFlow<String>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    data class CallbackAlert(
        val text: String,
        val showAlert: Boolean,
        val url: String
    )

    /** Answers produced by `answerCallbackQuery` for buttons tapped in the chat timeline. */
    val callbackAlerts = MutableSharedFlow<CallbackAlert>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    fun callbackAnswer(text: String, showAlert: Boolean, url: String) {
        if (text.isBlank() && url.isBlank() && !showAlert) return
        callbackAlerts.tryEmit(CallbackAlert(text, showAlert, url))
    }

    fun publishMediaPath(fileKey: String, path: String) {
        if (fileKey.isBlank() || path.isBlank()) return
        mediaPaths.update { current ->
            if (current[fileKey] == path) current else current + (fileKey to path)
        }
        mediaFailed.update { it - fileKey }
    }

    fun publishMediaFailed(fileKey: String) {
        if (fileKey.isBlank()) return
        mediaFailed.update { it + fileKey }
    }

    fun notice(message: String) {
        if (message.isNotBlank()) notices.tryEmit(message)
    }

    fun log(message: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        logs.update { current -> (current + "[$stamp] $message").takeLast(MAX_LOGS) }
        // Also mirror to logcat so adb-based debugging on a real device can see it.
        runCatching { android.util.Log.i("LocalBotApi", message) }
    }

    fun clearLogs() {
        logs.value = emptyList()
    }

    fun setStatus(message: String) {
        statusText.value = message
    }
}
