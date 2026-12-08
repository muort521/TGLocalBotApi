package com.muort.localbotapi.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.muort.localbotapi.BuildConfig
import com.muort.localbotapi.R
import com.muort.localbotapi.config.BotConfig
import com.muort.localbotapi.config.ConfigStore
import com.muort.localbotapi.config.ProxyMode
import com.muort.localbotapi.config.SendMode
import com.muort.localbotapi.core.BotRuntime
import com.muort.localbotapi.service.BotService
import com.muort.localbotapi.work.MediaKind
import com.muort.localbotapi.work.MediaTypes
import com.muort.localbotapi.work.WorkDir
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private enum class AppScreen { MAIN, SETTINGS }

private data class PreviewFile(
    val name: String,
    val mime: String,
    val size: Long,
    val kind: MediaKind
)

private data class PreviewState(
    val loading: Boolean = false,
    val files: List<PreviewFile> = emptyList(),
    val caption: String? = null,
    val error: String? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen() {
    val context = LocalContext.current
    val store = remember { ConfigStore(context) }
    var config by remember { mutableStateOf(store.load()) }
    var screen by remember { mutableStateOf(AppScreen.MAIN) }
    var showLogs by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf(PreviewState(loading = true)) }
    var refreshToken by remember { mutableStateOf(0) }
    var wasBusy by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    val serviceState by BotRuntime.serviceState.collectAsStateWithLifecycle()
    val serviceActive by BotRuntime.serviceActive.collectAsStateWithLifecycle()
    val serverRunning by BotRuntime.serverRunning.collectAsStateWithLifecycle()
    val busy by BotRuntime.busy.collectAsStateWithLifecycle()
    val progress by BotRuntime.progress.collectAsStateWithLifecycle()
    val statusText by BotRuntime.statusText.collectAsStateWithLifecycle()
    val logs by BotRuntime.logs.collectAsStateWithLifecycle()

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { }

    val folderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            val updated = config.copy(workDirUri = uri.toString())
            config = updated
            store.save(updated)
            refreshToken++
        }
    }

    fun validate(candidate: BotConfig): String? {
        if (candidate.apiId.isBlank() || candidate.apiHash.isBlank()) {
            return context.getString(R.string.error_credentials_required)
        }
        if (candidate.apiId.trim().toIntOrNull() == null) {
            return context.getString(R.string.error_api_id)
        }
        if (!candidate.hasBotToken) {
            return context.getString(R.string.error_token_format)
        }
        if (candidate.chatId.isBlank()) {
            return context.getString(R.string.error_chat_required)
        }
        if (candidate.threadId.isNotBlank()) {
            val thread = candidate.threadId.trim().toLongOrNull()
            if (thread == null || thread <= 0) return context.getString(R.string.error_thread_id)
        }
        val port = candidate.port.trim().toIntOrNull()
        if (port == null || port !in 1024..65535) {
            return context.getString(R.string.error_port)
        }
        if (candidate.proxyMode != ProxyMode.NONE) {
            if (candidate.proxyHost.isBlank()) return context.getString(R.string.error_proxy_host)
            val proxyPort = candidate.proxyPort.trim().toIntOrNull()
            if (proxyPort == null || proxyPort !in 1..65535) {
                return context.getString(R.string.error_proxy_port)
            }
        }
        return null
    }

    fun persist(candidate: BotConfig, showSavedMessage: Boolean): Boolean {
        val error = validate(candidate)
        if (error != null) {
            validationError = error
            scope.launch { snackbarHostState.showSnackbar(error) }
            return false
        }
        validationError = null
        config = candidate
        store.save(candidate)
        if (showSavedMessage) {
            scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.toast_saved)) }
        }
        return true
    }

    fun saveSettings(candidate: BotConfig): String? {
        val error = validate(candidate)
        if (error != null) {
            validationError = error
            return error
        }
        val wasActive = serviceActive
        config = candidate
        store.save(candidate)
        validationError = null
        if (wasActive) {
            requestNotificationPermission(context, notificationLauncher)
            ContextCompat.startForegroundService(
                context,
                Intent(context, BotService::class.java).setAction(BotService.ACTION_RESTART)
            )
        } else {
            scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.toast_saved)) }
        }
        return null
    }

    fun startServerAction() {
        if (!persist(config, false)) return
        requestNotificationPermission(context, notificationLauncher)
        ContextCompat.startForegroundService(
            context,
            Intent(context, BotService::class.java).setAction(BotService.ACTION_START)
        )
    }

    fun stopServerAction() {
        context.startService(
            Intent(context, BotService::class.java).setAction(BotService.ACTION_STOP)
        )
    }

    fun restartServerAction() {
        if (!persist(config, false)) return
        requestNotificationPermission(context, notificationLauncher)
        ContextCompat.startForegroundService(
            context,
            Intent(context, BotService::class.java).setAction(BotService.ACTION_RESTART)
        )
    }

    fun sendNowAction() {
        if (!persist(config, false)) return
        if (config.sendMode == SendMode.TEXT && preview.caption.isNullOrBlank()) {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.error_message_empty))
            }
            return
        }
        requestNotificationPermission(context, notificationLauncher)
        ContextCompat.startForegroundService(
            context,
            Intent(context, BotService::class.java).setAction(BotService.ACTION_SEND)
        )
    }

    val displayHost = if (config.bindLan) "0.0.0.0" else "127.0.0.1"
    val serverAddress = "http://$displayHost:${config.port}"

    val workDirLabel = remember(config.workDirUri) {
        if (config.workDirUri.isBlank()) {
            context.getString(R.string.workdir_app_default)
        } else {
            runCatching {
                DocumentFile.fromTreeUri(context, Uri.parse(config.workDirUri))?.name
            }.getOrNull() ?: config.workDirUri
        }
    }

    LaunchedEffect(config.workDirUri, config.captionFileName, config.sendMode, refreshToken) {
        preview = PreviewState(loading = true)
        preview = withContext(Dispatchers.IO) {
            runCatching {
                val dir = WorkDir(context, config)
                val files = dir.listEntries().map { entry ->
                    PreviewFile(
                        name = entry.name,
                        mime = entry.mime,
                        size = entry.size,
                        kind = MediaTypes.kindFor(entry.name, entry.mime)
                    )
                }
                PreviewState(files = files, caption = dir.readCaption())
            }.getOrElse { error ->
                PreviewState(error = error.message ?: "Cannot read the working directory")
            }
        }
    }

    LaunchedEffect(busy) {
        if (wasBusy && !busy) refreshToken++
        wasBusy = busy
    }

    if (screen == AppScreen.SETTINGS) {
        SettingsScreen(
            initialConfig = config,
            validationError = validationError,
            workDirLabel = workDirLabel,
            onBack = { screen = AppScreen.MAIN },
            onSave = { draft -> saveSettings(draft) }
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.app_name))
                        Text(
                            stringResource(R.string.app_version, BuildConfig.VERSION_NAME),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    TextButton(onClick = { screen = AppScreen.SETTINGS }) {
                        Text(stringResource(R.string.action_settings))
                    }
                    TextButton(onClick = { showLogs = true }) {
                        Text(stringResource(R.string.action_logs))
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            ServiceCard(
                active = serviceActive,
                running = serverRunning,
                state = serviceState,
                busy = busy,
                progress = progress,
                address = serverAddress,
                statusText = statusText,
                onStart = { startServerAction() },
                onStop = { stopServerAction() },
                onRestart = { restartServerAction() },
                onCopy = {
                    clipboard.setText(AnnotatedString(serverAddress))
                    scope.launch {
                        snackbarHostState.showSnackbar(context.getString(R.string.toast_copied))
                    }
                }
            )

            ModeCard(
                mode = config.sendMode,
                onModeChange = { mode ->
                    val updated = config.copy(sendMode = mode)
                    config = updated
                    store.save(updated)
                    refreshToken++
                }
            )

            WorkDirCard(
                label = workDirLabel,
                isAppInbox = config.workDirUri.isBlank(),
                onChoose = { folderLauncher.launch(null) },
                onUseAppInbox = {
                    val updated = config.copy(workDirUri = "")
                    config = updated
                    store.save(updated)
                    refreshToken++
                },
                onRefresh = { refreshToken++ }
            )

            ConversationCard(
                mode = config.sendMode,
                parseMode = config.parseMode,
                captionFile = config.captionFileName,
                chatId = config.chatId,
                threadId = config.threadId,
                preview = preview,
                busy = busy,
                onParseModeChange = { mode ->
                    val updated = config.copy(parseMode = mode)
                    config = updated
                    store.save(updated)
                }
            )

            validationError?.let { error ->
                Text(
                    error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            Button(
                onClick = { sendNowAction() },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    stringResource(
                        if (busy) R.string.busy_sending else R.string.action_send_telegram
                    )
                )
            }

            Text(
                stringResource(R.string.send_limit_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (showLogs) {
        ModalBottomSheet(onDismissRequest = { showLogs = false }) {
            LogsSheet(logs = logs, onClear = { BotRuntime.clearLogs() })
        }
    }
}

private fun requestNotificationPermission(
    context: Context,
    launcher: androidx.activity.result.ActivityResultLauncher<String>
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) != PackageManager.PERMISSION_GRANTED
    ) {
        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

@Composable
private fun ServiceCard(
    active: Boolean,
    running: Boolean,
    state: BotRuntime.ServiceState,
    busy: Boolean,
    progress: Float?,
    address: String,
    statusText: String,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRestart: () -> Unit,
    onCopy: () -> Unit
) {
    val stateColor = when {
        state == BotRuntime.ServiceState.RUNNING -> MaterialTheme.colorScheme.primary
        state == BotRuntime.ServiceState.CONNECTING -> MaterialTheme.colorScheme.tertiary
        state == BotRuntime.ServiceState.ERROR -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.outline
    }
    val stateLabel = when (state) {
        BotRuntime.ServiceState.RUNNING -> stringResource(R.string.status_running)
        BotRuntime.ServiceState.CONNECTING -> stringResource(R.string.status_connecting)
        BotRuntime.ServiceState.ERROR -> stringResource(R.string.status_error)
        BotRuntime.ServiceState.STOPPED -> stringResource(R.string.status_stopped)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(10.dp)
                        .background(stateColor, CircleShape)
                )
                Spacer(Modifier.width(8.dp))
                Text(stateLabel, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Text(
                        stringResource(R.string.limit_badge),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    address,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                TextButton(onClick = onCopy) {
                    Text(stringResource(R.string.action_copy))
                }
            }

            if (statusText.isNotBlank()) {
                Text(
                    statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (state == BotRuntime.ServiceState.CONNECTING || busy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                progress?.let {
                    Text(
                        stringResource(R.string.progress_percent, (it * 100f).toInt()),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (active) {
                    Button(onClick = onStop, enabled = !busy) {
                        Text(stringResource(R.string.action_stop))
                    }
                    OutlinedButton(onClick = onRestart, enabled = !busy) {
                        Text(stringResource(R.string.action_restart))
                    }
                } else {
                    Button(onClick = onStart) {
                        Text(
                            stringResource(
                                if (state == BotRuntime.ServiceState.ERROR) {
                                    R.string.action_retry
                                } else {
                                    R.string.action_start
                                }
                            )
                        )
                    }
                }
            }

            if (!active && !running) {
                Text(
                    stringResource(R.string.status_not_running_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ModeCard(
    mode: SendMode,
    onModeChange: (SendMode) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(stringResource(R.string.section_send_mode), style = MaterialTheme.typography.titleMedium)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ModeTab(
                    selected = mode == SendMode.FILES,
                    title = stringResource(R.string.mode_files),
                    modifier = Modifier.weight(1f),
                    onClick = { onModeChange(SendMode.FILES) }
                )
                ModeTab(
                    selected = mode == SendMode.TEXT,
                    title = stringResource(R.string.mode_text),
                    modifier = Modifier.weight(1f),
                    onClick = { onModeChange(SendMode.TEXT) }
                )
            }
            Text(
                stringResource(
                    if (mode == SendMode.FILES) R.string.mode_files_desc else R.string.mode_text_desc
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ModeTab(
    selected: Boolean,
    title: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    ) {
        Text(
            title,
            modifier = Modifier.padding(vertical = 10.dp),
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun WorkDirCard(
    label: String,
    isAppInbox: Boolean,
    onChoose: () -> Unit,
    onUseAppInbox: () -> Unit,
    onRefresh: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.workdir_current), style = MaterialTheme.typography.titleMedium)
                    Text(
                        label,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(onClick = onRefresh) {
                    Text(stringResource(R.string.action_refresh))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onChoose) {
                    Text(stringResource(R.string.action_choose_folder))
                }
                if (!isAppInbox) {
                    TextButton(onClick = onUseAppInbox) {
                        Text(stringResource(R.string.action_use_app_folder))
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationCard(
    mode: SendMode,
    parseMode: String,
    captionFile: String,
    chatId: String,
    threadId: String,
    preview: PreviewState,
    busy: Boolean,
    onParseModeChange: (String) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        stringResource(R.string.bot_avatar_letter),
                        color = MaterialTheme.colorScheme.onPrimary,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.conversation_title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (chatId.isBlank()) {
                            stringResource(R.string.conversation_no_chat)
                        } else {
                            buildString {
                                append(chatId)
                                if (threadId.isNotBlank()) append(" / ").append(threadId)
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.parse_mode_label), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.weight(1f))
                ParseModeDropdown(current = parseMode, onSelect = onParseModeChange)
            }

            if (preview.loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            preview.error?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            if (mode == SendMode.FILES) {
                Text(
                    stringResource(R.string.preview_files_count, preview.files.size),
                    style = MaterialTheme.typography.labelLarge
                )
                if (preview.files.isEmpty()) {
                    Text(
                        stringResource(R.string.preview_empty_files),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        preview.files.forEach { file ->
                            PreviewFileRow(file)
                        }
                    }
                }
                CaptionBubble(
                    caption = preview.caption,
                    label = captionFile,
                    emptyText = stringResource(R.string.preview_no_caption)
                )
            } else {
                TextBubble(
                    caption = preview.caption,
                    label = captionFile,
                    emptyText = stringResource(R.string.preview_empty_text)
                )
            }

            if (!busy && preview.caption != null && mode == SendMode.FILES) {
                Text(
                    stringResource(R.string.preview_caption_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PreviewFileRow(file: PreviewFile) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.secondaryContainer
        ) {
            Text(
                kindLabel(file.kind),
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                file.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                formatSize(file.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CaptionBubble(
    caption: String?,
    label: String,
    emptyText: String
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                caption ?: emptyText,
                style = MaterialTheme.typography.bodyMedium,
                color = if (caption == null) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 6,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TextBubble(
    caption: String?,
    label: String,
    emptyText: String
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(
                modifier = Modifier
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    caption ?: emptyText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (caption == null) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                )
            }
        }
    }
}

@Composable
private fun ParseModeDropdown(
    current: String,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val options = listOf(
        "" to stringResource(R.string.parse_none),
        "HTML" to stringResource(R.string.parse_html),
        "MarkdownV2" to stringResource(R.string.parse_markdown)
    )
    val currentLabel = options.firstOrNull { it.first == current }?.second ?: options.first().second

    Box {
        OutlinedButton(
            onClick = { expanded = true },
            shape = RoundedCornerShape(999.dp)
        ) {
            Text(currentLabel, style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.dropdown_arrow), style = MaterialTheme.typography.labelMedium)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (key, title) ->
                DropdownMenuItem(
                    text = {
                        Text(
                            if (key == current) {
                                stringResource(R.string.dropdown_selected, title)
                            } else {
                                title
                            }
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelect(key)
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(
    initialConfig: BotConfig,
    validationError: String?,
    workDirLabel: String,
    onBack: () -> Unit,
    onSave: (BotConfig) -> String?
) {
    var draft by remember(initialConfig) { mutableStateOf(initialConfig) }
    var localError by remember { mutableStateOf<String?>(null) }

    fun save() {
        val error = onSave(draft)
        if (error == null) {
            localError = null
            onBack()
        } else {
            localError = error
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.title_settings)) },
                navigationIcon = {
                    TextButton(onClick = onBack) {
                        Text(stringResource(R.string.action_back))
                    }
                },
                actions = {
                    TextButton(onClick = { save() }) {
                        Text(stringResource(R.string.action_save))
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Text(
                    stringResource(R.string.settings_hint),
                    modifier = Modifier.padding(14.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }

            SectionCard(stringResource(R.string.section_telegram)) {
                ConfigField(
                    label = stringResource(R.string.field_api_id),
                    value = draft.apiId,
                    onValueChange = { draft = draft.copy(apiId = it) },
                    keyboardType = KeyboardType.Number,
                    supportingText = stringResource(R.string.support_api_id)
                )
                ConfigField(
                    label = stringResource(R.string.field_api_hash),
                    value = draft.apiHash,
                    onValueChange = { draft = draft.copy(apiHash = it) },
                    supportingText = stringResource(R.string.support_api_hash)
                )
                ConfigField(
                    label = stringResource(R.string.field_bot_token),
                    value = draft.botToken,
                    onValueChange = { draft = draft.copy(botToken = it) },
                    supportingText = stringResource(R.string.support_bot_token)
                )
                ConfigField(
                    label = stringResource(R.string.field_chat_id),
                    value = draft.chatId,
                    onValueChange = { draft = draft.copy(chatId = it) },
                    supportingText = stringResource(R.string.support_chat_id)
                )
                ConfigField(
                    label = stringResource(R.string.field_thread_id),
                    value = draft.threadId,
                    onValueChange = { draft = draft.copy(threadId = it) },
                    keyboardType = KeyboardType.Number,
                    supportingText = stringResource(R.string.support_thread_id)
                )
                Text(
                    stringResource(R.string.description_credentials),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            SectionCard(stringResource(R.string.section_network)) {
                OptionRow(
                    label = stringResource(R.string.field_proxy),
                    current = draft.proxyMode.name,
                    options = listOf(
                        ProxyMode.NONE.name to stringResource(R.string.proxy_none),
                        ProxyMode.HTTP.name to stringResource(R.string.proxy_http),
                        ProxyMode.SOCKS5.name to stringResource(R.string.proxy_socks5)
                    ),
                    onSelect = { key ->
                        val mode = runCatching { ProxyMode.valueOf(key) }.getOrDefault(ProxyMode.NONE)
                        draft = draft.copy(proxyMode = mode)
                    }
                )
                if (draft.proxyMode != ProxyMode.NONE) {
                    ConfigField(
                        label = stringResource(R.string.field_proxy_host),
                        value = draft.proxyHost,
                        onValueChange = { draft = draft.copy(proxyHost = it) }
                    )
                    ConfigField(
                        label = stringResource(R.string.field_proxy_port),
                        value = draft.proxyPort,
                        onValueChange = { draft = draft.copy(proxyPort = it) },
                        keyboardType = KeyboardType.Number
                    )
                    ConfigField(
                        label = stringResource(R.string.field_proxy_user),
                        value = draft.proxyUser,
                        onValueChange = { draft = draft.copy(proxyUser = it) }
                    )
                    ConfigField(
                        label = stringResource(R.string.field_proxy_password),
                        value = draft.proxyPassword,
                        onValueChange = { draft = draft.copy(proxyPassword = it) }
                    )
                }
            }

            SectionCard(stringResource(R.string.section_server)) {
                ConfigField(
                    label = stringResource(R.string.field_port),
                    value = draft.port,
                    onValueChange = { draft = draft.copy(port = it) },
                    keyboardType = KeyboardType.Number,
                    supportingText = stringResource(R.string.support_port)
                )
                SwitchRow(
                    title = stringResource(R.string.option_bind_lan),
                    description = stringResource(R.string.support_bind_lan),
                    checked = draft.bindLan,
                    onCheckedChange = { draft = draft.copy(bindLan = it) }
                )
                ConfigField(
                    label = stringResource(R.string.field_secret),
                    value = draft.localSecret,
                    onValueChange = { draft = draft.copy(localSecret = it) },
                    supportingText = stringResource(R.string.support_secret)
                )
            }

            SectionCard(stringResource(R.string.section_workdir)) {
                Text(workDirLabel, style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.settings_workdir_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                ConfigField(
                    label = stringResource(R.string.field_caption_file),
                    value = draft.captionFileName,
                    onValueChange = { draft = draft.copy(captionFileName = it) },
                    supportingText = stringResource(R.string.support_caption_file)
                )
            }

            SectionCard(stringResource(R.string.section_options)) {
                SwitchRow(
                    title = stringResource(R.string.option_move_after_send),
                    checked = draft.moveAfterSend,
                    onCheckedChange = { draft = draft.copy(moveAfterSend = it) }
                )
                SwitchRow(
                    title = stringResource(R.string.option_disable_notification),
                    checked = draft.disableNotification,
                    onCheckedChange = { draft = draft.copy(disableNotification = it) }
                )
                SwitchRow(
                    title = stringResource(R.string.option_protect_content),
                    checked = draft.protectContent,
                    onCheckedChange = { draft = draft.copy(protectContent = it) }
                )
                SwitchRow(
                    title = stringResource(R.string.option_auto_start),
                    checked = draft.autoStart,
                    onCheckedChange = { draft = draft.copy(autoStart = it) }
                )
            }

            val shownError = localError ?: validationError
            if (shownError != null) {
                Text(
                    shownError,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            Text(
                stringResource(R.string.description_tdlib),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Button(
                onClick = { save() },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}

@Composable
private fun LogsSheet(
    logs: List<String>,
    onClear: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val copyAll = {
        if (logs.isNotEmpty()) {
            clipboard.setText(AnnotatedString(logs.joinToString("\n")))
            Toast.makeText(context, context.getString(R.string.logs_copied), Toast.LENGTH_SHORT).show()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .heightIn(max = 420.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.section_logs), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = copyAll, enabled = logs.isNotEmpty()) {
                Text(stringResource(R.string.action_copy_all))
            }
            TextButton(onClick = onClear) {
                Text(stringResource(R.string.action_clear))
            }
        }
        if (logs.isEmpty()) {
            Text(
                stringResource(R.string.logs_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            SelectionContainer(
                modifier = Modifier.weight(1f, fill = false)
            ) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    logs.takeLast(200).forEach { line ->
                        Text(
                            line,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun ConfigField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    supportingText: String? = null
) {
    val support: (@Composable () -> Unit)? = if (supportingText != null) {
        { Text(supportingText) }
    } else {
        null
    }

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        modifier = modifier.fillMaxWidth(),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        supportingText = support
    )
}

@Composable
private fun OptionRow(
    label: String,
    current: String,
    options: List<Pair<String, String>>,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge
        )
        Box {
            OutlinedButton(onClick = { expanded = true }) {
                Text(options.firstOrNull { it.first == current }?.second ?: current)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { (key, title) ->
                    DropdownMenuItem(
                        text = { Text(title) },
                        onClick = {
                            expanded = false
                            onSelect(key)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    description: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (description != null) {
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun kindLabel(kind: MediaKind): String {
    return when (kind) {
        MediaKind.PHOTO -> stringResource(R.string.media_photo)
        MediaKind.VIDEO -> stringResource(R.string.media_video)
        MediaKind.AUDIO -> stringResource(R.string.media_audio)
        MediaKind.VOICE -> stringResource(R.string.media_voice)
        MediaKind.VIDEO_NOTE -> stringResource(R.string.media_video_note)
        MediaKind.ANIMATION -> stringResource(R.string.media_animation)
        MediaKind.DOCUMENT -> stringResource(R.string.media_document)
    }
}

private fun formatSize(bytes: Long): String {
    if (bytes <= 0) return "—"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
        else -> String.format(Locale.US, "%.0f KB", kb)
    }
}
