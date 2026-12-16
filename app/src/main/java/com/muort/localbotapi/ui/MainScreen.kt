package com.muort.localbotapi.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.view.ViewTreeObserver
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.muort.localbotapi.BuildConfig
import com.muort.localbotapi.R
import com.muort.localbotapi.config.ActiveSelection
import com.muort.localbotapi.config.AppConfigV2
import com.muort.localbotapi.config.ConfigStore
import com.muort.localbotapi.config.ResolvedTarget
import com.muort.localbotapi.core.BotRuntime
import com.muort.localbotapi.data.ChatHistorySnapshot
import com.muort.localbotapi.data.LinkPreviewInfo
import com.muort.localbotapi.data.MessageButton
import com.muort.localbotapi.data.MessageEntity
import com.muort.localbotapi.data.MessageReply
import com.muort.localbotapi.data.TelegramMessage
import com.muort.localbotapi.service.BotService
import com.muort.localbotapi.service.SendRequest
import com.muort.localbotapi.service.SendRequestItem
import com.muort.localbotapi.net.BotApiHistory
import com.muort.localbotapi.net.TelegramFileLinks
import com.muort.localbotapi.work.AttachmentStager
import com.muort.localbotapi.work.DirectorySource
import com.muort.localbotapi.work.PendingAttachment
import com.muort.localbotapi.work.formatBytes
import com.muort.localbotapi.work.scanDirectory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLEncoder
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

private enum class MainPage { CHAT, SETTINGS, TARGETS, LOGS }

private const val MAX_ATTACHMENTS = 20
private const val MAX_FILE_BYTES = 2L * 1024L * 1024L * 1024L

@Composable
fun MainScreen(appearanceStore: AppearanceStore) {
    val context = LocalContext.current
    val store = remember { ConfigStore(context) }
    val focusManager = LocalFocusManager.current
    var appConfig by remember { mutableStateOf(store.loadApp()) }
    var page by remember { mutableStateOf(MainPage.CHAT) }
    var targetsParent by remember { mutableStateOf(MainPage.CHAT) }
    var logsParent by remember { mutableStateOf(MainPage.CHAT) }

    fun navigateBack() {
        focusManager.clearFocus()
        when (page) {
            MainPage.SETTINGS -> {
                appConfig = store.loadApp()
                page = MainPage.CHAT
            }
            MainPage.TARGETS -> {
                appConfig = store.loadApp()
                page = targetsParent
            }
            MainPage.LOGS -> page = logsParent
            MainPage.CHAT -> Unit
        }
    }

    fun sendServiceAction(action: String, selection: ActiveSelection? = null) {
        val intent = Intent(context, BotService::class.java).setAction(action)
        if (selection != null) {
            intent.putExtra(BotService.EXTRA_CREDENTIAL_ID, selection.credentialId ?: "")
            intent.putExtra(BotService.EXTRA_BOT_ID, selection.botId ?: "")
            intent.putExtra(BotService.EXTRA_CHAT_ID, selection.chatId ?: "")
            intent.putExtra(BotService.EXTRA_THREAD_ID, selection.threadId ?: "")
        }
        ContextCompat.startForegroundService(context, intent)
    }

    fun selectTarget(selection: ActiveSelection) {
        val next = store.loadApp().withSelection(selection)
        val target = next.resolveTarget() ?: return
        store.saveApp(next)
        appConfig = next
        if (BotRuntime.serviceActive.value) {
            sendServiceAction(BotService.ACTION_SELECT_TARGET, target.selection())
        } else {
            BotRuntime.activeTarget.value = target
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        BackHandler(enabled = page != MainPage.CHAT) { navigateBack() }
        BackSwipeBox(
            enabled = page != MainPage.CHAT,
            onBack = ::navigateBack
        ) {
            Box(Modifier.fillMaxSize()) {
                // Chat stays composed while Settings, Targets or Logs are open.
                // This keeps the TDLib collectors, message cache and scroll
                // position alive, so returning never restarts "Loading history".
                ChatWorkspace(
                    appConfig = appConfig,
                    onConfigChanged = { appConfig = it },
                    onSelectTarget = ::selectTarget,
                    onOpenSettings = {
                        focusManager.clearFocus()
                        page = MainPage.SETTINGS
                    },
                    onOpenTargets = {
                        focusManager.clearFocus()
                        targetsParent = MainPage.CHAT
                        page = MainPage.TARGETS
                    },
                    onOpenLogs = {
                        focusManager.clearFocus()
                        logsParent = MainPage.CHAT
                        page = MainPage.LOGS
                    }
                )

                if (page != MainPage.CHAT) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                    ) {
                        when (page) {
                            MainPage.SETTINGS -> SettingsScreen(
                                appConfig = appConfig,
                                appearanceStore = appearanceStore,
                                onBack = ::navigateBack,
                                onOpenTargets = {
                                    targetsParent = MainPage.SETTINGS
                                    page = MainPage.TARGETS
                                },
                                onOpenLogs = {
                                    logsParent = MainPage.SETTINGS
                                    page = MainPage.LOGS
                                },
                                onConfigChanged = { appConfig = it }
                            )

                            MainPage.TARGETS -> TargetsScreen(
                                appConfig = appConfig,
                                onBack = ::navigateBack,
                                onConfigChanged = { appConfig = it },
                                onSelectTarget = ::selectTarget
                            )

                            MainPage.LOGS -> LogsScreen(
                                onBack = {
                                    appConfig = store.loadApp()
                                    page = logsParent
                                }
                            )

                            MainPage.CHAT -> Unit
                        }
                    }
                }
            }
        }

        val density = LocalDensity.current
        val statusBarHeight = with(density) {
            WindowInsets.statusBars.getTop(density).toDp()
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(statusBarHeight)
                .background(MaterialTheme.colorScheme.surface)
                .align(Alignment.TopCenter)
        )
    }
}

@Composable
private fun ChatWorkspace(
    appConfig: AppConfigV2,
    onConfigChanged: (AppConfigV2) -> Unit,
    onSelectTarget: (ActiveSelection) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenTargets: () -> Unit,
    onOpenLogs: () -> Unit
) {
    val context = LocalContext.current
    val store = remember { ConfigStore(context) }
    val scope = rememberCoroutineScope()
    val target = appConfig.resolveTarget()
    val serviceActive by BotRuntime.serviceActive.collectAsStateWithLifecycle()
    val serviceState by BotRuntime.serviceState.collectAsStateWithLifecycle()
    val serverRunning by BotRuntime.serverRunning.collectAsStateWithLifecycle()
    val busy by BotRuntime.busy.collectAsStateWithLifecycle()
    val progress by BotRuntime.progress.collectAsStateWithLifecycle()
    val statusText by BotRuntime.statusText.collectAsStateWithLifecycle()
    val runtimeTarget by BotRuntime.activeTarget.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    var messages by remember { mutableStateOf<List<TelegramMessage>>(emptyList()) }
    var resolvedChatId by remember { mutableStateOf<Long?>(null) }
    var historyLoading by remember { mutableStateOf(false) }
    var historyError by remember { mutableStateOf<String?>(null) }
    var historyRequestedFor by remember { mutableStateOf<String?>(null) }
    var wasBusy by remember { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf("") }
    var attachments by remember { mutableStateOf<List<PendingAttachment>>(emptyList()) }
    var directory by remember { mutableStateOf<DirectorySource?>(null) }
    var staging by remember { mutableStateOf(false) }
    var inputError by remember { mutableStateOf<String?>(null) }
    var pickerLevel by remember { mutableStateOf<TargetLevel?>(null) }
    var lastTargetKey by remember { mutableStateOf<String?>(null) }
    var lastSessionKey by remember { mutableStateOf<String?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showAttachmentSheet by remember { mutableStateOf(false) }
    val mediaPaths by BotRuntime.mediaPaths.collectAsStateWithLifecycle()
    val botProfile by BotRuntime.botProfile.collectAsStateWithLifecycle()
    val conversationProfile by BotRuntime.conversationProfile.collectAsStateWithLifecycle()
    val lanIp = rememberWifiIpv4()
    val mediaFailed by BotRuntime.mediaFailed.collectAsStateWithLifecycle()
    var loadingKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var actionMessage by remember { mutableStateOf<TelegramMessage?>(null) }
    var editingMessage by remember { mutableStateOf<TelegramMessage?>(null) }
    var editingText by remember { mutableStateOf("") }
    var previewMessage by remember { mutableStateOf<TelegramMessage?>(null) }
    var callbackAlert by remember { mutableStateOf<BotRuntime.CallbackAlert?>(null) }

    val targetKey = target?.uiKey

    fun requestHistory(force: Boolean = false) {
        val current = target ?: return
        if (!serviceActive || serviceState != BotRuntime.ServiceState.RUNNING) {
            historyLoading = false
            historyError = null
            return
        }
        if (!force && (historyLoading || historyRequestedFor == current.uiKey)) return
        historyRequestedFor = current.uiKey
        historyLoading = true
        historyError = null
        val selection = current.selection()
        val intent = Intent(context, BotService::class.java)
            .setAction(BotService.ACTION_LOAD_HISTORY)
            .putExtra(BotService.EXTRA_CREDENTIAL_ID, selection.credentialId)
            .putExtra(BotService.EXTRA_BOT_ID, selection.botId)
            .putExtra(BotService.EXTRA_CHAT_ID, selection.chatId)
            .putExtra(BotService.EXTRA_THREAD_ID, selection.threadId)
        ContextCompat.startForegroundService(context, intent)
    }

    fun selectionIntent(action: String): Intent? {
        val current = target ?: return null
        val selection = current.selection()
        return Intent(context, BotService::class.java)
            .setAction(action)
            .putExtra(BotService.EXTRA_CREDENTIAL_ID, selection.credentialId)
            .putExtra(BotService.EXTRA_BOT_ID, selection.botId)
            .putExtra(BotService.EXTRA_CHAT_ID, selection.chatId)
            .putExtra(BotService.EXTRA_THREAD_ID, selection.threadId)
    }

    fun copyMessage(message: TelegramMessage) {
        val payload = messageCopyText(context, message)
        if (payload.isBlank()) return
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("Local Bot API", payload))
        Toast.makeText(context, R.string.chat_copied, Toast.LENGTH_SHORT).show()
    }

    fun existingLocalPath(path: String?): String? =
        path?.takeIf { it.isNotBlank() && File(it).isFile }

    fun previewPathFor(message: TelegramMessage): String? {
        return existingLocalPath(message.previewFileKey?.let { mediaPaths[it] })
            ?: existingLocalPath(message.previewPath)
            ?: existingLocalPath(message.mediaFileKey?.let { mediaPaths[it] })
            ?: existingLocalPath(message.mediaPath)
    }

    fun selectionFilledIntent(action: String): Intent? {
        val base = selectionIntent(action) ?: return null
        val current = target ?: return null
        val selection = current.selection()
        base.putExtra(BotService.EXTRA_CREDENTIAL_ID, selection.credentialId)
        base.putExtra(BotService.EXTRA_BOT_ID, selection.botId)
        base.putExtra(BotService.EXTRA_CHAT_ID, selection.chatId)
        base.putExtra(BotService.EXTRA_THREAD_ID, selection.threadId)
        return base
    }

    fun videoPathFor(message: TelegramMessage): String? {
        return existingLocalPath(message.mediaFileKey?.let { mediaPaths[it] })
            ?: existingLocalPath(message.mediaPath)
    }

    fun loadMedia(message: TelegramMessage) {
        if (!serviceActive || serviceState != BotRuntime.ServiceState.RUNNING) {
            Toast.makeText(context, R.string.chat_service_required, Toast.LENGTH_SHORT).show()
            return
        }
        val preferredKey = if (message.contentType == "sticker" &&
            !message.mediaMime.isNullOrBlank() && message.mediaMime != "image/webp" &&
            !message.previewFileKey.isNullOrBlank()
        ) {
            message.previewFileKey
        } else {
            message.mediaFileKey?.takeIf { it.isNotBlank() } ?: message.previewFileKey
        }
        val key = preferredKey?.takeIf { it.isNotBlank() }
            ?: run {
                Toast.makeText(context, R.string.chat_download_unavailable, Toast.LENGTH_SHORT).show()
                return
            }
        if (mediaPaths.containsKey(key)) return
        val intent = selectionFilledIntent(BotService.ACTION_LOAD_MEDIA) ?: return
        intent.putExtra(BotService.EXTRA_FILE_KEY, key)
        intent.putExtra(BotService.EXTRA_NUMERIC_CHAT_ID, resolvedChatId ?: message.chatId)
        intent.putExtra(BotService.EXTRA_MESSAGE_ID, message.id)
        loadingKeys = loadingKeys + key
        ContextCompat.startForegroundService(context, intent)
    }

    fun downloadMedia(message: TelegramMessage) {
        if (!serviceActive || serviceState != BotRuntime.ServiceState.RUNNING) {
            Toast.makeText(context, R.string.chat_service_required, Toast.LENGTH_SHORT).show()
            return
        }
        if (!message.hasDownloadableMedia) {
            Toast.makeText(context, R.string.chat_download_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val fileKey = message.mediaFileKey?.takeIf { it.isNotBlank() }
            ?: message.previewFileKey?.takeIf { it.isNotBlank() }
            ?: run {
                Toast.makeText(context, R.string.chat_download_unavailable, Toast.LENGTH_SHORT).show()
                return
            }
        val fileName = message.mediaName?.takeIf { it.isNotBlank() }
            ?: defaultMediaFileName(message)
        val mime = message.mediaMime?.takeIf { it.isNotBlank() }
            ?: defaultMediaMime(message.contentType)
        val intent = selectionFilledIntent(BotService.ACTION_DOWNLOAD_MEDIA) ?: return
        intent.putExtra(BotService.EXTRA_FILE_KEY, fileKey)
        intent.putExtra(BotService.EXTRA_NUMERIC_CHAT_ID, resolvedChatId ?: message.chatId)
        intent.putExtra(BotService.EXTRA_MESSAGE_ID, message.id)
        intent.putExtra(BotService.EXTRA_FILE_NAME, fileName)
        intent.putExtra(BotService.EXTRA_MIME_TYPE, mime.orEmpty())
        ContextCompat.startForegroundService(context, intent)
    }

    fun mediaDownloadLink(message: TelegramMessage): String? {
        val key = message.mediaFileKey?.takeIf { it.isNotBlank() }
            ?: message.previewFileKey?.takeIf { it.isNotBlank() }
            ?: return null
        val token = target?.bot?.token?.trim().orEmpty()
        if (token.isBlank()) return null
        val port = appConfig.server.port.trim().toIntOrNull()
            ?.takeIf { it in 1..65535 } ?: 8081
        val host = if (appConfig.server.bindLan && !lanIp.isNullOrBlank()) lanIp else "127.0.0.1"
        val path = when {
            key.startsWith("td:") -> "td/" + key.removePrefix("td:")
            key.startsWith("tg:") -> "tg/" + URLEncoder.encode(key.removePrefix("tg:"), "UTF-8")
            else -> return null
        }
        return "http://$host:$port/file/bot$token/$path"
    }

    fun copyDownloadLink(message: TelegramMessage) {
        val token = target?.bot?.token?.trim().orEmpty()
        val cloudFileId = when {
            message.mediaFileKey?.startsWith("tg:") == true ->
                message.mediaFileKey.removePrefix("tg:")
            message.mediaFileKey.isNullOrBlank() &&
                message.previewFileKey?.startsWith("tg:") == true ->
                message.previewFileKey.removePrefix("tg:")
            else -> null
        }
        val localFallback = mediaDownloadLink(message)
        if (cloudFileId == null && localFallback == null) {
            Toast.makeText(context, R.string.chat_link_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            var cloudId = cloudFileId
            if (cloudId == null && token.isNotBlank() && !message.isOutgoing &&
                message.hasDownloadableMedia
            ) {
                val chatId = resolvedChatId ?: message.chatId
                if (chatId != 0L) {
                    val recent = runCatching {
                        BotApiHistory.fetchRecent(
                            token = token,
                            chatId = chatId,
                            threadId = target?.thread?.threadId
                        )
                    }.getOrNull().orEmpty()
                    val match = recent.firstOrNull {
                        it.date == message.date && it.contentType == message.contentType &&
                            (message.senderId == null || it.senderId == message.senderId)
                    } ?: recent.firstOrNull {
                        it.date == message.date && it.contentType == message.contentType
                    }
                    cloudId = match?.mediaFileKey
                        ?.takeIf { it.startsWith("tg:") }
                        ?.removePrefix("tg:")
                }
            }
            val official = if (token.isNotBlank() && cloudId != null) {
                TelegramFileLinks.officialFileUrl(token, cloudId)
            } else {
                null
            }
            val link = official ?: localFallback
            withContext(Dispatchers.Main) {
                if (link.isNullOrBlank()) {
                    Toast.makeText(context, R.string.chat_link_unavailable, Toast.LENGTH_SHORT).show()
                    return@withContext
                }
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText("Telegram file link", link))
                Toast.makeText(
                    context,
                    if (official != null) R.string.chat_link_copied
                    else R.string.chat_link_local_fallback,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    fun withdrawMessage(message: TelegramMessage) {
        if (!serviceActive || serviceState != BotRuntime.ServiceState.RUNNING) {
            Toast.makeText(context, R.string.chat_service_required, Toast.LENGTH_SHORT).show()
            return
        }
        val intent = selectionFilledIntent(BotService.ACTION_DELETE_MESSAGE) ?: return
        intent.putExtra(BotService.EXTRA_NUMERIC_CHAT_ID, resolvedChatId ?: message.chatId)
        intent.putExtra(BotService.EXTRA_MESSAGE_ID, message.id)
        intent.putExtra(BotService.EXTRA_MATCH_KEY, message.editMatchKey)
        ContextCompat.startForegroundService(context, intent)
    }

    fun editMessage(message: TelegramMessage, newText: String) {
        if (!serviceActive || serviceState != BotRuntime.ServiceState.RUNNING) {
            Toast.makeText(context, R.string.chat_service_required, Toast.LENGTH_SHORT).show()
            return
        }
        val trimmed = newText.trim()
        if (trimmed.isBlank()) {
            Toast.makeText(context, R.string.chat_edit_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val intent = selectionFilledIntent(BotService.ACTION_EDIT_MESSAGE) ?: return
        intent.putExtra(BotService.EXTRA_NUMERIC_CHAT_ID, resolvedChatId ?: message.chatId)
        intent.putExtra(BotService.EXTRA_MESSAGE_ID, message.id)
        intent.putExtra(BotService.EXTRA_MESSAGE_TEXT, trimmed)
        ContextCompat.startForegroundService(context, intent)
    }

    fun handleMessageClick(message: TelegramMessage) {
        when {
            message.isService -> Unit
            isVideoMessage(message) -> {
                if (videoPathFor(message) == null) loadMedia(message)
                else previewMessage = message
            }
            message.contentType == "photo" ||
                message.contentType == "sticker" ||
                message.contentType == "animation" -> {
                if (previewPathFor(message) != null) {
                    previewMessage = message
                } else {
                    loadMedia(message)
                }
            }
            message.hasDownloadableMedia -> actionMessage = message
            else -> copyMessage(message)
        }
    }

    fun pressButton(message: TelegramMessage, button: MessageButton) {
        when (button.kind) {
            "url" -> {
                val value = button.value?.trim().orEmpty()
                if (value.isBlank()) {
                    Toast.makeText(context, R.string.chat_button_unavailable, Toast.LENGTH_SHORT).show()
                    return
                }
                val uri = if (value.startsWith("http://") || value.startsWith("https://") ||
                    value.startsWith("tg://")
                ) {
                    Uri.parse(value)
                } else {
                    Uri.parse("https://$value")
                }
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    .onFailure {
                        Toast.makeText(context, R.string.chat_button_unavailable, Toast.LENGTH_SHORT).show()
                    }
            }
            "copy" -> {
                val value = button.value?.takeIf { it.isNotBlank() } ?: return
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText("Local Bot API", value))
                Toast.makeText(context, R.string.chat_copied, Toast.LENGTH_SHORT).show()
            }
            "callback" -> {
                if (!serviceActive || serviceState != BotRuntime.ServiceState.RUNNING) {
                    Toast.makeText(context, R.string.chat_service_required, Toast.LENGTH_SHORT).show()
                    return
                }
                val intent = selectionFilledIntent(BotService.ACTION_PRESS_CALLBACK) ?: return
                intent.putExtra(BotService.EXTRA_NUMERIC_CHAT_ID, resolvedChatId ?: message.chatId)
                intent.putExtra(BotService.EXTRA_MESSAGE_ID, message.id)
                intent.putExtra(BotService.EXTRA_CALLBACK_DATA, button.value.orEmpty())
                intent.putExtra(BotService.EXTRA_MESSAGE_TEXT, message.text)
                ContextCompat.startForegroundService(context, intent)
            }
            else -> Toast.makeText(context, R.string.chat_button_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    fun clearLocalHistory() {
        showClearConfirm = false
        messages = emptyList()
        historyError = null
        historyRequestedFor = null
        if (serviceActive && serviceState == BotRuntime.ServiceState.RUNNING) {
            selectionIntent(BotService.ACTION_CLEAR_HISTORY)
                ?.let { ContextCompat.startForegroundService(context, it) }
        }
    }

    LaunchedEffect(runtimeTarget) {
        val runtime = runtimeTarget ?: return@LaunchedEffect
        if (runtime.selection() != appConfig.active) {
            onConfigChanged(store.loadApp())
        }
    }

    LaunchedEffect(targetKey) {
        if (lastTargetKey != null && lastTargetKey != targetKey) {
            if (!busy) {
                attachments.forEach { AttachmentStager.cleanup(it) }
            }
            attachments = emptyList()
            text = ""
            inputError = null
        }
        lastTargetKey = targetKey
        messages = emptyList()
        resolvedChatId = null
        historyLoading = false
        historyError = null
        historyRequestedFor = null
    }

    LaunchedEffect(targetKey, serviceActive, serviceState) {
        if (target == null) {
            historyLoading = false
            historyError = null
            historyRequestedFor = null
            return@LaunchedEffect
        }
        if (serviceActive && serviceState == BotRuntime.ServiceState.RUNNING) {
            requestHistory()
        } else if (!serviceActive) {
            historyLoading = false
            historyError = null
            historyRequestedFor = null
        } else if (serviceState == BotRuntime.ServiceState.ERROR) {
            historyLoading = false
            historyRequestedFor = null
            historyError = statusText.ifBlank {
                context.getString(R.string.chat_start_to_load)
            }
        }
    }

    LaunchedEffect(targetKey) {
        BotRuntime.historySnapshots.collect { snapshot ->
            if (snapshot.targetKey != targetKey) return@collect
            historyLoading = false
            if (snapshot.error != null) {
                historyError = snapshot.error
            } else {
                messages = snapshot.messages
                    .distinctBy { it.dedupeKey }
                    .sortedWith(compareBy({ it.date }, { it.id }))
                resolvedChatId = snapshot.chatId
                historyError = null
            }
        }
    }

    LaunchedEffect(targetKey, resolvedChatId) {
        BotRuntime.liveMessages.collect { event ->
            val current = target ?: return@collect
            if (event.sessionKey != current.sessionKey) return@collect
            if (resolvedChatId != null && event.message.chatId != resolvedChatId) return@collect
            if (!messageMatchesThread(event.message, current.thread.threadId)) return@collect
            val incoming = event.message
            // A live TDLib copy carries TDLib file ids (needed for >20 MB downloads),
            // so prefer it over an earlier cloud Bot API copy of the same post.
            val base = if (incoming.hasTdMedia) {
                messages.filterNot { it.dedupeKey == incoming.dedupeKey && !it.hasTdMedia }
            } else {
                messages
            }
            messages = (base + incoming)
                .distinctBy { it.dedupeKey }
                .sortedWith(compareBy({ it.date }, { it.id }))
        }
    }

    LaunchedEffect(busy) {
        if (wasBusy && !busy) requestHistory(force = true)
        wasBusy = busy
    }

    LaunchedEffect(target?.sessionKey) {
        if (lastSessionKey != null && lastSessionKey != target?.sessionKey) {
            directory = null
        }
        lastSessionKey = target?.sessionKey
    }

    LaunchedEffect(target?.sessionKey, target?.bot?.workDirUri) {
        val uriString = target?.bot?.workDirUri.orEmpty()
        if (uriString.isBlank() || directory?.uriString == uriString) return@LaunchedEffect
        val uri = Uri.parse(uriString)
        directory = DirectorySource(
            id = UUID.randomUUID().toString(),
            uriString = uriString,
            label = uri.lastPathSegment.orEmpty(),
            loading = true
        )
        val scanned = scanDirectory(context, uri, appConfig.sending.captionFileName)
        directory = scanned
        if (text.isBlank() && !scanned.caption.isNullOrBlank()) {
            text = scanned.caption
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    LaunchedEffect(Unit) {
        BotRuntime.notices.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(Unit) {
        BotRuntime.callbackAlerts.collect { alert ->
            if (alert.showAlert) {
                callbackAlert = alert
            } else {
                if (alert.text.isNotBlank()) {
                    Toast.makeText(context, alert.text, Toast.LENGTH_SHORT).show()
                }
                if (alert.url.isNotBlank()) {
                    val opened = runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(alert.url)))
                    }.isSuccess
                    if (!opened) Toast.makeText(context, alert.url, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    
    fun startService() {
        val current = target
        if (current == null) {
            onOpenTargets()
            return
        }
        store.saveApp(appConfig.withSelection(current.selection()))
        val intent = Intent(context, BotService::class.java).setAction(BotService.ACTION_START)
        ContextCompat.startForegroundService(context, intent)
    }

    fun stopService() {
        val intent = Intent(context, BotService::class.java).setAction(BotService.ACTION_STOP)
        ContextCompat.startForegroundService(context, intent)
    }

    fun persistConfig(next: AppConfigV2) {
        store.saveApp(next)
        onConfigChanged(next)
    }

    fun clearAttachments(deleteFiles: Boolean) {
        if (deleteFiles) attachments.forEach { AttachmentStager.cleanup(it) }
        attachments = emptyList()
    }

    fun stageUris(uris: List<Uri>, forceDocument: Boolean) {
        if (uris.isEmpty()) return
        val room = MAX_ATTACHMENTS - attachments.size
        if (room <= 0) {
            inputError = context.getString(R.string.chat_attachment_limit, MAX_ATTACHMENTS)
            return
        }
        if (uris.size > room) {
            inputError = context.getString(R.string.chat_attachment_limit, MAX_ATTACHMENTS)
        }
        scope.launch {
            staging = true
            val accepted = ArrayList<PendingAttachment>()
            var failure: String? = null
            for (uri in uris.take(room)) {
                try {
                    val staged = AttachmentStager.stage(context, uri, forceDocument)
                    if (staged.size > MAX_FILE_BYTES) {
                        AttachmentStager.cleanup(staged)
                        failure = context.getString(R.string.chat_file_too_large, staged.displayName)
                    } else {
                        accepted.add(staged)
                    }
                } catch (e: Exception) {
                    failure = e.message ?: context.getString(R.string.chat_stage_failed)
                }
            }
            attachments = attachments + accepted
            staging = false
            if (failure != null) inputError = failure
        }
    }

    val directoryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        val currentSession = target?.sessionKey
        directory = DirectorySource(
            id = UUID.randomUUID().toString(),
            uriString = uri.toString(),
            label = uri.lastPathSegment.orEmpty(),
            loading = true
        )
        scope.launch {
            val scanned = scanDirectory(context, uri, appConfig.sending.captionFileName)
            if (target?.sessionKey == currentSession) {
                directory = scanned
                if (text.isBlank() && !scanned.caption.isNullOrBlank()) text = scanned.caption
            }
        }
        target?.let { current ->
            val next = appConfig.updateBot(current.credential.id, current.bot.id) {
                it.copy(workDirUri = uri.toString())
            }
            persistConfig(next)
        }
    }

    val mediaLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(10)
    ) { uris ->
        stageUris(uris, false)
    }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        stageUris(uris, true)
    }

    fun validateAndSend() {
        val current = target ?: run {
            onOpenTargets()
            return
        }
        if (staging) return
        val items = ArrayList<SendRequestItem>()
        directory?.let { source ->
            source.files.forEach { file ->
                items.add(
                    SendRequestItem(
                        source = "directory",
                        treeUri = source.uriString,
                        name = file.name,
                        mime = file.mime,
                        size = file.size,
                        intent = "media"
                    )
                )
            }
        }
        attachments.forEach { staged ->
            items.add(
                SendRequestItem(
                    source = "staged",
                    path = staged.stagedPath,
                    name = staged.displayName,
                    mime = staged.mime,
                    size = staged.size,
                    intent = staged.intent
                )
            )
        }

        if (items.isEmpty() && text.isBlank()) {
            inputError = context.getString(R.string.chat_send_disabled_hint)
            return
        }

        val request = SendRequest(
            requestId = UUID.randomUUID().toString(),
            target = current.selection(),
            text = text.trim(),
            items = items,
            parseMode = current.chat.parseMode.ifBlank { appConfig.sending.defaultParseMode },
            disableNotification = appConfig.sending.disableNotification,
            protectContent = appConfig.sending.protectContent
        )

        val intent = Intent(context, BotService::class.java)
            .setAction(BotService.ACTION_SEND)
            .putExtra(BotService.EXTRA_SEND_REQUEST, request.toJson().toString())
        ContextCompat.startForegroundService(context, intent)

        // Staged files are handed to the foreground service. It owns cleanup after sending.
        clearAttachments(deleteFiles = false)
        directory = null
        text = ""
        inputError = null
    }

    Column(Modifier.fillMaxSize()) {
        ChatHeader(
            appConfig = appConfig,
            target = target,
            serviceActive = serviceActive,
            serviceState = serviceState,
            serverRunning = serverRunning,
            statusText = statusText,
            conversationProfile = conversationProfile,
            mediaPaths = mediaPaths,
            onStart = ::startService,
            onStop = ::stopService,
            onOpenSettings = onOpenSettings,
            onOpenTargets = onOpenTargets
        )

        TargetRoute(
            appConfig = appConfig,
            target = target,
            busy = busy || staging || serviceState == BotRuntime.ServiceState.CONNECTING,
            onPick = { level -> pickerLevel = level },
            onOpenTargets = onOpenTargets
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.chat_subtitle),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = { showClearConfirm = true },
                enabled = messages.isNotEmpty()
            ) {
                Icon(
                    Icons.Rounded.DeleteSweep,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.chat_clear_journal))
            }
            IconButton(
                onClick = { requestHistory(force = true) },
                enabled = target != null &&
                    serviceActive &&
                    serviceState == BotRuntime.ServiceState.RUNNING &&
                    !historyLoading
            ) {
                Icon(
                    Icons.Rounded.Refresh,
                    contentDescription = stringResource(R.string.chat_refresh)
                )
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (messages.isEmpty()) {
                item {
                    TimelineEmptyState(
                        hasTarget = target != null,
                        serviceActive = serviceActive,
                        loading = historyLoading,
                        error = historyError,
                        onStart = ::startService,
                        onRetry = { requestHistory(force = true) },
                        onOpenTargets = onOpenTargets
                    )
                }
            } else {
                itemsIndexed(
                    items = messages,
                    key = { _, message -> message.dedupeKey }
                ) { index, message ->
                    MessageRow(
                        message = message,
                        previous = messages.getOrNull(index - 1),
                        mediaPaths = mediaPaths,
                        botProfile = botProfile,
                        mediaFailed = mediaFailed,
                        loadingKeys = loadingKeys,
                        onClick = { handleMessageClick(message) },
                        onLongClick = { actionMessage = message },
                        onButtonClick = { button -> pressButton(message, button) }
                    )
                }
            }
        }

        if (busy || staging) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LinearProgressIndicator(
                    progress = { progress ?: 0f },
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = if (staging) {
                        stringResource(R.string.chat_staging)
                    } else {
                        progress?.let {
                            stringResource(R.string.progress_percent, (it * 100).toInt())
                        } ?: statusText
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Composer(
            text = text,
            onTextChange = {
                text = it
                inputError = null
            },
            directory = directory,
            attachments = attachments,
            onAddClick = { showAttachmentSheet = true },
            onRemoveAttachment = { attachment ->
                AttachmentStager.cleanup(attachment)
                attachments = attachments - attachment
            },
            onClearAttachments = { clearAttachments(deleteFiles = true) },
            onClearDirectory = {
                directory = null
                target?.let { current ->
                    val next = appConfig.updateBot(current.credential.id, current.bot.id) {
                        it.copy(workDirUri = "")
                    }
                    persistConfig(next)
                }
            },
            onSend = ::validateAndSend,
            actionsEnabled = target != null && !staging && !busy,
            sendEnabled = target != null && !staging && !busy &&
                serviceState != BotRuntime.ServiceState.CONNECTING &&
                serviceState != BotRuntime.ServiceState.ERROR && (
                text.isNotBlank() ||
                    attachments.isNotEmpty() ||
                    directory?.files?.isNotEmpty() == true
                ),
            error = inputError,
            busy = busy
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text(stringResource(R.string.chat_clear_confirm_title)) },
            text = { Text(stringResource(R.string.chat_clear_confirm_body)) },
            confirmButton = {
                TextButton(onClick = ::clearLocalHistory) {
                    Text(stringResource(R.string.chat_clear_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showAttachmentSheet) {
        AttachmentSheet(
            enabled = target != null && !staging && !busy,
            onDismiss = { showAttachmentSheet = false },
            onPickDirectory = {
                showAttachmentSheet = false
                directoryLauncher.launch(null)
            },
            onPickFile = {
                showAttachmentSheet = false
                fileLauncher.launch(arrayOf("*/*"))
            },
            onPickMedia = {
                showAttachmentSheet = false
                mediaLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                )
            }
        )
    }

    actionMessage?.let { message ->
        val canEdit = message.isOutgoing &&
            message.contentType == "text" &&
            message.text.isNotBlank()
        val canResend = !message.isOutgoing &&
            message.contentType == "text" &&
            message.text.isNotBlank()
        val canWithdraw = !message.isService && message.id != 0L
        AlertDialog(
            onDismissRequest = { actionMessage = null },
            title = { Text(stringResource(R.string.chat_message_actions)) },
            text = {
                Column {
                    MessageActionRow(
                        icon = { Icon(Icons.Rounded.MoreVert, contentDescription = null) },
                        label = stringResource(R.string.chat_action_copy)
                    ) {
                        actionMessage = null
                        copyMessage(message)
                    }
                    if (canEdit) {
                        MessageActionRow(
                            icon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                            label = stringResource(R.string.chat_action_edit)
                        ) {
                            actionMessage = null
                            editingText = message.text
                            editingMessage = message
                        }
                    }
                    if (canResend) {
                        MessageActionRow(
                            icon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                            label = stringResource(R.string.chat_action_edit_resend)
                        ) {
                            actionMessage = null
                            text = message.text
                            attachments.forEach { AttachmentStager.cleanup(it) }
                            attachments = emptyList()
                            directory = null
                            inputError = null
                            Toast.makeText(
                                context,
                                R.string.chat_edit_refilled,
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                    if (canWithdraw) {
                        MessageActionRow(
                            icon = { Icon(Icons.Rounded.Delete, contentDescription = null) },
                            label = stringResource(R.string.chat_action_withdraw)
                        ) {
                            actionMessage = null
                            withdrawMessage(message)
                        }
                    }
                    if (message.hasDownloadableMedia) {
                        MessageActionRow(
                            icon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                            label = stringResource(R.string.chat_action_download)
                        ) {
                            actionMessage = null
                            downloadMedia(message)
                        }
                    }
                    if (!message.mediaFileKey.isNullOrBlank() || !message.previewFileKey.isNullOrBlank()) {
                        MessageActionRow(
                            icon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                            label = stringResource(R.string.chat_action_copy_link)
                        ) {
                            actionMessage = null
                            copyDownloadLink(message)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { actionMessage = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    editingMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { editingMessage = null },
            title = { Text(stringResource(R.string.chat_edit_title)) },
            text = {
                OutlinedTextField(
                    value = editingText,
                    onValueChange = { editingText = it },
                    label = { Text(stringResource(R.string.chat_edit_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 6
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val targetMessage = editingMessage
                        editingMessage = null
                        if (targetMessage != null) editMessage(targetMessage, editingText)
                    },
                    enabled = editingText.isNotBlank()
                ) {
                    Text(stringResource(R.string.chat_edit_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { editingMessage = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    previewMessage?.let { message ->
        MediaPreviewDialog(
            message = message,
            previewPath = previewPathFor(message),
            videoPath = if (isVideoMessage(message)) videoPathFor(message) else null,
            onDownload = { downloadMedia(message) },
            onDismiss = { previewMessage = null }
        )
    }

    callbackAlert?.let { alert ->
        AlertDialog(
            onDismissRequest = { callbackAlert = null },
            title = { Text(stringResource(R.string.app_name)) },
            text = { Text(alert.text) },
            confirmButton = {
                TextButton(
                    onClick = {
                        callbackAlert = null
                        if (alert.url.isNotBlank()) {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(alert.url)))
                            }
                        }
                    }
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            }
        )
    }

    pickerLevel?.let { level ->
        TargetPickerSheet(
            appConfig = appConfig,
            current = target,
            level = level,
            onDismiss = { pickerLevel = null },
            onPick = { selection ->
                pickerLevel = null
                onSelectTarget(selection)
            },
            onManageTargets = {
                pickerLevel = null
                onOpenTargets()
            }
        )
    }
}

@Composable
private fun ChatHeader(
    appConfig: AppConfigV2,
    target: ResolvedTarget?,
    serviceActive: Boolean,
    serviceState: BotRuntime.ServiceState,
    serverRunning: Boolean,
    statusText: String,
    conversationProfile: BotRuntime.ConversationProfile,
    mediaPaths: Map<String, String>,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenTargets: () -> Unit
) {
    val port = appConfig.server.port.toIntOrNull() ?: 8081
    val lanIp = rememberWifiIpv4()
    val context = LocalContext.current
    fun copyEndpoint(url: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("Local Bot API", url))
        Toast.makeText(
            context,
            context.getString(R.string.chat_endpoint_copied, url),
            Toast.LENGTH_SHORT
        ).show()
    }
    val status = when {
        !serviceActive -> stringResource(R.string.chat_status_idle)
        serviceState == BotRuntime.ServiceState.CONNECTING -> stringResource(R.string.chat_status_starting)
        serviceState == BotRuntime.ServiceState.ERROR -> stringResource(R.string.chat_status_error, statusText)
        serverRunning -> stringResource(R.string.chat_status_running)
        else -> stringResource(R.string.chat_status_active, statusText)
    }

    val activeProfile = conversationProfile.takeIf { it.targetKey == target?.uiKey }
    val fallbackChatTitle = target?.chat?.label?.takeIf { it.isNotBlank() }
        ?: target?.chat?.username?.takeIf { it.isNotBlank() }
        ?: target?.chat?.chatId.orEmpty()
            .removePrefix("-100")
            .removePrefix("-")
            .ifBlank { target?.chat?.chatId.orEmpty() }
    val chatTitle = activeProfile?.chatTitle?.takeIf { it.isNotBlank() }
        ?: fallbackChatTitle
    val isTopic = activeProfile?.isTopic
        ?: (target?.chat?.isForum == true && target?.thread?.threadId != null)
    val topicTitle = activeProfile?.topicTitle?.takeIf { it.isNotBlank() }
        ?: target?.thread?.label?.takeIf { it.isNotBlank() }
        ?: target?.thread?.threadId?.toString().orEmpty()
    fun validAvatarPath(path: String?): String? =
        path?.takeIf { it.isNotBlank() && File(it).isFile }
    val chatAvatarPath = validAvatarPath(activeProfile?.avatarFileKey?.let { mediaPaths[it] })
        ?: validAvatarPath(activeProfile?.avatarPath)
    val topicAvatarPath = validAvatarPath(activeProfile?.topicAvatarFileKey?.let { mediaPaths[it] })
        ?: validAvatarPath(activeProfile?.topicAvatarPath)
    val avatarPath = if (isTopic) topicAvatarPath else chatAvatarPath
    val topicEmoji = activeProfile?.topicIconEmoji?.takeIf { it.isNotBlank() }
    val topicColor = activeProfile?.topicIconColor?.let { rgb ->
        Color(0xFF000000L or (rgb.toLong() and 0xFFFFFFL))
    }
    val avatarColor = when {
        isTopic && topicColor != null -> topicColor
        isTopic -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val avatarContentColor = when {
        isTopic && topicColor != null -> {
            val brightness = topicColor.red * 0.299f +
                topicColor.green * 0.587f +
                topicColor.blue * 0.114f
            if (brightness > 0.55f) Color(0xFF1B1B1F) else Color.White
        }
        isTopic -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    val avatarDescription = if (isTopic && topicTitle.isNotBlank()) {
        "$chatTitle · $topicTitle"
    } else {
        chatTitle.ifBlank { null }
    }
    val initialSource = chatTitle.trim().let { value ->
        if (value.startsWith("-") && value.drop(1).all { it.isDigit() }) {
            value.removePrefix("-100").removePrefix("-")
        } else {
            value
        }
    }
    val chatInitial = initialSource
        .firstOrNull { !it.isWhitespace() }
        ?.uppercaseChar()
        ?.toString()
        ?: "?"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 16.dp)
    ) {
        Row(
            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = avatarColor,
                modifier = Modifier.size(42.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (avatarPath != null) {
                        AsyncImage(
                            model = File(avatarPath),
                            contentDescription = avatarDescription,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape),
                            contentScale = ContentScale.Crop
                        )
                    } else if (isTopic && topicEmoji != null) {
                        Text(
                            text = topicEmoji,
                            fontSize = 22.sp,
                            lineHeight = 24.sp,
                            color = avatarContentColor,
                            maxLines = 1
                        )
                    } else if (isTopic) {
                        Text(
                            text = "#",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = avatarContentColor
                        )
                    } else {
                        Text(
                            text = chatInitial,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = avatarContentColor
                        )
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.chat_title),
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    text = status,
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        serviceState == BotRuntime.ServiceState.ERROR -> MaterialTheme.colorScheme.error
                        serviceActive -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.chat_settings))
            }
            Spacer(Modifier.width(4.dp))
            if (serviceActive) {
                FilledTonalButton(onClick = onStop) {
                    Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.chat_stop))
                }
            } else {
                Button(onClick = onStart) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.chat_start))
                }
            }
        }
        if (serverRunning) {
            val localUrl = "http://127.0.0.1:$port"
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                EndpointInline(
                    label = stringResource(R.string.chat_endpoint_local),
                    url = localUrl,
                    onClick = { copyEndpoint(localUrl) },
                    modifier = Modifier.weight(0.42f)
                )
                lanIp?.let { ip ->
                    val lanUrl = "http://$ip:$port"
                    Spacer(Modifier.width(6.dp))
                    EndpointInline(
                        label = stringResource(R.string.chat_endpoint_lan),
                        url = lanUrl,
                        onClick = { copyEndpoint(lanUrl) },
                        modifier = Modifier.weight(0.58f)
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
}

@Composable
private fun EndpointInline(
    label: String,
    url: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val baseDensity = LocalContext.current.resources.displayMetrics.density
    val uiScale = (density.density / baseDensity).coerceIn(0.7f, 1.3f)
    val endpointStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = (9f / uiScale).sp,
        lineHeight = (12f / uiScale).sp
    )
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$label：",
            style = endpointStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false
        )
        Text(
            text = url,
            modifier = Modifier.weight(1f),
            style = endpointStyle,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun TargetRoute(
    appConfig: AppConfigV2,
    target: ResolvedTarget?,
    busy: Boolean,
    onPick: (TargetLevel) -> Unit,
    onOpenTargets: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    ) {
        if (target == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenTargets)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Rounded.SmartToy,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.chat_route_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = stringResource(R.string.chat_target_required),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(Icons.Rounded.MoreVert, contentDescription = null)
            }
            return@Surface
        }

        Row(Modifier.fillMaxWidth()) {
            RouteCell(
                label = stringResource(R.string.targets_credentials),
                value = target.credential.label.takeIf { it.isNotBlank() }
                    ?: target.credential.apiId,
                enabled = !busy,
                modifier = Modifier.weight(1f),
                onClick = { onPick(TargetLevel.CREDENTIAL) }
            )
            RouteDivider()
            RouteCell(
                label = stringResource(R.string.targets_bots),
                value = target.bot.label.takeIf { it.isNotBlank() }
                    ?: target.bot.username
                    ?: stringResource(R.string.target_bot_fallback),
                enabled = !busy,
                modifier = Modifier.weight(1f),
                onClick = { onPick(TargetLevel.BOT) }
            )
            RouteDivider()
            RouteCell(
                label = stringResource(R.string.targets_chats),
                value = chatLabel(target.chat),
                enabled = !busy,
                modifier = Modifier.weight(1f),
                onClick = { onPick(TargetLevel.CHAT) }
            )
            RouteDivider()
            RouteCell(
                label = stringResource(R.string.targets_threads),
                value = threadLabel(target.thread),
                enabled = !busy,
                modifier = Modifier.weight(1f),
                onClick = { onPick(TargetLevel.THREAD) }
            )
        }
    }
}

@Composable
private fun RouteCell(
    label: String,
    value: String,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 9.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RouteDivider() {
    Box(
        Modifier
            .width(1.dp)
            .height(34.dp)
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    )
}

@Composable
private fun TimelineEmptyState(
    hasTarget: Boolean,
    serviceActive: Boolean,
    loading: Boolean,
    error: String?,
    onStart: () -> Unit,
    onRetry: () -> Unit,
    onOpenTargets: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(72.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Outlined.ChatBubbleOutline,
                    contentDescription = null,
                    modifier = Modifier.size(30.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        when {
            !hasTarget -> {
                Text(
                    text = stringResource(R.string.chat_empty_no_target),
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.chat_target_required),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = onOpenTargets) {
                    Text(stringResource(R.string.targets_add_credential))
                }
            }

            loading -> {
                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.chat_history_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            error != null -> {
                Text(
                    text = stringResource(R.string.chat_empty_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.chat_history_error, error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                if (serviceActive) {
                    Spacer(Modifier.height(12.dp))
                    TextButton(onClick = onRetry) {
                        Text(stringResource(R.string.chat_history_retry))
                    }
                }
            }

            !serviceActive -> {
                Text(
                    text = stringResource(R.string.chat_empty_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.chat_start_to_load),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = onStart) {
                    Text(stringResource(R.string.action_start))
                }
            }

            else -> {
                Text(
                    text = stringResource(R.string.chat_empty_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.chat_empty_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageRow(
    message: TelegramMessage,
    previous: TelegramMessage?,
    mediaPaths: Map<String, String>,
    botProfile: BotRuntime.BotProfile,
    mediaFailed: Set<String>,
    loadingKeys: Set<String>,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onButtonClick: (MessageButton) -> Unit
) {
    val showDay = previous == null || previous.dayKey != message.dayKey
    val copyLabel = stringResource(R.string.chat_copy_message)
    val senderName = senderDisplayName(message, botProfile)
    val previousName = previous?.let { senderDisplayName(it, botProfile) }.orEmpty()
    val showSender = previous == null || previous.isService ||
        previous.isOutgoing != message.isOutgoing || previousName != senderName
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClickLabel = copyLabel,
                onLongClickLabel = stringResource(R.string.chat_message_actions),
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(vertical = 2.dp)
    ) {
        if (showDay) {
            DayDivider(message.date)
            Spacer(Modifier.height(2.dp))
        }
        val showSender = previous == null || previous.isService ||
            previous.isOutgoing != message.isOutgoing || previousName != senderName
        if (message.isService) {
            ServiceMessage(message)
        } else if (message.contentType == "dice") {
            DiceMessage(message, showSender, mediaPaths, botProfile)
        } else {
            MessageBubble(
                message = message,
                showSender = showSender,
                mediaPaths = mediaPaths,
                botProfile = botProfile,
                mediaFailed = mediaFailed,
                loadingKeys = loadingKeys,
                onButtonClick = onButtonClick,
                onClick = onClick,
                onLongClick = onLongClick
            )
        }
    }
}

@Composable
private fun DayDivider(dateSeconds: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
        ) {
            Text(
                text = DateFormat.getDateInstance(DateFormat.MEDIUM)
                    .format(Date(dateSeconds.toLong() * 1000L)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun ServiceMessage(message: TelegramMessage) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = message.text.ifBlank { stringResource(R.string.chat_media_service) },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(horizontal = 18.dp)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: TelegramMessage,
    showSender: Boolean,
    mediaPaths: Map<String, String>,
    botProfile: BotRuntime.BotProfile,
    mediaFailed: Set<String>,
    loadingKeys: Set<String>,
    onButtonClick: (MessageButton) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val outgoing = message.isOutgoing
    val isSticker = message.contentType == "sticker"
    val playsAsVideo = isVideoMessage(message)
    val isVisual = message.contentType in
        setOf("photo", "video", "animation", "sticker", "video_note")
    val mediaKey = message.mediaFileKey?.takeIf { it.isNotBlank() }
        ?: message.previewFileKey?.takeIf { it.isNotBlank() }
    val failed = mediaKey != null && mediaKey in mediaFailed
    val loading = mediaKey != null && mediaKey in loadingKeys && !failed
    fun validPath(path: String?): String? =
        path?.takeIf { it.isNotBlank() && File(it).isFile }
    val imagePath = when {
        isSticker -> {
            validPath(message.previewFileKey?.let { mediaPaths[it] })
                ?: validPath(message.previewPath)
                ?: if (message.mediaMime == null || message.mediaMime == "image/webp") {
                    validPath(message.mediaFileKey?.let { mediaPaths[it] })
                        ?: validPath(message.mediaPath)
                } else {
                    null
                }
        }
        playsAsVideo -> null
        else -> validPath(message.previewFileKey?.let { mediaPaths[it] })
            ?: validPath(message.previewPath)
            ?: validPath(message.mediaFileKey?.let { mediaPaths[it] })
            ?: validPath(message.mediaPath)
    }
    val videoPath = if (playsAsVideo) {
        validPath(message.mediaFileKey?.let { mediaPaths[it] })
            ?: validPath(message.mediaPath)
    } else {
        null
    }
    val loadedSomething = (mediaKey != null && mediaPaths[mediaKey]?.let { File(it).isFile } == true) ||
        (!message.previewFileKey.isNullOrBlank() &&
            mediaPaths[message.previewFileKey]?.let { File(it).isFile } == true)
    val senderName = senderDisplayName(message, botProfile)
    val accent = senderAccent(message, senderName)
    val textColor = if (outgoing) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val linkColor = MaterialTheme.colorScheme.primary
    val isCard = message.contentType in setOf("document", "audio", "voice", "contact", "location", "poll")

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top
    ) {
        if (!outgoing) {
            SenderAvatar(message, mediaPaths, botProfile)
            Spacer(Modifier.width(8.dp))
        }
        Column(
            modifier = Modifier.widthIn(max = if (outgoing) 340.dp else 292.dp),
            horizontalAlignment = if (outgoing) Alignment.End else Alignment.Start
        ) {
            if (showSender) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 3.dp)
                ) {
                    Text(
                        text = senderName.ifBlank {
                            stringResource(R.string.chat_sender_unknown)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (message.senderIsAdmin) {
                        Spacer(Modifier.width(4.dp))
                        AdminBadge(accent)
                    }
                }
            }
            Surface(
                color = if (outgoing) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                shape = RoundedCornerShape(
                    topStart = 18.dp,
                    topEnd = 18.dp,
                    bottomEnd = if (outgoing) 5.dp else 18.dp,
                    bottomStart = if (outgoing) 18.dp else 5.dp
                ),
                tonalElevation = if (outgoing) 0.dp else 1.dp
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    message.reply?.let { reply ->
                        ReplyQuoteBlock(reply, accent, outgoing)
                        Spacer(Modifier.height(6.dp))
                    }
                    message.forwardFrom?.let { from ->
                        Text(
                            text = stringResource(R.string.chat_forwarded_from, from),
                            style = MaterialTheme.typography.labelSmall,
                            color = textColor.copy(alpha = 0.75f),
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                    }
                    when {
                        isSticker -> {
                            when {
                                imagePath != null -> AsyncImage(
                                    model = File(imagePath),
                                    contentDescription = stringResource(R.string.chat_media_sticker),
                                    modifier = Modifier
                                        .size(112.dp)
                                        .clip(RoundedCornerShape(12.dp)),
                                    contentScale = ContentScale.Fit
                                )
                                loading -> Box(
                                    modifier = Modifier.size(72.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.dp
                                    )
                                }
                                loadedSomething && message.text.isNotBlank() -> Text(
                                    text = message.text,
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontSize = 46.sp
                                )
                                else -> Column(
                                    modifier = Modifier
                                        .size(96.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            MaterialTheme.colorScheme.surface.copy(alpha = 0.5f)
                                        )
                                        .padding(8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    if (message.text.isNotBlank()) {
                                        Text(
                                            text = message.text,
                                            style = MaterialTheme.typography.headlineMedium,
                                            fontSize = 34.sp
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.SmartToy,
                                            contentDescription = null,
                                            modifier = Modifier.size(26.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = stringResource(
                                            if (failed) R.string.chat_media_load_failed
                                            else R.string.chat_media_tap_to_load
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                    )
                                }
                            }
                        }
                        isVisual -> {
                            val ratio = if (message.mediaWidth > 0 && message.mediaHeight > 0) {
                                message.mediaWidth.toFloat() / message.mediaHeight.toFloat()
                            } else {
                                4f / 3f
                            }
                            val boxModifier = Modifier
                                .width(220.dp)
                                .aspectRatio(ratio.coerceIn(0.65f, 1.9f))
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)
                                )
                            when {
                                videoPath != null && playsAsVideo -> Box(modifier = boxModifier) {
                                    MutedVideoPlayer(
                                        path = videoPath,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    Box(
                                        modifier = Modifier
                                            .matchParentSize()
                                            .combinedClickable(
                                                onClick = onClick,
                                                onLongClick = onLongClick
                                            )
                                    )
                                }
                                imagePath != null -> Box(
                                    modifier = boxModifier,
                                    contentAlignment = Alignment.Center
                                ) {
                                    AsyncImage(
                                        model = File(imagePath),
                                        contentDescription = contentTypeLabel(message.contentType),
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                }
                                else -> Box(
                                    modifier = boxModifier,
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (loading) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(24.dp),
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Icon(
                                                imageVector = contentTypeIcon(message.contentType),
                                                contentDescription = null,
                                                modifier = Modifier.size(34.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Spacer(Modifier.height(6.dp))
                                            Text(
                                                text = stringResource(
                                                    when {
                                                        failed -> R.string.chat_media_load_failed
                                                        playsAsVideo -> R.string.chat_media_tap_to_play
                                                        else -> R.string.chat_media_tap_to_load
                                                    }
                                                ),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                modifier = Modifier.padding(horizontal = 12.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            if (message.text.isNotBlank()) Spacer(Modifier.height(6.dp))
                        }
                        message.contentType == "document" -> DocumentCard(message, linkColor)
                        message.contentType == "audio" || message.contentType == "voice" ->
                            AudioCard(message, textColor)
                        message.contentType == "contact" -> ContactCard(message, accent)
                        message.contentType == "location" -> LocationCard(message)
                        message.contentType == "poll" ->
                            PollCard(message, outgoing, textColor, linkColor)
                        message.contentType in setOf("call", "story") ||
                            (message.text.isBlank() && message.contentType != "text") -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = contentTypeIcon(message.contentType),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = textColor.copy(alpha = 0.75f)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = contentTypeLabel(message.contentType),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = textColor.copy(alpha = 0.8f)
                                )
                            }
                        }
                        else -> Unit
                    }
                    val captionText = when {
                        isSticker -> ""
                        message.contentType == "dice" -> ""
                        message.contentType in setOf("contact", "location", "poll") -> ""
                        else -> message.text
                    }
                    if (captionText.isNotBlank()) {
                        if (isVisual || isCard) Spacer(Modifier.height(6.dp))
                        RichMessageText(
                            text = captionText,
                            entities = message.entities,
                            style = MaterialTheme.typography.bodyLarge,
                            color = textColor,
                            linkColor = linkColor
                        )
                    }
                    if (message.contentType !in setOf("document", "audio", "contact", "location", "poll") &&
                        !isSticker && !isVisual && !message.mediaName.isNullOrBlank()
                    ) {
                        if (message.text.isNotBlank()) Spacer(Modifier.height(5.dp))
                        Text(
                            text = message.mediaName,
                            style = MaterialTheme.typography.bodySmall,
                            color = textColor.copy(alpha = 0.8f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    message.linkPreview?.let { preview ->
                        Spacer(Modifier.height(6.dp))
                        LinkPreviewCard(preview)
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = message.timeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = textColor.copy(alpha = 0.65f)
                        )
                        if (message.isEdited) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.chat_message_edited),
                                style = MaterialTheme.typography.labelSmall,
                                color = textColor.copy(alpha = 0.65f)
                            )
                        }
                    }
                }
            }
            if (message.buttons.isNotEmpty()) {
                Spacer(Modifier.height(5.dp))
                InlineKeyboard(message.buttons, onButtonClick)
            }
        }
        if (outgoing) {
            Spacer(Modifier.width(8.dp))
            SenderAvatar(message, mediaPaths, botProfile)
        }
    }
}

@Composable
private fun AdminBadge(accent: Color) {
    Text(
        text = stringResource(R.string.chat_badge_admin),
        style = MaterialTheme.typography.labelSmall,
        color = accent,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(accent.copy(alpha = 0.16f))
            .padding(horizontal = 5.dp, vertical = 1.dp)
    )
}

private val SenderPalette = listOf(
    Color(0xFF1E88E5),
    Color(0xFFE53935),
    Color(0xFF43A047),
    Color(0xFFF57C00),
    Color(0xFF8E24AA),
    Color(0xFF00897B),
    Color(0xFFD81B60),
    Color(0xFF3949AB)
)

private fun senderDisplayName(
    message: TelegramMessage,
    botProfile: BotRuntime.BotProfile
): String {
    if (message.senderName.isNotBlank()) return message.senderName.trim()
    if (message.isOutgoing) {
        return botProfile.name.ifBlank { botProfile.username.orEmpty() }.trim()
    }
    return ""
}

private fun senderAccent(message: TelegramMessage, displayName: String = message.senderName): Color {
    val seed = message.senderId ?: displayName.hashCode().toLong()
    val index = ((seed % SenderPalette.size + SenderPalette.size) % SenderPalette.size).toInt()
    return SenderPalette[index]
}

@Composable
private fun SenderAvatar(
    message: TelegramMessage,
    mediaPaths: Map<String, String>,
    botProfile: BotRuntime.BotProfile
) {
    fun validPath(path: String?): String? =
        path?.takeIf { it.isNotBlank() && File(it).isFile }
    val displayName = senderDisplayName(message, botProfile)
    val avatarPath = validPath(message.senderAvatarFileKey?.let { mediaPaths[it] })
        ?: validPath(message.senderAvatarPath)
        ?: if (message.isOutgoing) {
            validPath(botProfile.avatarFileKey?.let { mediaPaths[it] })
                ?: validPath(botProfile.avatarPath)
        } else {
            null
        }
    val accent = senderAccent(message, displayName)
    Box(
        modifier = Modifier
            .padding(top = 1.dp)
            .size(36.dp)
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.18f)),
        contentAlignment = Alignment.Center
    ) {
        if (avatarPath != null) {
            AsyncImage(
                model = File(avatarPath),
                contentDescription = displayName,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape),
                contentScale = ContentScale.Crop
            )
        } else {
            Text(
                text = displayName.trim()
                    .firstOrNull { !it.isWhitespace() }
                    ?.uppercaseChar()
                    ?.toString()
                    ?: "?",
                style = MaterialTheme.typography.labelLarge,
                color = accent,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun ReplyQuoteBlock(reply: MessageReply, accent: Color, outgoing: Boolean) {
    val textColor = if (outgoing) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(8.dp))
            .background(accent.copy(alpha = 0.10f))
    ) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(accent)
        )
        Column(Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
            reply.senderName?.takeIf { it.isNotBlank() }?.let { name ->
                Text(
                    text = name,
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            val snippet = reply.snippet?.takeIf { it.isNotBlank() }
            if (snippet != null) {
                Text(
                    text = snippet,
                    style = MaterialTheme.typography.bodySmall,
                    color = textColor.copy(alpha = 0.85f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                reply.contentType?.let { type ->
                    Text(
                        text = contentTypeLabel(type),
                        style = MaterialTheme.typography.bodySmall,
                        color = textColor.copy(alpha = 0.75f)
                    )
                }
            }
        }
    }
}

@Composable
private fun InlineKeyboard(
    rows: List<List<MessageButton>>,
    onButtonClick: (MessageButton) -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { row ->
            Row(
                modifier = Modifier.width(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                row.forEach { button ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f))
                            .clickable { onButtonClick(button) }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = button.text,
                                style = MaterialTheme.typography.labelLarge,
                                color = primary,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                            if (button.kind == "url") {
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DocumentCard(message: TelegramMessage, accent: Color) {
    val name = message.mediaName?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.chat_media_document)
    val parts = ArrayList<String>(2)
    val ext = name.substringAfterLast('.', "").uppercase(Locale.getDefault())
    if (ext.isNotBlank() && ext.length <= 6 && ext.all { it.isLetterOrDigit() }) parts.add(ext)
    if (message.mediaSize > 0L) parts.add(formatBytes(message.mediaSize))
    val subtitle = parts.joinToString(" ")
    Row(
        modifier = Modifier.width(260.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(accent),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Download,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.onPrimary
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyLarge,
                color = accent,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun AudioCard(message: TelegramMessage, textColor: Color) {
    val isVoice = message.contentType == "voice"
    val title = if (isVoice) {
        stringResource(R.string.chat_media_voice)
    } else {
        message.mediaName?.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.chat_media_audio)
    }
    val parts = ArrayList<String>(2)
    if (message.mediaDuration > 0) parts.add(formatDuration(message.mediaDuration))
    if (message.mediaSize > 0L) parts.add(formatBytes(message.mediaSize))
    val subtitle = parts.joinToString(" · ")
    Row(
        modifier = Modifier.width(240.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isVoice) Icons.Rounded.Mic else Icons.Rounded.Audiotrack,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.onPrimary
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = textColor,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = textColor.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ContactCard(message: TelegramMessage, accent: Color) {
    val context = LocalContext.current
    val name = message.text.ifBlank { stringResource(R.string.chat_media_contact) }
    val phone = message.mediaName.orEmpty()
    Column(Modifier.width(250.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(vertical = 4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(accent),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = name.trim().take(1).uppercase(Locale.getDefault()).ifBlank { "?" },
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = accent,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (phone.isNotBlank()) {
                    Text(
                        text = phone,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        if (phone.isNotBlank()) {
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null))
                            )
                        }
                    }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.chat_media_view_contact),
                    style = MaterialTheme.typography.bodyMedium,
                    color = accent,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun LocationCard(message: TelegramMessage) {
    val context = LocalContext.current
    val title = message.text.ifBlank { stringResource(R.string.chat_media_location) }
    val address = message.mediaName?.takeIf { it.isNotBlank() }
    val coords = if (message.locationLat != 0.0 || message.locationLon != 0.0) {
        String.format(Locale.US, "%.5f, %.5f", message.locationLat, message.locationLon)
    } else {
        null
    }
    val subtitle = address ?: coords
    fun openMap() {
        val uri = if (message.locationLat != 0.0 || message.locationLon != 0.0) {
            Uri.parse("geo:${message.locationLat},${message.locationLon}?q=${message.locationLat},${message.locationLon}")
        } else {
            Uri.parse("geo:0,0?q=${Uri.encode(title)}")
        }
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
    }
    Column(Modifier.width(250.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { openMap() }
                .padding(vertical = 4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Place,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onPrimary
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f)
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { openMap() }
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.chat_media_open_location),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun PollCard(
    message: TelegramMessage,
    outgoing: Boolean,
    textColor: Color,
    linkColor: Color
) {
    val total = maxOf(message.pollTotalVotes, message.pollOptions.sumOf { it.votes })
    Column(Modifier.width(280.dp)) {
        if (message.text.isNotBlank()) {
            RichMessageText(
                text = message.text,
                entities = message.entities,
                style = MaterialTheme.typography.bodyLarge,
                color = textColor,
                linkColor = linkColor,
                fontWeight = FontWeight.SemiBold
            )
        }
        message.pollOptions.forEach { option ->
            val fraction = if (total > 0) option.votes.toFloat() / total else 0f
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = option.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = textColor,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${(fraction * 100f).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = textColor.copy(alpha = 0.8f)
                )
            }
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = textColor.copy(alpha = 0.15f)
            )
            if (option.votes > 0) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.chat_poll_votes, option.votes),
                    style = MaterialTheme.typography.labelSmall,
                    color = textColor.copy(alpha = 0.65f)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        val footer = buildString {
            append(stringResource(R.string.chat_poll_total, total))
            if (message.pollClosed) {
                append(" · ")
                append(stringResource(R.string.chat_poll_closed))
            }
        }
        Text(
            text = footer,
            style = MaterialTheme.typography.labelSmall,
            color = textColor.copy(alpha = 0.65f)
        )
    }
}

@Composable
private fun LinkPreviewCard(preview: LinkPreviewInfo) {
    val context = LocalContext.current
    val accent = MaterialTheme.colorScheme.primary
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(accent.copy(alpha = 0.08f))
            .clickable {
                preview.url?.takeIf { it.isNotBlank() }?.let { url ->
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                }
            }
            .padding(10.dp)
    ) {
        preview.siteName?.takeIf { it.isNotBlank() }?.let {
            Text(
                text = it.uppercase(Locale.getDefault()),
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        preview.title?.takeIf { it.isNotBlank() }?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        preview.description?.takeIf { it.isNotBlank() }?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DiceMessage(
    message: TelegramMessage,
    showSender: Boolean,
    mediaPaths: Map<String, String>,
    botProfile: BotRuntime.BotProfile
) {
    val emoji = message.text.ifBlank { "🎲" }
    val senderName = senderDisplayName(message, botProfile)
    val accent = senderAccent(message, senderName)
    val outgoing = message.isOutgoing
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top
    ) {
        if (!outgoing) {
            SenderAvatar(message, mediaPaths, botProfile)
            Spacer(Modifier.width(8.dp))
        }
        Column(
            horizontalAlignment = if (outgoing) Alignment.End else Alignment.Start
        ) {
            if (showSender) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(bottom = 2.dp)
                ) {
                    Text(
                        text = senderName.ifBlank {
                            stringResource(R.string.chat_sender_unknown)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (message.senderIsAdmin) {
                        Spacer(Modifier.width(4.dp))
                        AdminBadge(accent)
                    }
                }
            }
            if (emoji == "🎲" && message.diceValue in 1..6) {
                DiceFace(value = message.diceValue, modifier = Modifier.size(104.dp))
            } else {
                Text(text = emoji, fontSize = 68.sp)
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = message.timeLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
            )
        }
        if (outgoing) {
            Spacer(Modifier.width(8.dp))
            SenderAvatar(message, mediaPaths, botProfile)
        }
    }
}

@Composable
private fun DiceFace(value: Int, modifier: Modifier) {
    val faceColor = MaterialTheme.colorScheme.surface
    val borderColor = MaterialTheme.colorScheme.outlineVariant
    val pipColor = MaterialTheme.colorScheme.onSurface
    Canvas(modifier = modifier) {
        val side = size.minDimension
        val inset = 3.dp.toPx()
        val faceSize = Size(side - inset * 2, side - inset * 2)
        val corner = CornerRadius(22.dp.toPx(), 22.dp.toPx())
        drawRoundRect(
            color = faceColor,
            topLeft = Offset(inset, inset),
            size = faceSize,
            cornerRadius = corner
        )
        drawRoundRect(
            color = borderColor,
            topLeft = Offset(inset, inset),
            size = faceSize,
            cornerRadius = corner,
            style = Stroke(width = 2.dp.toPx())
        )
        val center = Offset(side / 2f, side / 2f)
        val step = faceSize.width * 0.25f
        val pip = faceSize.width * 0.075f
        val positions: List<Pair<Float, Float>> = when (value) {
            1 -> listOf(0f to 0f)
            2 -> listOf(-1f to -1f, 1f to 1f)
            3 -> listOf(-1f to -1f, 0f to 0f, 1f to 1f)
            4 -> listOf(-1f to -1f, 1f to -1f, -1f to 1f, 1f to 1f)
            5 -> listOf(-1f to -1f, 1f to -1f, 0f to 0f, -1f to 1f, 1f to 1f)
            else -> listOf(
                -1f to -1f, 1f to -1f,
                -1f to 0f, 1f to 0f,
                -1f to 1f, 1f to 1f
            )
        }
        positions.forEach { (x, y) ->
            drawCircle(
                color = pipColor,
                radius = pip,
                center = Offset(center.x + x * step, center.y + y * step)
            )
        }
    }
}

@Composable
private fun RichMessageText(
    text: String,
    entities: List<MessageEntity>,
    style: TextStyle,
    color: Color,
    linkColor: Color,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null
) {
    val codeBackground = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
    val annotated = remember(text, entities, color, linkColor, codeBackground) {
        buildMessageAnnotated(text, entities, color, linkColor, codeBackground)
    }
    if (annotated.isEmpty()) return
    Text(
        text = annotated,
        style = style.copy(color = color, fontWeight = fontWeight ?: style.fontWeight),
        modifier = modifier
    )
}

private fun buildMessageAnnotated(
    text: String,
    entities: List<MessageEntity>,
    baseColor: Color,
    linkColor: Color,
    codeBackground: Color
): AnnotatedString {
    val valid = entities.filter {
        it.offset >= 0 && it.length > 0 && it.offset < text.length
    }
    if (valid.isNotEmpty()) {
        return buildAnnotatedString {
            append(text)
            valid.forEach { entity ->
                val start = entity.offset.coerceIn(0, text.length)
                val end = (entity.offset + entity.length).coerceIn(start, text.length)
                if (end <= start) return@forEach
                when (entity.type) {
                    "bold" -> addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, end)
                    "italic" -> addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, end)
                    "underline" ->
                        addStyle(SpanStyle(textDecoration = TextDecoration.Underline), start, end)
                    "strikethrough" ->
                        addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), start, end)
                    "spoiler" -> addStyle(
                        SpanStyle(
                            color = Color.Transparent,
                            background = baseColor.copy(alpha = 0.75f)
                        ),
                        start,
                        end
                    )
                    "code", "pre" -> addStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = codeBackground
                        ),
                        start,
                        end
                    )
                    "blockquote" -> addStyle(
                        SpanStyle(
                            fontStyle = FontStyle.Italic,
                            background = codeBackground
                        ),
                        start,
                        end
                    )
                    "text_link", "url", "email", "phone", "mention", "hashtag", "cashtag", "bot_command" -> {
                        val raw = text.substring(start, end)
                        val target = entity.url ?: when (entity.type) {
                            "email" -> "mailto:$raw"
                            "phone" -> "tel:$raw"
                            "mention" -> "https://t.me/${raw.trimStart('@')}"
                            "hashtag" -> "https://t.me/hashtag/${raw.trimStart('#')}"
                            "bot_command" -> raw
                            else -> raw
                        }
                        if (target.isNotBlank()) {
                            addStyle(
                                SpanStyle(
                                    color = linkColor,
                                    textDecoration = TextDecoration.Underline
                                ),
                                start,
                                end
                            )
                            addLink(LinkAnnotation.Url(target), start, end)
                        }
                    }
                }
            }
        }
    }
    return buildMarkdownAnnotated(text, baseColor, linkColor, codeBackground)
}

/** Lightweight Markdown fallback for plain messages that contain literal markers. */
private fun buildMarkdownAnnotated(
    text: String,
    baseColor: Color,
    linkColor: Color,
    codeBackground: Color
): AnnotatedString = buildAnnotatedString {
    val lines = text.split('\n')
    lines.forEachIndexed { index, line ->
        if (index > 0) append('\n')
        val trimmed = line.trimStart()
        if (trimmed.startsWith("> ")) {
            val content = trimmed.removePrefix("> ").removePrefix(">")
            pushStyle(
                SpanStyle(
                    fontStyle = FontStyle.Italic,
                    background = codeBackground
                )
            )
            appendMarkdownInline(content, baseColor, linkColor, codeBackground)
            pop()
        } else {
            appendMarkdownInline(line, baseColor, linkColor, codeBackground)
        }
    }
}

private fun AnnotatedString.Builder.appendMarkdownInline(
    source: String,
    baseColor: Color,
    linkColor: Color,
    codeBackground: Color
) {
    var i = 0
    val n = source.length
    while (i < n) {
        val rest = source.substring(i)
        when {
            rest.startsWith("```") -> {
                val close = source.indexOf("```", i + 3)
                if (close > i + 3) {
                    pushStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = codeBackground
                        )
                    )
                    append(source.substring(i + 3, close))
                    pop()
                    i = close + 3
                } else {
                    append("```")
                    i += 3
                }
            }
            rest.startsWith("**") || rest.startsWith("__") -> {
                val marker = rest.take(2)
                val close = source.indexOf(marker, i + 2)
                if (close > i + 2) {
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    appendMarkdownInline(
                        source.substring(i + 2, close),
                        baseColor,
                        linkColor,
                        codeBackground
                    )
                    pop()
                    i = close + 2
                } else {
                    append(marker)
                    i += 2
                }
            }
            rest.startsWith("~~") -> {
                val close = source.indexOf("~~", i + 2)
                if (close > i + 2) {
                    pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                    append(source.substring(i + 2, close))
                    pop()
                    i = close + 2
                } else {
                    append("~~")
                    i += 2
                }
            }
            rest.startsWith("||") -> {
                val close = source.indexOf("||", i + 2)
                if (close > i + 2) {
                    pushStyle(
                        SpanStyle(
                            color = Color.Transparent,
                            background = baseColor.copy(alpha = 0.75f)
                        )
                    )
                    append(source.substring(i + 2, close))
                    pop()
                    i = close + 2
                } else {
                    append("||")
                    i += 2
                }
            }
            rest.startsWith("`") -> {
                val close = source.indexOf('`', i + 1)
                if (close > i + 1) {
                    pushStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = codeBackground
                        )
                    )
                    append(source.substring(i + 1, close))
                    pop()
                    i = close + 1
                } else {
                    append('`')
                    i += 1
                }
            }
            rest.startsWith("[") -> {
                val closeLabel = source.indexOf(']', i + 1)
                val openUrl = if (closeLabel > i) source.indexOf('(', closeLabel) else -1
                val closeUrl = if (openUrl == closeLabel + 1) source.indexOf(')', openUrl) else -1
                if (closeLabel > i && openUrl == closeLabel + 1 && closeUrl > openUrl) {
                    val label = source.substring(i + 1, closeLabel)
                    val url = source.substring(openUrl + 1, closeUrl)
                    val start = length
                    pushStyle(
                        SpanStyle(
                            color = linkColor,
                            textDecoration = TextDecoration.Underline
                        )
                    )
                    append(label)
                    pop()
                    addLink(LinkAnnotation.Url(url), start, length)
                    i = closeUrl + 1
                } else {
                    append('[')
                    i += 1
                }
            }
            rest.startsWith("http://") || rest.startsWith("https://") -> {
                var end = i
                while (end < n && !source[end].isWhitespace()) end++
                val url = source.substring(i, end)
                val start = length
                pushStyle(
                    SpanStyle(
                        color = linkColor,
                        textDecoration = TextDecoration.Underline
                    )
                )
                append(url)
                pop()
                addLink(LinkAnnotation.Url(url), start, length)
                i = end
            }
            rest.startsWith("*") || rest.startsWith("_") -> {
                val marker = rest.substring(0, 1)
                val close = source.indexOf(marker, i + 1)
                if (close > i + 1) {
                    pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    appendMarkdownInline(
                        source.substring(i + 1, close),
                        baseColor,
                        linkColor,
                        codeBackground
                    )
                    pop()
                    i = close + 1
                } else {
                    append(marker)
                    i += 1
                }
            }
            else -> {
                append(source[i])
                i += 1
            }
        }
    }
}

@Composable
private fun MessageActionRow(
    icon: @Composable () -> Unit,
    label: String,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            icon()
            Spacer(Modifier.width(10.dp))
            Text(label)
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun HideSystemBarsForFullscreen() {
    val view = LocalView.current
    val activity = LocalContext.current.findActivity()
    DisposableEffect(view, activity) {
        val controller = activity?.window?.let { window ->
            WindowCompat.getInsetsController(window, view).also {
                it.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                it.hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus) controller?.hide(WindowInsetsCompat.Type.systemBars())
        }
        view.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
        view.post { controller?.hide(WindowInsetsCompat.Type.systemBars()) }
        onDispose {
            view.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@Composable
private fun MediaPreviewDialog(
    message: TelegramMessage,
    previewPath: String?,
    videoPath: String?,
    onDownload: () -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler(onBack = onDismiss)
    if (!videoPath.isNullOrBlank()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable {}
        ) {
            HideSystemBarsForFullscreen()
            ExpandedVideoPlayer(
                path = videoPath,
                modifier = Modifier.fillMaxSize(),
                canDownload = message.hasDownloadableMedia,
                onDownload = onDownload,
                onDismiss = onDismiss
            )
        }
        return
    }

    var scale by remember(previewPath) { mutableStateOf(1f) }
    var offset by remember(previewPath) { mutableStateOf(Offset.Zero) }
    val white = Color.White

    fun clampOffset(nextScale: Float, nextOffset: Offset, width: Int, height: Int): Offset {
        if (nextScale <= 1.01f) return Offset.Zero
        val maxX = (nextScale - 1f) * width / 2f
        val maxY = (nextScale - 1f) * height / 2f
        return Offset(
            nextOffset.x.coerceIn(-maxX, maxX),
            nextOffset.y.coerceIn(-maxY, maxY)
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clipToBounds()
            .clickable {}
    ) {
        HideSystemBarsForFullscreen()
        if (previewPath != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(previewPath) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val nextScale = (scale * zoom).coerceIn(1f, 5f)
                            scale = nextScale
                            offset = clampOffset(nextScale, offset + pan, size.width, size.height)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = File(previewPath),
                    contentDescription = contentTypeLabel(message.contentType),
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        },
                    contentScale = ContentScale.Fit
                )
            }
        } else {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(30.dp),
                    strokeWidth = 2.5.dp,
                    color = white
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.chat_preview_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = white.copy(alpha = 0.8f)
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Color.Black.copy(alpha = 0.45f))
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onDismiss) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.chat_preview_close),
                    tint = white
                )
            }
            if (scale > 1.01f) {
                Text(
                    text = String.format(Locale.US, "%.1fx", scale),
                    style = MaterialTheme.typography.labelMedium,
                    color = white.copy(alpha = 0.85f)
                )
            }
            Spacer(Modifier.weight(1f))
            if (message.hasDownloadableMedia) {
                IconButton(onClick = onDownload) {
                    Icon(
                        Icons.Rounded.Download,
                        contentDescription = stringResource(R.string.chat_preview_save),
                        tint = white
                    )
                }
            }
        }
    }
}

@Composable
private fun ExpandedVideoPlayer(
    path: String,
    modifier: Modifier = Modifier,
    canDownload: Boolean,
    onDownload: () -> Unit,
    onDismiss: () -> Unit
) {
    var view by remember { mutableStateOf<VideoView?>(null) }
    var prepared by remember(path) { mutableStateOf(false) }
    var durationMs by remember(path) { mutableStateOf(0) }
    var positionMs by remember(path) { mutableStateOf(0) }
    var isPlaying by remember(path) { mutableStateOf(false) }
    var seeking by remember(path) { mutableStateOf(false) }
    var scale by remember(path) { mutableStateOf(1f) }
    var offset by remember(path) { mutableStateOf(Offset.Zero) }
    val white = Color.White

    fun clampOffset(nextScale: Float, nextOffset: Offset, width: Int, height: Int): Offset {
        if (nextScale <= 1.01f) return Offset.Zero
        val maxX = (nextScale - 1f) * width / 2f
        val maxY = (nextScale - 1f) * height / 2f
        return Offset(
            nextOffset.x.coerceIn(-maxX, maxX),
            nextOffset.y.coerceIn(-maxY, maxY)
        )
    }
    fun seekTo(ms: Int) {
        val v = view ?: return
        val target = ms.coerceIn(0, durationMs.coerceAtLeast(0))
        runCatching { v.seekTo(target) }
        positionMs = target
    }
    fun togglePlay() {
        val v = view ?: return
        runCatching {
            if (v.isPlaying) {
                v.pause()
                isPlaying = false
            } else {
                if (durationMs > 0 && positionMs >= durationMs - 250) {
                    v.seekTo(0)
                    positionMs = 0
                }
                v.start()
                isPlaying = true
            }
        }
    }
    fun changeZoom(delta: Float) {
        val next = (scale + delta).coerceIn(1f, 4f)
        scale = next
        if (next <= 1.01f) offset = Offset.Zero
    }

    LaunchedEffect(path) {
        while (true) {
            val v = view
            if (v != null && prepared) {
                runCatching {
                    val d = v.duration
                    if (d > 0) durationMs = d
                    if (!seeking) {
                        positionMs = v.currentPosition.coerceIn(0, durationMs.coerceAtLeast(0))
                    }
                    isPlaying = v.isPlaying
                }
            }
            delay(200L)
        }
    }
    DisposableEffect(path) {
        onDispose {
            runCatching { view?.stopPlayback() }
            view = null
        }
    }

    Box(
        modifier = modifier
            .background(Color.Black)
            .clipToBounds()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
            contentAlignment = Alignment.Center
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    VideoView(ctx).apply {
                        setOnPreparedListener { player ->
                            player.setVolume(1f, 1f)
                            player.isLooping = false
                            prepared = true
                            durationMs = runCatching { player.duration }
                                .getOrDefault(0)
                                .coerceAtLeast(0)
                            start()
                            isPlaying = true
                        }
                        setOnCompletionListener {
                            isPlaying = false
                            positionMs = durationMs
                        }
                        setOnErrorListener { _, _, _ ->
                            isPlaying = false
                            true
                        }
                        view = this
                    }
                },
                update = { videoView ->
                    if (videoView.tag != path) {
                        videoView.tag = path
                        runCatching { videoView.setVideoPath(path) }
                            .onFailure { videoView.tag = null }
                    }
                }
            )
        }
        // Pinch to zoom and drag to pan when zoomed in.
        Box(
            modifier = Modifier
                .matchParentSize()
                .pointerInput(path) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(1f, 4f)
                        scale = nextScale
                        offset = clampOffset(nextScale, offset + pan, size.width, size.height)
                    }
                }
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Color.Black.copy(alpha = 0.45f))
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onDismiss) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.chat_preview_close),
                    tint = white
                )
            }
            Spacer(Modifier.weight(1f))
            IconButton(
                onClick = { changeZoom(-0.5f) },
                enabled = scale > 1.01f
            ) {
                Icon(
                    Icons.Rounded.ZoomOut,
                    contentDescription = stringResource(R.string.chat_video_zoom_out),
                    tint = if (scale > 1.01f) white else white.copy(alpha = 0.35f)
                )
            }
            IconButton(
                onClick = { changeZoom(0.5f) },
                enabled = scale < 3.99f
            ) {
                Icon(
                    Icons.Rounded.ZoomIn,
                    contentDescription = stringResource(R.string.chat_video_zoom_in),
                    tint = if (scale < 3.99f) white else white.copy(alpha = 0.35f)
                )
            }
            if (canDownload) {
                IconButton(onClick = onDownload) {
                    Icon(
                        Icons.Rounded.Download,
                        contentDescription = stringResource(R.string.chat_preview_save),
                        tint = white
                    )
                }
            }
        }
        if (!isPlaying && prepared) {
            FilledTonalIconButton(
                onClick = { togglePlay() },
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(68.dp)
            ) {
                Icon(
                    Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.chat_video_play),
                    modifier = Modifier.size(40.dp)
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(Color.Black.copy(alpha = 0.5f))
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Slider(
                value = if (durationMs > 0) {
                    (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                },
                onValueChange = { fraction ->
                    if (durationMs > 0) {
                        seeking = true
                        val target = (fraction * durationMs).toInt()
                        positionMs = target
                        runCatching { view?.seekTo(target) }
                    }
                },
                onValueChangeFinished = { seeking = false },
                enabled = durationMs > 0,
                colors = SliderDefaults.colors(
                    thumbColor = white,
                    activeTrackColor = white,
                    inactiveTrackColor = white.copy(alpha = 0.35f)
                )
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { seekTo(positionMs - 10_000) }) {
                    Icon(
                        Icons.Rounded.FastRewind,
                        contentDescription = stringResource(R.string.chat_video_rewind_10),
                        tint = white
                    )
                }
                IconButton(onClick = { togglePlay() }) {
                    Icon(
                        if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) {
                            stringResource(R.string.chat_video_pause)
                        } else {
                            stringResource(R.string.chat_video_play)
                        },
                        tint = white
                    )
                }
                IconButton(onClick = { seekTo(positionMs + 10_000) }) {
                    Icon(
                        Icons.Rounded.FastForward,
                        contentDescription = stringResource(R.string.chat_video_forward_10),
                        tint = white
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = "${formatDuration(positionMs / 1000)} / ${formatDuration(durationMs / 1000)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = white
                )
            }
        }
    }
}

@Composable
private fun MutedVideoPlayer(path: String, modifier: Modifier) {
    var view by remember { mutableStateOf<VideoView?>(null) }
    DisposableEffect(path) {
        onDispose {
            runCatching { view?.stopPlayback() }
            view = null
        }
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            VideoView(ctx).apply {
                setOnPreparedListener { player ->
                    player.setVolume(0f, 0f)
                    player.isLooping = true
                    start()
                }
                setOnErrorListener { _, _, _ -> true }
                view = this
            }
        },
        update = { videoView ->
            if (videoView.tag != path) {
                videoView.tag = path
                runCatching { videoView.setVideoPath(path) }
                    .onFailure { videoView.tag = null }
            }
        }
    )
}

private fun isVideoMessage(message: TelegramMessage): Boolean =
    message.contentType == "video" ||
        message.contentType == "video_note" ||
        (message.contentType == "animation" && message.mediaMime != "image/gif")

private fun defaultMediaFileName(message: TelegramMessage): String = when (message.contentType) {
    "photo" -> "photo_${message.date}.jpg"
    "animation" -> "animation_${message.date}.mp4"
    "video" -> "video_${message.date}.mp4"
    "video_note" -> "video_note_${message.date}.mp4"
    "voice" -> "voice_${message.date}.ogg"
    "audio" -> "audio_${message.date}.mp3"
    "sticker" -> "sticker_${message.date}.webp"
    "document" -> "document_${message.date}"
    else -> "file_${message.date}"
}

private fun formatDuration(seconds: Int): String {
    val total = seconds.coerceAtLeast(0)
    return if (total >= 3600) {
        String.format(Locale.US, "%d:%02d:%02d", total / 3600, (total % 3600) / 60, total % 60)
    } else {
        String.format(Locale.US, "%d:%02d", total / 60, total % 60)
    }
}

private fun defaultMediaMime(contentType: String): String? = when (contentType) {
    "photo" -> "image/jpeg"
    "sticker" -> "image/webp"
    "animation", "video", "video_note" -> "video/mp4"
    "voice" -> "audio/ogg"
    "audio" -> "audio/mpeg"
    else -> null
}

private fun contentTypeIcon(type: String) = when (type) {
    "photo", "animation" -> Icons.Rounded.PhotoLibrary
    "video", "video_note", "audio", "voice" -> Icons.Rounded.PlayArrow
    "document" -> Icons.AutoMirrored.Rounded.InsertDriveFile
    "sticker" -> Icons.Rounded.SmartToy
    else -> Icons.Outlined.ChatBubbleOutline
}

private fun contentTypeLabelRes(type: String): Int = when (type) {
    "photo" -> R.string.chat_media_photo
    "video" -> R.string.chat_media_video
    "document" -> R.string.chat_media_document
    "audio" -> R.string.chat_media_audio
    "voice" -> R.string.chat_media_voice
    "animation" -> R.string.chat_media_animation
    "sticker" -> R.string.chat_media_sticker
    "video_note" -> R.string.chat_media_video_note
    "contact" -> R.string.chat_media_contact
    "location" -> R.string.chat_media_location
    "poll" -> R.string.chat_media_poll
    "dice" -> R.string.chat_media_dice
    "service" -> R.string.chat_media_service
    "call" -> R.string.chat_media_call
    "story" -> R.string.chat_media_story
    else -> R.string.chat_media_other
}

@Composable
private fun contentTypeLabel(type: String): String = stringResource(contentTypeLabelRes(type))

private fun messageCopyText(context: Context, message: TelegramMessage): String {
    return message.text.ifBlank { message.mediaName.orEmpty() }
        .ifBlank { context.getString(contentTypeLabelRes(message.contentType)) }
}

@Composable
private fun Composer(
    text: String,
    onTextChange: (String) -> Unit,
    directory: DirectorySource?,
    attachments: List<PendingAttachment>,
    onAddClick: () -> Unit,
    onRemoveAttachment: (PendingAttachment) -> Unit,
    onClearAttachments: () -> Unit,
    onClearDirectory: () -> Unit,
    onSend: () -> Unit,
    actionsEnabled: Boolean,
    sendEnabled: Boolean,
    error: String?,
    busy: Boolean
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            error?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }

            if (directory != null || attachments.isNotEmpty()) {
                AttachmentTray(
                    directory = directory,
                    attachments = attachments,
                    onRemoveAttachment = onRemoveAttachment,
                    onClearAttachments = onClearAttachments,
                    onClearDirectory = onClearDirectory
                )
                Spacer(Modifier.height(8.dp))
            }

            Spacer(Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = onTextChange,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(stringResource(R.string.chat_input_hint)) },
                    minLines = 1,
                    maxLines = 4,
                    shape = RoundedCornerShape(20.dp)
                )
                FilledTonalIconButton(
                    onClick = onAddClick,
                    enabled = actionsEnabled,
                    modifier = Modifier.size(56.dp)
                ) {
                    Icon(
                        Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.chat_add_attachment),
                        modifier = Modifier.size(24.dp)
                    )
                }
                FilledTonalButton(
                    onClick = onSend,
                    enabled = sendEnabled,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier.height(56.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Send,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.chat_send))
                }
            }
        }
    }
}

@Composable
private fun AttachmentTray(
    directory: DirectorySource?,
    attachments: List<PendingAttachment>,
    onRemoveAttachment: (PendingAttachment) -> Unit,
    onClearAttachments: () -> Unit,
    onClearDirectory: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        directory?.let { source ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Rounded.Folder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.chat_directory_summary, source.label),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = when {
                                source.loading -> stringResource(R.string.chat_directory_loading)
                                source.error != null -> stringResource(R.string.chat_directory_error, source.error)
                                source.files.isEmpty() -> stringResource(R.string.chat_directory_empty)
                                else -> stringResource(
                                    R.string.chat_directory_files,
                                    source.files.size,
                                    formatBytes(source.totalBytes)
                                )
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 2
                        )
                        if (source.caption != null) {
                            Text(
                                text = stringResource(R.string.chat_caption_loaded),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                    IconButton(onClick = onClearDirectory, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Rounded.Clear, contentDescription = stringResource(R.string.chat_remove))
                    }
                }
            }
        }

        if (attachments.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.chat_attachments) + " · ${attachments.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onClearAttachments) {
                    Text(stringResource(R.string.chat_clear_attachments))
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                attachments.forEach { attachment ->
                    AttachmentCard(attachment, onRemove = { onRemoveAttachment(attachment) })
                }
            }
        }
    }
}

@Composable
private fun AttachmentCard(attachment: PendingAttachment, onRemove: () -> Unit) {
    Surface(
        modifier = Modifier
            .width(210.dp)
            .heightIn(min = 64.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (attachment.kind == com.muort.localbotapi.work.MediaKind.PHOTO ||
                attachment.kind == com.muort.localbotapi.work.MediaKind.VIDEO
            ) {
                AsyncImage(
                    model = File(attachment.stagedPath),
                    contentDescription = attachment.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.InsertDriveFile,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = attachment.displayName,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = formatBytes(attachment.size) + " · " + stringResource(
                        if (attachment.intent == "document") R.string.chat_attachment_file else R.string.chat_attachment_media
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Rounded.Clear,
                    contentDescription = stringResource(R.string.chat_remove),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun LogsScreen(onBack: () -> Unit) {
    val logs by BotRuntime.logs.collectAsStateWithLifecycle()
    val context = LocalContext.current

    fun copyAll() {
        if (logs.isEmpty()) return
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(
            ClipData.newPlainText("Local Bot API logs", logs.joinToString("\n"))
        )
        Toast.makeText(context, R.string.logs_copied, Toast.LENGTH_SHORT).show()
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            title = stringResource(R.string.chat_logs),
            onBack = onBack
        ) {
            TextButton(
                onClick = ::copyAll,
                enabled = logs.isNotEmpty(),
                contentPadding = PaddingValues(horizontal = 8.dp)
            ) {
                Text(stringResource(R.string.action_copy))
            }
            TextButton(
                onClick = {
                    BotRuntime.clearLogs()
                    Toast.makeText(context, R.string.logs_cleared, Toast.LENGTH_SHORT).show()
                },
                enabled = logs.isNotEmpty(),
                contentPadding = PaddingValues(horizontal = 8.dp)
            ) {
                Text(stringResource(R.string.action_clear))
            }
        }
        HorizontalDivider()
        if (logs.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.logs_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(logs) { _, line ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                    ) {
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BackSwipeBox(
    enabled: Boolean,
    onBack: () -> Unit,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val edgeWidth = with(density) { 28.dp.toPx() }
    val threshold = with(density) { 72.dp.toPx() }
    var startX by remember { mutableStateOf(0f) }
    var tracking by remember { mutableStateOf(false) }
    var totalDrag by remember { mutableStateOf(0f) }

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        startX = offset.x
                        tracking = offset.x <= edgeWidth ||
                            offset.x >= size.width.toFloat() - edgeWidth
                        totalDrag = 0f
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        if (tracking) {
                            totalDrag += dragAmount
                            change.consume()
                        }
                    },
                    onDragEnd = {
                        if (tracking) {
                            val fromLeft = startX <= edgeWidth
                            if ((fromLeft && totalDrag > threshold) ||
                                (!fromLeft && totalDrag < -threshold)
                            ) {
                                onBack()
                            }
                        }
                        tracking = false
                        totalDrag = 0f
                    },
                    onDragCancel = {
                        tracking = false
                        totalDrag = 0f
                    }
                )
            }
    ) {
        content()
    }
}

private fun messageMatchesThread(message: TelegramMessage, threadId: Long?): Boolean {
    if (threadId == null) return message.threadId == null || message.threadId == 1L
    return message.threadId == threadId
}
