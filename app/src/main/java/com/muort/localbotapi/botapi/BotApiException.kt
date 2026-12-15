package com.muort.localbotapi.botapi

import com.muort.localbotapi.net.TdException
import org.json.JSONObject

/**
 * A failure that must be rendered exactly like the cloud Bot API:
 * `{ "ok": false, "error_code": 400, "description": "Bad Request: ..." }`.
 *
 * [parameters] is only used for rate limiting, where Telegram clients expect
 * `parameters.retry_after` next to the 429 error code.
 */
class BotApiException(
    val code: Int,
    val description: String,
    val parameters: JSONObject? = null
) : Exception(description)

fun TdException.toBotApiException(): BotApiException {
    val text = message ?: "TDLib error"
    val retryAfter = FLOOD_WAIT.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
    if (code == 429 || retryAfter != null) {
        val seconds = retryAfter ?: 1
        return BotApiException(
            429,
            "Too Many Requests: retry after $seconds",
            JSONObject().put("retry_after", seconds)
        )
    }
    return BotApiException(code.coerceIn(400, 599), botApiDescription(text))
}

/**
 * TDLib surfaces Telegram's raw error codes (`QUERY_ID_INVALID`, `MESSAGE_NOT_MODIFIED`, ...);
 * the cloud Bot API wraps them in human-readable sentences. Frameworks mostly match on the
 * error_code, but scripts and logs read the description, so translate the common ones.
 */
private fun botApiDescription(text: String): String {
    val lower = text.lowercase()
    return when {
        lower.contains("query_id_invalid") ->
            "Bad Request: query is too old and response timeout expired or query ID is invalid"

        lower.contains("message_not_modified") ->
            "Bad Request: message is not modified: specified new message content and reply " +
                "markup are exactly the same as a current content and reply markup of the message"

        lower.contains("chat not found") -> "Bad Request: chat not found"
        lower.contains("message not found") -> "Bad Request: message to edit not found"
        lower.contains("chat_write_forbidden") || lower.contains("not enough rights") ->
            "Bad Request: not enough rights"

        lower.contains("user not found") -> "Bad Request: user not found"
        lower.contains("channel_private") -> "Bad Request: chat not found"
        lower.contains("message_id_invalid") -> "Bad Request: message identifier is not specified"
        else -> text
    }
}

private val FLOOD_WAIT = Regex("FLOOD_WAIT_(\\d+)", RegexOption.IGNORE_CASE)