package com.muort.localbotapi.botapi

import com.muort.localbotapi.work.MediaMeta
import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers dimensions/duration of a file_id we emitted so sending the same file_id
 * back as `photo`/`video` can pass accurate metadata alongside TDLib's `inputFileId`.
 */
object BotApiFileMeta {
    private val map = ConcurrentHashMap<String, MediaMeta>()

    fun record(fileId: String, meta: MediaMeta) {
        if (fileId.isNotBlank()) map[fileId] = meta
        if (map.size > 8192) map.clear()
    }

    fun get(fileId: String): MediaMeta? = map[fileId]
}