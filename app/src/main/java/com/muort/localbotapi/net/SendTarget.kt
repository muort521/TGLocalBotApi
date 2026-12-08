package com.muort.localbotapi.net

import com.muort.localbotapi.config.BotConfig

data class SendTarget(
    val chatId: String,
    val threadId: Long?,
    val parseMode: String,
    val disableNotification: Boolean,
    val protectContent: Boolean
)

fun BotConfig.toSendTarget(): SendTarget = SendTarget(
    chatId = chatId,
    threadId = threadIdOrNull,
    parseMode = parseMode,
    disableNotification = disableNotification,
    protectContent = protectContent
)
