package com.muort.localbotapi.data

import android.content.Context
import com.muort.localbotapi.config.ResolvedTarget
import com.muort.localbotapi.service.SendRequest
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class JournalAttachment(
    val name: String,
    val mime: String,
    val size: Long,
    val intent: String
)

data class JournalEntry(
    val requestId: String,
    val timestamp: Long,
    val text: String,
    val attachments: List<JournalAttachment>,
    val status: String,
    val error: String? = null
) {
    val timeLabel: String
        get() = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))
}

object ChatJournal {
    private const val MAX_ENTRIES = 200

    fun load(context: Context, target: ResolvedTarget): List<JournalEntry> {
        val file = journalFile(context, target)
        if (!file.isFile) return emptyList()
        return runCatching {
            file.readLines()
                .mapNotNull { line -> runCatching { decode(JSONObject(line)) }.getOrNull() }
                .takeLast(MAX_ENTRIES)
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun append(
        context: Context,
        target: ResolvedTarget,
        request: SendRequest,
        status: String,
        error: String? = null
    ) {
        val file = journalFile(context, target)
        file.parentFile?.mkdirs()
        val entry = JSONObject()
            .put("requestId", request.requestId)
            .put("timestamp", System.currentTimeMillis())
            .put("text", request.text)
            .put("status", status)
            .put("error", error ?: JSONObject.NULL)
            .put("attachments", JSONArray().apply {
                request.items.forEach { item ->
                    put(JSONObject()
                        .put("name", item.name)
                        .put("mime", item.mime)
                        .put("size", item.size)
                        .put("intent", item.intent))
                }
            })
        file.appendText(entry.toString() + "\n")

        // Keep the journal bounded. This only runs when the limit is exceeded.
        runCatching {
            val lines = file.readLines()
            if (lines.size > MAX_ENTRIES) {
                file.writeText(lines.takeLast(MAX_ENTRIES).joinToString("\n", postfix = "\n"))
            }
        }
    }

    fun clear(context: Context, target: ResolvedTarget) {
        journalFile(context, target).delete()
    }

    private fun journalFile(context: Context, target: ResolvedTarget): File {
        val root = File(context.filesDir, "journal")
        return File(
            root,
            listOf(
                target.credential.id,
                target.bot.id,
                target.chat.id,
                target.thread.id
            ).joinToString("/") { sanitize(it) } + ".jsonl"
        )
    }

    private fun sanitize(value: String): String =
        value.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "unknown" }

    private fun decode(json: JSONObject): JournalEntry {
        val attachments = ArrayList<JournalAttachment>()
        json.optJSONArray("attachments")?.let { array ->
            for (index in 0 until array.length()) {
                array.optJSONObject(index)?.let { item ->
                    attachments.add(
                        JournalAttachment(
                            name = item.optString("name"),
                            mime = item.optString("mime"),
                            size = item.optLong("size", 0L),
                            intent = item.optString("intent", "media")
                        )
                    )
                }
            }
        }
        return JournalEntry(
            requestId = json.optString("requestId"),
            timestamp = json.optLong("timestamp", System.currentTimeMillis()),
            text = json.optString("text"),
            attachments = attachments,
            status = json.optString("status", "sent"),
            error = if (json.isNull("error")) null else json.optString("error").takeIf { it.isNotBlank() }
        )
    }
}
