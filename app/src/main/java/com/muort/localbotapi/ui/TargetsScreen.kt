@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.muort.localbotapi.ui

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.muort.localbotapi.R
import com.muort.localbotapi.config.ActiveSelection
import com.muort.localbotapi.config.AppConfigV2
import com.muort.localbotapi.config.BotProfile
import com.muort.localbotapi.config.ChatProfile
import com.muort.localbotapi.config.ConfigStore
import com.muort.localbotapi.config.CredentialProfile
import com.muort.localbotapi.config.ProxyMode
import com.muort.localbotapi.config.ProxySettings
import com.muort.localbotapi.config.ResolvedTarget
import com.muort.localbotapi.config.ThreadProfile
import com.muort.localbotapi.service.BotService
import java.util.UUID

private const val COLLAPSED_BOT_LIMIT = 3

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
    var showCredentialSheet by remember { mutableStateOf(false) }
    var selectedCredentialId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedBotId by rememberSaveable { mutableStateOf<String?>(null) }
    val active = appConfig.active
    val resolved = appConfig.resolveTarget()
    val currentCredential = appConfig.credentials.firstOrNull { it.id == selectedCredentialId }
        ?: appConfig.credentials.firstOrNull { it.id == active.credentialId }
        ?: appConfig.credentials.firstOrNull()
    val bots = currentCredential?.bots.orEmpty()
    val viewingBot = currentCredential?.let { credential ->
        bots.firstOrNull { it.id == selectedBotId }
            ?: bots.firstOrNull { it.id == active.botId && active.credentialId == credential.id }
            ?: bots.firstOrNull()
    }
    var showAllBots by rememberSaveable(currentCredential?.id) { mutableStateOf(false) }

    fun requestDeleteCredential(credential: CredentialProfile) {
        delete = DeleteRequest(
            label = credential.label.takeIf { it.isNotBlank() }
                ?: credential.apiId.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.target_credential_fallback),
            isActive = active.credentialId == credential.id,
            apply = { it.removeCredential(credential.id) }
        )
    }

    fun requestDeleteBot(credentialId: String, bot: BotProfile) {
        delete = DeleteRequest(
            label = bot.label.takeIf { it.isNotBlank() }
                ?: bot.username?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.target_bot_fallback),
            isActive = active.credentialId == credentialId && active.botId == bot.id,
            apply = { it.removeBot(credentialId, bot.id) }
        )
    }

    fun requestDeleteChat(credentialId: String, botId: String, chat: ChatProfile) {
        delete = DeleteRequest(
            label = chat.label.takeIf { it.isNotBlank() }
                ?: chat.username?.takeIf { it.isNotBlank() }
                ?: chat.chatId.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.conversation_title),
            isActive = active.credentialId == credentialId &&
                active.botId == botId &&
                active.chatId == chat.id,
            apply = { it.removeChat(credentialId, botId, chat.id) }
        )
    }

    fun requestDeleteThread(credentialId: String, botId: String, chat: ChatProfile, thread: ThreadProfile) {
        delete = DeleteRequest(
            label = thread.label.takeIf { it.isNotBlank() }
                ?: thread.threadId?.toString()
                ?: context.getString(R.string.target_thread_fallback),
            isActive = active.credentialId == credentialId &&
                active.botId == botId &&
                active.chatId == chat.id &&
                active.threadId == thread.id,
            apply = { it.removeThread(credentialId, botId, chat.id, thread.id) }
        )
    }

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

        if (appConfig.credentials.isEmpty() || currentCredential == null) {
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
            val visibleBots = if (showAllBots || bots.size <= COLLAPSED_BOT_LIMIT) {
                bots
            } else {
                val head = bots.take(COLLAPSED_BOT_LIMIT)
                val focus = viewingBot
                if (focus != null && head.none { it.id == focus.id }) head.dropLast(1) + focus else head
            }
            val botTiles: List<BotProfile?> = visibleBots + listOf(null)
            val botRows = botTiles.chunked(2)

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 0.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item(key = "credential-${currentCredential.id}") {
                    CredentialSummaryCard(
                        credential = currentCredential,
                        isActiveCredential = active.credentialId == currentCredential.id,
                        onEdit = { editor = TargetEditor.Credential(currentCredential) },
                        onManage = { showCredentialSheet = true }
                    )
                }

                item(key = "current-target") {
                    CurrentTargetCard(
                        resolved = resolved,
                        onLocate = {
                            resolved?.let { target ->
                                selectedCredentialId = target.credential.id
                                selectedBotId = target.bot.id
                            }
                        }
                    )
                }

                item(key = "bots-header") {
                    SectionHeader(
                        title = stringResource(R.string.targets_bots),
                        action = if (bots.size > COLLAPSED_BOT_LIMIT) {
                            {
                                CompactTextAction(onClick = { showAllBots = !showAllBots }) {
                                    Text(
                                        if (showAllBots) {
                                            stringResource(R.string.targets_collapse_bots)
                                        } else {
                                            stringResource(R.string.targets_view_all_bots, bots.size)
                                        }
                                    )
                                }
                            }
                        } else {
                            null
                        }
                    )
                }

                if (bots.isEmpty()) {
                    item(key = "empty-bots") {
                        Text(
                            text = stringResource(R.string.targets_empty_bots),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                }

                items(
                    items = botRows,
                    key = { row -> row.joinToString("|") { it?.id ?: "add-bot" } }
                ) { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth().height(104.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        row.forEach { item ->
                            val tileModifier = Modifier.weight(1f).fillMaxHeight()
                            if (item == null) {
                                AddBotTile(
                                    modifier = tileModifier,
                                    onClick = { editor = TargetEditor.Bot(currentCredential.id, null) }
                                )
                            } else {
                                BotBentoCard(
                                    bot = item,
                                    isViewing = viewingBot?.id == item.id,
                                    isActive = active.credentialId == currentCredential.id && active.botId == item.id,
                                    onSelect = {
                                        selectedCredentialId = currentCredential.id
                                        selectedBotId = item.id
                                        onSelectTarget(item.selection(currentCredential.id))
                                    },
                                    onEdit = { editor = TargetEditor.Bot(currentCredential.id, item) },
                                    onAddChat = { editor = TargetEditor.Chat(currentCredential.id, item.id, null) },
                                    onDelete = { requestDeleteBot(currentCredential.id, item) },
                                    modifier = tileModifier
                                )
                            }
                        }
                        if (row.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }

                if (viewingBot != null) {
                    item(key = "chats-header-${viewingBot.id}") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.targets_bot_chats_title,
                                    botTitle(viewingBot)
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            CompactTextAction(
                                onClick = {
                                    editor = TargetEditor.Chat(currentCredential.id, viewingBot.id, null)
                                }
                            ) {
                                Icon(
                                    Icons.Rounded.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(stringResource(R.string.targets_new_chat))
                            }
                        }
                    }

                    if (viewingBot.chats.isEmpty()) {
                        item(key = "empty-chats-${viewingBot.id}") {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(22.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                                )
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = stringResource(R.string.targets_empty_chats),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    TextButton(
                                        onClick = {
                                            editor = TargetEditor.Chat(
                                                currentCredential.id,
                                                viewingBot.id,
                                                null
                                            )
                                        }
                                    ) {
                                        Text(stringResource(R.string.targets_add_chat))
                                    }
                                }
                            }
                        }
                    } else {
                        items(viewingBot.chats, key = { "chat-${it.id}" }) { chat ->
                            ChatBentoCard(
                                credentialId = currentCredential.id,
                                botId = viewingBot.id,
                                chat = chat,
                                active = active,
                                onSelect = {
                                    selectedCredentialId = currentCredential.id
                                    selectedBotId = viewingBot.id
                                    onSelectTarget(chat.selection(currentCredential.id, viewingBot.id))
                                },
                                onEdit = { editor = TargetEditor.Chat(currentCredential.id, viewingBot.id, chat) },
                                onAddThread = {
                                    editor = TargetEditor.Thread(currentCredential.id, viewingBot.id, chat.id, null)
                                },
                                onDelete = { requestDeleteChat(currentCredential.id, viewingBot.id, chat) },
                                onSelectThread = { thread ->
                                    selectedCredentialId = currentCredential.id
                                    selectedBotId = viewingBot.id
                                    onSelectTarget(
                                        ActiveSelection(
                                            credentialId = currentCredential.id,
                                            botId = viewingBot.id,
                                            chatId = chat.id,
                                            threadId = thread.id
                                        )
                                    )
                                },
                                onEditThread = { thread ->
                                    editor = TargetEditor.Thread(
                                        currentCredential.id,
                                        viewingBot.id,
                                        chat.id,
                                        thread
                                    )
                                },
                                onDeleteThread = { thread ->
                                    requestDeleteThread(currentCredential.id, viewingBot.id, chat, thread)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCredentialSheet) {
        CredentialSwitcherSheet(
            credentials = appConfig.credentials,
            selectedCredentialId = currentCredential?.id,
            activeCredentialId = active.credentialId,
            onDismiss = { showCredentialSheet = false },
            onSelect = { credential ->
                selectedCredentialId = credential.id
                selectedBotId = null
                showCredentialSheet = false
            },
            onEdit = { credential ->
                showCredentialSheet = false
                editor = TargetEditor.Credential(credential)
            },
            onDelete = { credential ->
                showCredentialSheet = false
                requestDeleteCredential(credential)
            },
            onAdd = {
                showCredentialSheet = false
                editor = TargetEditor.Credential(null)
            }
        )
    }

    editor?.let { current ->
        TargetEditorSheet(
            editor = current,
            appConfig = appConfig,
            onDismiss = { editor = null },
            onSave = { next ->
                store.saveApp(next)
                onConfigChanged(next)
                when (current) {
                    is TargetEditor.Credential -> {
                        selectedCredentialId = current.existing?.id ?: next.credentials.lastOrNull()?.id
                        selectedBotId = null
                    }
                    is TargetEditor.Bot -> {
                        selectedCredentialId = current.credentialId
                        selectedBotId = current.existing?.id
                            ?: next.findCredential(current.credentialId)?.bots?.lastOrNull()?.id
                    }
                    is TargetEditor.Chat -> {
                        selectedCredentialId = current.credentialId
                        selectedBotId = current.botId
                    }
                    is TargetEditor.Thread -> {
                        selectedCredentialId = current.credentialId
                        selectedBotId = current.botId
                    }
                }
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
private fun CredentialSummaryCard(
    credential: CredentialProfile,
    isActiveCredential: Boolean,
    onEdit: () -> Unit,
    onManage: () -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    val content = MaterialTheme.colorScheme.onPrimaryContainer
    val title = credentialTitle(credential)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onManage),
        shape = shape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = content,
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            InitialAvatar(
                name = title,
                size = 40.dp,
                containerColor = content.copy(alpha = 0.16f),
                contentColor = content
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (isActiveCredential) {
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            shape = CircleShape,
                            color = content.copy(alpha = 0.16f),
                            contentColor = content
                        ) {
                            Text(
                                text = stringResource(R.string.targets_active),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Text(
                    text = stringResource(
                        R.string.target_credential_summary,
                        credential.apiId.ifBlank { "—" },
                        credential.bots.size
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = content.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(2.dp))
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onEdit),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.Edit,
                    contentDescription = stringResource(R.string.targets_edit_credential),
                    tint = content,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

@Composable
private fun CurrentTargetCard(
    resolved: ResolvedTarget?,
    onLocate: () -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(enabled = resolved != null, onClick = onLocate),
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 1.dp,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Text(
                text = stringResource(R.string.targets_current_target),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if (resolved != null) {
                        Text(
                            text = "${botTitle(resolved.bot)} / ${chatLabel(resolved.chat)}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val credentialName = resolved.credential.label.takeIf { it.isNotBlank() }
                            ?: resolved.credential.apiId
                        val subtitle = buildString {
                            append(threadLabel(resolved.thread))
                            if (credentialName.isNotBlank()) {
                                append(" · ").append(credentialName)
                            }
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.targets_no_active_target),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.targets_no_active_target_desc),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (resolved != null) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                    Spacer(Modifier.width(5.dp))
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ) {
                        Text(
                            text = stringResource(R.string.targets_active),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    action: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        action?.invoke()
    }
}

@Composable
private fun CompactTextAction(
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit
) {
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary) {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}

@Composable
private fun CompactMenuButton(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    contentDescription: String,
    tint: Color,
    buttonSize: Dp = 26.dp,
    iconSize: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(buttonSize)
                .clip(CircleShape)
                .clickable { onExpandedChange(true) },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.MoreVert,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(iconSize)
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
            content = content
        )
    }
}

@Composable
private fun BotBentoCard(
    bot: BotProfile,
    isViewing: Boolean,
    isActive: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onAddChat: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(18.dp)
    val container = if (isViewing) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val content = if (isViewing) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val borderColor = if (isViewing) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }
    val title = botTitle(bot)
    val handle = botHandle(bot)
    val stats = stringResource(
        R.string.targets_bot_stats,
        bot.chats.size,
        bot.chats.sumOf { it.threads.size }
    )
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier
            .clip(shape)
            .clickable(onClick = onSelect),
        shape = shape,
        color = container,
        contentColor = content,
        border = BorderStroke(if (isViewing) 1.5.dp else 1.dp, borderColor),
        tonalElevation = if (isViewing) 0.dp else 1.dp
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                InitialAvatar(
                    name = title,
                    size = 36.dp,
                    containerColor = if (isViewing) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                    contentColor = if (isViewing) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    }
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (handle.isNotBlank()) {
                        Text(
                            text = handle,
                            style = MaterialTheme.typography.labelSmall,
                            color = content.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (isActive) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                if (isViewing) content else MaterialTheme.colorScheme.primary
                            )
                    )
                    Spacer(Modifier.width(2.dp))
                }
                CompactMenuButton(
                    expanded = menuExpanded,
                    onExpandedChange = { menuExpanded = it },
                    contentDescription = stringResource(R.string.targets_more_actions),
                    tint = content.copy(alpha = 0.7f),
                    buttonSize = 24.dp,
                    iconSize = 15.dp
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.targets_edit_bot)) },
                        leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onEdit()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.targets_add_chat)) },
                        leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onAddChat()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.targets_delete_bot)) },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = stats,
                style = MaterialTheme.typography.labelSmall,
                color = content.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 6.dp)
            )
        }
    }
}

@Composable
private fun AddBotTile(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(18.dp)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        modifier = modifier
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f),
        contentColor = muted,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f))
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(8.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                Icons.Rounded.Add,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = muted
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.targets_add_bot),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ChatBentoCard(
    credentialId: String,
    botId: String,
    chat: ChatProfile,
    active: ActiveSelection,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onAddThread: () -> Unit,
    onDelete: () -> Unit,
    onSelectThread: (ThreadProfile) -> Unit,
    onEditThread: (ThreadProfile) -> Unit,
    onDeleteThread: (ThreadProfile) -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val isChatActive = active.credentialId == credentialId &&
        active.botId == botId &&
        active.chatId == chat.id
    val titleText = chatLabel(chat)
    val forumBadge = if (chat.isForum) stringResource(R.string.target_forum_badge) else null
    val threadCount = if (chat.threads.size > 1) {
        stringResource(R.string.target_thread_count, chat.threads.size)
    } else {
        null
    }
    val subtitle = listOfNotNull(
        chat.chatId.takeIf { it.isNotBlank() && it != titleText }
            ?: chat.username?.takeIf { it.isNotBlank() && it != titleText },
        forumBadge,
        threadCount
    ).joinToString(" · ")
    val shape = RoundedCornerShape(18.dp)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 1.dp,
        border = BorderStroke(
            1.dp,
            if (isChatActive) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            }
        )
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onSelect)
                        .padding(vertical = 2.dp)
                ) {
                    Text(
                        text = titleText,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                CompactMenuButton(
                    expanded = menuExpanded,
                    onExpandedChange = { menuExpanded = it },
                    contentDescription = stringResource(R.string.targets_more_actions),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.targets_edit_chat)) },
                        leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onEdit()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.targets_add_thread)) },
                        leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onAddThread()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.targets_delete_chat)) },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(end = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                chat.threads.forEach { thread ->
                    ThreadPill(
                        thread = thread,
                        isActive = isChatActive && active.threadId == thread.id,
                        onSelect = { onSelectThread(thread) },
                        onEdit = { onEditThread(thread) },
                        onDelete = if (thread.isMain) null else {
                            { onDeleteThread(thread) }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ThreadPill(
    thread: ThreadProfile,
    isActive: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: (() -> Unit)?
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val label = threadLabel(thread)
    val suffix = thread.threadId?.toString()?.takeIf { !thread.isMain && it != label }
    val shape = CircleShape
    val container = if (isActive) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    }
    val content = if (isActive) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val borderColor = if (isActive) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    }
    Surface(
        modifier = Modifier
            .clip(shape)
            .clickable(onClick = onSelect),
        shape = shape,
        color = container,
        contentColor = content,
        border = BorderStroke(if (isActive) 1.5.dp else 1.dp, borderColor)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier.padding(start = 10.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isActive) {
                    Box(
                        Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    text = if (suffix != null) "$label $suffix" else label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            CompactMenuButton(
                expanded = menuExpanded,
                onExpandedChange = { menuExpanded = it },
                contentDescription = stringResource(R.string.targets_thread_actions),
                tint = content.copy(alpha = 0.75f),
                buttonSize = 24.dp,
                iconSize = 14.dp
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.targets_edit_thread)) },
                    leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onEdit()
                    }
                )
                if (onDelete != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.targets_delete_thread)) },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun InitialAvatar(
    name: String,
    size: Dp,
    containerColor: Color,
    contentColor: Color
) {
    val initial = name.trim().trimStart('@').firstOrNull()?.toString()?.uppercase() ?: "?"
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(containerColor),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initial,
            style = if (size >= 38.dp) {
                MaterialTheme.typography.titleSmall
            } else {
                MaterialTheme.typography.labelLarge
            },
            fontWeight = FontWeight.SemiBold,
            color = contentColor
        )
    }
}

@Composable
private fun CredentialSwitcherSheet(
    credentials: List<CredentialProfile>,
    selectedCredentialId: String?,
    activeCredentialId: String?,
    onDismiss: () -> Unit,
    onSelect: (CredentialProfile) -> Unit,
    onEdit: (CredentialProfile) -> Unit,
    onDelete: (CredentialProfile) -> Unit,
    onAdd: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(
                    if (credentials.size > 1) {
                        R.string.targets_switch_credential
                    } else {
                        R.string.targets_manage_credentials
                    }
                ),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            credentials.forEach { item ->
                val shape = RoundedCornerShape(18.dp)
                val selected = item.id == selectedCredentialId
                val isActive = item.id == activeCredentialId
                val container = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                }
                val content = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
                val title = credentialTitle(item)
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .clickable { onSelect(item) },
                    shape = shape,
                    color = container,
                    contentColor = content,
                    border = BorderStroke(
                        1.dp,
                        if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        }
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        InitialAvatar(
                            name = title,
                            size = 40.dp,
                            containerColor = content.copy(alpha = 0.12f),
                            contentColor = content
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (isActive) {
                                    Spacer(Modifier.width(6.dp))
                                    Box(
                                        Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary)
                                    )
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = stringResource(
                                    R.string.target_credential_summary,
                                    item.apiId.ifBlank { "—" },
                                    item.bots.size
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = content.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = { onEdit(item) }) {
                            Icon(
                                Icons.Rounded.Edit,
                                contentDescription = stringResource(R.string.targets_edit_credential),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(onClick = { onDelete(item) }) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = stringResource(R.string.targets_delete_credential),
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.targets_add_credential))
            }
        }
    }
}

@Composable
private fun credentialTitle(credential: CredentialProfile): String =
    credential.label.takeIf { it.isNotBlank() }
        ?: credential.apiId.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.target_credential_fallback)

@Composable
private fun botTitle(bot: BotProfile): String =
    bot.label.takeIf { it.isNotBlank() }
        ?: bot.username?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.target_bot_fallback)

@Composable
private fun botHandle(bot: BotProfile): String {
    val username = bot.username?.trim()?.takeIf { it.isNotBlank() }
    if (username != null) {
        return if (username.startsWith("@")) username else "@$username"
    }
    return stringResource(R.string.target_bot_token_suffix, bot.token.takeLast(6))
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
