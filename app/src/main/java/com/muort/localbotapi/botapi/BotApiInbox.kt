package com.muort.localbotapi.botapi

import android.content.Context
import com.muort.localbotapi.core.BotRuntime
import com.muort.localbotapi.net.TdClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Feeds TDLib bot updates into the durable Bot API queue.
 *
 * The TDLib receive thread must never block on `getUser`/`getChat`, so the raw update is
 * handed to a single consumer coroutine which maps it and appends it to SQLite. One
 * consumer keeps `update_id` assignment in the exact order TDLib delivered the messages.
 */
object BotApiInbox {

    private data class Event(
        val context: Context,
        val botKey: String,
        val td: TdClient,
        val raw: JSONObject
    )

    private val channel = Channel<Event>(Channel.UNLIMITED)
    private val started = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val relevantTypes = setOf(
        "updateNewMessage",
        "updateNewChannelMessage",
        "updateMessageContent",
        "updateNewCallbackQuery",
        "updateNewInlineCallbackQuery",
        "updateNewInlineQuery",
        "updateNewChosenInlineResult",
        "updateNewShippingQuery",
        "updateNewPreCheckoutQuery",
        "updatePollAnswer"
    )

    fun isRelevant(raw: JSONObject): Boolean = raw.optString("@type") in relevantTypes

    fun offer(context: Context, botKey: String, td: TdClient, raw: JSONObject) {
        if (botKey.isBlank() || !isRelevant(raw)) return
        ensureStarted(context)
        channel.trySend(Event(context.applicationContext, botKey, td, raw))
    }

    private fun ensureStarted(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        scope.launch {
            val queue = UpdateQueue.get(appContext)
            var mapperClient: TdClient? = null
            var mapper: BotApiMapper? = null
            for (event in channel) {
                try {
                    // One mapper per TDLib client keeps the chat/user lookup caches warm;
                    // a new client (bot switch) starts with empty caches anyway.
                    if (event.td !== mapperClient) {
                        mapperClient = event.td
                        mapper = BotApiMapper(event.td)
                    }
                    val mapped = mapper?.map(event.raw) ?: continue
                    queue.append(event.botKey, mapped)
                    queue.prune(event.botKey)
                } catch (e: Exception) {
                    BotRuntime.log("Bot API update enqueue failed: ${e.message}")
                }
            }
        }
    }
}