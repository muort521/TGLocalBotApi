@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.muort.localbotapi.ui

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import com.muort.localbotapi.R
import com.muort.localbotapi.config.ActiveSelection
import com.muort.localbotapi.config.AppConfigV2
import com.muort.localbotapi.config.BotProfile
import com.muort.localbotapi.config.ChatProfile
import com.muort.localbotapi.config.ConfigStore
import com.muort.localbotapi.config.CredentialProfile
import com.muort.localbotapi.config.ProxyMode
import com.muort.localbotapi.config.ProxySettings
import com.muort.localbotapi.config.ThreadProfile
import com.muort.localbotapi.service.BotService
import java.util.UUID

private sealed interface TargetEditor {
    data class Credential(val existing: CredentialProfile?) : TargetEditor
    data class Bot(val credentialId: String, val existing: BotProfile?) : TargetEditor
    data class Chat(val credentialId: String, val botId: String, val existing: ChatProfile?) : TargetEditor
    data class Thread(
        val credentialId: String,
        val botId: String,
        val chatId: String,
        val existing: ThreadProfile?
    ) : TargetEditor
}

private data class DeleteRequest(
    val label: String,
    val isActive: Boolean,
    val apply: (AppConfigV2) -> AppConfigV2
)

@Composable
fun TargetsScreen(
    appConfig: AppConfigV2,
    onBack: () -> Unit,
    onConfigChanged: (AppConfigV2) -> Unit,
    onSelectTarget: (ActiveSelection) -> Unit
) {
    val context = LocalContext.current
    val store = remember { ConfigStore(context) }
    var editor by remember { mutableStateOf<TargetEditor?>(null) }
    var delete by remember { mutableStateOf<DeleteRequest?>(null) }
    val active = appConfig.active

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            title = stringResource(R.string.targets_title),
            subtitle = stringResource(R.string.targets_desc),
            onBack = onBack,
            actions = {
                IconButton(onClick = { editor = TargetEditor.Credential(null) }) {
                    Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.targets_add_credential))
                }
            }
        )

        if (appConfig.credentials.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = stringResource(R.string.targets_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = { editor = TargetEditor.Credential(null) }) {
                    Text(stringResource(R.string.targets_add_credential))
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(appConfig.credentials, key = { it.id }) { credential ->
                    CredentialCard(
                        credential = credential,
                        active = active,
                        onSelect = { onSelectTarget(credential.selection()) },
                        onEdit = { editor = TargetEditor.Credential(credential) },
                        onAddBot = { editor = TargetEditor.Bot(credential.id, null) },
                        onDelete = {
                            delete = DeleteRequest(
                                label = credential.label.takeIf { it.isNotBlank() }
                                    ?: credential.apiId.takeIf { it.isNotBlank() }
                                    ?: context.getString(R.string.target_credential_fallback),
                                isActive = credential.bots.any { bot ->
                                    bot.chats.any { chat ->
                                        chat.threads.any { thread ->
                                            active.credentialId == credential.id &&
                                                active.botId == bot.id &&
                                                active.chatId == chat.id &&
                                                active.threadId == thread.id
                                        }
                                    }
                                },
                                apply = { it.removeCredential(credential.id) }
                            )
                        }
                    ) {
                        if (credential.bots.isEmpty()) {
                            Text(
                                text = stringResource(R.string.targets_empty_bots),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 12.dp, top = 8.dp)
                            )
                        }
                        credential.bots.forEach { bot ->
                            BotCard(
                                credentialId = credential.id,
                                bot = bot,
                                active = active,
                                onSelect = { onSelectTarget(bot.selection(credential.id)) },
                                onEdit = { editor = TargetEditor.Bot(credential.id, bot) },
                                onAddChat = { editor = TargetEditor.Chat(credential.id, bot.id, null) },
                                onDelete = {
                                    delete = DeleteRequest(
                                        label = bot.label.takeIf { it.isNotBlank() }
                                            ?: bot.username
                                            ?: context.getString(R.string.target_bot_fallback),
                                        isActive = active.credentialId == credential.id && active.botId == bot.id,
                                        apply = { it.removeBot(credential.id, bot.id) }
                                    )
                                }
                            ) {
                                if (bot.chats.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.targets_empty_chats),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(start = 12.dp, top = 8.dp)
                                    )
                                }
                                bot.chats.forEach { chat ->
                                    ChatCard(
                                        credentialId = credential.id,
                                        botId = bot.id,
                                        chat = chat,
                                        active = active,
                                        onSelect = { onSelectTarget(chat.selection(credential.id, bot.id)) },
                                        onEdit = { editor = TargetEditor.Chat(credential.id, bot.id, chat) },
                                        onAddThread = { editor = TargetEditor.Thread(credential.id, bot.id, chat.id, null) },
                                        onDelete = {
                                            delete = DeleteRequest(
                                                label = chat.label.takeIf { it.isNotBlank() }
                                                    ?: chat.username
                                                    ?: chat.chatId.takeIf { it.isNotBlank() }
                                                    ?: context.getString(R.string.conversation_title),
                                                isActive = active.credentialId == credential.id &&
                                                    active.botId == bot.id &&
                                                    active.chatId == chat.id,
                                                apply = { it.removeChat(credential.id, bot.id, chat.id) }
                                            )
                                        }
                                    ) {
                                        chat.threads.forEach { thread ->
                                            val label = threadLabel(thread)
                                            ThreadCard(
                                                thread = thread,
                                                isActive = active.credentialId == credential.id &&
                                                    active.botId == bot.id &&
                                                    active.chatId == chat.id &&
                                                    active.threadId == thread.id,
                                                onSelect = {
                                                    onSelectTarget(
                                                        ActiveSelection(
                                                            credentialId = credential.id,
                                                            botId = bot.id,
                                                            chatId = chat.id,
                                                            threadId = thread.id
                                                        )
                                                    )
                                                },
                                                onEdit = {
                                                    editor = TargetEditor.Thread(
                                                        credential.id,
                                                        bot.id,
                                                        chat.id,
                                                        thread
                                                    )
                                                },
                                                onDelete = if (thread.isMain) null else {
                                                    {
                                                        delete = DeleteRequest(
                                                            label = label,
                                                            isActive = active.credentialId == credential.id &&
                                                                active.botId == bot.id &&
                                                                active.chatId == chat.id &&
                                                                active.threadId == thread.id,
                                                            apply = { it.removeThread(credential.id, bot.id, chat.id, thread.id) }
                                                        )
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editor?.let { current ->
        TargetEditorSheet(
            editor = current,
            appConfig = appConfig,
            onDismiss = { editor = null },
            onSave = { next ->
                store.saveApp(next)
                onConfigChanged(next)
                editor = null
            }
        )
    }

    delete?.let { request ->
        AlertDialog(
            onDismissRequest = { delete = null },
            title = { Text(stringResource(R.string.target_delete_title, request.label)) },
            text = { Text(stringResource(R.string.target_delete_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (request.isActive) {
                            runCatching {
                                context.startService(
                                    Intent(context, BotService::class.java).setAction(BotService.ACTION_STOP)
                                )
                            }
                        }
                        val next = request.apply(store.loadApp())
                        store.saveApp(next)
                        onConfigChanged(next)
                        delete = null
                    }
                ) {
                    Text(
                        text = stringResource(R.string.target_delete_confirm),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { delete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun CredentialCard(
    credential: CredentialProfile,
    active: ActiveSelection,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onAddBot: () -> Unit,
    onDelete: () -> Unit,
    content: @Composable () -> Unit
) {
    val fallback = stringResource(R.string.target_credential_fallback)
    EntityCard(
        title = credential.label.takeIf { it.isNotBlank() } ?: credential.apiId.ifBlank { fallback },
        subtitle = stringResource(
            R.string.target_credential_summary,
            credential.apiId.ifBlank { "—" },
            credential.bots.size
        ),
        isActive = active.credentialId == credential.id,
        onSelect = onSelect,
        onEdit = onEdit,
        onAdd = onAddBot,
        addDescription = stringResource(R.string.targets_add_bot),
        onDelete = onDelete,
        content = content
    )
}

@Composable
private fun BotCard(
    credentialId: String,
    bot: BotProfile,
    active: ActiveSelection,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onAddChat: () -> Unit,
    onDelete: () -> Unit,
    content: @Composable () -> Unit
) {
    val fallback = stringResource(R.string.target_bot_fallback)
    EntityCard(
        title = bot.label.takeIf { it.isNotBlank() } ?: bot.username ?: fallback,
        subtitle = bot.username?.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.target_bot_token_suffix, bot.token.takeLast(6)),
        isActive = active.credentialId == credentialId && active.botId == bot.id,
        onSelect = onSelect,
        onEdit = onEdit,
        onAdd = onAddChat,
        addDescription = stringResource(R.string.targets_add_chat),
        onDelete = onDelete,
        content = content
    )
}

@Composable
private fun ChatCard(
    credentialId: String,
    botId: String,
    chat: ChatProfile,
    active: ActiveSelection,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onAddThread: () -> Unit,
    onDelete: () -> Unit,
    content: @Composable () -> Unit
) {
    val subtitle = buildString {
        append(chat.chatId.ifBlank { stringResource(R.string.target_chat_id_unset) })
        if (chat.isForum) append(" · " + stringResource(R.string.target_forum_badge))
        if (chat.threads.size > 1) {
            append(" · " + stringResource(R.string.target_thread_count, chat.threads.size))
        }
    }
    EntityCard(
        title = chat.label.takeIf { it.isNotBlank() } ?: chat.username ?: chat.chatId,
        subtitle = subtitle,
        isActive = active.credentialId == credentialId && active.botId == botId && active.chatId == chat.id,
        onSelect = onSelect,
        onEdit = onEdit,
        onAdd = onAddThread,
        addDescription = stringResource(R.string.targets_add_thread),
        onDelete = onDelete,
        content = content
    )
}

@Composable
private fun EntityCard(
    title: String,
    subtitle: String,
    isActive: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onAdd: () -> Unit,
    addDescription: String,
    onDelete: () -> Unit,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onSelect),
        shape = MaterialTheme.shapes.medium,
        color = if (isActive) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        },
        tonalElevation = if (isActive) 2.dp else 0.dp
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (isActive) {
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ) {
                                Text(
                                    text = stringResource(R.string.targets_active),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onAdd, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Rounded.Add, contentDescription = addDescription)
                }
                IconButton(onClick = onEdit, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Rounded.Edit, contentDescription = stringResource(R.string.action_edit))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Rounded.Delete,
                        contentDescription = stringResource(R.string.target_delete_confirm),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
            content()
        }
    }
}

@Composable
private fun ThreadCard(
    thread: ThreadProfile,
    isActive: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: (() -> Unit)?
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, top = 6.dp)
            .clickable(onClick = onSelect),
        shape = MaterialTheme.shapes.small,
        color = if (isActive) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
        }
    ) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = threadLabel(thread),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = thread.threadId?.let { stringResource(R.string.target_thread_id_short, it) }
                    ?: stringResource(R.string.target_thread_main_short),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Rounded.Edit,
                    contentDescription = stringResource(R.string.action_edit),
                    modifier = Modifier.size(18.dp)
                )
            }
            if (onDelete != null) {
                IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Rounded.Delete,
                        contentDescription = stringResource(R.string.target_delete_confirm),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

private fun BotProfile.selection(credentialId: String): ActiveSelection {
    val chat = chats.firstOrNull { it.id == lastChatId } ?: chats.firstOrNull()
    val thread = chat?.threads?.firstOrNull { it.id == chat.lastThreadId } ?: chat?.threads?.firstOrNull()
    return ActiveSelection(
        credentialId = credentialId,
        botId = id,
        chatId = chat?.id,
        threadId = thread?.id
    )
}

private fun ChatProfile.selection(credentialId: String, botId: String): ActiveSelection {
    val thread = threads.firstOrNull { it.id == lastThreadId } ?: threads.firstOrNull()
    return ActiveSelection(
        credentialId = credentialId,
        botId = botId,
        chatId = id,
        threadId = thread?.id
    )
}

@Composable
private fun TargetEditorSheet(
    editor: TargetEditor,
    appConfig: AppConfigV2,
    onDismiss: () -> Unit,
    onSave: (AppConfigV2) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        when (editor) {
            is TargetEditor.Credential -> CredentialEditor(editor, appConfig, onSave)
            is TargetEditor.Bot -> BotEditor(editor, appConfig, onSave)
            is TargetEditor.Chat -> ChatEditor(editor, appConfig, onSave)
            is TargetEditor.Thread -> ThreadEditor(editor, appConfig, onSave)
        }
    }
}

@Composable
private fun CredentialEditor(
    editor: TargetEditor.Credential,
    appConfig: AppConfigV2,
    onSave: (AppConfigV2) -> Unit
) {
    val existing = editor.existing
    val context = LocalContext.current
    val key = existing?.id ?: "new-credential"
    var label by rememberSaveable(key) { mutableStateOf(existing?.label.orEmpty()) }
    var apiId by rememberSaveable(key) { mutableStateOf(existing?.apiId.orEmpty()) }
    var apiHash by rememberSaveable(key) { mutableStateOf(existing?.apiHash.orEmpty()) }
    var proxyMode by rememberSaveable(key) { mutableStateOf(existing?.proxy?.mode?.name ?: ProxyMode.NONE.name) }
    var proxyHost by rememberSaveable(key) { mutableStateOf(existing?.proxy?.host.orEmpty()) }
    var proxyPort by rememberSaveable(key) { mutableStateOf(existing?.proxy?.port ?: "1080") }
    var proxyUser by rememberSaveable(key) { mutableStateOf(existing?.proxy?.user.orEmpty()) }
    var proxyPassword by rememberSaveable(key) { mutableStateOf(existing?.proxy?.password.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }

    EditorColumn(title = if (existing == null) stringResource(R.string.targets_add_credential) else stringResource(R.string.targets_edit_credential)) {
        OutlinedTextField(
            value = label,
            onValueChange = { label = it },
            label = { Text(stringResource(R.string.target_label)) },
            placeholder = { Text(stringResource(R.string.target_label_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = apiId,
            onValueChange = { apiId = it.filter(Char::isDigit) },
            label = { Text(stringResource(R.string.target_api_id)) },
            supportingText = { Text(stringResource(R.string.support_api_id)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = apiHash,
            onValueChange = { apiHash = it.trim() },
            label = { Text(stringResource(R.string.target_api_hash)) },
            supportingText = { Text(stringResource(R.string.support_api_hash)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Text(stringResource(R.string.field_proxy), style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                ProxyMode.NONE to stringResource(R.string.proxy_none),
                ProxyMode.HTTP to stringResource(R.string.proxy_http),
                ProxyMode.SOCKS5 to stringResource(R.string.proxy_socks5)
            ).forEach { (mode, text) ->
                FilterChip(
                    selected = proxyMode == mode.name,
                    onClick = { proxyMode = mode.name },
                    label = { Text(text) }
                )
            }
        }
        if (proxyMode != ProxyMode.NONE.name) {
            OutlinedTextField(
                value = proxyHost,
                onValueChange = { proxyHost = it.trim() },
                label = { Text(stringResource(R.string.field_proxy_host)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = proxyPort,
                onValueChange = { proxyPort = it.filter(Char::isDigit).take(5) },
                label = { Text(stringResource(R.string.field_proxy_port)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = proxyUser,
                onValueChange = { proxyUser = it },
                label = { Text(stringResource(R.string.field_proxy_user)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = proxyPassword,
                onValueChange = { proxyPassword = it },
                label = { Text(stringResource(R.string.field_proxy_password)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(onClick = {
                error = when {
                    label.isBlank() -> context.getString(R.string.target_error_name_required)
                    !apiId.toLongOrNull().let { it != null && it > 0 } ->
                        context.getString(R.string.target_error_api_id)
                    apiHash.isBlank() -> context.getString(R.string.target_error_api_hash)
                    proxyMode != ProxyMode.NONE.name && proxyHost.isBlank() ->
                        context.getString(R.string.target_error_proxy_host)
                    proxyMode != ProxyMode.NONE.name && proxyPort.toIntOrNull() !in 1..65535 ->
                        context.getString(R.string.target_error_proxy_port)
                    else -> null
                }
                if (error == null) {
                    val proxy = ProxySettings(
                        mode = runCatching { ProxyMode.valueOf(proxyMode) }.getOrDefault(ProxyMode.NONE),
                        host = proxyHost.ifBlank { "127.0.0.1" },
                        port = proxyPort.ifBlank { "1080" },
                        user = proxyUser,
                        password = proxyPassword
                    )
                    val credential = existing?.copy(
                        label = label.trim(),
                        apiId = apiId.trim(),
                        apiHash = apiHash.trim(),
                        proxy = proxy
                    ) ?: CredentialProfile(
                        id = UUID.randomUUID().toString(),
                        label = label.trim(),
                        apiId = apiId.trim(),
                        apiHash = apiHash.trim(),
                        proxy = proxy
                    )
                    onSave(
                        if (existing == null) appConfig.addCredential(credential)
                        else appConfig.updateCredential(existing.id) { credential }
                    )
                }
            }) { Text(stringResource(R.string.action_save)) }
        }
    }
}

@Composable
private fun BotEditor(
    editor: TargetEditor.Bot,
    appConfig: AppConfigV2,
    onSave: (AppConfigV2) -> Unit
) {
    val existing = editor.existing
    val context = LocalContext.current
    val key = existing?.id ?: "new-bot"
    var label by rememberSaveable(key) { mutableStateOf(existing?.label.orEmpty()) }
    var token by rememberSaveable(key) { mutableStateOf(existing?.token.orEmpty()) }
    var username by rememberSaveable(key) { mutableStateOf(existing?.username.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }

    EditorColumn(title = if (existing == null) stringResource(R.string.targets_add_bot) else stringResource(R.string.targets_edit_bot)) {
        OutlinedTextField(
            value = label,
            onValueChange = { label = it },
            label = { Text(stringResource(R.string.target_label)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = token,
            onValueChange = { token = it.trim() },
            label = { Text(stringResource(R.string.target_bot_token)) },
            supportingText = { Text(stringResource(R.string.target_bot_token_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = username,
            onValueChange = { username = it.trim() },
            label = { Text(stringResource(R.string.target_bot_username)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = stringResource(R.string.target_add_bot_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(onClick = {
                error = when {
                    label.isBlank() -> context.getString(R.string.target_error_name_required)
                    !token.contains(':') -> context.getString(R.string.target_error_bot_token)
                    else -> null
                }
                if (error == null) {
                    val bot = existing?.copy(
                        label = label.trim(),
                        token = token.trim(),
                        username = username.trim().takeIf { it.isNotBlank() }
                    ) ?: BotProfile(
                        id = UUID.randomUUID().toString(),
                        label = label.trim(),
                        token = token.trim(),
                        username = username.trim().takeIf { it.isNotBlank() },
                        chats = listOf(
                            ChatProfile(
                                id = UUID.randomUUID().toString(),
                                label = "",
                                chatId = "",
                                threads = listOf(ThreadProfile.main()),
                                lastThreadId = ThreadProfile.MAIN_ID
                            )
                        )
                    )
                    val base = if (existing == null) {
                        appConfig.updateCredential(editor.credentialId) { credential ->
                            credential.copy(bots = credential.bots + bot)
                        }
                    } else {
                        appConfig.updateBot(editor.credentialId, existing.id) { bot }
                    }
                    onSave(base)
                }
            }) { Text(stringResource(R.string.action_save)) }
        }
    }
}

@Composable
private fun ChatEditor(
    editor: TargetEditor.Chat,
    appConfig: AppConfigV2,
    onSave: (AppConfigV2) -> Unit
) {
    val existing = editor.existing
    val context = LocalContext.current
    val key = existing?.id ?: "new-chat"
    var label by rememberSaveable(key) { mutableStateOf(existing?.label.orEmpty()) }
    var chatId by rememberSaveable(key) { mutableStateOf(existing?.chatId.orEmpty()) }
    var isForum by rememberSaveable(key) { mutableStateOf(existing?.isForum ?: false) }
    var parseMode by rememberSaveable(key) { mutableStateOf(existing?.parseMode.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    val modes = listOf(
        "" to stringResource(R.string.parse_none),
        "HTML" to stringResource(R.string.parse_html),
        "MarkdownV2" to stringResource(R.string.parse_markdown)
    )

    EditorColumn(title = if (existing == null) stringResource(R.string.targets_add_chat) else stringResource(R.string.targets_edit_chat)) {
        OutlinedTextField(
            value = label,
            onValueChange = { label = it },
            label = { Text(stringResource(R.string.target_label)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = chatId,
            onValueChange = { chatId = it.trim() },
            label = { Text(stringResource(R.string.target_chat_id)) },
            supportingText = { Text(stringResource(R.string.target_chat_id_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(Modifier.fillMaxWidth().clickable { isForum = !isForum }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.target_forum), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.target_forum_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = isForum, onCheckedChange = null)
        }
        Text(stringResource(R.string.parse_mode_label), style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            modes.forEach { (value, text) ->
                FilterChip(
                    selected = parseMode == value,
                    onClick = { parseMode = value },
                    label = { Text(text) }
                )
            }
        }
        Text(
            text = stringResource(R.string.target_add_chat_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(onClick = {
                error = if (label.isBlank()) {
                    context.getString(R.string.target_error_name_required)
                } else if (chatId.isBlank()) {
                    context.getString(R.string.target_error_chat)
                } else {
                    null
                }
                if (error == null) {
                    val chat = existing?.copy(
                        label = label.trim(),
                        chatId = chatId.trim(),
                        username = chatId.trim().takeIf { it.startsWith("@") },
                        isForum = isForum,
                        parseMode = parseMode
                    ) ?: ChatProfile(
                        id = UUID.randomUUID().toString(),
                        label = label.trim(),
                        chatId = chatId.trim(),
                        username = chatId.trim().takeIf { it.startsWith("@") },
                        isForum = isForum,
                        parseMode = parseMode,
                        threads = listOf(ThreadProfile.main()),
                        lastThreadId = ThreadProfile.MAIN_ID
                    )
                    val base = if (existing == null) {
                        appConfig.updateBot(editor.credentialId, editor.botId) { bot ->
                            bot.copy(
                                chats = bot.chats + chat,
                                lastChatId = bot.lastChatId ?: chat.id
                            )
                        }
                    } else {
                        appConfig.updateChat(editor.credentialId, editor.botId, existing.id) { chat }
                    }
                    onSave(base)
                }
            }) { Text(stringResource(R.string.action_save)) }
        }
    }
}

@Composable
private fun ThreadEditor(
    editor: TargetEditor.Thread,
    appConfig: AppConfigV2,
    onSave: (AppConfigV2) -> Unit
) {
    val existing = editor.existing
    val context = LocalContext.current
    val key = existing?.id ?: "new-thread"
    var label by rememberSaveable(key) { mutableStateOf(existing?.label.orEmpty()) }
    var threadId by rememberSaveable(key) { mutableStateOf(existing?.threadId?.toString().orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }

    EditorColumn(title = if (existing == null) stringResource(R.string.targets_add_thread) else stringResource(R.string.targets_edit_thread)) {
        OutlinedTextField(
            value = label,
            onValueChange = { label = it },
            label = { Text(stringResource(R.string.target_thread_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = threadId,
            onValueChange = { threadId = it.filter(Char::isDigit).take(12) },
            label = { Text(stringResource(R.string.target_thread_id)) },
            supportingText = {
                Text(
                    if (existing?.isMain == true) {
                        stringResource(R.string.target_thread_main)
                    } else {
                        stringResource(R.string.target_thread_id_hint)
                    }
                )
            },
            enabled = existing?.isMain != true,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = stringResource(R.string.target_add_thread_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(onClick = {
                val id = threadId.toLongOrNull()
                error = when {
                    label.isBlank() && existing?.isMain != true ->
                        context.getString(R.string.target_error_thread_name)
                    existing?.isMain != true && (id == null || id <= 0L) ->
                        context.getString(R.string.target_error_thread)
                    else -> null
                }
                if (error == null) {
                    val thread = existing?.let { old ->
                        old.copy(
                            label = label.trim(),
                            threadId = if (old.isMain) null else id
                        )
                    } ?: ThreadProfile(
                        id = UUID.randomUUID().toString(),
                        label = label.trim(),
                        threadId = id
                    )
                    val base = if (existing == null) {
                        appConfig.updateChat(editor.credentialId, editor.botId, editor.chatId) { chat ->
                            chat.copy(
                                threads = chat.threads + thread,
                                lastThreadId = chat.lastThreadId
                            )
                        }
                    } else {
                        appConfig.updateThread(
                            editor.credentialId,
                            editor.botId,
                            editor.chatId,
                            existing.id
                        ) { thread }
                    }
                    onSave(base)
                }
            }) { Text(stringResource(R.string.action_save)) }
        }
    }
}

@Composable
private fun EditorColumn(
    title: String,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = 20.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        content()
        Spacer(Modifier.height(20.dp))
    }
}
