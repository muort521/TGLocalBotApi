package com.muort.localbotapi.botapi

import com.muort.localbotapi.net.TdClient
import org.json.JSONArray
import org.json.JSONObject

/**
 * Converts Bot API text formatting (`parse_mode` and explicit `entities`) into TDLib
 * `formattedText` objects. Bot API offsets and lengths are UTF-16 code units, which is
 * also what TDLib uses, so entity offsets pass through unchanged.
 */
object BotApiText {

    suspend fun formattedText(
        td: TdClient,
        text: String,
        parseMode: String?,
        entities: JSONArray?
    ): JSONObject {
        if (entities != null) {
            return fromEntities(text, entities)
        }
        if (text.length > 4096) {
            throw BotApiException(400, "Bad Request: text is too long")
        }
        return td.parseFormattedText(text, parseMode.orEmpty())
    }

    fun fromEntities(text: String, entities: JSONArray): JSONObject {
        val mapped = JSONArray()
        for (index in 0 until entities.length()) {
            val entity = entities.optJSONObject(index) ?: continue
            val type = entity.optString("type").trim().lowercase()
            val offset = entity.optInt("offset", -1)
            val length = entity.optInt("length", -1)
            if (offset < 0 || length <= 0) {
                throw BotApiException(400, "Bad Request: entity at index $index is invalid")
            }
            val tdType = mapEntityType(type, entity)
                ?: throw BotApiException(
                    400,
                    "Bad Request: entity at index $index has unsupported type \"$type\""
                )
            mapped.put(
                JSONObject()
                    .put("offset", offset)
                    .put("length", length)
                    .put("type", tdType)
            )
        }
        return JSONObject()
            .put("@type", "formattedText")
            .put("text", text)
            .put("entities", mapped)
    }

    private fun mapEntityType(type: String, entity: JSONObject): JSONObject? =
        when (type) {
            "bold" -> leaf("textEntityTypeBold")
            "italic" -> leaf("textEntityTypeItalic")
            "underline" -> leaf("textEntityTypeUnderline")
            "strikethrough" -> leaf("textEntityTypeStrikethrough")
            "spoiler" -> leaf("textEntityTypeSpoiler")
            "code" -> leaf("textEntityTypeCode")
            "pre" -> {
                val language = entity.optString("language")
                if (language.isBlank()) leaf("textEntityTypePre")
                else leaf("textEntityTypePreCode").put("language", language)
            }
            "blockquote" -> leaf("textEntityTypeBlockQuote")
            "expandable_blockquote" -> leaf("textEntityTypeExpandableBlockQuote")
            "text_link" -> {
                val url = entity.optString("url")
                if (url.isBlank()) null
                else leaf("textEntityTypeTextUrl").put("url", url)
            }
            "text_mention" -> {
                val userId = entity.optJSONObject("user")?.optLong("id", 0L)
                    ?.takeIf { it != 0L }
                    ?: entity.optLong("user_id", 0L).takeIf { it != 0L }
                    ?: return null
                leaf("textEntityTypeMentionName").put("user_id", userId)
            }
            "custom_emoji" -> {
                val id = entity.optString("custom_emoji_id").toLongOrNull() ?: return null
                leaf("textEntityTypeCustomEmoji").put("custom_emoji_id", id)
            }
            "mention" -> leaf("textEntityTypeMention")
            "hashtag" -> leaf("textEntityTypeHashtag")
            "cashtag" -> leaf("textEntityTypeCashtag")
            "bot_command" -> leaf("textEntityTypeBotCommand")
            "url" -> leaf("textEntityTypeUrl")
            "email" -> leaf("textEntityTypeEmailAddress")
            "phone_number" -> leaf("textEntityTypePhoneNumber")
            else -> null
        }

    private fun leaf(type: String): JSONObject = JSONObject().put("@type", type)
}