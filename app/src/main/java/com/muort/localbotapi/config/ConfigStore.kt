package com.muort.localbotapi.config

import android.content.Context

class ConfigStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("local_bot_api_config", Context.MODE_PRIVATE)

    fun load(): BotConfig {
        return BotConfig(
            apiId = prefs.getString("apiId", "") ?: "",
            apiHash = prefs.getString("apiHash", "") ?: "",
            botToken = prefs.getString("botToken", "") ?: "",
            chatId = prefs.getString("chatId", "") ?: "",
            threadId = prefs.getString("threadId", "") ?: "",
            proxyMode = runCatching {
                ProxyMode.valueOf(prefs.getString("proxyMode", ProxyMode.NONE.name) ?: ProxyMode.NONE.name)
            }.getOrDefault(ProxyMode.NONE),
            proxyHost = prefs.getString("proxyHost", "127.0.0.1") ?: "127.0.0.1",
            proxyPort = prefs.getString("proxyPort", "1080") ?: "1080",
            proxyUser = prefs.getString("proxyUser", "") ?: "",
            proxyPassword = prefs.getString("proxyPassword", "") ?: "",
            port = prefs.getString("port", "8081") ?: "8081",
            bindLan = prefs.getBoolean("bindLan", false),
            localSecret = prefs.getString("localSecret", "") ?: "",
            workDirUri = prefs.getString("workDirUri", "") ?: "",
            captionFileName = prefs.getString("captionFileName", "message.md") ?: "message.md",
            parseMode = prefs.getString("parseMode", "") ?: "",
            sendMode = runCatching {
                SendMode.valueOf(prefs.getString("sendMode", SendMode.FILES.name) ?: SendMode.FILES.name)
            }.getOrDefault(SendMode.FILES),
            disableNotification = prefs.getBoolean("disableNotification", false),
            protectContent = prefs.getBoolean("protectContent", false),
            moveAfterSend = prefs.getBoolean("moveAfterSend", true),
            autoStart = prefs.getBoolean("autoStart", false)
        )
    }

    fun save(config: BotConfig) {
        prefs.edit()
            .putString("apiId", config.apiId)
            .putString("apiHash", config.apiHash)
            .putString("botToken", config.botToken)
            .putString("chatId", config.chatId)
            .putString("threadId", config.threadId)
            .putString("proxyMode", config.proxyMode.name)
            .putString("proxyHost", config.proxyHost)
            .putString("proxyPort", config.proxyPort)
            .putString("proxyUser", config.proxyUser)
            .putString("proxyPassword", config.proxyPassword)
            .putString("port", config.port)
            .putBoolean("bindLan", config.bindLan)
            .putString("localSecret", config.localSecret)
            .putString("workDirUri", config.workDirUri)
            .putString("captionFileName", config.captionFileName)
            .putString("parseMode", config.parseMode)
            .putString("sendMode", config.sendMode.name)
            .putBoolean("disableNotification", config.disableNotification)
            .putBoolean("protectContent", config.protectContent)
            .putBoolean("moveAfterSend", config.moveAfterSend)
            .putBoolean("autoStart", config.autoStart)
            .apply()
    }
}
