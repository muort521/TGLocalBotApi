package com.muort.localbotapi.data

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A rendered Telegram message. It is deliberately transport-neutral so the
 * timeline can use the same model for history pages and live TDLib updates.
 *
 * The media fields hold TDLib file ids (int32) and local paths once TDLib has
 * finished downloading a file. [previewFileKey] points to the small file used
 * for inline rendering (photo size variant / thumbnail) while [mediaFileKey]
 * is the full file that gets saved to Downloads.
 */
data class TelegramMessage(
    val id: Long,
    val chatId: Long,
    val threadId: Long?,
    val date: Int,
    val isOutgoing: Boolean,
    val senderId: Long?,
    val senderKind: String?,
    val senderName: String,
    val senderUsername: String?,
    val text: String,
    val contentType: String,
    val mediaName: String?,
    val isEdited: Boolean,
    val isChannelPost: Boolean,
    val isService: Boolean,
    /** "td:<fileId>" for TDLib files, "tg:<file_id>" for cloud Bot API files. */
    val previewFileKey: String? = null,
    val previewPath: String? = null,
    val mediaFileKey: String? = null,
    val mediaPath: String? = null,
    val mediaSize: Long = 0L,
    val mediaWidth: Int = 0,
    val mediaHeight: Int = 0,
    val mediaDuration: Int = 0,
    val mediaMime: String? = null,
    val entities: List<MessageEntity> = emptyList(),
    val reply: MessageReply? = null,
    val buttons: List<List<MessageButton>> = emptyList(),
    val senderIsAdmin: Boolean = false,
    val diceValue: Int = 0,
    val pollOptions: List<PollOption> = emptyList(),
    val pollTotalVotes: Int = 0,
    val pollClosed: Boolean = false,
    val locationLat: Double = 0.0,
    val locationLon: Double = 0.0,
    val linkPreview: LinkPreviewInfo? = null,
    val forwardFrom: String? = null,
    val senderAvatarFileKey: String? = null,
    val senderAvatarPath: String? = null
) {
    val timeLabel: String
        get() = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
            .format(Date(date.toLong() * 1000L))

    val dayKey: String
        get() = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            .format(Date(date.toLong() * 1000L))

    val stableKey: String get() = "$chatId:$id"

    /**
     * Identity of a message ignoring its text. Used to match the same post across
     * transport paths after the text changed (in-place edit).
     */
    val editMatchKey: String get() = buildString {
        append(chatId).append('|')
        append(threadId ?: 0L).append('|')
        append(date).append('|')
        append(senderId ?: 0L).append('|')
        append(senderName).append('|')
        append(contentType).append('|')
        append(mediaName.orEmpty())
    }

    /** True when the bubble can render an inline image instead of only an icon. */
    val hasVisualPreview: Boolean
        get() = !previewFileKey.isNullOrBlank() || !previewPath.isNullOrBlank()

    /** True when there is a downloadable file (TDLib or cloud Bot API). */
    val hasDownloadableMedia: Boolean
        get() = !mediaFileKey.isNullOrBlank() || !mediaPath.isNullOrBlank()

    /** True when the media ids came from TDLib (supports >20 MB downloads). */
    val hasTdMedia: Boolean
        get() = previewFileKey?.startsWith("td:") == true || mediaFileKey?.startsWith("td:") == true

    /**
     * Content-level identity used when the same Telegram post arrives through
     * more than one source (TDLib live update, local JSONL cache, Bot API
     * getUpdates). Message ids can differ between transport paths, while date,
     * sender and body stay identical.
     */
    val dedupeKey: String get() = "$editMatchKey|$text"

    companion object {
        data class TdContentMedia(
            val contentType: String,
            val mediaFileId: Int,
            val previewFileId: Int,
            val mediaPath: String?,
            val previewPath: String?
        )

        /** Returns (mediaFileId, previewFileId) parsed from a TDLib message content object. */
        fun extractFileIds(content: JSONObject?): Pair<Int, Int> {
            if (content == null) return 0 to 0
            val parsed = parseContent(content.optString("@type"), content)
            return parsed.mediaFileId to parsed.previewFileId
        }

        /** Returns fresh file ids and already-downloaded local paths from TDLib message content. */
        fun extractContentMedia(content: JSONObject?): TdContentMedia {
            if (content == null) return TdContentMedia("", 0, 0, null, null)
            val parsed = parseContent(content.optString("@type"), content)
            return TdContentMedia(
                contentType = parsed.contentType,
                mediaFileId = parsed.mediaFileId,
                previewFileId = parsed.previewFileId,
                mediaPath = parsed.mediaPath,
                previewPath = parsed.previewPath
            )
        }

        fun fromJson(
            json: JSONObject,
            senderName: String,
            senderUsername: String? = null,
            senderAvatarFileId: Int = 0,
            senderAvatarPath: String? = null
        ): TelegramMessage {
            val content = json.optJSONObject("content")
            val type = content?.optString("@type").orEmpty()
            val parsed = parseContent(type, content)
            val sender = json.optJSONObject("sender_id")
            val senderType = sender?.optString("@type").orEmpty()
            val senderId = when (senderType) {
                "messageSenderUser" -> sender?.optLong("user_id", 0L)?.takeIf { it != 0L }
                "messageSenderChat" -> sender?.optLong("chat_id", 0L)?.takeIf { it != 0L }
                else -> null
            }
            return TelegramMessage(
                id = json.optLong("id", 0L),
                chatId = json.optLong("chat_id", 0L),
                threadId = json.optLong("message_thread_id", 0L).takeIf { it > 0L }
                    ?: json.optJSONObject("topic_id")
                        ?.takeIf { it.optString("@type") == "messageTopicForum" }
                        ?.optLong("forum_topic_id", 0L)
                        ?.takeIf { it > 0L },
                date = json.optInt("date", 0),
                isOutgoing = json.optBoolean("is_outgoing", false),
                senderId = senderId,
                senderKind = senderType.ifBlank { null },
                senderName = senderName.trim(),
                senderUsername = senderUsername?.trim()?.trimStart('@')?.takeIf { it.isNotBlank() },
                text = parsed.text,
                contentType = parsed.contentType,
                mediaName = parsed.mediaName,
                isEdited = json.optInt("edit_date", 0) > 0,
                isChannelPost = json.optBoolean("is_channel_post", false),
                isService = type == "messageService",
                previewFileKey = tdFileKey(parsed.previewFileId),
                previewPath = parsed.previewPath,
                mediaFileKey = tdFileKey(parsed.mediaFileId),
                mediaPath = parsed.mediaPath,
                mediaSize = parsed.mediaSize,
                mediaWidth = parsed.width,
                mediaHeight = parsed.height,
                mediaDuration = parsed.duration,
                mediaMime = parsed.mime,
                entities = parsed.entities,
                reply = parseReplyTo(json),
                buttons = parseReplyMarkup(json.optJSONObject("reply_markup")),
                diceValue = parsed.diceValue,
                pollOptions = parsed.pollOptions,
                pollTotalVotes = parsed.pollTotalVotes,
                pollClosed = parsed.pollClosed,
                locationLat = parsed.latitude,
                locationLon = parsed.longitude,
                linkPreview = parsed.linkPreview,
                forwardFrom = parseForward(json),
                senderAvatarFileKey = tdFileKey(senderAvatarFileId),
                senderAvatarPath = senderAvatarPath?.takeIf { it.isNotBlank() }
            )
        }

        /** Builds the file key understood by the chat media pipeline for TDLib files. */
        fun tdFileKey(id: Int): String? = if (id > 0) "td:$id" else null

        /** Builds the file key for a cloud Bot API file_id. */
        fun tgFileKey(fileId: String?): String? {
            val value = fileId?.trim().orEmpty()
            return if (value.isEmpty()) null else "tg:$value"
        }

        private data class ParsedContent(
            val text: String,
            val contentType: String,
            val mediaName: String?,
            val previewFileId: Int = 0,
            val previewPath: String? = null,
            val mediaFileId: Int = 0,
            val mediaPath: String? = null,
            val mediaSize: Long = 0L,
            val width: Int = 0,
            val height: Int = 0,
            val duration: Int = 0,
            val mime: String? = null,
            val entities: List<MessageEntity> = emptyList(),
            val diceValue: Int = 0,
            val pollOptions: List<PollOption> = emptyList(),
            val pollTotalVotes: Int = 0,
            val pollClosed: Boolean = false,
            val latitude: Double = 0.0,
            val longitude: Double = 0.0,
            val linkPreview: LinkPreviewInfo? = null
        )

        private data class Formatted(val text: String, val entities: List<MessageEntity>)

        private fun fileId(file: JSONObject?): Int = file?.optInt("id", 0) ?: 0

        private fun fileSize(file: JSONObject?): Long = file?.optLong("size", 0L) ?: 0L

        private fun completedPath(file: JSONObject?): String? {
            val local = file?.optJSONObject("local") ?: return null
            if (!local.optBoolean("is_downloading_completed", false)) return null
            return local.optString("path").takeIf { it.isNotBlank() }
        }

        private fun previewOf(thumbnail: JSONObject?): Pair<Int, String?> {
            if (thumbnail == null) return 0 to null
            val format = thumbnail.optJSONObject("format")?.optString("@type").orEmpty()
            if (format == "thumbnailFormatMpeg4" ||
                format == "thumbnailFormatTgs" ||
                format == "thumbnailFormatWebm"
            ) {
                return 0 to null
            }
            val file = thumbnail.optJSONObject("file") ?: return 0 to null
            val id = fileId(file)
            if (id == 0) return 0 to null
            return id to completedPath(file)
        }

        private fun parseContent(type: String, content: JSONObject?): ParsedContent {
            if (content == null) return ParsedContent("", "other", null)
            return when (type) {
                "messageText" -> {
                    val ft = formattedNode(content.optJSONObject("text"))
                    ParsedContent(
                        text = ft.text,
                        contentType = "text",
                        mediaName = null,
                        entities = ft.entities,
                        linkPreview = content.optJSONObject("link_preview")?.let(::parseLinkPreview)
                    )
                }

                "messagePhoto" -> {
                    val photo = content.optJSONObject("photo")
                    val sizes = photo?.optJSONArray("sizes") ?: JSONArray()
                    var full: JSONObject? = null
                    var preview: JSONObject? = null
                    var bestArea = -1
                    var previewArea = Int.MAX_VALUE
                    for (index in 0 until sizes.length()) {
                        val size = sizes.optJSONObject(index) ?: continue
                        val width = size.optInt("width", 0)
                        val height = size.optInt("height", 0)
                        val area = width * height
                        if (area > bestArea) {
                            bestArea = area
                            full = size
                        }
                        if (width >= 200 && area < previewArea) {
                            previewArea = area
                            preview = size
                        }
                    }
                    if (preview == null) preview = full
                    val fullFile = full?.optJSONObject("photo")
                    val previewFile = preview?.optJSONObject("photo") ?: fullFile
                    val ft = formattedNode(content.optJSONObject("caption"))
                    ParsedContent(
                        text = ft.text,
                        contentType = "photo",
                        mediaName = null,
                        previewFileId = fileId(previewFile),
                        previewPath = completedPath(previewFile),
                        mediaFileId = fileId(fullFile),
                        mediaPath = completedPath(fullFile),
                        mediaSize = fileSize(fullFile),
                        width = full?.optInt("width", 0) ?: 0,
                        height = full?.optInt("height", 0) ?: 0,
                        entities = ft.entities
                    )
                }

                "messageVideo" -> {
                    val video = content.optJSONObject("video")
                    val (thumbId, thumbPath) = previewOf(video?.optJSONObject("thumbnail"))
                    val file = video?.optJSONObject("video")
                    val ft = formattedNode(content.optJSONObject("caption"))
                    ParsedContent(
                        text = ft.text,
                        contentType = "video",
                        mediaName = video?.optString("file_name").orEmpty().ifBlank { null },
                        previewFileId = thumbId,
                        previewPath = thumbPath,
                        mediaFileId = fileId(file),
                        mediaPath = completedPath(file),
                        mediaSize = fileSize(file),
                        width = video?.optInt("width", 0) ?: 0,
                        height = video?.optInt("height", 0) ?: 0,
                        duration = video?.optInt("duration", 0) ?: 0,
                        mime = video?.optString("mime_type").orEmpty().ifBlank { null },
                        entities = ft.entities
                    )
                }

                "messageDocument" -> {
                    val document = content.optJSONObject("document")
                    val (thumbId, thumbPath) = previewOf(document?.optJSONObject("thumbnail"))
                    val file = document?.optJSONObject("document")
                    val ft = formattedNode(content.optJSONObject("caption"))
                    ParsedContent(
                        text = ft.text,
                        contentType = "document",
                        mediaName = document?.optString("file_name").orEmpty().ifBlank { null },
                        previewFileId = thumbId,
                        previewPath = thumbPath,
                        mediaFileId = fileId(file),
                        mediaPath = completedPath(file),
                        mediaSize = fileSize(file),
                        mime = document?.optString("mime_type").orEmpty().ifBlank { null },
                        entities = ft.entities
                    )
                }

                "messageAudio" -> {
                    val audio = content.optJSONObject("audio")
                    val name = listOfNotNull(
                        audio?.optString("title")?.takeIf { it.isNotBlank() },
                        audio?.optString("performer")?.takeIf { it.isNotBlank() }
                    ).joinToString(" · ").ifBlank {
                        audio?.optString("file_name").orEmpty()
                    }.ifBlank { null }
                    val (thumbId, thumbPath) = previewOf(audio?.optJSONObject("album_cover_thumbnail"))
                    val file = audio?.optJSONObject("audio")
                    val ft = formattedNode(content.optJSONObject("caption"))
                    ParsedContent(
                        text = ft.text,
                        contentType = "audio",
                        mediaName = name,
                        previewFileId = thumbId,
                        previewPath = thumbPath,
                        mediaFileId = fileId(file),
                        mediaPath = completedPath(file),
                        mediaSize = fileSize(file),
                        duration = audio?.optInt("duration", 0) ?: 0,
                        mime = audio?.optString("mime_type").orEmpty().ifBlank { null },
                        entities = ft.entities
                    )
                }

                "messageVoiceNote" -> {
                    val voice = content.optJSONObject("voice_note")
                    val file = voice?.optJSONObject("voice")
                    val ft = formattedNode(content.optJSONObject("caption"))
                    ParsedContent(
                        text = ft.text,
                        contentType = "voice",
                        mediaName = null,
                        mediaFileId = fileId(file),
                        mediaPath = completedPath(file),
                        mediaSize = fileSize(file),
                        duration = voice?.optInt("duration", 0) ?: 0,
                        mime = voice?.optString("mime_type").orEmpty().ifBlank { null },
                        entities = ft.entities
                    )
                }

                "messageAnimation" -> {
                    val animation = content.optJSONObject("animation")
                    val (thumbId, thumbPath) = previewOf(animation?.optJSONObject("thumbnail"))
                    val file = animation?.optJSONObject("animation")
                    val ft = formattedNode(content.optJSONObject("caption"))
                    ParsedContent(
                        text = ft.text,
                        contentType = "animation",
                        mediaName = animation?.optString("file_name").orEmpty().ifBlank { null },
                        previewFileId = thumbId,
                        previewPath = thumbPath,
                        mediaFileId = fileId(file),
                        mediaPath = completedPath(file),
                        mediaSize = fileSize(file),
                        width = animation?.optInt("width", 0) ?: 0,
                        height = animation?.optInt("height", 0) ?: 0,
                        duration = animation?.optInt("duration", 0) ?: 0,
                        mime = animation?.optString("mime_type").orEmpty().ifBlank { null },
                        entities = ft.entities
                    )
                }

                "messageSticker" -> {
                    val sticker = content.optJSONObject("sticker")
                    val emoji = sticker?.optString("emoji").orEmpty()
                    val format = sticker?.optJSONObject("format")?.optString("@type").orEmpty()
                    val stickerFile = sticker?.optJSONObject("sticker")
                    val static = format == "stickerFormatWebp" || format.isEmpty()
                    val (thumbId, thumbPath) = previewOf(sticker?.optJSONObject("thumbnail"))
                    val previewFileId = if (static) fileId(stickerFile) else thumbId
                    val previewPath = if (static) completedPath(stickerFile) else thumbPath
                    val mime = when (format) {
                        "stickerFormatTgs" -> "application/x-tgsticker"
                        "stickerFormatWebm" -> "video/webm"
                        else -> "image/webp"
                    }
                    ParsedContent(
                        text = emoji,
                        contentType = "sticker",
                        mediaName = null,
                        previewFileId = previewFileId,
                        previewPath = previewPath,
                        mediaFileId = fileId(stickerFile),
                        mediaPath = completedPath(stickerFile),
                        mediaSize = fileSize(stickerFile),
                        width = sticker?.optInt("width", 0) ?: 0,
                        height = sticker?.optInt("height", 0) ?: 0,
                        mime = mime
                    )
                }

                "messageVideoNote" -> {
                    val note = content.optJSONObject("video_note")
                    val (thumbId, thumbPath) = previewOf(note?.optJSONObject("thumbnail"))
                    val file = note?.optJSONObject("video")
                    ParsedContent(
                        text = "",
                        contentType = "video_note",
                        mediaName = null,
                        previewFileId = thumbId,
                        previewPath = thumbPath,
                        mediaFileId = fileId(file),
                        mediaPath = completedPath(file),
                        mediaSize = fileSize(file),
                        width = note?.optInt("length", 0) ?: 0,
                        height = note?.optInt("length", 0) ?: 0,
                        duration = note?.optInt("duration", 0) ?: 0,
                        mime = "video/mp4"
                    )
                }

                "messageContact" -> {
                    val contact = content.optJSONObject("contact")
                    val name = listOfNotNull(
                        contact?.optString("first_name")?.takeIf { it.isNotBlank() },
                        contact?.optString("last_name")?.takeIf { it.isNotBlank() }
                    ).joinToString(" ").ifBlank { null }
                    ParsedContent(
                        text = name.orEmpty(),
                        contentType = "contact",
                        mediaName = contact?.optString("phone_number").orEmpty().ifBlank { null }
                    )
                }

                "messageLocation" -> {
                    val location = content.optJSONObject("location")
                    ParsedContent(
                        text = "",
                        contentType = "location",
                        mediaName = null,
                        latitude = location?.optDouble("latitude", 0.0) ?: 0.0,
                        longitude = location?.optDouble("longitude", 0.0) ?: 0.0
                    )
                }

                "messageVenue" -> {
                    val venue = content.optJSONObject("venue")
                    val location = venue?.optJSONObject("location")
                    ParsedContent(
                        text = venue?.optString("title").orEmpty(),
                        contentType = "location",
                        mediaName = venue?.optString("address").orEmpty().ifBlank { null },
                        latitude = location?.optDouble("latitude", 0.0) ?: 0.0,
                        longitude = location?.optDouble("longitude", 0.0) ?: 0.0
                    )
                }

                "messagePoll" -> {
                    val poll = content.optJSONObject("poll")
                    val question = formattedNode(poll?.optJSONObject("question"))
                    val options = ArrayList<PollOption>()
                    val rawOptions = poll?.optJSONArray("options") ?: JSONArray()
                    for (i in 0 until rawOptions.length()) {
                        val option = rawOptions.optJSONObject(i) ?: continue
                        val optionText = formattedNode(option.optJSONObject("text")).text
                        options.add(PollOption(optionText, option.optInt("voter_count", 0)))
                    }
                    ParsedContent(
                        text = question.text,
                        contentType = "poll",
                        mediaName = null,
                        entities = question.entities,
                        pollOptions = options,
                        pollTotalVotes = poll?.optInt("total_voter_count", 0) ?: 0,
                        pollClosed = poll?.optBoolean("is_closed", false) == true
                    )
                }

                "messageDice" -> {
                    // TDLib 1.8.x keeps emoji/value directly on messageDice (no nested "dice").
                    val dice = content.optJSONObject("dice")
                    val emoji = content.optString("emoji").ifBlank { dice?.optString("emoji").orEmpty() }
                    val value = content.optInt("value", 0).takeIf { it > 0 }
                        ?: dice?.optInt("value", 0) ?: 0
                    ParsedContent(emoji, "dice", null, diceValue = value)
                }

                "messageAnimatedEmoji" -> {
                    val emoji = content.optString("emoji").ifBlank {
                        content.optJSONObject("animated_emoji")?.optString("emoji").orEmpty()
                    }
                    ParsedContent(emoji, "dice", null)
                }

                "messageGame" -> {
                    val game = content.optJSONObject("game")
                    ParsedContent(game?.optString("title").orEmpty(), "other", null)
                }

                "messageCall" -> ParsedContent("", "call", null)

                "messageStory" -> ParsedContent("", "story", null)

                "messageService" -> {
                    val ft = formattedNode(content.optJSONObject("text"))
                    ParsedContent(ft.text, "service", null, entities = ft.entities)
                }

                "messageUnsupported" -> ParsedContent("", "other", null)

                else -> ParsedContent("", "other", null)
            }
        }

        private fun formattedNode(node: JSONObject?): Formatted {
            if (node == null) return Formatted("", emptyList())
            val text = node.optJSONObject("text")?.optString("text").orEmpty()
                .ifBlank { node.optString("text") }
            val entities = ArrayList<MessageEntity>()
            val array = node.optJSONArray("entities")
            if (array != null) {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val typeObj = item.optJSONObject("type") ?: continue
                    val mapped = when (typeObj.optString("@type")) {
                        "textEntityTypeBold" -> "bold"
                        "textEntityTypeItalic" -> "italic"
                        "textEntityTypeUnderline" -> "underline"
                        "textEntityTypeStrikethrough" -> "strikethrough"
                        "textEntityTypeSpoiler" -> "spoiler"
                        "textEntityTypeCode" -> "code"
                        "textEntityTypePre", "textEntityTypePreCode" -> "pre"
                        "textEntityTypeBlockQuote", "textEntityTypeExpandableBlockQuote" -> "blockquote"
                        "textEntityTypeTextUrl" -> "text_link"
                        "textEntityTypeUrl" -> "url"
                        "textEntityTypeEmailAddress" -> "email"
                        "textEntityTypePhoneNumber" -> "phone"
                        "textEntityTypeMention" -> "mention"
                        "textEntityTypeHashtag" -> "hashtag"
                        "textEntityTypeCashtag" -> "cashtag"
                        "textEntityTypeBotCommand" -> "bot_command"
                        else -> null
                    } ?: continue
                    entities.add(
                        MessageEntity(
                            type = mapped,
                            offset = item.optInt("offset", 0),
                            length = item.optInt("length", 0),
                            url = typeObj.optString("url").ifBlank { null },
                            language = typeObj.optString("language").ifBlank { null }
                        )
                    )
                }
            }
            return Formatted(text, entities)
        }

        private fun parseLinkPreview(node: JSONObject): LinkPreviewInfo? {
            val preview = LinkPreviewInfo(
                url = node.optString("url").ifBlank { null },
                siteName = node.optString("site_name").ifBlank { null },
                title = node.optString("title").ifBlank { null },
                description = formattedNode(node.optJSONObject("description")).text.ifBlank { null }
            )
            return if (preview.url == null && preview.title == null &&
                preview.siteName == null && preview.description == null
            ) null else preview
        }

        private fun parseReplyTo(message: JSONObject): MessageReply? {
            val reply = message.optJSONObject("reply_to") ?: return null
            if (reply.optString("@type") != "messageReplyToMessage") return null
            val content = reply.optJSONObject("content") ?: return null
            val parsed = parseContent(content.optString("@type"), content)
            // Forum topic messages carry a reply_to pointing at the topic service message;
            // it is not a real quote and must not render a reply block.
            if (parsed.contentType == "service") return null
            val snippet = parsed.text.takeIf { it.isNotBlank() }
                ?: parsed.mediaName?.takeIf { it.isNotBlank() }
                ?: null
            if (snippet == null && parsed.contentType in setOf("text", "other")) return null
            return MessageReply(
                messageId = reply.optLong("message_id", 0L).takeIf { it > 0L },
                senderName = null,
                snippet = snippet,
                contentType = parsed.contentType
            )
        }

        private fun parseReplyMarkup(markup: JSONObject?): List<List<MessageButton>> {
            if (markup == null) return emptyList()
            if (markup.optString("@type") != "replyMarkupInlineKeyboard") return emptyList()
            val rowsArray = markup.optJSONArray("rows") ?: return emptyList()
            val rows = ArrayList<List<MessageButton>>()
            for (rowIndex in 0 until rowsArray.length()) {
                val rowArray = rowsArray.optJSONArray(rowIndex) ?: continue
                val row = ArrayList<MessageButton>()
                for (buttonIndex in 0 until rowArray.length()) {
                    val button = rowArray.optJSONObject(buttonIndex) ?: continue
                    val text = button.optString("text")
                    if (text.isBlank()) continue
                    val type = button.optJSONObject("type")
                    val typeName = type?.optString("@type").orEmpty()
                    val mapped = when (typeName) {
                        "inlineKeyboardButtonTypeCallback" -> MessageButton(
                            text,
                            "callback",
                            decodeTdBytes(type?.optString("data").orEmpty())
                        )
                        "inlineKeyboardButtonTypeUrl",
                        "inlineKeyboardButtonTypeLoginUrl",
                        "inlineKeyboardButtonTypeWebApp" -> MessageButton(
                            text,
                            "url",
                            type?.optString("url").orEmpty().ifBlank { null }
                        )
                        "inlineKeyboardButtonTypeCopyText" -> MessageButton(
                            text,
                            "copy",
                            type?.optString("text").orEmpty().ifBlank { null }
                        )
                        "inlineKeyboardButtonTypeSwitchInline" -> MessageButton(
                            text,
                            "switch_inline",
                            type?.optString("query").orEmpty().ifBlank { null }
                        )
                        else -> MessageButton(text, "unsupported", null)
                    }
                    row.add(mapped)
                }
                if (row.isNotEmpty()) rows.add(row)
            }
            return rows
        }

        private fun decodeTdBytes(raw: String?): String {
            if (raw.isNullOrBlank()) return ""
            return runCatching {
                String(Base64.decode(raw, Base64.DEFAULT), Charsets.UTF_8)
            }.getOrElse { raw }
        }

        private fun parseForward(message: JSONObject): String? {
            val info = message.optJSONObject("forward_info") ?: return null
            val origin = info.optJSONObject("origin") ?: return null
            val name = when (origin.optString("@type")) {
                "messageOriginHiddenUser" -> origin.optString("sender_name")
                "messageOriginChat" -> origin.optString("author_signature")
                "messageOriginChannel" -> origin.optString("author_signature")
                else -> ""
            }
            return name.trim().ifBlank { null }
        }
    }
}

/** A history page loaded from TDLib, with the numeric chat id actually resolved. */
data class LoadedHistory(
    val chatId: Long,
    val messages: List<TelegramMessage>,
    val restricted: Boolean = false
)

/** An incoming update from TDLib. */
data class LiveChatMessage(
    val sessionKey: String,
    val message: TelegramMessage
)

/** A history page delivered back to the UI. */
data class ChatHistorySnapshot(
    val targetKey: String,
    val chatId: Long,
    val messages: List<TelegramMessage>,
    val error: String? = null,
    val notice: String? = null
)