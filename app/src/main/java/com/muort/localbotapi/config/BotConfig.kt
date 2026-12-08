package com.muort.localbotapi.config

enum class ProxyMode { NONE, HTTP, SOCKS5 }

enum class SendMode { FILES, TEXT }

data class BotConfig(
    val apiId: String = "",
    val apiHash: String = "",
    val botToken: String = "",
    val chatId: String = "",
    val threadId: String = "",
    val proxyMode: ProxyMode = ProxyMode.NONE,
    val proxyHost: String = "127.0.0.1",
    val proxyPort: String = "1080",
    val proxyUser: String = "",
    val proxyPassword: String = "",
    val port: String = "8081",
    val bindLan: Boolean = false,
    val localSecret: String = "",
    val workDirUri: String = "",
    val captionFileName: String = "message.md",
    val parseMode: String = "",
    val sendMode: SendMode = SendMode.FILES,
    val disableNotification: Boolean = false,
    val protectContent: Boolean = false,
    val moveAfterSend: Boolean = true,
    val autoStart: Boolean = false
) {
    val threadIdOrNull: Long? get() = threadId.trim().toLongOrNull()?.takeIf { it > 0 }
    val portNumber: Int get() = port.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: 8081
    val proxyPortNumber: Int get() = proxyPort.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: 1080
    val apiIdNumber: Int? get() = apiId.trim().toIntOrNull()?.takeIf { it in 1..Int.MAX_VALUE }
    val hasBotToken: Boolean get() = botToken.trim().contains(":")
    val hasCredentials: Boolean get() = apiIdNumber != null && apiHash.trim().isNotEmpty() && hasBotToken
}
