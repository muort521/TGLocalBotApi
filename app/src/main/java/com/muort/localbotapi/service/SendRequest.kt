package com.muort.localbotapi.service

import com.muort.localbotapi.config.ActiveSelection
import org.json.JSONArray
import org.json.JSONObject

data class SendRequest(
    val requestId: String,
    val target: ActiveSelection,
    val text: String,
    val textMode: String,
    val items: List<SendRequestItem>,
    val parseMode: String,
    val disableNotification: Boolean,
    val protectContent: Boolean
) {
    fun toJson(): JSONObject = JSONObject()
        .put("requestId", requestId)
        .put("target", JSONObject()
            .put("credentialId", target.credentialId ?: JSONObject.NULL)
            .put("botId", target.botId ?: JSONObject.NULL)
            .put("chatId", target.chatId ?: JSONObject.NULL)
            .put("threadId", target.threadId ?: JSONObject.NULL))
        .put("text", text)
        .put("textMode", textMode)
        .put("items", JSONArray().apply { items.forEach { put(it.toJson()) } })
        .put("parseMode", parseMode)
        .put("disableNotification", disableNotification)
        .put("protectContent", protectContent)

    companion object {
        fun fromJson(raw: String): SendRequest {
            val json = JSONObject(raw)
            val targetJson = json.optJSONObject("target") ?: JSONObject()
            val items = ArrayList<SendRequestItem>()
            json.optJSONArray("items")?.let { array ->
                for (index in 0 until array.length()) {
                    array.optJSONObject(index)?.let { items.add(SendRequestItem.fromJson(it)) }
                }
            }
            return SendRequest(
                requestId = json.optString("requestId"),
                target = ActiveSelection(
                    credentialId = if (targetJson.isNull("credentialId")) null else targetJson.optString("credentialId").takeIf { it.isNotBlank() },
                    botId = if (targetJson.isNull("botId")) null else targetJson.optString("botId").takeIf { it.isNotBlank() },
                    chatId = if (targetJson.isNull("chatId")) null else targetJson.optString("chatId").takeIf { it.isNotBlank() },
                    threadId = if (targetJson.isNull("threadId")) null else targetJson.optString("threadId").takeIf { it.isNotBlank() }
                ),
                text = json.optString("text"),
                textMode = json.optString("textMode", "caption"),
                items = items,
                parseMode = json.optString("parseMode"),
                disableNotification = json.optBoolean("disableNotification", false),
                protectContent = json.optBoolean("protectContent", false)
            )
        }
    }
}

data class SendRequestItem(
    val source: String,       // staged | directory
    val path: String = "",
    val treeUri: String = "",
    val name: String,
    val mime: String,
    val size: Long,
    val intent: String        // media | document
) {
    fun toJson(): JSONObject = JSONObject()
        .put("source", source)
        .put("path", path)
        .put("treeUri", treeUri)
        .put("name", name)
        .put("mime", mime)
        .put("size", size)
        .put("intent", intent)

    companion object {
        fun fromJson(json: JSONObject): SendRequestItem = SendRequestItem(
            source = json.optString("source", "staged"),
            path = json.optString("path"),
            treeUri = json.optString("treeUri"),
            name = json.optString("name"),
            mime = json.optString("mime"),
            size = json.optLong("size", 0L),
            intent = json.optString("intent", "media")
        )
    }
}
