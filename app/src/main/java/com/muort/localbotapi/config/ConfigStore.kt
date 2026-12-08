package com.muort.localbotapi.config

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Hierarchical configuration store.
 *
 * The old flat `BotConfig` is still used as the runtime projection of the currently
 * selected target. This keeps TDLib, the HTTP server and the directory sender compatible
 * while the UI edits a four-level tree: credential -> bot -> chat -> thread.
 */
class ConfigStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("local_bot_api_config_v2", Context.MODE_PRIVATE)
    private val legacyPrefs = appContext.getSharedPreferences("local_bot_api_config", Context.MODE_PRIVATE)

    @Synchronized
    fun loadApp(): AppConfigV2 {
        val raw = prefs.getString(KEY_APP_CONFIG, null)
        if (!raw.isNullOrBlank()) {
            runCatching { decodeApp(JSONObject(raw)) }.getOrNull()?.let { return it.normalized() }
        }
        return migrateLegacy()
    }

    fun load(): BotConfig {
        val app = loadApp()
        val target = app.resolveTarget() ?: return BotConfig()
        return app.toRuntimeConfig(target)
    }

    @Synchronized
    fun saveApp(config: AppConfigV2) {
        val normalized = config.normalized()
        prefs.edit().putString(KEY_APP_CONFIG, encodeApp(normalized).toString()).apply()
    }

    @Synchronized
    fun update(block: (AppConfigV2) -> AppConfigV2): AppConfigV2 {
        val next = block(loadApp()).normalized()
        saveApp(next)
        return next
    }

    @Synchronized
    fun saveSelection(selection: ActiveSelection) {
        val next = loadApp().withSelection(selection)
        saveApp(next)
    }

    private fun migrateLegacy(): AppConfigV2 {
        val apiId = legacyPrefs.getString("apiId", "").orEmpty()
        val apiHash = legacyPrefs.getString("apiHash", "").orEmpty()
        val token = legacyPrefs.getString("botToken", "").orEmpty()
        val chatId = legacyPrefs.getString("chatId", "").orEmpty()
        val threadRaw = legacyPrefs.getString("threadId", "").orEmpty()
        val port = legacyPrefs.getString("port", "8081").orEmpty()
        val captionFile = legacyPrefs.getString("captionFileName", "message.md").orEmpty()
        val parseMode = legacyPrefs.getString("parseMode", "").orEmpty()
        val workDir = legacyPrefs.getString("workDirUri", "").orEmpty()

        if (apiId.isBlank() && apiHash.isBlank() && token.isBlank() && chatId.isBlank()) {
            val empty = AppConfigV2()
            prefs.edit().putString(KEY_APP_CONFIG, encodeApp(empty).toString()).apply()
            return empty
        }

        val proxy = ProxySettings(
            mode = runCatching {
                ProxyMode.valueOf(legacyPrefs.getString("proxyMode", ProxyMode.NONE.name).orEmpty())
            }.getOrDefault(ProxyMode.NONE),
            host = legacyPrefs.getString("proxyHost", "127.0.0.1").orEmpty(),
            port = legacyPrefs.getString("proxyPort", "1080").orEmpty(),
            user = legacyPrefs.getString("proxyUser", "").orEmpty(),
            password = legacyPrefs.getString("proxyPassword", "").orEmpty()
        )

        val thread = threadRaw.trim().toLongOrNull()?.takeIf { it > 0 }?.let {
            ThreadProfile("thread-legacy", it.toString(), it)
        }
        val main = ThreadProfile.main()
        val threads = if (thread == null) listOf(main) else listOf(main, thread)
        val chat = ChatProfile(
            id = "chat-legacy",
            label = chatId.ifBlank { "Chat" },
            chatId = chatId,
            username = chatId.takeIf { it.startsWith("@") },
            parseMode = parseMode,
            threads = threads,
            lastThreadId = thread?.id ?: ThreadProfile.MAIN_ID
        )
        val bot = BotProfile(
            id = "bot-legacy",
            label = if (token.contains(":")) {
                "@${token.substringBefore(':').ifBlank { "bot" }}"
            } else {
                "Bot"
            },
            token = token,
            chats = if (chatId.isBlank()) emptyList() else listOf(chat),
            lastChatId = if (chatId.isBlank()) null else chat.id,
            workDirUri = workDir
        )
        val credential = CredentialProfile(
            id = "cred-legacy",
            label = "Telegram API",
            apiId = apiId,
            apiHash = apiHash,
            proxy = proxy,
            bots = if (token.isBlank()) emptyList() else listOf(bot),
            lastBotId = if (token.isBlank()) null else bot.id
        )
        val app = AppConfigV2(
            credentials = listOf(credential),
            active = ActiveSelection(
                credentialId = credential.id,
                botId = bot.id.takeIf { token.isNotBlank() },
                chatId = chat.id.takeIf { chatId.isNotBlank() },
                threadId = (thread?.id ?: ThreadProfile.MAIN_ID).takeIf { chatId.isNotBlank() }
            ),
            server = ServerSettings(
                port = port,
                bindLan = legacyPrefs.getBoolean("bindLan", false),
                localSecret = legacyPrefs.getString("localSecret", "").orEmpty(),
                autoStart = legacyPrefs.getBoolean("autoStart", false)
            ),
            sending = SendingSettings(
                captionFileName = captionFile,
                moveAfterSend = legacyPrefs.getBoolean("moveAfterSend", true),
                disableNotification = legacyPrefs.getBoolean("disableNotification", false),
                protectContent = legacyPrefs.getBoolean("protectContent", false),
                defaultParseMode = parseMode,
                legacySendMode = runCatching {
                    SendMode.valueOf(legacyPrefs.getString("sendMode", SendMode.FILES.name).orEmpty())
                }.getOrDefault(SendMode.FILES)
            )
        ).normalized()

        val backup = JSONObject()
        legacyPrefs.all.forEach { (key, value) -> backup.put(key, value) }
        prefs.edit()
            .putString(KEY_LEGACY_BACKUP, backup.toString())
            .putString(KEY_APP_CONFIG, encodeApp(app).toString())
            .apply()
        return app
    }

    private fun encodeApp(app: AppConfigV2): JSONObject = JSONObject()
        .put("schemaVersion", app.schemaVersion)
        .put("credentials", JSONArray().apply { app.credentials.forEach { put(encodeCredential(it)) } })
        .put("active", encodeSelection(app.active))
        .put("server", encodeServer(app.server))
        .put("sending", encodeSending(app.sending))

    private fun encodeCredential(value: CredentialProfile): JSONObject = JSONObject()
        .put("id", value.id)
        .put("label", value.label)
        .put("apiId", value.apiId)
        .put("apiHash", value.apiHash)
        .put("proxy", encodeProxy(value.proxy))
        .put("bots", JSONArray().apply { value.bots.forEach { put(encodeBot(it)) } })
        .put("lastBotId", value.lastBotId ?: JSONObject.NULL)

    private fun encodeBot(value: BotProfile): JSONObject = JSONObject()
        .put("id", value.id)
        .put("label", value.label)
        .put("token", value.token)
        .put("username", value.username ?: JSONObject.NULL)
        .put("chats", JSONArray().apply { value.chats.forEach { put(encodeChat(it)) } })
        .put("lastChatId", value.lastChatId ?: JSONObject.NULL)
        .put("workDirUri", value.workDirUri)
        .put("createdAt", value.createdAt)

    private fun encodeChat(value: ChatProfile): JSONObject = JSONObject()
        .put("id", value.id)
        .put("label", value.label)
        .put("chatId", value.chatId)
        .put("username", value.username ?: JSONObject.NULL)
        .put("kind", value.kind.name)
        .put("isForum", value.isForum)
        .put("parseMode", value.parseMode)
        .put("threads", JSONArray().apply { value.threads.forEach { put(encodeThread(it)) } })
        .put("lastThreadId", value.lastThreadId)

    private fun encodeThread(value: ThreadProfile): JSONObject = JSONObject()
        .put("id", value.id)
        .put("label", value.label)
        .put("threadId", value.threadId ?: JSONObject.NULL)

    private fun encodeProxy(value: ProxySettings): JSONObject = JSONObject()
        .put("mode", value.mode.name)
        .put("host", value.host)
        .put("port", value.port)
        .put("user", value.user)
        .put("password", value.password)

    private fun encodeServer(value: ServerSettings): JSONObject = JSONObject()
        .put("port", value.port)
        .put("bindLan", value.bindLan)
        .put("localSecret", value.localSecret)
        .put("autoStart", value.autoStart)

    private fun encodeSending(value: SendingSettings): JSONObject = JSONObject()
        .put("captionFileName", value.captionFileName)
        .put("moveAfterSend", value.moveAfterSend)
        .put("disableNotification", value.disableNotification)
        .put("protectContent", value.protectContent)
        .put("defaultParseMode", value.defaultParseMode)
        .put("legacySendMode", value.legacySendMode.name)

    private fun encodeSelection(value: ActiveSelection): JSONObject = JSONObject()
        .put("credentialId", value.credentialId ?: JSONObject.NULL)
        .put("botId", value.botId ?: JSONObject.NULL)
        .put("chatId", value.chatId ?: JSONObject.NULL)
        .put("threadId", value.threadId ?: JSONObject.NULL)

    private fun decodeApp(json: JSONObject): AppConfigV2 {
        val credentials = ArrayList<CredentialProfile>()
        json.optJSONArray("credentials")?.let { array ->
            for (index in 0 until array.length()) {
                array.optJSONObject(index)?.let { credentials.add(decodeCredential(it)) }
            }
        }
        return AppConfigV2(
            schemaVersion = json.optInt("schemaVersion", 2),
            credentials = credentials,
            active = json.optJSONObject("active")?.let { decodeSelection(it) } ?: ActiveSelection(),
            server = json.optJSONObject("server")?.let { decodeServer(it) } ?: ServerSettings(),
            sending = json.optJSONObject("sending")?.let { decodeSending(it) } ?: SendingSettings()
        ).normalized()
    }

    private fun decodeCredential(json: JSONObject): CredentialProfile {
        val bots = ArrayList<BotProfile>()
        json.optJSONArray("bots")?.let { array ->
            for (index in 0 until array.length()) {
                array.optJSONObject(index)?.let { bots.add(decodeBot(it)) }
            }
        }
        return CredentialProfile(
            id = json.optString("id"),
            label = json.optString("label"),
            apiId = json.optString("apiId"),
            apiHash = json.optString("apiHash"),
            proxy = json.optJSONObject("proxy")?.let { decodeProxy(it) } ?: ProxySettings(),
            bots = bots,
            lastBotId = if (json.isNull("lastBotId")) null else json.optString("lastBotId").takeIf { it.isNotBlank() }
        )
    }

    private fun decodeBot(json: JSONObject): BotProfile {
        val chats = ArrayList<ChatProfile>()
        json.optJSONArray("chats")?.let { array ->
            for (index in 0 until array.length()) {
                array.optJSONObject(index)?.let { chats.add(decodeChat(it)) }
            }
        }
        return BotProfile(
            id = json.optString("id"),
            label = json.optString("label"),
            token = json.optString("token"),
            username = if (json.isNull("username")) null else json.optString("username").takeIf { it.isNotBlank() },
            chats = chats,
            lastChatId = if (json.isNull("lastChatId")) null else json.optString("lastChatId").takeIf { it.isNotBlank() },
            workDirUri = json.optString("workDirUri"),
            createdAt = json.optLong("createdAt", 0L)
        )
    }

    private fun decodeChat(json: JSONObject): ChatProfile {
        val threads = ArrayList<ThreadProfile>()
        json.optJSONArray("threads")?.let { array ->
            for (index in 0 until array.length()) {
                array.optJSONObject(index)?.let { threads.add(decodeThread(it)) }
            }
        }
        return ChatProfile(
            id = json.optString("id"),
            label = json.optString("label"),
            chatId = json.optString("chatId"),
            username = if (json.isNull("username")) null else json.optString("username").takeIf { it.isNotBlank() },
            kind = runCatching { ChatKind.valueOf(json.optString("kind")) }.getOrDefault(ChatKind.UNKNOWN),
            isForum = json.optBoolean("isForum", false),
            parseMode = json.optString("parseMode"),
            threads = threads.ifEmpty { listOf(ThreadProfile.main()) },
            lastThreadId = json.optString("lastThreadId").ifBlank { ThreadProfile.MAIN_ID }
        )
    }

    private fun decodeThread(json: JSONObject): ThreadProfile {
        val threadId = if (json.isNull("threadId")) {
            null
        } else {
            json.optLong("threadId", 0L).takeIf { it > 0L }
        }
        return ThreadProfile(
            id = json.optString("id"),
            label = json.optString("label"),
            threadId = threadId
        )
    }

    private fun decodeProxy(json: JSONObject): ProxySettings = ProxySettings(
        mode = runCatching { ProxyMode.valueOf(json.optString("mode")) }.getOrDefault(ProxyMode.NONE),
        host = json.optString("host").ifBlank { "127.0.0.1" },
        port = json.optString("port").ifBlank { "1080" },
        user = json.optString("user"),
        password = json.optString("password")
    )

    private fun decodeServer(json: JSONObject): ServerSettings = ServerSettings(
        port = json.optString("port").ifBlank { "8081" },
        bindLan = json.optBoolean("bindLan", false),
        localSecret = json.optString("localSecret"),
        autoStart = json.optBoolean("autoStart", false)
    )

    private fun decodeSending(json: JSONObject): SendingSettings = SendingSettings(
        captionFileName = json.optString("captionFileName").ifBlank { "message.md" },
        moveAfterSend = json.optBoolean("moveAfterSend", true),
        disableNotification = json.optBoolean("disableNotification", false),
        protectContent = json.optBoolean("protectContent", false),
        defaultParseMode = json.optString("defaultParseMode"),
        legacySendMode = runCatching {
            SendMode.valueOf(json.optString("legacySendMode"))
        }.getOrDefault(SendMode.FILES)
    )

    private fun decodeSelection(json: JSONObject): ActiveSelection = ActiveSelection(
        credentialId = if (json.isNull("credentialId")) null else json.optString("credentialId").takeIf { it.isNotBlank() },
        botId = if (json.isNull("botId")) null else json.optString("botId").takeIf { it.isNotBlank() },
        chatId = if (json.isNull("chatId")) null else json.optString("chatId").takeIf { it.isNotBlank() },
        threadId = if (json.isNull("threadId")) null else json.optString("threadId").takeIf { it.isNotBlank() }
    )

    companion object {
        private const val KEY_APP_CONFIG = "app_config_v2"
        private const val KEY_LEGACY_BACKUP = "legacy_backup_v1"
    }
}
