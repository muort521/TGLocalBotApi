package com.muort.localbotapi.work

import android.content.Context
import com.muort.localbotapi.R
import com.muort.localbotapi.config.BotConfig
import com.muort.localbotapi.config.SendMode
import com.muort.localbotapi.core.BotRuntime
import com.muort.localbotapi.net.TdClient
import com.muort.localbotapi.net.TdException
import com.muort.localbotapi.net.TdSender
import com.muort.localbotapi.net.toSendTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SendSummary(
    val files: Int,
    val albums: Int,
    val textMessage: Boolean
)

class SendException(message: String) : Exception(message)

class WorkDirSender(
    private val context: Context,
    private val config: BotConfig,
    private val td: TdClient,
    private val onProgress: (String) -> Unit = {}
) {
    private val workDir = WorkDir(context, config)
    private val sender = TdSender(context, config, td)
    private val target = config.toSendTarget()

    suspend fun sendAll(): SendSummary = withContext(Dispatchers.IO) {
        if (!config.hasCredentials) {
            throw SendException(context.getString(R.string.error_credentials_required))
        }
        if (config.chatId.isBlank()) {
            throw SendException(context.getString(R.string.error_chat_missing))
        }

        onProgress(context.getString(R.string.status_scanning))
        val entries = workDir.listEntries()
        val captionText = workDir.readCaption()
        BotRuntime.log(
            "Send target chat=${target.chatId} thread=${target.threadId ?: 0} " +
                "mode=${config.sendMode} files=${entries.size} caption=${captionText != null}"
        )

        if (config.sendMode == SendMode.TEXT) {
            if (captionText.isNullOrBlank()) {
                throw SendException(context.getString(R.string.error_message_empty))
            }
            onProgress(context.getString(R.string.status_sending_text))
            sender.sendText(captionText, target)
            BotRuntime.log("Caption sent as a text message (${captionText.length} chars)")
            workDir.archive(emptyList(), moveCaption = true)
            return@withContext SendSummary(files = 0, albums = 0, textMessage = true)
        }

        if (entries.isEmpty() && captionText == null) {
            throw SendException(context.getString(R.string.error_workdir_empty))
        }

        if (entries.isEmpty()) {
            onProgress(context.getString(R.string.status_sending_text))
            sender.sendText(captionText ?: "", target)
            BotRuntime.log("Caption sent as a text message")
            workDir.archive(emptyList(), moveCaption = true)
            return@withContext SendSummary(files = 0, albums = 0, textMessage = true)
        }

        val mediaCaption = captionText

        if (entries.size == 1) {
            val entry = entries.first()
            val kind = effectiveKind(entry)
            onProgress(context.getString(R.string.status_sending_file, entry.name, kind.method))
            sendOne(entry, kind, mediaCaption)
            BotRuntime.log("Sent ${entry.name} via ${kind.method}")
            workDir.archive(entries, moveCaption = true)
            return@withContext SendSummary(files = 1, albums = 0, textMessage = false)
        }

        val batches = buildBatches(entries)
        var sentFiles = 0
        var mediaMessages = 0
        batches.forEachIndexed { index, batch ->
            val isLastBatch = index == batches.lastIndex
            val captionForBatch = if (isLastBatch) mediaCaption else null
            if (batch.size == 1) {
                val entry = batch.first()
                val kind = effectiveKind(entry)
                onProgress(context.getString(R.string.status_sending_file, entry.name, kind.method))
                sendOne(entry, kind, captionForBatch)
                BotRuntime.log("Sent ${entry.name} via ${kind.method}")
            } else {
                val items = batch.map { entry -> entry.uploadFile() to effectiveKind(entry) }
                onProgress(
                    context.getString(
                        R.string.status_sending_batch,
                        index + 1,
                        batches.size,
                        batch.size
                    )
                )
                try {
                    sender.sendAlbum(items, captionForBatch, target)
                    BotRuntime.log("Media group ${index + 1}/${batches.size} sent (${batch.size} files)")
                } catch (e: TdException) {
                    // Do not fall back to single messages here. If TDLib already accepted part
                    // or all of the album, a fallback would send the same files twice.
                    BotRuntime.log("Media group ${index + 1}/${batches.size} failed (${e.message}); not retrying automatically to avoid duplicate messages")
                    throw e
                }
            }
            workDir.archive(batch, moveCaption = isLastBatch)
            sentFiles += batch.size
            mediaMessages++
        }

        SendSummary(files = sentFiles, albums = mediaMessages, textMessage = false)
    }

    private suspend fun sendOne(entry: WorkEntry, kind: MediaKind, caption: String?) {
        // Keep one send attempt only. A failed send may still have reached Telegram;
        // an automatic retry can produce a duplicate in another topic or in the main chat.
        sender.sendSingle(kind, entry.uploadFile(), caption, target)
    }

    private fun effectiveKind(entry: WorkEntry): MediaKind {
        val kind = MediaTypes.kindFor(entry.name, entry.mime)
        if (kind == MediaKind.PHOTO && entry.size > 10L * 1024L * 1024L) {
            BotRuntime.log("${entry.name} is larger than 10 MB; sending as a document")
            return MediaKind.DOCUMENT
        }
        return kind
    }

    private enum class AlbumFamily { VISUAL, AUDIO, DOCUMENT, SINGLE }

    private fun familyOf(kind: MediaKind): AlbumFamily {
        return when (kind) {
            MediaKind.PHOTO, MediaKind.VIDEO -> AlbumFamily.VISUAL
            MediaKind.AUDIO -> AlbumFamily.AUDIO
            MediaKind.DOCUMENT -> AlbumFamily.DOCUMENT
            MediaKind.VOICE, MediaKind.ANIMATION, MediaKind.VIDEO_NOTE -> AlbumFamily.SINGLE
        }
    }

    private fun buildBatches(entries: List<WorkEntry>): List<List<WorkEntry>> {
        val segments = ArrayList<List<WorkEntry>>()
        var segment = ArrayList<WorkEntry>()
        var family: AlbumFamily? = null

        for (entry in entries) {
            val entryFamily = familyOf(effectiveKind(entry))
            if (segment.isNotEmpty() && entryFamily != family) {
                segments.add(segment)
                segment = ArrayList()
            }
            family = entryFamily
            segment.add(entry)
        }
        if (segment.isNotEmpty()) segments.add(segment)

        val batches = ArrayList<List<WorkEntry>>()
        for (segmentEntries in segments) {
            val segmentFamily = segmentEntries.firstOrNull()?.let { familyOf(effectiveKind(it)) }
            if (segmentFamily == AlbumFamily.SINGLE) {
                segmentEntries.forEach { batches.add(listOf(it)) }
                continue
            }
            val chunks = segmentEntries.chunked(10).toMutableList()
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
