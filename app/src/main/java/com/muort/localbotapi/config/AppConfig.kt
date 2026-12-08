package com.muort.localbotapi.config

enum class ChatKind { PRIVATE, GROUP, SUPERGROUP, CHANNEL, UNKNOWN }

data class ProxySettings(
    val mode: ProxyMode = ProxyMode.NONE,
    val host: String = "127.0.0.1",
    val port: String = "1080",
    val user: String = "",
    val password: String = ""
)

data class ServerSettings(
    val port: String = "8081",
    val bindLan: Boolean = false,
    val localSecret: String = "",
    val autoStart: Boolean = false
)

data class SendingSettings(
    val captionFileName: String = "message.md",
    val moveAfterSend: Boolean = true,
    val disableNotification: Boolean = false,
    val protectContent: Boolean = false,
    val defaultParseMode: String = "",
    val legacySendMode: SendMode = SendMode.FILES
)

data class ThreadProfile(
    val id: String,
    val label: String,
    val threadId: Long? = null
) {
    val isMain: Boolean get() = threadId == null

    companion object {
        const val MAIN_ID = "main"

        fun main(): ThreadProfile = ThreadProfile(
            id = MAIN_ID,
            label = "",
            threadId = null
        )
    }
}

data class ChatProfile(
    val id: String,
    val label: String,
    val chatId: String,
    val username: String? = null,
    val kind: ChatKind = ChatKind.UNKNOWN,
    val isForum: Boolean = false,
    val parseMode: String = "",
    val threads: List<ThreadProfile> = listOf(ThreadProfile.main()),
    val lastThreadId: String = ThreadProfile.MAIN_ID
)

data class BotProfile(
    val id: String,
    val label: String,
    val token: String,
    val username: String? = null,
    val chats: List<ChatProfile> = emptyList(),
    val lastChatId: String? = null,
    val workDirUri: String = "",
    val createdAt: Long = 0L
)

data class CredentialProfile(
    val id: String,
    val label: String,
    val apiId: String,
    val apiHash: String,
    val proxy: ProxySettings = ProxySettings(),
    val bots: List<BotProfile> = emptyList(),
    val lastBotId: String? = null
)

data class ActiveSelection(
    val credentialId: String? = null,
    val botId: String? = null,
    val chatId: String? = null,
    val threadId: String? = null
) {
    val isComplete: Boolean
        get() = credentialId != null && botId != null && chatId != null && threadId != null
}

data class AppConfigV2(
    val schemaVersion: Int = 2,
    val credentials: List<CredentialProfile> = emptyList(),
    val active: ActiveSelection = ActiveSelection(),
    val server: ServerSettings = ServerSettings(),
    val sending: SendingSettings = SendingSettings()
) {
    fun normalized(): AppConfigV2 {
        val safeCredentials = credentials.map { credential ->
            credential.copy(
                bots = credential.bots.map { bot ->
                    bot.copy(
                        chats = bot.chats.map { chat ->
                            val safeThreads = if (chat.threads.isEmpty()) {
                                listOf(ThreadProfile.main())
                            } else {
                                chat.threads
                            }
                            val uniqueThreads = safeThreads
                                .groupBy { it.id }
                                .values
                                .map { it.first() }
                            val threadsWithMain = if (uniqueThreads.none { it.isMain }) {
                                listOf(ThreadProfile.main()) + uniqueThreads
                            } else {
                                uniqueThreads
                            }
                            chat.copy(threads = threadsWithMain)
                        }
                    )
                }
            )
        }

        if (safeCredentials.isEmpty()) {
            return copy(credentials = emptyList(), active = ActiveSelection())
        }

        val credential = safeCredentials.firstOrNull { it.id == active.credentialId }
            ?: safeCredentials.first()
        val bot = credential.bots.firstOrNull { it.id == active.botId }
            ?: credential.bots.firstOrNull { it.id == credential.lastBotId }
            ?: credential.bots.firstOrNull()
        val chat = bot?.chats?.firstOrNull { it.id == active.chatId }
            ?: bot?.chats?.firstOrNull { it.id == bot?.lastChatId }
            ?: bot?.chats?.firstOrNull()
        val thread = chat?.threads?.firstOrNull { it.id == active.threadId }
            ?: chat?.threads?.firstOrNull { it.id == chat?.lastThreadId }
            ?: chat?.threads?.firstOrNull()

        val resolvedCredential = credential.copy(
            lastBotId = bot?.id ?: credential.lastBotId,
            bots = credential.bots.map { currentBot ->
                if (currentBot.id == bot?.id) {
                    currentBot.copy(
                        lastChatId = chat?.id ?: currentBot.lastChatId,
                        chats = currentBot.chats.map { currentChat ->
                            if (currentChat.id == chat?.id) {
                                currentChat.copy(
                                    lastThreadId = thread?.id ?: currentChat.lastThreadId
                                )
                            } else {
                                currentChat
                            }
                        }
                    )
                } else {
                    currentBot
                }
            }
        )

        return copy(
            credentials = safeCredentials.map { if (it.id == resolvedCredential.id) resolvedCredential else it },
            active = ActiveSelection(
                credentialId = resolvedCredential.id,
                botId = bot?.id,
                chatId = chat?.id,
                threadId = thread?.id
            )
        )
    }

    fun resolveTarget(): ResolvedTarget? {
        val credential = credentials.firstOrNull { it.id == active.credentialId } ?: return null
        val bot = credential.bots.firstOrNull { it.id == active.botId } ?: return null
        val chat = bot.chats.firstOrNull { it.id == active.chatId } ?: return null
        val thread = chat.threads.firstOrNull { it.id == active.threadId } ?: return null
        return ResolvedTarget(credential, bot, chat, thread)
    }

    fun withSelection(selection: ActiveSelection): AppConfigV2 =
        copy(active = selection).normalized()

    fun findCredential(id: String?): CredentialProfile? =
        credentials.firstOrNull { it.id == id }

    fun findBot(credentialId: String?, botId: String?): BotProfile? =
        findCredential(credentialId)?.bots?.firstOrNull { it.id == botId }

    fun findChat(credentialId: String?, botId: String?, chatId: String?): ChatProfile? =
        findBot(credentialId, botId)?.chats?.firstOrNull { it.id == chatId }

    fun findThread(
        credentialId: String?,
        botId: String?,
        chatId: String?,
        threadId: String?
    ): ThreadProfile? =
        findChat(credentialId, botId, chatId)?.threads?.firstOrNull { it.id == threadId }

    fun updateCredential(id: String, block: (CredentialProfile) -> CredentialProfile): AppConfigV2 =
        copy(credentials = credentials.map { if (it.id == id) block(it) else it }).normalized()

    fun updateBot(
        credentialId: String,
        botId: String,
        block: (BotProfile) -> BotProfile
    ): AppConfigV2 = updateCredential(credentialId) { credential ->
        credential.copy(bots = credential.bots.map { if (it.id == botId) block(it) else it })
    }

    fun updateChat(
        credentialId: String,
        botId: String,
        chatId: String,
        block: (ChatProfile) -> ChatProfile
    ): AppConfigV2 = updateBot(credentialId, botId) { bot ->
        bot.copy(chats = bot.chats.map { if (it.id == chatId) block(it) else it })
    }

    fun updateThread(
        credentialId: String,
        botId: String,
        chatId: String,
        threadId: String,
        block: (ThreadProfile) -> ThreadProfile
    ): AppConfigV2 = updateChat(credentialId, botId, chatId) { chat ->
        chat.copy(threads = chat.threads.map { if (it.id == threadId) block(it) else it })
    }

    fun addCredential(credential: CredentialProfile): AppConfigV2 =
        copy(credentials = credentials + credential).normalized()

    fun removeCredential(id: String): AppConfigV2 =
        copy(credentials = credentials.filterNot { it.id == id }).normalized()

    fun removeBot(credentialId: String, botId: String): AppConfigV2 =
        updateCredential(credentialId) { credential ->
            credential.copy(bots = credential.bots.filterNot { it.id == botId })
        }

    fun removeChat(credentialId: String, botId: String, chatId: String): AppConfigV2 =
        updateBot(credentialId, botId) { bot ->
            bot.copy(chats = bot.chats.filterNot { it.id == chatId })
        }

    fun removeThread(
        credentialId: String,
        botId: String,
        chatId: String,
        threadId: String
    ): AppConfigV2 = updateChat(credentialId, botId, chatId) { chat ->
        if (threadId == ThreadProfile.MAIN_ID) {
            chat
        } else {
            chat.copy(threads = chat.threads.filterNot { it.id == threadId })
        }
    }

    fun toRuntimeConfig(target: ResolvedTarget): BotConfig {
        val proxy = target.credential.proxy
        return BotConfig(
            apiId = target.credential.apiId,
            apiHash = target.credential.apiHash,
            botToken = target.bot.token,
            chatId = target.chat.chatId,
            threadId = target.thread.threadId?.toString().orEmpty(),
            proxyMode = proxy.mode,
            proxyHost = proxy.host,
            proxyPort = proxy.port,
            proxyUser = proxy.user,
            proxyPassword = proxy.password,
            port = server.port,
            bindLan = server.bindLan,
            localSecret = server.localSecret,
            workDirUri = target.bot.workDirUri,
            captionFileName = sending.captionFileName.ifBlank { "message.md" },
            parseMode = target.chat.parseMode.ifBlank { sending.defaultParseMode },
            sendMode = sending.legacySendMode,
            disableNotification = sending.disableNotification,
            protectContent = sending.protectContent,
            moveAfterSend = sending.moveAfterSend,
            autoStart = server.autoStart
        )
    }
}

data class ResolvedTarget(
    val credential: CredentialProfile,
    val bot: BotProfile,
    val chat: ChatProfile,
    val thread: ThreadProfile
) {
    val sessionKey: String get() = "${credential.id}:${bot.id}"

    /** Stable key used to correlate UI history requests with their target. */
    val uiKey: String get() = "$sessionKey|${chat.id}|${thread.id}"

    fun selection(): ActiveSelection = ActiveSelection(
        credentialId = credential.id,
        botId = bot.id,
        chatId = chat.id,
        threadId = thread.id
    )
}
