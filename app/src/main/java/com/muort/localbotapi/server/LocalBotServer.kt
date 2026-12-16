package com.muort.localbotapi.server

import android.content.Context
import com.muort.localbotapi.BuildConfig
import com.muort.localbotapi.botapi.BotApiDispatcher
import com.muort.localbotapi.botapi.BotApiException
import com.muort.localbotapi.botapi.BotApiRequest
import com.muort.localbotapi.botapi.ReplyMarkupMapper
import com.muort.localbotapi.botapi.WebhookWorker
import com.muort.localbotapi.botapi.toBotApiException
import com.muort.localbotapi.config.AppConfigV2
import com.muort.localbotapi.config.BotConfig
import com.muort.localbotapi.core.BotRuntime
import com.muort.localbotapi.net.SendTarget
import com.muort.localbotapi.net.TdClient
import com.muort.localbotapi.net.TdException
import com.muort.localbotapi.net.TdSender
import com.muort.localbotapi.net.UploadFile
import com.muort.localbotapi.net.toSendTarget
import com.muort.localbotapi.work.MediaKind
import com.muort.localbotapi.work.MediaTypes
import com.muort.localbotapi.work.WorkDir
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

class LocalBotServer(
    hostname: String,
    port: Int,
    private val context: Context,
    private val configProvider: () -> BotConfig,
    private val appConfigProvider: () -> AppConfigV2,
    private val workDirProvider: () -> WorkDir,
    private val tdProvider: () -> TdClient?,
    private val sendWorkingDir: () -> JSONObject
) : NanoHTTPD(hostname, port) {

    private val botApi = BotApiDispatcher(context, configProvider, tdProvider, workDirProvider)
    private val webhookWorker = WebhookWorker(context) { configProvider().botToken }
    private val downloadTimeoutMs = 30 * 60 * 1000L

    fun startWorker() = webhookWorker.start()

    fun stopWorker() = webhookWorker.stop()

    override fun serve(session: IHTTPSession): Response {
        return try {
            if (session.method == Method.OPTIONS) {
                val response = NanoHTTPD.newFixedLengthResponse(
                    Response.Status.NO_CONTENT,
                    "text/plain",
                    ""
                )
                addCors(response)
                return response
            }

            val uri = session.uri ?: "/"
            if (BotRuntime.serviceState.value == BotRuntime.ServiceState.CONNECTING &&
                (uri == "/local/send" || uri.startsWith("/bot"))
            ) {
                return jsonResponse(
                    Response.Status.SERVICE_UNAVAILABLE,
                    JSONObject()
                        .put("ok", false)
                        .put("error_code", 503)
                        .put("description", "bot_switch_in_progress: the active bot is reconnecting")
                )
            }
            when {
                uri == "/" || uri == "/health" -> handleHealth()
                uri == "/local/send" -> handleLocalSend(session)
                uri.startsWith("/file/bot") -> handleFileDownload(session, uri)
                uri.startsWith("/bot") -> handleBotApi(session, uri)
                else -> errorResponse(Response.Status.NOT_FOUND, 404, "Not found")
            }
        } catch (e: Exception) {
            BotRuntime.log("Server error: ${e.message}")
            errorResponse(Response.Status.INTERNAL_ERROR, 500, e.message ?: "Internal error")
        }
    }

    private fun handleHealth(): Response {
        val config = configProvider()
        val target = BotRuntime.activeTarget.value
        val body = JSONObject()
            .put("ok", true)
            .put("name", "Local Bot API")
            .put("version", BuildConfig.VERSION_NAME)
            .put("mode", "tdlib-mtproto")
            .put("port", config.portNumber)
            .put("workDir", workDirProvider().displayName)
            .put("tdlibReady", tdProvider()?.isReady == true)
            .put("serverRunning", true)
            .put("activeBot", JSONObject().apply {
                if (target == null) {
                    put("configured", false)
                } else {
                    put("configured", true)
                    put("credential", target.credential.label)
                    put("credentialId", target.credential.id)
                    put("bot", target.bot.label.ifBlank { target.bot.username ?: "" })
                    put("botId", target.bot.id)
                    put("botUsername", target.bot.username ?: JSONObject.NULL)
                    put("chat", target.chat.label)
                    put("chatId", target.chat.chatId)
                    put("chatProfileId", target.chat.id)
                    put("threadId", target.thread.threadId ?: JSONObject.NULL)
                    put("threadProfileId", target.thread.id)
                }
            })
        return jsonResponse(Response.Status.OK, body)
    }

    private fun handleLocalSend(session: IHTTPSession): Response {
        if (session.method != Method.POST) {
            return errorResponse(Response.Status.BAD_REQUEST, 400, "POST is required")
        }

        val config = configProvider()
        val remote = session.headers["remote-addr"].orEmpty()
        val isLoopback = remote.startsWith("127.") ||
            remote.startsWith("::1") ||
            remote.startsWith("0:0:0:0:0:0:0:1")

        if (!isLoopback) {
            val secret = config.localSecret
            val provided = session.headers["x-secret"]
                ?: session.headers["X-Secret"]
                ?: param(session.parameters, "secret")
            if (secret.isBlank() || provided != secret) {
                return errorResponse(
                    Response.Status.FORBIDDEN,
                    403,
                    "Missing or invalid local access secret"
                )
            }
        }

        if (BotRuntime.busy.value) {
            return errorResponse(Response.Status.BAD_REQUEST, 409, "Another send is already running")
        }

        return try {
            jsonResponse(Response.Status.OK, sendWorkingDir())
        } catch (e: Exception) {
            BotRuntime.log("Local send failed: ${e.message}")
            errorFromException(e)
        }
    }

    private fun handleFileDownload(session: IHTTPSession, uri: String): Response {
        if (session.method != Method.GET) {
            return errorResponse(Response.Status.BAD_REQUEST, 400, "GET is required")
        }
        val config = configProvider()
        val path = uri.removePrefix("/file/bot")
        val token = path.substringBefore('/')
        if (!constantTimeEquals(token, config.botToken.trim())) {
            return errorResponse(Response.Status.UNAUTHORIZED, 401, "Unauthorized")
        }
        val relative = path.substringAfter('/', "")
        if (relative.startsWith("tg/")) {
            return serveCloudFile(config, relative.removePrefix("tg/").substringBefore('/'))
        }
        if (!relative.startsWith("td/")) {
            return errorResponse(Response.Status.NOT_FOUND, 404, "File not found")
        }
        val fileId = relative.removePrefix("td/").substringBefore('/').toIntOrNull()
            ?: return errorResponse(Response.Status.BAD_REQUEST, 400, "Invalid file path")
        val td = tdProvider()
            ?: return errorResponse(Response.Status.SERVICE_UNAVAILABLE, 503, "TDLib is not connected")

        return try {
            val file = runTd {
                td.call(
                    "downloadFile",
                    JSONObject()
                        .put("file_id", fileId)
                        .put("priority", 1)
                        .put("offset", 0L)
                        .put("limit", 0L)
                        .put("synchronous", true),
                    downloadTimeoutMs
                )
            }
            val localPath = file.optJSONObject("local")?.optString("path").orEmpty()
            val local = File(localPath)
            if (localPath.isBlank() || !local.isFile) {
                return errorResponse(Response.Status.NOT_FOUND, 404, "File is not available")
            }
            BotRuntime.publishMediaPath("td:$fileId", local.absolutePath)
            localFileResponse(local)
        } catch (e: Exception) {
            errorFromException(e)
        }
    }

    /** Serves a cloud Bot API file (`tg:<file_id>` route), downloading to media_cache on demand. */
    private fun serveCloudFile(config: BotConfig, encodedFileId: String): Response {
        val fileId = runCatching { URLDecoder.decode(encodedFileId, "UTF-8") }.getOrDefault("")
        if (fileId.isBlank()) {
            return errorResponse(Response.Status.BAD_REQUEST, 400, "Invalid file path")
        }
        val token = config.botToken.trim()
        if (token.isBlank()) {
            return errorResponse(Response.Status.SERVICE_UNAVAILABLE, 503, "Bot token is not configured")
        }
        val destDir = File(context.filesDir, "media_cache").apply { mkdirs() }
        val prefix = fileId.hashCode().toUInt().toString(16)
        val cached = destDir.listFiles()?.firstOrNull {
            it.isFile && it.name.startsWith("${prefix}_")
        }
        if (cached != null) {
            BotRuntime.publishMediaPath("tg:$fileId", cached.absolutePath)
            return localFileResponse(cached)
        }
        return try {
            val getFileUrl = URL(
                "https://api.telegram.org/bot$token/getFile?file_id=" +
                    URLEncoder.encode(fileId, "UTF-8")
            )
            val meta = (getFileUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 20_000
                readTimeout = 30_000
                setRequestProperty("Accept", "application/json")
            }.let { connection ->
                try {
                    val code = connection.responseCode
                    val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                        ?.bufferedReader()
                        ?.use { it.readText() }
                        .orEmpty()
                    JSONObject(body)
                } finally {
                    connection.disconnect()
                }
            }
            if (!meta.optBoolean("ok", false)) {
                val description = meta.optString("description").ifBlank { "getFile failed" }
                return errorResponse(Response.Status.NOT_FOUND, 404, description)
            }
            val filePath = meta.optJSONObject("result")?.optString("file_path").orEmpty()
            if (filePath.isBlank()) {
                return errorResponse(Response.Status.NOT_FOUND, 404, "File path is missing")
            }
            val fileUrl = URL("https://api.telegram.org/file/bot$token/$filePath")
            val connection = (fileUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 20_000
                readTimeout = 120_000
            }
            val suffix = filePath.substringAfterLast('/').take(80).ifBlank { "file" }
            val dest = File(destDir, "${prefix}_$suffix")
            try {
                val code = connection.responseCode
                if (code !in 200..299) {
                    return errorResponse(Response.Status.NOT_FOUND, 404, "File download failed with HTTP $code")
                }
                val temp = File(destDir, "${dest.name}.part")
                connection.inputStream.use { input ->
                    temp.outputStream().use { output -> input.copyTo(output) }
                }
                if (dest.exists()) dest.delete()
                if (!temp.renameTo(dest)) {
                    temp.copyTo(dest, overwrite = true)
                    temp.delete()
                }
            } finally {
                connection.disconnect()
            }
            BotRuntime.publishMediaPath("tg:$fileId", dest.absolutePath)
            localFileResponse(dest)
        } catch (e: Exception) {
            errorFromException(e)
        }
    }

    private fun localFileResponse(file: File): Response {
        return NanoHTTPD.newFixedLengthResponse(
            Response.Status.OK,
            MediaTypes.mimeFor(file.name),
            FileInputStream(file),
            file.length()
        )
    }

    private fun handleBotApi(session: IHTTPSession, uri: String): Response {
        val config = configProvider()
        if (config.botToken.isBlank()) {
            return errorResponse(Response.Status.FORBIDDEN, 403, "Bot token is not configured")
        }

        val path = uri.removePrefix("/bot")
        val token = path.substringBefore('/')
        val method = path.substringAfter('/', "")

        if (!constantTimeEquals(token, config.botToken.trim())) {
            val known = appConfigProvider().credentials.any { credential ->
                credential.bots.any { it.token.trim() == token }
            }
            if (known) {
                return jsonResponse(
                    Response.Status.SERVICE_UNAVAILABLE,
                    JSONObject()
                        .put("ok", false)
                        .put("error_code", 503)
                        .put("description", "bot_not_active: this token is configured but is not the active bot")
                        .put("activeBotTokenSuffix", config.botToken.takeLast(4))
                )
            }
            return errorResponse(Response.Status.UNAUTHORIZED, 401, "Unauthorized")
        }
        if (method.isBlank()) {
            return errorResponse(Response.Status.BAD_REQUEST, 400, "Method is required")
        }

        if (session.method == Method.GET) {
            return if (method == "getMe") {
                forwardGetMe(config)
            } else {
                errorResponse(Response.Status.BAD_REQUEST, 400, "Method $method requires POST")
            }
        }

        if (session.method != Method.POST) {
            return errorResponse(Response.Status.BAD_REQUEST, 400, "POST is required")
        }

        val files = HashMap<String, String>()
        try {
            session.parseBody(files)
        } catch (e: Exception) {
            return errorResponse(Response.Status.BAD_REQUEST, 400, "Invalid request body: ${e.message}")
        }

        val params = session.parameters
        val request = BotApiRequest(params, files)

        // Bot API stateful methods (getUpdates / webhook) live in the botapi package.
        // Long polling can block for up to 50 seconds, which NanoHTTPD tolerates because
        // every connection runs on its own thread.
        val dispatched = try {
            runBlocking { botApi.handle(method, request) }
        } catch (e: Exception) {
            BotRuntime.log("Bot API method $method failed: ${e.message}")
            return errorFromException(e)
        }
        dispatched?.let { handled ->
            return jsonResponse(Response.Status.OK, handled)
        }

        return when (method) {
            "getMe" -> forwardGetMe(config)
            "sendMessage" -> handleSendMessage(config, params, files)
            "sendPhoto" -> handleSendSingle(config, MediaKind.PHOTO, params, files)
            "sendDocument" -> handleSendSingle(config, MediaKind.DOCUMENT, params, files)
            "sendVideo" -> handleSendSingle(config, MediaKind.VIDEO, params, files)
            "sendAudio" -> handleSendSingle(config, MediaKind.AUDIO, params, files)
            "sendVoice" -> handleSendSingle(config, MediaKind.VOICE, params, files)
            "sendVideoNote" -> handleSendSingle(config, MediaKind.VIDEO_NOTE, params, files)
            "sendAnimation" -> handleSendSingle(config, MediaKind.ANIMATION, params, files)
            "sendMediaGroup" -> handleSendMediaGroup(config, params, files)
            else -> errorResponse(
                Response.Status.NOT_FOUND,
                404,
                "Method $method is not implemented by this server"
            )
        }
    }

    private fun forwardGetMe(config: BotConfig): Response {
        return try {
            val user = runTd { senderFor(config).getMe() }
            val envelope = JSONObject()
                .put("ok", true)
                .put("result", mapUser(user))
            jsonResponse(Response.Status.OK, envelope)
        } catch (e: Exception) {
            errorFromException(e)
        }
    }

    private fun handleSendMessage(
        config: BotConfig,
        params: Map<String, List<String>>,
        files: Map<String, String>
    ): Response {
        val json = parseJsonBody(files, params)
        return try {
            val text = firstNonBlank(json?.optString("text"), param(params, "text"))
                ?: throw IllegalArgumentException("text is required")
            val target = buildTarget(config, json, params)
            val message = runTd {
                senderFor(config).sendText(
                    text,
                    target,
                    replyMarkupOf(json, params),
                    replyToMessageIdOf(json, params)
                )
            }
            jsonResponse(Response.Status.OK, botMessageEnvelope(message))
        } catch (e: Exception) {
            errorFromException(e)
        }
    }

    private fun handleSendSingle(
        config: BotConfig,
        kind: MediaKind,
        params: Map<String, List<String>>,
        files: Map<String, String>
    ): Response {
        val json = parseJsonBody(files, params)
        var tempFile: File? = null
        return try {
            val target = buildTarget(config, json, params)
            val path = files[kind.partName]
            val fieldValue = firstNonBlank(
                json?.optString(kind.partName),
                json?.optString("file_path"),
                param(params, kind.partName),
                param(params, "file_path")
            )
            val workdirName = (
                fieldValue?.takeIf { it.startsWith("workdir:") }
                    ?: path?.takeIf { it.startsWith("workdir:") }
                )?.removePrefix("workdir:")
            val upload = if (!workdirName.isNullOrBlank()) {
                val entry = workDirProvider().findEntry(workdirName)
                    ?: throw IllegalArgumentException("File not found in the working directory: $workdirName")
                entry.uploadFile()
            } else if (path != null) {
                val file = File(path)
                tempFile = file
                val displayName = firstNonBlank(
                    json?.optString("file_name"),
                    param(params, "file_name")
                ) ?: fieldValue ?: defaultName(kind)
                val mime = firstNonBlank(
                    json?.optString("mime_type"),
                    param(params, "mime_type")
                ) ?: MediaTypes.mimeFor(displayName)
                UploadFile(
                    name = displayName,
                    mimeType = mime,
                    length = file.length(),
                    localPath = file.absolutePath,
                    temporary = true
                ) { FileInputStream(file) }
            } else {
                val filePath = fieldValue
                    ?: throw IllegalArgumentException("A file or file_path is required")
                val entry = workDirProvider().findEntry(filePath)
                    ?: throw IllegalArgumentException("File not found in the working directory: $filePath")
                entry.uploadFile()
            }
            val caption = firstNonBlank(json?.optString("caption"), param(params, "caption"))
            val message = runTd {
                senderFor(config).sendSingle(
                    kind,
                    upload,
                    caption,
                    target,
                    replyMarkupOf(json, params),
                    replyToMessageIdOf(json, params)
                )
            }
            jsonResponse(Response.Status.OK, botMessageEnvelope(message))
        } catch (e: Exception) {
            errorFromException(e)
        } finally {
            tempFile?.delete()
        }
    }

    private fun handleSendMediaGroup(
        config: BotConfig,
        params: Map<String, List<String>>,
        files: Map<String, String>
    ): Response {
        val json = parseJsonBody(files, params)
        val tempFiles = ArrayList<File>()
        var uploads: List<Pair<UploadFile, MediaKind>> = emptyList()
        var caption: String? = null

        return try {
            val target = buildTarget(config, json, params)
            val mediaText = firstNonBlank(
                param(params, "media"),
                json?.opt("media")?.toString()
            )
            val mediaArray = mediaText?.let { text ->
                runCatching { JSONArray(text) }.getOrNull()
            }

            if (mediaArray != null) {
                val collected = ArrayList<Pair<UploadFile, MediaKind>>()
                var lastCaption: String? = null

                for (index in 0 until mediaArray.length()) {
                    val item = mediaArray.optJSONObject(index) ?: continue
                    val kind = kindForAlbumType(item.optString("type"))
                    val mediaValue = item.optString("media")
                    if (mediaValue.isBlank()) continue

                    val upload = if (mediaValue.startsWith("attach://")) {
                        val field = mediaValue.removePrefix("attach://")
                        val path = files[field]
                            ?: throw IllegalArgumentException("Missing uploaded part: $field")
                        val temp = File(path)
                        tempFiles.add(temp)
                        val suffix = field.removePrefix("file")
                        val displayName = firstNonBlank(
                            item.optString("file_name"),
                            param(params, "file_name_$suffix"),
                            param(params, "file_name"),
                            param(params, field)
                        ) ?: defaultAlbumName(kind, suffix)
                        val mime = firstNonBlank(
                            item.optString("mime_type"),
                            param(params, "mime_type_$suffix")
                        ) ?: MediaTypes.mimeFor(displayName)
                        UploadFile(
                            name = displayName,
                            mimeType = mime,
                            length = temp.length(),
                            localPath = temp.absolutePath,
                            temporary = true
                        ) { FileInputStream(temp) }
                    } else {
                        val name = mediaValue.removePrefix("workdir:")
                        val entry = workDirProvider().findEntry(name)
                            ?: throw IllegalArgumentException("File not found in the working directory: $name")
                        entry.uploadFile()
                    }
                    collected.add(upload to kind)
                    val itemCaption = item.optString("caption")
                    if (itemCaption.isNotBlank()) lastCaption = itemCaption
                }
                uploads = collected
                caption = lastCaption
            } else {
                val fields = files.keys
                    .filter { it.matches(Regex("file\\d+")) }
                    .sortedBy { it.removePrefix("file").toIntOrNull() ?: 0 }
                if (fields.isEmpty()) {
                    throw IllegalArgumentException("media or file0..fileN is required")
                }
                val collected = ArrayList<Pair<UploadFile, MediaKind>>()
                fields.forEach { field ->
                    val temp = File(files[field]!!)
                    tempFiles.add(temp)
                    val suffix = field.removePrefix("file")
                    val displayName = firstNonBlank(
                        param(params, "file_name_$suffix"),
                        param(params, "file_name"),
                        param(params, field)
                    ) ?: "file_$suffix.bin"
                    val mime = firstNonBlank(
                        param(params, "mime_type_$suffix"),
                        param(params, "mime_type")
                    ) ?: MediaTypes.mimeFor(displayName)
                    val kind = MediaTypes.kindFor(displayName, mime)
                    collected.add(
                        UploadFile(
                            name = displayName,
                            mimeType = mime,
                            length = temp.length(),
                            localPath = temp.absolutePath,
                            temporary = true
                        ) { FileInputStream(temp) } to kind
                    )
                }
                uploads = collected
            }

            if (caption.isNullOrBlank()) {
                caption = firstNonBlank(json?.optString("caption"), param(params, "caption"))
            }

            when {
                uploads.size == 1 -> {
                    val (file, kind) = uploads.first()
                    val message = runTd { senderFor(config).sendSingle(kind, file, caption, target) }
                    jsonResponse(Response.Status.OK, botMessageEnvelope(message))
                }
                uploads.size in 2..10 -> {
                    val messages = runTd { senderFor(config).sendAlbum(uploads, caption, target) }
                    val result = JSONArray()
                    for (index in 0 until messages.length()) {
                        val message = messages.optJSONObject(index) ?: continue
                        result.put(botMessage(message))
                    }
                    jsonResponse(
                        Response.Status.OK,
                        JSONObject().put("ok", true).put("result", result)
                    )
                }
                else -> throw IllegalArgumentException("A media group must contain 2 to 10 items")
            }
        } catch (e: Exception) {
            errorFromException(e)
        } finally {
            tempFiles.forEach { it.delete() }
        }
    }

    private fun buildTarget(
        config: BotConfig,
        json: JSONObject?,
        params: Map<String, List<String>>
    ): SendTarget {
        var target = config.toSendTarget()

        val chatId = firstNonBlank(json?.optString("chat_id"), param(params, "chat_id"))
        if (chatId != null) target = target.copy(chatId = chatId)

        val threadRaw = firstNonBlank(
            json?.optString("message_thread_id"),
            param(params, "message_thread_id")
        )
        if (threadRaw != null) {
            val threadId = threadRaw.toLongOrNull()
            if (threadId == null || threadId <= 0) {
                throw IllegalArgumentException("message_thread_id must be a positive number")
            }
            target = target.copy(threadId = threadId)
        }

        val parseMode = firstNonBlank(json?.optString("parse_mode"), param(params, "parse_mode"))
        if (parseMode != null) target = target.copy(parseMode = parseMode)

        val silent = firstNonBlank(
            json?.optString("disable_notification"),
            param(params, "disable_notification")
        )
        if (silent != null) {
            target = target.copy(disableNotification = silent == "true" || silent == "1")
        }

        val protect = firstNonBlank(
            json?.optString("protect_content"),
            param(params, "protect_content")
        )
        if (protect != null) {
            target = target.copy(protectContent = protect == "true" || protect == "1")
        }

        return target
    }

    private fun replyMarkupOf(
        json: JSONObject?,
        params: Map<String, List<String>>
    ): JSONObject? {
        val raw = firstNonBlank(
            json?.opt("reply_markup")?.toString(),
            param(params, "reply_markup")
        ) ?: return null
        return ReplyMarkupMapper.map(ReplyMarkupMapper.parse(raw))
    }

    private fun replyToMessageIdOf(
        json: JSONObject?,
        params: Map<String, List<String>>
    ): Long? {
        val direct = firstNonBlank(
            json?.optString("reply_to_message_id"),
            param(params, "reply_to_message_id")
        )?.toLongOrNull()
        if (direct != null && direct > 0L) return direct
        return json?.optJSONObject("reply_parameters")
            ?.optLong("message_id", 0L)
            ?.takeIf { it > 0L }
            ?: param(params, "reply_parameters")
                ?.let { runCatching { JSONObject(it) }.getOrNull() }
                ?.optLong("message_id", 0L)
                ?.takeIf { it > 0L }
    }

    private fun kindForAlbumType(type: String): MediaKind {
        return when (type.lowercase()) {
            "photo" -> MediaKind.PHOTO
            "video" -> MediaKind.VIDEO
            "audio" -> MediaKind.AUDIO
            "voice" -> MediaKind.VOICE
            "video_note" -> MediaKind.VIDEO_NOTE
            "animation" -> MediaKind.ANIMATION
            else -> MediaKind.DOCUMENT
        }
    }

    private fun defaultName(kind: MediaKind): String {
        return when (kind) {
            MediaKind.PHOTO -> "photo.jpg"
            MediaKind.VIDEO -> "video.mp4"
            MediaKind.AUDIO -> "audio.mp3"
            MediaKind.VOICE -> "voice.ogg"
            MediaKind.VIDEO_NOTE -> "video_note.mp4"
            MediaKind.ANIMATION -> "animation.gif"
            MediaKind.DOCUMENT -> "document.bin"
        }
    }

    private fun defaultAlbumName(kind: MediaKind, suffix: String): String {
        return when (kind) {
            MediaKind.PHOTO -> "photo_$suffix.jpg"
            MediaKind.VIDEO -> "video_$suffix.mp4"
            MediaKind.AUDIO -> "audio_$suffix.mp3"
            MediaKind.DOCUMENT -> "file_$suffix.bin"
            else -> "file_$suffix.bin"
        }
    }

    private fun parseJsonBody(
        files: Map<String, String>,
        params: Map<String, List<String>>
    ): JSONObject? {
        val raw = files["postData"] ?: param(params, "postData") ?: return null
        return runCatching { JSONObject(raw) }.getOrNull()
    }

    private fun param(params: Map<String, List<String>>, name: String): String? {
        return params[name]?.firstOrNull()
    }

    private fun firstNonBlank(vararg values: String?): String? {
        for (value in values) {
            if (!value.isNullOrBlank()) return value
        }
        return null
    }

    private fun <T> runTd(block: suspend () -> T): T = runBlocking { block() }

    private fun senderFor(config: BotConfig): TdSender {
        val td = tdProvider() ?: throw TdException(503, "TDLib is not connected")
        return TdSender(context, config, td)
    }

    private fun mapUser(user: JSONObject): JSONObject {
        val usernames = user.optJSONObject("usernames")
        val activeUsername = usernames?.optJSONObject("active_username")?.optString("username")
            ?.takeIf { it.isNotBlank() }
            ?: usernames?.optJSONArray("active_usernames")?.optString(0)?.takeIf { it.isNotBlank() }
            ?: user.optString("username").takeIf { it.isNotBlank() }
        return JSONObject()
            .put("id", user.optLong("id"))
            .put("is_bot", true)
            .put("first_name", user.optString("first_name"))
            .put("username", activeUsername.orEmpty())
    }

    private fun botMessage(message: JSONObject): JSONObject =
        runBlocking { botApi.mapMessage(message) }

    private fun botMessageEnvelope(message: JSONObject): JSONObject = JSONObject()
        .put("ok", true)
        .put("result", botMessage(message))

    private fun constantTimeEquals(left: String, right: String): Boolean {
        if (left.length != right.length) return false
        var result = 0
        for (index in left.indices) {
            result = result or (left[index].code xor right[index].code)
        }
        return result == 0
    }

    private fun statusFor(code: Int): Response.Status {
        return Response.Status.lookup(code)
            ?: if (code in 400..499) Response.Status.BAD_REQUEST else Response.Status.INTERNAL_ERROR
    }

    private fun errorFromException(e: Exception): Response {
        return when (e) {
            is BotApiException -> errorResponse(
                statusFor(e.code),
                e.code,
                e.description,
                e.parameters
            )

            is TdException -> {
                val mapped = e.toBotApiException()
                errorResponse(
                    statusFor(mapped.code),
                    mapped.code,
                    mapped.description,
                    mapped.parameters
                )
            }

            is IllegalArgumentException -> errorResponse(
                Response.Status.BAD_REQUEST,
                400,
                e.message ?: "Bad request"
            )

            else -> errorResponse(
                Response.Status.INTERNAL_ERROR,
                500,
                e.message ?: "Internal error"
            )
        }
    }

    private fun errorResponse(
        status: Response.Status,
        code: Int,
        description: String,
        parameters: JSONObject? = null
    ): Response {
        val body = JSONObject()
            .put("ok", false)
            .put("error_code", code)
            .put("description", description)
        parameters?.let { body.put("parameters", it) }
        val response = jsonResponse(status, body)
        if (code == 429) {
            parameters?.optInt("retry_after", 0)?.takeIf { it > 0 }?.let {
                response.addHeader("Retry-After", it.toString())
            }
        }
        return response
    }

    private fun jsonResponse(status: Response.Status, body: JSONObject): Response {
        val response = NanoHTTPD.newFixedLengthResponse(
            status,
            "application/json; charset=utf-8",
            body.toString()
        )
        addCors(response)
        return response
    }

    private fun addCors(response: Response) {
        response.addHeader("Access-Control-Allow-Origin", "*")
        response.addHeader("Access-Control-Allow-Headers", "Content-Type, X-Secret, X-Bot-Token")
        response.addHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
    }
}
