package com.muort.localbotapi.net

import java.io.File
import java.io.InputStream

class UploadFile(
    val name: String,
    val mimeType: String,
    val length: Long,
    val localPath: String? = null,
    val temporary: Boolean = false,
    private val opener: () -> InputStream
) {
    fun openStream(): InputStream = opener()

    companion object {
        fun fromFile(
            file: File,
            name: String = file.name,
            mimeType: String = "application/octet-stream",
            temporary: Boolean = false
        ): UploadFile = UploadFile(
            name = name,
            mimeType = mimeType,
            length = file.length(),
            localPath = file.absolutePath,
            temporary = temporary
        ) { file.inputStream() }
    }
}
