package com.muort.localbotapi.botapi

import java.util.concurrent.ConcurrentHashMap

/**
 * Tracks inline-keyboard taps that originated in the in-app chat timeline.
 *
 * BotService synthesizes a Bot API `callback_query` for those taps; the bot answers it
 * through `answerCallbackQuery`. TDLib has no callback query to acknowledge in that
 * case, so the answer is matched back to the pending tap and forwarded to the UI.
 */
object CallbackRegistry {

    private const val MAX_AGE_MS = 10 * 60 * 1000L

    data class Pending(
        val id: String,
        val botKey: String,
        val chatId: Long,
        val messageId: Long,
        val createdAt: Long
    )

    data class Answer(
        val text: String,
        val showAlert: Boolean,
        val url: String
    )

    private val pending = ConcurrentHashMap<String, Pending>()

    fun register(botKey: String, chatId: Long, messageId: Long): String {
        prune()
        val id = (System.currentTimeMillis() * 1000L + (0..999).random()).toString()
        pending[id] = Pending(id, botKey.trim(), chatId, messageId, System.currentTimeMillis())
        return id
    }

    /** Returns the answer when [id] belongs to an in-app tap; null for foreign queries. */
    fun complete(botKey: String, id: String, answer: Answer): Answer? {
        val entry = pending[id] ?: return null
        if (entry.botKey != botKey.trim()) return null
        pending.remove(id)
        return answer
    }

    fun cancel(id: String) {
        pending.remove(id)
    }

    private fun prune() {
        val cutoff = System.currentTimeMillis() - MAX_AGE_MS
        pending.entries.removeIf { it.value.createdAt < cutoff }
    }
}