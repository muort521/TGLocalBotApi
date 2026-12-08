package com.muort.localbotapi.work

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.muort.localbotapi.R
import com.muort.localbotapi.config.BotConfig
import com.muort.localbotapi.config.ResolvedTarget
import com.muort.localbotapi.core.BotRuntime
import com.muort.localbotapi.net.SendTarget
import com.muort.localbotapi.net.TdClient
import com.muort.localbotapi.net.TdSender
import com.muort.localbotapi.net.UploadFile
import com.muort.localbotapi.service.SendRequest
import com.muort.localbotapi.service.SendRequestItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Sends an immutable manual request. Directory items stream from SAF, staged files
 * come from the app's private outbox. The class deliberately does not read the current
 * ConfigStore: the request target and caption are snapshots taken when the user pressed Send.
 */
class ManualSender(
    private val context: Context,
    private val config: BotConfig,
    private val td: TdClient,
    private val target: ResolvedTarget
) {
    private val sender = TdSender(context, config, td)
    private val sendTarget = SendTarget(
        chatId = target.chat.chatId,
        threadId = target.thread.threadId,
        parseMode = config.parseMode,
        disableNotification = config.disableNotification,
        protectContent = config.protectContent
    )

    suspend fun send(
        request: SendRequest,
        onProgress: (String) -> Unit = {}
    ): SendSummary = withContext(Dispatchers.IO) {
        val items = request.items.map { buildItem(it) }
        val rawText = request.text.trim()
        val separateText = request.textMode == "separate"

        if (items.isEmpty() && rawText.isEmpty()) {
            throw IllegalArgumentException(context.getString(R.string.error_message_empty))
        }

        var textMessage = false
        if (separateText && rawText.isNotEmpty()) {
            onProgress(context.getString(R.string.status_sending_text))
            sender.sendText(rawText, sendTarget)
            textMessage = true
            BotRuntime.log("Caption sent as a separate text message (${rawText.length} chars)")
        }

        if (items.isEmpty()) {
            if (!separateText && rawText.isNotEmpty()) {
                onProgress(context.getString(R.string.status_sending_text))
                sender.sendText(rawText, sendTarget)
                textMessage = true
            }
            return@withContext SendSummary(files = 0, albums = 0, textMessage = textMessage)
        }

        val caption = if (separateText) null else rawText.takeIf { it.isNotEmpty() }
        val batches = buildBatches(items)
        var sentFiles = 0
        var mediaMessages = 0

        batches.forEachIndexed { index, batch ->
            val isLast = index == batches.lastIndex
            val captionForBatch = if (isLast) caption else null
            if (batch.size == 1) {
                val item = batch.first()
                onProgress(context.getString(R.string.status_sending_file, item.name, item.kind.method))
                sender.sendSingle(item.kind, item.upload, captionForBatch, sendTarget)
                BotRuntime.log("Sent ${item.name} via ${item.kind.method}")
            } else {
                onProgress(
                    context.getString(
                        R.string.status_sending_batch,
                        index + 1,
                        batches.size,
                        batch.size
                    )
                )
                sender.sendAlbum(
                    batch.map { it.upload to it.kind },
                    captionForBatch,
                    sendTarget
                )
                BotRuntime.log("Media group ${index + 1}/${batches.size} sent (${batch.size} files)")
            }
            sentFiles += batch.size
            mediaMessages++
        }

        SendSummary(files = sentFiles, albums = mediaMessages, textMessage = textMessage)
    }

    private fun buildItem(item: SendRequestItem): SendItem {
        val upload = when (item.source) {
            "directory" -> {
                val tree = DocumentFile.fromTreeUri(context, Uri.parse(item.treeUri))
                    ?: throw IllegalArgumentException("Cannot open directory source")
                val doc = tree.findFile(item.name)
                    ?: throw IllegalArgumentException("File not found in the directory: ${item.name}")
                val entry = WorkEntry(
                    resolver = context.contentResolver,
                    doc = doc,
                    name = item.name,
                    mime = item.mime.ifBlank { MediaTypes.mimeFor(item.name) },
                    size = item.size.takeIf { it > 0L } ?: doc.length()
                )
                entry.uploadFile()
            }

            else -> {
                val file = File(item.path)
                if (!file.isFile) throw IllegalArgumentException("Staged file is missing: ${item.name}")
                UploadFile.fromFile(
                    file = file,
                    name = item.name,
                    mimeType = item.mime.ifBlank { MediaTypes.mimeFor(item.name) },
                    temporary = false
                )
            }
        }

        var kind = if (item.intent == "document") {
            MediaKind.DOCUMENT
        } else {
            MediaTypes.kindFor(item.name, item.mime)
        }
        val actualSize = upload.length.takeIf { it > 0L } ?: item.size
        if (kind == MediaKind.PHOTO && actualSize > 10L * 1024L * 1024L) {
            BotRuntime.log("${item.name} is larger than 10 MB; sending as a document")
            kind = MediaKind.DOCUMENT
        }
        return SendItem(upload, kind, item.name, actualSize)
    }

    private data class SendItem(
        val upload: UploadFile,
        val kind: MediaKind,
        val name: String,
        val size: Long
    )

    private enum class AlbumFamily { VISUAL, AUDIO, DOCUMENT, SINGLE }

    private fun familyOf(kind: MediaKind): AlbumFamily = when (kind) {
        MediaKind.PHOTO, MediaKind.VIDEO -> AlbumFamily.VISUAL
        MediaKind.AUDIO -> AlbumFamily.AUDIO
        MediaKind.DOCUMENT -> AlbumFamily.DOCUMENT
        MediaKind.VOICE, MediaKind.ANIMATION, MediaKind.VIDEO_NOTE -> AlbumFamily.SINGLE
    }

    private fun buildBatches(items: List<SendItem>): List<List<SendItem>> {
        val segments = ArrayList<List<SendItem>>()
        var segment = ArrayList<SendItem>()
        var family: AlbumFamily? = null

        for (item in items) {
            val itemFamily = familyOf(item.kind)
            if (segment.isNotEmpty() && itemFamily != family) {
                segments.add(segment)
                segment = ArrayList()
            }
            family = itemFamily
            segment.add(item)
        }
        if (segment.isNotEmpty()) segments.add(segment)

        val batches = ArrayList<List<SendItem>>()
        for (segmentItems in segments) {
            val segmentFamily = segmentItems.firstOrNull()?.let { familyOf(it.kind) }
            if (segmentFamily == AlbumFamily.SINGLE) {
                segmentItems.forEach { batches.add(listOf(it)) }
                continue
            }
            val chunks = segmentItems.chunked(10).toMutableList()
            if (chunks.size > 1 && chunks.last().size == 1) {
                val last = chunks.removeAt(chunks.lastIndex)
                val previous = chunks.removeAt(chunks.lastIndex)
                chunks.add(previous.dropLast(1))
                chunks.add(previous.takeLast(1) + last)
            }
            batches.addAll(chunks)
        }
        return batches
    }
}
