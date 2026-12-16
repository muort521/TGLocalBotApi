package com.muort.localbotapi.botapi

import android.content.Context
import com.muort.localbotapi.config.BotConfig
import com.muort.localbotapi.net.TdClient
import com.muort.localbotapi.net.UploadFile
import com.muort.localbotapi.work.MediaMeta
import com.muort.localbotapi.work.MediaTypes
import com.muort.localbotapi.work.WorkDir
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/**
 * Resolves the many ways Bot API send methods accept media:
 * multipart upload, `attach://name`, `workdir:...`, an absolute file path, a `td_...`
 * file_id from a previous update, or a public HTTP(S) URL.
 */
class BotApiMediaResolver(
    private val context: Context,
    private val config: BotConfig,
    private val td: TdClient,
    private val workDirProvider: (() -> WorkDir)? = null
) {

    data class Resolved(
        val upload: UploadFile,
        val cleanup: () -> Unit = {},
        val tdFileId: Int? = null,
        val meta: MediaMeta? = null
    )

    suspend fun resolve(
        request: BotApiRequest,
        partName: String,
        value: String?,
        defaultName: String,
        fileNames: Map<String, String> = emptyMap(),
        mimeOverride: String? = null
    ): Resolved {
        val rawValue = value?.trim().orEmpty()
        val attachName = if (rawValue.startsWith("attach://")) {
            rawValue.removePrefix("attach://").trim()
        } else {
            partName
        }

        val uploadedPath = request.filePath(attachName)
            ?: request.filePath(partName)
        if (!uploadedPath.isNullOrBlank() && File(uploadedPath).isFile) {
            val file = File(uploadedPath)
            val displayName = pickName(
                fileNames[attachName],
                fileNames[partName],
                request.string("file_name"),
                defaultName
            )
            return multipart(file, displayName, mimeOverride)
        }

        if (rawValue.startsWith("workdir:")) {
            val name = rawValue.removePrefix("workdir:")
            val entry = workDirProvider?.invoke()?.findEntry(name)
                ?: throw BotApiException(400, "Bad Request: file not found in the working directory: $name")
            return Resolved(entry.uploadFile())
        }

        if (rawValue.startsWith("http://", ignoreCase = true) ||
            rawValue.startsWith("https://", ignoreCase = true)
        ) {
            val name = pickName(fileNames[partName], request.string("file_name"), fileNameFromUrl(rawValue), defaultName)
            val file = downloadHttp(rawValue, name)
            return Resolved(
                UploadFile(
                    name = name,
                    mimeType = mimeOverride ?: request.string("mime_type") ?: MediaTypes.mimeFor(name),
                    length = file.length(),
                    localPath = file.absolutePath,
                    temporary = false
                ) { FileInputStream(file) },
                cleanup = { runCatching { file.delete() } }
            )
        }

        if (rawValue.isNotBlank()) {
            val fileId = BotApiMapper.decodeFileId(rawValue)
            if (fileId != null) {
                val name = pickName(fileNames[partName], request.string("file_name"), defaultName)
                val mime = mimeOverride ?: request.string("mime_type") ?: MediaTypes.mimeFor(name)
                // Prefer an already-cached local copy; otherwise pass inputFileId to
                // TDLib directly instead of forcing a redundant download + re-upload.
                val info = runCatching {
                    td.call("getFile", JSONObject().put("file_id", fileId), 15_000L)
                }.getOrNull()
                val existing = info?.optJSONObject("local")?.optString("path").orEmpty()
                if (existing.isNotBlank() && File(existing).isFile && File(existing).length() > 0L) {
                    return Resolved(
                        UploadFile(
                            name = name,
                            mimeType = mime,
                            length = File(existing).length(),
                            localPath = existing,
                            temporary = false
                        ) { FileInputStream(File(existing)) }
                    )
                }
                return Resolved(
                    UploadFile(
                        name = name,
                        mimeType = mime,
                        length = 0,
                        localPath = null,
                        temporary = false
                    ) { ByteArrayInputStream(ByteArray(0)) },
                    tdFileId = fileId,
                    meta = BotApiFileMeta.get(rawValue)
                )
            }
            val local = File(rawValue)
            if (local.isFile) {
                val name = pickName(fileNames[partName], request.string("file_name"), local.name, defaultName)
                return Resolved(
                    UploadFile(
                        name = name,
                        mimeType = mimeOverride ?: request.string("mime_type") ?: MediaTypes.mimeFor(name),
                        length = local.length(),
                        localPath = local.absolutePath,
                        temporary = false
                    ) { FileInputStream(local) }
                )
            }
            throw BotApiException(400, "Bad Request: wrong file identifier/HTTP URL specified")
        }

        throw BotApiException(400, "Bad Request: file is required")
    }

    private fun multipart(file: File, displayName: String, mimeOverride: String?): Resolved {
        val name = displayName.ifBlank { "file.bin" }
        return Resolved(
            UploadFile(
                name = name,
                mimeType = mimeOverride ?: MediaTypes.mimeFor(name),
                length = file.length(),
                localPath = file.absolutePath,
                temporary = false
            ) { FileInputStream(file) },
            cleanup = { runCatching { file.delete() } }
        )
    }

    
    private fun downloadHttp(url: String, name: String): File {
        val dir = File(context.cacheDir, "botapi-http").apply { mkdirs() }
        val suffix = name.substringAfterLast('.', "").takeIf { it.isNotBlank() && it.length <= 8 } ?: "bin"
        val dest = File(dir, "dl_${System.nanoTime()}.$suffix")
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20_000
            readTimeout = 120_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "LocalBotApi/1.0")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw BotApiException(400, "Bad Request: failed to get HTTP URL content (HTTP $code)")
            }
            connection.inputStream.use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output, 64 * 1024) }
            }
            if (!dest.isFile || dest.length() <= 0L) {
                throw BotApiException(400, "Bad Request: failed to get HTTP URL content")
            }
            return dest
        } catch (e: BotApiException) {
            dest.delete()
            throw e
        } catch (e: Exception) {
            dest.delete()
            throw BotApiException(400, "Bad Request: failed to get HTTP URL content: ${e.message}")
        } finally {
            connection.disconnect()
        }
    }

    private fun fileNameFromUrl(raw: String): String? {
        val path = runCatching { URL(raw).path }.getOrNull() ?: return null
        val encoded = path.substringAfterLast('/').takeIf { it.isNotBlank() } ?: return null
        val decoded = runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrDefault(encoded)
        return decoded.takeIf { it.isNotBlank() && it != "/" }
    }

    private fun pickName(vararg candidates: String?): String {
        for (candidate in candidates) {
            val value = candidate?.trim().orEmpty()
            if (value.isNotBlank()) return value
        }
        return "file.bin"
    }
}