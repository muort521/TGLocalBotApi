package com.muort.localbotapi.botapi

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * Maps Bot API `reply_markup` objects to TDLib `ReplyMarkup`.
 *
 * Only the markup that Telegram bots can actually produce is covered: inline keyboards,
 * reply keyboards, force reply and keyboard removal. Anything unknown is dropped instead
 * of failing the whole send.
 */
object ReplyMarkupMapper {

    fun map(markup: JSONObject?): JSONObject? {
        if (markup == null) return null
        return when {
            markup.has("inline_keyboard") -> inlineKeyboard(markup.optJSONArray("inline_keyboard"))
            markup.has("keyboard") -> replyKeyboard(markup)
            markup.optBoolean("remove_keyboard", false) -> JSONObject()
                .put("@type", "replyMarkupRemoveKeyboard")
                .put("is_personal", false)

            markup.optBoolean("force_reply", false) -> JSONObject()
                .put("@type", "replyMarkupForceReply")
                .put("is_personal", false)
                .put("input_field_placeholder", markup.optString("input_field_placeholder"))

            else -> null
        }
    }

    fun parse(raw: String?): JSONObject? {
        if (raw.isNullOrBlank()) return null
        return runCatching { JSONObject(raw) }.getOrNull()
    }

    private fun inlineKeyboard(rows: JSONArray?): JSONObject {
        val result = JSONArray()
        if (rows != null) {
            for (rowIndex in 0 until rows.length()) {
                val row = rows.optJSONArray(rowIndex) ?: continue
                val buttons = JSONArray()
                for (buttonIndex in 0 until row.length()) {
                    val button = row.optJSONObject(buttonIndex) ?: continue
                    val mapped = inlineButton(button) ?: continue
                    buttons.put(mapped)
                }
                if (buttons.length() > 0) result.put(buttons)
            }
        }
        return JSONObject()
            .put("@type", "replyMarkupInlineKeyboard")
            .put("rows", result)
            .put("force_reply", false)
    }

    private fun inlineButton(button: JSONObject): JSONObject? {
        val text = button.optString("text").ifBlank { return null }
        val type = when {
            button.has("callback_data") -> JSONObject()
                .put("@type", "inlineKeyboardButtonTypeCallback")
                .put(
                    "data",
                    Base64.encodeToString(
                        button.optString("callback_data").toByteArray(Charsets.UTF_8),
                        Base64.NO_WRAP
                    )
                )

            button.has("url") -> JSONObject()
                .put("@type", "inlineKeyboardButtonTypeUrl")
                .put("url", button.optString("url"))

            button.has("login_url") -> {
                val login = button.optJSONObject("login_url") ?: JSONObject()
                JSONObject()
                    .put("@type", "inlineKeyboardButtonTypeLoginUrl")
                    .put("url", login.optString("url"))
                    .put("id", 0L)
                    .put("forward_text", login.optString("forward_text"))
            }

            button.has("switch_inline_query_current_chat") -> JSONObject()
                .put("@type", "inlineKeyboardButtonTypeSwitchInline")
                .put("query", button.optString("switch_inline_query_current_chat"))
                .put("target_chat", JSONObject().put("@type", "targetChatCurrent"))

            button.has("switch_inline_query") -> JSONObject()
                .put("@type", "inlineKeyboardButtonTypeSwitchInline")
                .put("query", button.optString("switch_inline_query"))
                .put(
                    "target_chat",
                    JSONObject()
                        .put("@type", "targetChatChosen")
                        .put(
                            "types",
                            JSONObject()
                                .put("allow_user_chats", true)
                                .put("allow_bot_chats", true)
                                .put("allow_group_chats", true)
                                .put("allow_channel_chats", true)
                        )
                )

            button.has("web_app") -> JSONObject()
                .put("@type", "inlineKeyboardButtonTypeWebApp")
                .put("url", button.optJSONObject("web_app")?.optString("url").orEmpty())

            button.has("copy_text") -> JSONObject()
                .put("@type", "inlineKeyboardButtonTypeCopyText")
                .put("text", button.optJSONObject("copy_text")?.optString("text").orEmpty())

            button.optBoolean("pay", false) -> JSONObject()
                .put("@type", "inlineKeyboardButtonTypeBuy")

            else -> return null
        }
        return JSONObject()
            .put("@type", "inlineKeyboardButton")
            .put("text", text)
            .put("type", type)
    }

    private fun replyKeyboard(markup: JSONObject): JSONObject? {
        val rows = markup.optJSONArray("keyboard") ?: return null
        val mappedRows = JSONArray()
        for (rowIndex in 0 until rows.length()) {
            val row = rows.optJSONArray(rowIndex) ?: continue
            val buttons = JSONArray()
            for (buttonIndex in 0 until row.length()) {
                val button = row.optJSONObject(buttonIndex) ?: continue
                val text = button.optString("text")
                if (text.isBlank()) continue
                val type = when {
                    button.optBoolean("request_contact", false) -> JSONObject()
                        .put("@type", "keyboardButtonTypeRequestPhoneNumber")

                    button.optBoolean("request_location", false) -> JSONObject()
                        .put("@type", "keyboardButtonTypeRequestLocation")

                    button.has("web_app") -> JSONObject()
                        .put("@type", "keyboardButtonTypeWebApp")
                        .put("url", button.optJSONObject("web_app")?.optString("url").orEmpty())

                    else -> JSONObject().put("@type", "keyboardButtonTypeText")
                }
                buttons.put(
                    JSONObject()
                        .put("@type", "keyboardButton")
                        .put("text", text)
                        .put("type", type)
                )
            }
            if (buttons.length() > 0) mappedRows.put(buttons)
        }
        if (mappedRows.length() == 0) return null
        return JSONObject()
            .put("@type", "replyMarkupShowKeyboard")
            .put("rows", mappedRows)
            .put("is_persistent", markup.optBoolean("is_persistent", false))
            .put("resize_keyboard", markup.optBoolean("resize_keyboard", false))
            .put("one_time", markup.optBoolean("one_time_keyboard", false))
            .put("is_personal", false)
            .put("force_reply", false)
            .put("input_field_placeholder", markup.optString("input_field_placeholder"))
    }
}