package com.muort.localbotapi.botapi

import android.content.Context
import com.muort.localbotapi.core.BotRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Delivers queued updates to a webhook endpoint.
 *
 * The official server posts one Update per request and retries with backoff; this worker
 * follows the same contract. Delivery is at-least-once: an update is confirmed in the
 * queue only after the endpoint returns 2xx.
 */
class WebhookWorker(
    context: Context,
    private val botKeyProvider: () -> String
) {
    private val queue = UpdateQueue.get(context)
    private val store = WebhookStore(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    @Volatile
    private var nextAttemptAt = 0L

    @Volatile
    private var backoffMs = 1_000L

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch { loop() }
    }

    fun stop() {
        job?.cancel()
        job = null
        nextAttemptAt = 0L
        backoffMs = 1_000L
    }

    private suspend fun loop() {
        while (currentCoroutineContext().isActive) {
            val bot = botKeyProvider().trim()
            if (bot.isNotBlank()) {
                val hook = store.load(bot)
                if (hook.isActive && System.currentTimeMillis() >= nextAttemptAt) {
                    deliver(bot, hook)
                }
            }
            delay(1_000L)
        }
    }

    private suspend fun deliver(bot: String, hook: WebhookConfig) {
        val confirmed = queue.confirmed(bot)
        val rows = queue.peek(bot, confirmed, MAX_BATCH)
        if (rows.isEmpty()) return

        for (row in rows) {
            val type = row.payload.keys().asSequence().firstOrNull().orEmpty()
            if (hook.allowedUpdates != null && type !in hook.allowedUpdates) {
                // The endpoint did not subscribe to this type; drop it like the
                // official server does instead of posting it anyway.
                queue.confirm(bot, row.id)
                continue
            }
            val payload = JSONObject(row.payload.toString()).put("update_id", row.id)
            val result = post(hook, payload)
            if (!result.ok) {
                store.recordError(bot, result.error ?: "Webhook delivery failed")
                nextAttemptAt = System.currentTimeMillis() + backoffMs
                backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
                BotRuntime.log("Webhook delivery failed: ${result.error}")
                return
            }
            queue.confirm(bot, row.id)
        }
        store.clearError(bot)
        backoffMs = 1_000L
        nextAttemptAt = 0L
    }

    private data class PostResult(val ok: Boolean, val error: String? = null)

    private fun post(hook: WebhookConfig, payload: JSONObject): PostResult {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(hook.url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("User-Agent", "LocalBotApi/1.0")
                if (hook.secretToken.isNotBlank()) {
                    setRequestProperty("X-Telegram-Bot-Api-Secret-Token", hook.secretToken)
                }
            }
            connection.outputStream.use { output ->
                output.write(payload.toString().toByteArray(Charsets.UTF_8))
            }
            val code = connection.responseCode
            if (code in 200..299) {
                PostResult(true)
            } else {
                val detail = runCatching {
                    connection.errorStream?.bufferedReader()?.use { it.readText() }
                }.getOrNull().orEmpty()
                PostResult(false, "HTTP $code ${detail.take(180)}".trim())
            }
        } catch (e: Exception) {
            PostResult(false, e.message ?: "Webhook request failed")
        } finally {
            connection?.disconnect()
        }
    }

    companion object {
        private const val MAX_BATCH = 100
        private const val MAX_BACKOFF_MS = 60_000L
    }
}