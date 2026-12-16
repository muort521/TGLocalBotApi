package com.muort.localbotapi.net

import android.content.Context
import com.muort.localbotapi.config.BotConfig
import com.muort.localbotapi.core.BotRuntime
import com.muort.localbotapi.work.MediaKind
import com.muort.localbotapi.work.MediaMeta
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

data class AlbumItem(
    val upload: UploadFile,
    val kind: MediaKind,
    val caption: JSONObject? = null,
    val showCaptionAbove: Boolean = false,
    val hasSpoiler: Boolean = false,
    val disableContentTypeDetection: Boolean = false,
    val remoteFileId: Int? = null,
    val metaOverride: MediaMeta? = null
)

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
    ): JSONObject {
        val captionText = caption?.trim()?.takeIf { it.isNotEmpty() }
        val formattedCaption = captionText?.let {
            td.parseFormattedText(clamp(it, 1024), target.parseMode)
        }
        return sendSingleFormatted(
            kind,
            upload,
            formattedCaption,
            target,
            replyMarkup,
            replyToMessageId
        )
    }

    suspend fun sendSingleFormatted(
        kind: MediaKind,
        upload: UploadFile,
        caption: JSONObject?,
        target: SendTarget,
        replyMarkup: JSONObject? = null,
        replyToMessageId: Long? = null,
        showCaptionAbove: Boolean = false,
        hasSpoiler: Boolean = false,
        disableContentTypeDetection: Boolean = false,
        remoteFileId: Int? = null,
        metaOverride: MediaMeta? = null
    ): JSONObject = withContext(Dispatchers.IO) {
        if (remoteFileId != null) {
            val content = buildContent(
                kind,
                upload.localPath?.let { File(it) } ?: File("/dev/null"),
                upload.name,
                null,
                target.parseMode,
                caption,
                showCaptionAbove,
                hasSpoiler,
                disableContentTypeDetection,
                remoteFileId,
                metaOverride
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
        } else {
            val staged = stage(upload)
            try {
                val content = buildContent(
                    kind,
                    staged.file,
                    upload.name,
                    null,
                    target.parseMode,
                    caption,
                    showCaptionAbove,
                    hasSpoiler,
                    disableContentTypeDetection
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
    }

    suspend fun sendAlbum(
        items: List<Pair<UploadFile, MediaKind>>,
        caption: String?,
        target: SendTarget
    ): JSONArray {
        val captionText = caption?.trim()?.takeIf { it.isNotEmpty() }
        val formattedCaption = captionText?.let {
            td.parseFormattedText(clamp(it, 1024), target.parseMode)
        }
        val prepared = items.mapIndexed { index, (upload, kind) ->
            AlbumItem(
                upload = upload,
                kind = kind,
                caption = if (index == items.lastIndex) formattedCaption else null
            )
        }
        return sendAlbumFormatted(prepared, target)
    }

    suspend fun sendAlbumFormatted(
        items: List<AlbumItem>,
        target: SendTarget,
        replyToMessageId: Long? = null
    ): JSONArray = withContext(Dispatchers.IO) {
        require(items.size in 2..10) { "A media group must contain 2 to 10 items" }
        val family = albumFamily(items.first().kind)
        require(family != "single") { "Voice notes, animations and video notes cannot be sent as an album" }
        require(items.all { albumFamily(it.kind) == family }) {
            "Documents and audio files can only be grouped with the same type"
        }

        val batchId = UUID.randomUUID().toString()
        val stagedFiles = ArrayList<StagedFile?>()
        try {
            items.forEachIndexed { index, item ->
                if (item.remoteFileId != null) {
                    stagedFiles.add(null)
                } else {
                    stagedFiles.add(stage(item.upload, "$batchId-$index"))
                }
            }
            val contents = ArrayList<JSONObject>()
            items.forEachIndexed { index, item ->
                val staged = stagedFiles[index]
                contents.add(
                    buildContent(
                        item.kind,
                        staged?.file ?: item.upload.localPath?.let { File(it) } ?: File("/dev/null"),
                        item.upload.name,
                        null,
                        target.parseMode,
                        item.caption,
                        item.showCaptionAbove,
                        item.hasSpoiler,
                        item.disableContentTypeDetection,
                        item.remoteFileId,
                        item.metaOverride
                    )
                )
            }
            td.sendAlbum(
                target.chatId,
                target.threadId,
                contents,
                target.disableNotification,
                target.protectContent,
                replyToMessageId
            )
        } finally {
            stagedFiles.forEach { it?.let { staged -> cleanup(staged) } }
        }
    }

    suspend fun sendSticker(
        upload: UploadFile,
        width: Int,
        height: Int,
        emoji: String,
        target: SendTarget,
        replyMarkup: JSONObject? = null,
        replyToMessageId: Long? = null,
        remoteFileId: Int? = null
    ): JSONObject = withContext(Dispatchers.IO) {
        val content = JSONObject()
            .put("@type", "inputMessageSticker")
            .put(
                "sticker",
                JSONObject()
                    .put("@type", "inputSticker")
                    .put(
                        "sticker",
                        if (remoteFileId != null) inputFileId(remoteFileId)
                        else {
                            // Local sticker is staged below.
                            JSONObject().put("@type", "inputFileLocal")
                        }
                    )
                    .put("thumbnail", JSONObject.NULL)
                    .put("width", width.coerceAtLeast(1))
                    .put("height", height.coerceAtLeast(1))
            )
            .put("emoji", emoji.ifBlank { "🙂" })
        if (remoteFileId != null) {
            td.sendMessage(
                target.chatId,
                target.threadId,
                content,
                target.disableNotification,
                target.protectContent,
                replyToMessageId,
                replyMarkup
            )
        } else {
            val staged = stage(upload)
            try {
                content.getJSONObject("sticker").put("sticker", inputFileLocal(staged.file))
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
        parseMode: String,
        formattedCaption: JSONObject? = null,
        showCaptionAbove: Boolean = false,
        hasSpoiler: Boolean = false,
        disableContentTypeDetection: Boolean = false,
        remoteFileId: Int? = null,
        metaOverride: MediaMeta? = null
    ): JSONObject {
        val size = file.length()
        val captionText = caption?.trim()?.takeIf { it.isNotEmpty() }
        val captionValue: Any = formattedCaption
            ?: captionText?.let { td.parseFormattedText(clamp(it, 1024), parseMode) }
            ?: JSONObject.NULL
        val meta by lazy {
            metaOverride ?: if (remoteFileId != null) MediaMeta()
            else MediaMetaReader.read(file.absolutePath, kind)
        }

        return when (kind) {
            MediaKind.PHOTO -> {
                if (size > 10L * 1024L * 1024L) {
                    throw TdException(400, "Photo exceeds the 10 MB limit; send it as a document")
                }
                val probe = meta
                val photo = JSONObject()
                    .put("@type", "inputPhoto")
                    .put("photo", inputFile(file, remoteFileId))
                    .put("thumbnail", JSONObject.NULL)
                    .put("video", JSONObject.NULL)
                    .put("added_sticker_file_ids", JSONArray())
                    .put("width", probe.width.coerceAtLeast(1))
                    .put("height", probe.height.coerceAtLeast(1))
                JSONObject()
                    .put("@type", "inputMessagePhoto")
                    .put("photo", photo)
                    .put("caption", captionValue)
                    .put("show_caption_above_media", showCaptionAbove)
                    .put("self_destruct_type", JSONObject.NULL)
                    .put("has_spoiler", hasSpoiler)
            }

            MediaKind.VIDEO -> {
                val probe = meta
                val video = JSONObject()
                    .put("@type", "inputVideo")
                    .put("video", inputFile(file, remoteFileId))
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
                    .put("show_caption_above_media", showCaptionAbove)
                    .put("self_destruct_type", JSONObject.NULL)
                    .put("has_spoiler", hasSpoiler)
            }

            MediaKind.AUDIO -> {
                val probe = meta
                val audio = JSONObject()
                    .put("@type", "inputAudio")
                    .put("audio", inputFile(file, remoteFileId))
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
                    .put("voice_note", inputFile(file, remoteFileId))
                    .put("duration", probe.durationSeconds.coerceAtLeast(0))
                    .put("waveform", "")
                    .put("caption", captionValue)
                    .put("self_destruct_type", JSONObject.NULL)
            }

            MediaKind.ANIMATION -> {
                val probe = meta
                val animation = JSONObject()
                    .put("@type", "inputAnimation")
                    .put("animation", inputFile(file, remoteFileId))
                    .put("thumbnail", JSONObject.NULL)
                    .put("added_sticker_file_ids", JSONArray())
                    .put("duration", probe.durationSeconds.coerceAtLeast(0))
                    .put("width", probe.width.coerceAtLeast(1))
                    .put("height", probe.height.coerceAtLeast(1))
                JSONObject()
                    .put("@type", "inputMessageAnimation")
                    .put("animation", animation)
                    .put("caption", captionValue)
                    .put("show_caption_above_media", showCaptionAbove)
                    .put("has_spoiler", hasSpoiler)
            }

            MediaKind.VIDEO_NOTE -> {
                val probe = meta
                val length = probe.width.coerceAtLeast(probe.height).coerceIn(1, 640)
                JSONObject()
                    .put("@type", "inputMessageVideoNote")
                    .put("video_note", inputFile(file, remoteFileId))
                    .put("thumbnail", JSONObject.NULL)
                    .put("duration", probe.durationSeconds.coerceIn(0, 60))
                    .put("length", length)
                    .put("self_destruct_type", JSONObject.NULL)
            }

            MediaKind.DOCUMENT -> {
                val document = JSONObject()
                    .put("@type", "inputDocument")
                    .put("document", inputFile(file, remoteFileId))
                    .put("thumbnail", JSONObject.NULL)
                    .put("disable_content_type_detection", disableContentTypeDetection)
                JSONObject()
                    .put("@type", "inputMessageDocument")
                    .put("document", document)
                    .put("caption", captionValue)
            }
        }
    }

    private fun inputFile(file: File, remoteFileId: Int?): JSONObject =
        if (remoteFileId != null) inputFileId(remoteFileId) else inputFileLocal(file)

    private fun inputFileId(id: Int): JSONObject = JSONObject()
        .put("@type", "inputFileId")
        .put("id", id)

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


