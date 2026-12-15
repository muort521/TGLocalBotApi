package com.muort.localbotapi.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Resolves official Telegram Bot API direct file links (valid for about one hour). */
object TelegramFileLinks {
    suspend fun officialFileUrl(token: String, fileId: String): String? =
        withContext(Dispatchers.IO) {
            val botToken = token.trim()
            val id = fileId.trim()
            if (botToken.isBlank() || id.isBlank()) return@withContext null
            try {
                val url = URL(
                    "https://api.telegram.org/bot$botToken/getFile?file_id=" +
                        URLEncoder.encode(id, "UTF-8")
                )
                val body = (url.openConnection() as HttpURLConnection).let { connection ->
                    connection.requestMethod = "GET"
                    connection.connectTimeout = 15_000
                    connection.readTimeout = 20_000
                    connection.setRequestProperty("Accept", "application/json")
                    try {
                        val code = connection.responseCode
                        (if (code in 200..299) connection.inputStream else connection.errorStream)
                            ?.bufferedReader()
                            ?.use { it.readText() }
                            .orEmpty()
                    } finally {
                        connection.disconnect()
                    }
                }
                val json = runCatching { JSONObject(body) }.getOrNull() ?: return@withContext null
                if (!json.optBoolean("ok", false)) return@withContext null
                val filePath = json.optJSONObject("result")
                    ?.optString("file_path")
                    .orEmpty()
                    .trim()
                if (filePath.isBlank()) return@withContext null
                val encodedPath = filePath.split('/').joinToString("/") { segment ->
                    URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
                }
                "https://api.telegram.org/file/bot$botToken/$encodedPath"
            } catch (_: Exception) {
                null
            }
        }
}