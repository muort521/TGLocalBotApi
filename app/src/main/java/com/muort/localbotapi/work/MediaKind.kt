package com.muort.localbotapi.work

import android.webkit.MimeTypeMap

enum class MediaKind(val method: String, val partName: String, val albumType: String) {
    PHOTO("sendPhoto", "photo", "photo"),
    VIDEO("sendVideo", "video", "video"),
    AUDIO("sendAudio", "audio", "audio"),
    VOICE("sendVoice", "voice", "audio"),
    VIDEO_NOTE("sendVideoNote", "video_note", "document"),
    ANIMATION("sendAnimation", "animation", "document"),
    DOCUMENT("sendDocument", "document", "document")
}

object MediaTypes {
    private val photoExtensions = setOf("jpg", "jpeg", "png")
    private val videoExtensions = setOf("mp4", "mov", "m4v")
    private val audioExtensions = setOf("mp3", "m4a", "aac")
    private val voiceExtensions = setOf("ogg", "opus", "oga")
    private val animationExtensions = setOf("gif")

    fun kindFor(name: String, mime: String?): MediaKind {
        val extension = name.substringAfterLast('.', "").lowercase()
        return when {
            extension in photoExtensions -> MediaKind.PHOTO
            extension in videoExtensions -> MediaKind.VIDEO
            extension in voiceExtensions -> MediaKind.VOICE
            extension in audioExtensions -> MediaKind.AUDIO
            extension in animationExtensions -> MediaKind.ANIMATION
            else -> {
                val normalized = mime?.lowercase().orEmpty()
                when {
                    normalized.startsWith("image/") -> MediaKind.PHOTO
                    normalized.startsWith("video/") -> MediaKind.VIDEO
                    normalized.startsWith("audio/") -> MediaKind.AUDIO
                    else -> MediaKind.DOCUMENT
                }
            }
        }
    }

    fun mimeFor(name: String): String {
        val extension = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: "application/octet-stream"
    }
}
