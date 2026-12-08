package com.muort.localbotapi.work

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.muort.localbotapi.config.BotConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class PendingAttachment(
    val id: String,
    val uriString: String,
    val stagedPath: String,
    val displayName: String,
    val mime: String,
    val size: Long,
    val intent: String, // media | document
) {
    val file: File get() = File(stagedPath)
    val kind: MediaKind
        get() = if (intent == "document") {
            MediaKind.DOCUMENT
        } else {
            MediaTypes.kindFor(displayName, mime)
        }
}

data class DirectoryFile(
    val name: String,
    val mime: String,
    val size: Long,
    val kind: MediaKind,
    val intent: String = "media"
)

data class DirectorySource(
    val id: String,
    val uriString: String,
    val label: String,
    val files: List<DirectoryFile> = emptyList(),
    val caption: String? = null,
    val loading: Boolean = true,
    val error: String? = null
) {
    val totalBytes: Long get() = files.sumOf { it.size }
}

object AttachmentStager {
    suspend fun stage(
        context: Context,
        uri: Uri,
        forceDocument: Boolean
    ): PendingAttachment = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var name = "file.bin"
        var size = 0L
        var mime = ""
        runCatching {
            resolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) name = cursor.getString(nameIndex)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
                }
            }
            mime = resolver.getType(uri).orEmpty()
        }
        val safeName = sanitize(name)
        if (mime.isBlank()) mime = MediaTypes.mimeFor(safeName)

        val dir = File(context.filesDir, "outbox/${UUID.randomUUID()}").apply { mkdirs() }
        val target = File(dir, safeName)
        try {
            resolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            } ?: throw IllegalArgumentException("Cannot open $safeName")
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
        if (!target.isFile) {
            dir.deleteRecursively()
            throw IllegalArgumentException("Cannot stage $safeName")
        }

        PendingAttachment(
            id = UUID.randomUUID().toString(),
            uriString = uri.toString(),
            stagedPath = target.absolutePath,
            displayName = safeName,
            mime = mime,
            size = target.length().takeIf { it > 0 } ?: size,
            intent = if (forceDocument) "document" else "media"
        )
    }

    fun cleanup(attachment: PendingAttachment) {
        runCatching { attachment.file.parentFile?.deleteRecursively() }
    }

    fun cleanupStale(context: Context) {
        val root = File(context.filesDir, "outbox")
        if (!root.isDirectory) return
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        root.listFiles()?.forEach { dir ->
            if (dir.lastModified() < cutoff) dir.deleteRecursively()
        }
    }

    private fun sanitize(name: String): String {
        val cleaned = name.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\u0000-\\u001f]"), "")
            .trim()
            .ifBlank { "file.bin" }
        return if (cleaned.length <= 120) cleaned else cleaned.take(116) + cleaned.takeLast(4)
    }
}

suspend fun scanDirectory(
    context: Context,
    uri: Uri,
    captionFileName: String
): DirectorySource = withContext(Dispatchers.IO) {
    val id = UUID.randomUUID().toString()
    val label = runCatching {
        androidx.documentfile.provider.DocumentFile.fromTreeUri(context, uri)?.name
    }.getOrNull().orEmpty().ifBlank { uri.lastPathSegment.orEmpty().ifBlank { "BotInbox" } }
    try {
        val config = BotConfig(workDirUri = uri.toString(), captionFileName = captionFileName)
        val workDir = WorkDir(context, config)
        val files = workDir.listEntries().map { entry ->
            DirectoryFile(
                name = entry.name,
                mime = entry.mime,
                size = entry.size,
                kind = MediaTypes.kindFor(entry.name, entry.mime),
                intent = "media"
            )
        }
        DirectorySource(
            id = id,
            uriString = uri.toString(),
            label = label,
            files = files,
            caption = workDir.readCaption(),
            loading = false
        )
    } catch (e: Exception) {
        DirectorySource(
            id = id,
            uriString = uri.toString(),
            label = label,
            loading = false,
            error = e.message ?: "Cannot read directory"
        )
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1024 && index < units.lastIndex) {
        value /= 1024
        index++
    }
    return if (index == 0 || value >= 100) {
        "${value.toInt()} ${units[index]}"
    } else {
        String.format(java.util.Locale.getDefault(), "%.1f %s", value, units[index])
    }
}
