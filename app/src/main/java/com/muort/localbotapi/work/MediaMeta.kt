package com.muort.localbotapi.work

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import java.io.File

data class MediaMeta(
    val width: Int = 0,
    val height: Int = 0,
    val durationSeconds: Int = 0,
    val title: String = "",
    val performer: String = ""
)

object MediaMetaReader {
    fun read(path: String, kind: MediaKind): MediaMeta {
        return when (kind) {
            MediaKind.PHOTO, MediaKind.ANIMATION -> imageMeta(path)
            MediaKind.VIDEO, MediaKind.VIDEO_NOTE -> videoMeta(path)
            MediaKind.AUDIO, MediaKind.VOICE -> audioMeta(path)
            MediaKind.DOCUMENT -> MediaMeta()
        }
    }

    private fun imageMeta(path: String): MediaMeta {
        return try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, options)
            MediaMeta(
                width = options.outWidth.coerceAtLeast(1),
                height = options.outHeight.coerceAtLeast(1)
            )
        } catch (_: Exception) {
            MediaMeta(width = 1, height = 1)
        }
    }

    private fun videoMeta(path: String): MediaMeta {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val swapped = rotation == 90 || rotation == 270
            MediaMeta(
                width = if (swapped) height else width,
                height = if (swapped) width else height,
                durationSeconds = (durationMs / 1000L).toInt()
            )
        } catch (_: Exception) {
            MediaMeta()
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun audioMeta(path: String): MediaMeta {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            MediaMeta(
                durationSeconds = (durationMs / 1000L).toInt(),
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty(),
                performer = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty()
            )
        } catch (_: Exception) {
            MediaMeta()
        } finally {
            runCatching { retriever.release() }
        }
    }
}
