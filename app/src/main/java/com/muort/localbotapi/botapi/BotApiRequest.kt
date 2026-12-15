package com.muort.localbotapi.botapi

import org.json.JSONArray
import org.json.JSONObject

/**
 * One Bot API call, no matter how the client encoded it.
 *
 * The cloud Bot API accepts `application/json`, `application/x-www-form-urlencoded`
 * and `multipart/form-data` for the same method, and so do we. Values are read from
 * the JSON body first and fall back to form fields, which is what frameworks such as
 * python-telegram-bot and aiogram expect when they upload a file.
 */
class BotApiRequest(
    private val params: Map<String, List<String>>,
    private val files: Map<String, String>
) {
    val json: JSONObject? by lazy {
        val raw = files["postData"] ?: form("postData") ?: return@lazy null
        runCatching { JSONObject(raw) }.getOrNull()
    }

    fun has(name: String): Boolean {
        val body = json
        if (body != null && body.has(name) && !body.isNull(name)) return true
        return params.containsKey(name)
    }

    fun string(name: String): String? {
        val body = json
        if (body != null && body.has(name) && !body.isNull(name)) {
            return body.optString(name).takeIf { body.opt(name) !is JSONObject && body.opt(name) !is JSONArray }
        }
        return form(name)
    }

    /** Raw text of a scalar, or the JSON text of an object/array (for reply_markup). */
    fun raw(name: String): String? {
        val body = json
        if (body != null && body.has(name) && !body.isNull(name)) {
            return body.opt(name)?.toString()
        }
        return form(name)
    }

    fun long(name: String): Long? = string(name)?.trim()?.toLongOrNull()

    fun int(name: String): Int? = string(name)?.trim()?.toIntOrNull()

    fun bool(name: String): Boolean? {
        val raw = string(name)?.trim()?.lowercase() ?: return null
        return when (raw) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> null
        }
    }

    fun array(name: String): JSONArray? {
        val body = json
        if (body != null && body.has(name) && !body.isNull(name)) {
            body.optJSONArray(name)?.let { return it }
        }
        val raw = form(name) ?: return null
        return runCatching { JSONArray(raw) }.getOrNull()
    }

    fun jsonObject(name: String): JSONObject? {
        val body = json
        if (body != null && body.has(name) && !body.isNull(name)) {
            body.optJSONObject(name)?.let { return it }
        }
        val raw = form(name) ?: return null
        return runCatching { JSONObject(raw) }.getOrNull()
    }

    fun stringList(name: String): List<String>? {
        val repeated = params[name]
        if (repeated != null && repeated.size > 1) {
            return repeated.map { it.trim() }.filter { it.isNotEmpty() }
        }
        val array = array(name) ?: return null
        val result = ArrayList<String>(array.length())
        for (index in 0 until array.length()) {
            val value = array.optString(index).trim()
            if (value.isNotEmpty()) result.add(value)
        }
        return result
    }

    /** File part uploaded as multipart, already staged by NanoHTTPD to a temp path. */
    fun filePath(name: String): String? {
        val path = files[name] ?: return null
        return path.takeIf { it.isNotBlank() && it != "null" }
    }

    private fun form(name: String): String? =
        params[name]?.firstOrNull()?.takeIf { it.isNotBlank() }
}