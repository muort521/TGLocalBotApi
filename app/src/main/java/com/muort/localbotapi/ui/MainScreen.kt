package com.muort.localbotapi.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Stop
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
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
import com.muort.localbotapi.data.TelegramMessage
import com.muort.localbotapi.service.BotService
import com.muort.localbotapi.service.SendRequest
import com.muort.localbotapi.service.SendRequestItem
import com.muort.localbotapi.work.AttachmentStager
import com.muort.localbotapi.work.DirectorySource
import com.muort.localbotapi.work.PendingAttachment
import com.muort.localbotapi.work.formatBytes
import com.muort.localbotapi.work.scanDirectory
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.UUID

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
            messages = (messages + event.message)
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
                        onClick = { copyMessage(message) }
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
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(42.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.SmartToy,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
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

@Composable
private fun MessageRow(
    message: TelegramMessage,
    previous: TelegramMessage?,
    onClick: () -> Unit
) {
    val showDay = previous == null || previous.dayKey != message.dayKey
    val copyLabel = stringResource(R.string.chat_copy_message)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = copyLabel, onClick = onClick)
            .padding(vertical = 2.dp)
    ) {
        if (showDay) {
            DayDivider(message.date)
            Spacer(Modifier.height(2.dp))
        }
        if (message.isService) {
            ServiceMessage(message)
        } else {
            val showSender = !message.isOutgoing &&
                (previous == null || previous.isOutgoing || previous.senderName != message.senderName)
            MessageBubble(message, showSender)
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

@Composable
private fun MessageBubble(message: TelegramMessage, showSender: Boolean) {
    val outgoing = message.isOutgoing
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start
    ) {
        Column(
            modifier = Modifier.widthIn(max = 340.dp),
            horizontalAlignment = if (outgoing) Alignment.End else Alignment.Start
        ) {
            if (showSender) {
                Text(
                    text = message.senderName.ifBlank {
                        stringResource(R.string.chat_sender_unknown)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp, bottom = 3.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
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
                    if (message.contentType != "text") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = contentTypeIcon(message.contentType),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = contentTypeLabel(message.contentType),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (message.text.isNotBlank()) Spacer(Modifier.height(6.dp))
                    }
                    if (message.text.isNotBlank()) {
                        Text(
                            text = message.text,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (outgoing) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    if (!message.mediaName.isNullOrBlank()) {
                        if (message.text.isNotBlank()) Spacer(Modifier.height(5.dp))
                        Text(
                            text = message.mediaName,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (outgoing) {
                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = message.timeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (outgoing) {
                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.65f)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                            }
                        )
                        if (message.isEdited) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.chat_message_edited),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (outgoing) {
                                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.65f)
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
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
