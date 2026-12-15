package com.muort.localbotapi.botapi

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

data class WebhookConfig(
    val url: String = "",
    val secretToken: String = "",
    val maxConnections: Int = 40,
    val allowedUpdates: List<String>? = null,
    val lastErrorDate: Long? = null,
    val lastErrorMessage: String? = null,
    val lastSynchronizationErrorDate: Long? = null
) {
    val isActive: Boolean get() = url.isNotBlank()
}

/**
 * Webhook settings are server-side state in the Bot API (Telegram only stores the
 * result of `setWebhook`), so they live next to the update queue instead of in Telegram.
 */
class WebhookStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("botapi-webhooks", Context.MODE_PRIVATE)

    fun load(bot: String): WebhookConfig {
        val raw = prefs.getString(key(bot), null) ?: return WebhookConfig()
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return WebhookConfig()
        val allowed = json.optJSONArray("allowed_updates")?.let { array ->
            (0 until array.length()).mapNotNull { index ->
                array.optString(index).takeIf { it.isNotBlank() }
            }
        }
        return WebhookConfig(
            url = json.optString("url"),
            secretToken = json.optString("secret_token"),
            maxConnections = json.optInt("max_connections", 40),
            allowedUpdates = allowed,
            lastErrorDate = json.optLong("last_error_date").takeIf { it > 0L },
            lastErrorMessage = json.optString("last_error_message").takeIf { it.isNotBlank() },
            lastSynchronizationErrorDate = json.optLong("last_synchronization_error_date")
                .takeIf { it > 0L }
        )
    }

    fun save(bot: String, config: WebhookConfig) {
        if (config.url.isBlank()) {
            delete(bot)
            return
        }
        val json = JSONObject()
            .put("url", config.url)
            .put("secret_token", config.secretToken)
            .put("max_connections", config.maxConnections)
            .put("allowed_updates", allowedArray(config.allowedUpdates))
        prefs.edit().putString(key(bot), json.toString()).apply()
    }

    fun recordError(bot: String, message: String) {
        val current = load(bot)
        if (current.url.isBlank()) return
        val json = JSONObject()
            .put("url", current.url)
            .put("secret_token", current.secretToken)
            .put("max_connections", current.maxConnections)
            .put("allowed_updates", allowedArray(current.allowedUpdates))
            .put("last_error_date", System.currentTimeMillis() / 1000L)
            .put("last_error_message", message.take(255))
        prefs.edit().putString(key(bot), json.toString()).apply()
    }

    /**
     * `null` (subscribe to everything) must stay distinguishable from an empty list;
     * storing JSON null keeps [load] returning `null` instead of an empty selection.
     */
    private fun allowedArray(allowedUpdates: List<String>?): Any {
        if (allowedUpdates == null) return JSONObject.NULL
        return JSONArray().apply { allowedUpdates.forEach { put(it) } }
    }

    fun clearError(bot: String) {
        val current = load(bot)
        if (current.url.isBlank()) return
        save(bot, current.copy(lastErrorDate = null, lastErrorMessage = null))
    }

    fun delete(bot: String) {
        prefs.edit().remove(key(bot)).apply()
    }

    private fun key(bot: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bot.toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}