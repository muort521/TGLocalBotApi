package com.muort.localbotapi.work

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.muort.localbotapi.config.BotConfig
import com.muort.localbotapi.core.BotRuntime
import com.muort.localbotapi.net.UploadFile
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class WorkEntry(
    private val resolver: ContentResolver,
    val doc: DocumentFile,
    val name: String,
    val mime: String,
    val size: Long
) {
    fun openStream(): InputStream =
        resolver.openInputStream(doc.uri) ?: throw IOException("Cannot open $name")

    private val localPath: String? = if (doc.uri.scheme == "file") {
        runCatching {
            File(doc.uri.path ?: "").takeIf { it.isFile }?.absolutePath
        }.getOrNull()
    } else {
        null
    }

    fun uploadFile(): UploadFile = UploadFile(
        name = name,
        mimeType = mime,
        length = if (size > 0) size else -1L,
        localPath = localPath
    ) { openStream() }
}

class WorkDir(context: Context, private val config: BotConfig) {

    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    val root: DocumentFile = resolveRoot()

    val displayName: String
        get() = root.name ?: "BotInbox"

    private fun resolveRoot(): DocumentFile {
        val uriString = config.workDirUri
        if (uriString.isNotBlank()) {
            try {
                val tree = DocumentFile.fromTreeUri(appContext, Uri.parse(uriString))
                if (tree != null && tree.exists() && tree.canRead()) {
                    return tree
                }
                BotRuntime.log("Work directory is unavailable, falling back to the app inbox")
            } catch (e: Exception) {
                BotRuntime.log("Work directory error: ${e.message}; using the app inbox")
            }
        }

        val base = appContext.getExternalFilesDir(null) ?: appContext.filesDir
        val dir = File(base, "BotInbox")
        if (!dir.exists()) dir.mkdirs()
        return DocumentFile.fromFile(dir)
    }

    private fun captionFileName(): String = config.captionFileName.ifBlank { "message.md" }

    fun listEntries(): List<WorkEntry> {
        val captionName = captionFileName()
        val entries = ArrayList<WorkEntry>()
        for (doc in root.listFiles()) {
            if (!doc.isFile) continue
            val name = doc.name ?: continue
            if (name.startsWith(".")) continue
            if (name.equals(captionName, ignoreCase = true)) continue
            val mime = doc.type?.takeIf { it.isNotBlank() } ?: MediaTypes.mimeFor(name)
            entries.add(WorkEntry(resolver, doc, name, mime, sizeOf(doc)))
        }
        entries.sortWith(Comparator { a, b -> naturalCompare(a.name, b.name) })
        return entries
    }

    private fun sizeOf(doc: DocumentFile): Long {
        val direct = doc.length()
        if (direct > 0) return direct
        return try {
            resolver.query(doc.uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (index >= 0 && !cursor.isNull(index)) cursor.getLong(index) else 0L
                } else {
                    0L
                }
            } ?: 0L
        } catch (_: Exception) {
            0L
        }
    }

    fun findEntry(rawName: String): WorkEntry? {
        val name = rawName.trim()
            .removePrefix("workdir:")
            .removePrefix("./")
        if (name.isEmpty() || name.contains('/') || name.contains('\\') || name == "..") {
            return null
        }
        return listEntries().firstOrNull { it.name == name }
    }

    fun readCaption(): String? {
        val captionName = captionFileName()
        val doc = root.listFiles().firstOrNull {
            it.isFile && it.name?.equals(captionName, ignoreCase = true) == true
        } ?: return null

        return try {
            resolver.openInputStream(doc.uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                reader.readText().removePrefix("\uFEFF").trim().takeIf { it.isNotEmpty() }
            }
        } catch (e: Exception) {
            BotRuntime.log("Cannot read $captionName: ${e.message}")
            null
        }
    }

    fun archive(entries: List<WorkEntry>, moveCaption: Boolean = false) {
        if (!config.moveAfterSend) return

        val sentDir = root.listFiles().firstOrNull {
            it.isDirectory && it.name?.equals("sent", ignoreCase = true) == true
        } ?: root.createDirectory("sent")

        if (sentDir == null || !sentDir.isDirectory) {
            BotRuntime.log("Cannot create the sent/ directory")
            return
        }

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        entries.forEach { entry ->
            copyToSent(entry.doc, sentDir, "$stamp-${entry.name}", entry.mime)
        }

        if (moveCaption) {
            val captionName = captionFileName()
            root.listFiles().firstOrNull {
                it.isFile && it.name?.equals(captionName, ignoreCase = true) == true
            }?.let { doc ->
                copyToSent(doc, sentDir, "$stamp-$captionName", doc.type ?: "text/markdown")
            }
        }
    }

    private fun copyToSent(source: DocumentFile, sentDir: DocumentFile, targetName: String, mime: String) {
        val existing = sentDir.listFiles().mapNotNull { it.name }.toSet()
        val name = uniqueName(existing, targetName)
        val target = sentDir.createFile(mime.ifBlank { "application/octet-stream" }, name)
        if (target == null) {
            BotRuntime.log("Cannot archive ${source.name}")
            return
        }

        try {
            val input = resolver.openInputStream(source.uri)
                ?: throw IOException("Cannot open source")
            input.use { sourceStream ->
                val output = resolver.openOutputStream(target.uri)
                    ?: throw IOException("Cannot open target")
                output.use { targetStream -> sourceStream.copyTo(targetStream) }
            }
            if (!source.delete()) {
                BotRuntime.log("Archived ${source.name}, but could not delete the original")
            }
        } catch (e: Exception) {
            BotRuntime.log("Archive failed for ${source.name}: ${e.message}")
            target.delete()
        }
    }

    private fun uniqueName(existing: Set<String>, name: String): String {
        if (name !in existing) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        var index = 2
        while (true) {
            val candidate = "$base ($index)$extension"
            if (candidate !in existing) return candidate
            index++
        }
    }

    private fun naturalCompare(a: String, b: String): Int {
        val left = a.lowercase(Locale.ROOT)
        val right = b.lowercase(Locale.ROOT)
        var i = 0
        var j = 0
        while (i < left.length && j < right.length) {
            val leftChar = left[i]
            val rightChar = right[j]
            if (leftChar.isDigit() && rightChar.isDigit()) {
                var leftEnd = i
                while (leftEnd < left.length && left[leftEnd].isDigit()) leftEnd++
                var rightEnd = j
                while (rightEnd < right.length && right[rightEnd].isDigit()) rightEnd++

                val leftNumber = left.substring(i, leftEnd).trimStart('0').ifEmpty { "0" }
                val rightNumber = right.substring(j, rightEnd).trimStart('0').ifEmpty { "0" }
                if (leftNumber.length != rightNumber.length) {
                    return leftNumber.length - rightNumber.length
                }
                val compare = leftNumber.compareTo(rightNumber)
                if (compare != 0) return compare
                i = leftEnd
                j = rightEnd
            } else {
                if (leftChar != rightChar) return leftChar.compareTo(rightChar)
                i++
                j++
            }
        }
        return (left.length - i) - (right.length - j)
    }
}
