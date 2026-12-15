package com.muort.localbotapi.net

import android.content.Context
import com.muort.localbotapi.config.BotConfig
import com.muort.localbotapi.core.BotRuntime
import com.muort.localbotapi.work.MediaKind
import com.muort.localbotapi.work.MediaMetaReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

private data class StagedFile(val file: File, val cleanupDir: File?)

class TdSender(
    private val context: Context,
    private val config: BotConfig,
    private val td: TdClient
) {
    private val externalRoot: File
        get() = (context.getExternalFilesDir(null) ?: context.cacheDir)

    suspend fun sendText(
        text: String,
        target: SendTarget,
        replyMarkup: JSONObject? = null,
        replyToMessageId: Long? = null
    ): JSONObject {
        val clipped = clamp(text, 4096)
        val formatted = td.parseFormattedText(clipped, target.parseMode)
        val content = JSONObject()
            .put("@type", "inputMessageText")
            .put("text", formatted)
            .put("link_preview_options", JSONObject.NULL)
            .put("clear_draft", false)
        return td.sendMessage(
            target.chatId,
            target.threadId,
            content,
            target.disableNotification,
            target.protectContent,
            replyToMessageId,
            replyMarkup
        )
    }

    suspend fun sendSingle(
        kind: MediaKind,
        upload: UploadFile,
        caption: String?,
        target: SendTarget,
        replyMarkup: JSONObject? = null,
        replyToMessageId: Long? = null
    ): JSONObject = withContext(Dispatchers.IO) {
        val staged = stage(upload)
        try {
            val content = buildContent(
                kind,
                staged.file,
                upload.name,
                caption,
                target.parseMode
            )
            td.sendMessage(
                target.chatId,
                target.threadId,
                content,
                target.disableNotification,
                target.protectContent,
                replyToMessageId,
                replyMarkup
            )
        } finally {
            cleanup(staged)
        }
    }

    suspend fun sendAlbum(
        items: List<Pair<UploadFile, MediaKind>>,
        caption: String?,
        target: SendTarget
    ): JSONArray = withContext(Dispatchers.IO) {
        require(items.size in 2..10) { "A media group must contain 2 to 10 items" }
        val family = albumFamily(items.first().second)
        require(family != "single") { "Voice notes, animations and video notes cannot be sent as an album" }
        require(items.all { albumFamily(it.second) == family }) {
            "Documents and audio files can only be grouped with the same type"
        }

        val batchId = UUID.randomUUID().toString()
        val stagedFiles = ArrayList<StagedFile>()
        try {
            items.forEachIndexed { index, (upload, _) ->
                stagedFiles.add(stage(upload, "$batchId-$index"))
            }
            val contents = ArrayList<JSONObject>()
            items.forEachIndexed { index, (upload, kind) ->
                val captionForItem = if (index == items.lastIndex) caption else null
                contents.add(
                    buildContent(
                        kind,
                        stagedFiles[index].file,
                        upload.name,
                        captionForItem,
                        target.parseMode
                    )
                )
            }
            td.sendAlbum(
                target.chatId,
                target.threadId,
                contents,
                target.disableNotification,
                target.protectContent
            )
        } finally {
            stagedFiles.forEach { cleanup(it) }
        }
    }

    suspend fun getMe(): JSONObject = td.getMe()

    fun albumFamily(kind: MediaKind): String {
        return when (kind) {
            MediaKind.PHOTO, MediaKind.VIDEO -> "visual"
            MediaKind.AUDIO -> "audio"
            MediaKind.DOCUMENT -> "document"
            MediaKind.VOICE, MediaKind.ANIMATION, MediaKind.VIDEO_NOTE -> "single"
        }
    }

    private suspend fun buildContent(
        kind: MediaKind,
        file: File,
        displayName: String,
        caption: String?,
        parseMode: String
    ): JSONObject {
        val size = file.length()
        val captionText = caption?.trim()?.takeIf { it.isNotEmpty() }
        val formattedCaption = captionText?.let {
            td.parseFormattedText(clamp(it, 1024), parseMode)
        }
        val captionValue = formattedCaption ?: JSONObject.NULL
        val meta by lazy { MediaMetaReader.read(file.absolutePath, kind) }

        return when (kind) {
            MediaKind.PHOTO -> {
                if (size > 10L * 1024L * 1024L) {
                    throw TdException(400, "Photo exceeds the 10 MB limit; send it as a document")
                }
                val probe = meta
                val photo = JSONObject()
                    .put("@type", "inputPhoto")
                    .put("photo", inputFileLocal(file))
                    .put("thumbnail", JSONObject.NULL)
                    .put("video", JSONObject.NULL)
                    .put("added_sticker_file_ids", JSONArray())
                    .put("width", probe.width.coerceAtLeast(1))
                    .put("height", probe.height.coerceAtLeast(1))
                JSONObject()
                    .put("@type", "inputMessagePhoto")
                    .put("photo", photo)
                    .put("caption", captionValue)
                    .put("show_caption_above_media", false)
                    .put("self_destruct_type", JSONObject.NULL)
                    .put("has_spoiler", false)
            }

            MediaKind.VIDEO -> {
                val probe = meta
                val video = JSONObject()
                    .put("@type", "inputVideo")
                    .put("video", inputFileLocal(file))
                    .put("thumbnail", JSONObject.NULL)
                    .put("cover", JSONObject.NULL)
                    .put("start_timestamp", 0)
                    .put("added_sticker_file_ids", JSONArray())
                    .put("duration", probe.durationSeconds.coerceAtLeast(0))
                    .put("width", probe.width.coerceAtLeast(1))
                    .put("height", probe.height.coerceAtLeast(1))
                    .put("supports_streaming", true)
                JSONObject()
                    .put("@type", "inputMessageVideo")
                    .put("video", video)
                    .put("caption", captionValue)
                    .put("show_caption_above_media", false)
                    .put("self_destruct_type", JSONObject.NULL)
                    .put("has_spoiler", false)
            }

            MediaKind.AUDIO -> {
                val probe = meta
                val audio = JSONObject()
                    .put("@type", "inputAudio")
                    .put("audio", inputFileLocal(file))
                    .put("album_cover_thumbnail", JSONObject.NULL)
                    .put("duration", probe.durationSeconds.coerceAtLeast(0))
                    .put("title", probe.title)
                    .put("performer", probe.performer)
                JSONObject()
                    .put("@type", "inputMessageAudio")
                    .put("audio", audio)
                    .put("caption", captionValue)
            }

            MediaKind.VOICE -> {
                val probe = meta
                JSONObject()
                    .put("@type", "inputMessageVoiceNote")
                    .put("voice_note", inputFileLocal(file))
                    .put("duration", probe.durationSeconds.coerceAtLeast(0))
                    .put("waveform", "")
                    .put("caption", captionValue)
                    .put("self_destruct_type", JSONObject.NULL)
            }

            MediaKind.ANIMATION -> {
                val probe = meta
                val animation = JSONObject()
                    .put("@type", "inputAnimation")
                    .put("animation", inputFileLocal(file))
                    .put("thumbnail", JSONObject.NULL)
                    .put("added_sticker_file_ids", JSONArray())
                    .put("duration", probe.durationSeconds.coerceAtLeast(0))
                    .put("width", probe.width.coerceAtLeast(1))
                    .put("height", probe.height.coerceAtLeast(1))
                JSONObject()
                    .put("@type", "inputMessageAnimation")
                    .put("animation", animation)
                    .put("caption", captionValue)
                    .put("show_caption_above_media", false)
                    .put("has_spoiler", false)
            }

            MediaKind.VIDEO_NOTE -> {
                val probe = meta
                val length = probe.width.coerceAtLeast(probe.height).coerceIn(1, 640)
                JSONObject()
                    .put("@type", "inputMessageVideoNote")
                    .put("video_note", inputFileLocal(file))
                    .put("thumbnail", JSONObject.NULL)
                    .put("duration", probe.durationSeconds.coerceIn(0, 60))
                    .put("length", length)
                    .put("self_destruct_type", JSONObject.NULL)
            }

            MediaKind.DOCUMENT -> {
                val document = JSONObject()
                    .put("@type", "inputDocument")
                    .put("document", inputFileLocal(file))
                    .put("thumbnail", JSONObject.NULL)
                    .put("disable_content_type_detection", false)
                JSONObject()
                    .put("@type", "inputMessageDocument")
                    .put("document", document)
                    .put("caption", captionValue)
            }
        }
    }

    private fun inputFileLocal(file: File): JSONObject = JSONObject()
        .put("@type", "inputFileLocal")
        .put("path", file.absolutePath)

    private suspend fun stage(upload: UploadFile, batchId: String = UUID.randomUUID().toString()): StagedFile {
        return withContext(Dispatchers.IO) {
            val safeName = sanitize(upload.name.ifBlank { "file.bin" })
            val local = upload.localPath?.let { File(it) }
            if (local != null && local.isFile && local.name == safeName) {
                return@withContext StagedFile(local, null)
            }

            val base = if (upload.temporary && local?.parentFile != null) {
                local.parentFile
            } else {
                externalRoot
            }
            val dir = File(base, "td-upload-$batchId").apply { mkdirs() }
            if (!dir.isDirectory) throw TdException(-1, "Cannot create staging directory")
            val target = File(dir, safeName)

            if (local != null && local.isFile) {
                if (upload.temporary) {
                    val moved = runCatching {
                        Files.move(
                            local.toPath(),
                            target.toPath(),
                            StandardCopyOption.REPLACE_EXISTING
                        )
                    }.isSuccess
                    if (!moved) copyFile(local, target)
                } else {
                    val linked = runCatching {
                        Files.createLink(target.toPath(), local.toPath())
                    }.isSuccess
                    if (!linked) copyFile(local, target)
                }
            } else {
                upload.openStream().use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output, 64 * 1024) }
                }
            }
            if (!target.isFile || target.length() <= 0L) {
                dir.deleteRecursively()
                throw TdException(-1, "Cannot prepare ${upload.name}")
            }
            BotRuntime.log("Staged ${upload.name} (${target.length()} bytes) for TDLib upload")
            StagedFile(target, dir)
        }
    }

    private fun copyFile(source: File, target: File) {
        source.inputStream().use { input ->
            FileOutputStream(target).use { output -> input.copyTo(output, 64 * 1024) }
        }
    }

    private fun cleanup(staged: StagedFile) {
        staged.cleanupDir?.deleteRecursively()
    }

    private fun sanitize(name: String): String {
        val cleaned = name.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\u0000-\\u001f]"), "")
            .trim()
            .ifBlank { "file.bin" }
        return if (cleaned.length <= 120) cleaned else cleaned.take(116) + cleaned.takeLast(4)
    }

    private fun clamp(text: String, limit: Int): String {
        if (text.length <= limit) return text
        BotRuntime.log("Text longer than $limit characters was truncated")
        return text.take(limit - 1) + "…"
    }
}
