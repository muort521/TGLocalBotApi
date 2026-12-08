@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.muort.localbotapi.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.muort.localbotapi.R
import com.muort.localbotapi.config.ActiveSelection
import com.muort.localbotapi.config.AppConfigV2
import com.muort.localbotapi.config.ChatProfile
import com.muort.localbotapi.config.CredentialProfile
import com.muort.localbotapi.config.ResolvedTarget
import com.muort.localbotapi.config.ThreadProfile

enum class TargetLevel { CREDENTIAL, BOT, CHAT, THREAD }

@Composable
fun TargetPickerSheet(
    appConfig: AppConfigV2,
    current: ResolvedTarget?,
    level: TargetLevel,
    onDismiss: () -> Unit,
    onPick: (ActiveSelection) -> Unit,
    onManageTargets: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val credential = current?.credential ?: appConfig.credentials.firstOrNull()
    val bot = current?.bot ?: credential?.bots?.firstOrNull()
    val chat = current?.chat ?: bot?.chats?.firstOrNull()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
            Text(
                text = when (level) {
                    TargetLevel.CREDENTIAL -> stringResource(
                        R.string.target_picker_title_count,
                        stringResource(R.string.targets_credentials),
                        appConfig.credentials.size
                    )
                    TargetLevel.BOT -> stringResource(
                        R.string.target_picker_title_count,
                        stringResource(R.string.targets_bots),
                        credential?.bots?.size ?: 0
                    )
                    TargetLevel.CHAT -> stringResource(
                        R.string.target_picker_title_count,
                        stringResource(R.string.targets_chats),
                        bot?.chats?.size ?: 0
                    )
                    TargetLevel.THREAD -> stringResource(
                        R.string.target_picker_title_count,
                        stringResource(R.string.targets_threads),
                        chat?.threads?.size ?: 0
                    )
                },
                style = MaterialTheme.typography.titleLarge
            )
            Spacer(Modifier.height(10.dp))
            when (level) {
                TargetLevel.CREDENTIAL -> {
                    val credential = current?.credential
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(appConfig.credentials, key = { it.id }) { item ->
                            val fallbackTitle = stringResource(R.string.target_credential_fallback)
                            PickerRow(
                                title = item.label.takeIf { it.isNotBlank() }
                                    ?: item.apiId.ifBlank { fallbackTitle },
                                subtitle = stringResource(
                                    R.string.target_credential_summary,
                                    item.apiId.ifBlank { "—" },
                                    item.bots.size
                                ),
                                active = item.id == credential?.id,
                                onClick = { onPick(item.selection()) }
                            )
                        }
                    }
                }

                TargetLevel.BOT -> {
                    val credential = current?.credential ?: appConfig.credentials.firstOrNull()
                    val bots = credential?.bots.orEmpty()
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(bots, key = { it.id }) { item ->
                            val fallbackTitle = stringResource(R.string.target_bot_fallback)
                            PickerRow(
                                title = item.label.takeIf { it.isNotBlank() } ?: item.username ?: fallbackTitle,
                                subtitle = item.username?.takeIf { it.isNotBlank() }
                                    ?: stringResource(R.string.target_bot_token_suffix, item.token.takeLast(6)),
                                active = item.id == current?.bot?.id,
                                onClick = {
                                    onPick(
                                        ActiveSelection(
                                            credentialId = credential?.id,
                                            botId = item.id
                                        )
                                    )
                                }
                            )
                        }
                    }
                }

                TargetLevel.CHAT -> {
                    val bot = current?.bot
                    val chats = bot?.chats.orEmpty()
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(chats, key = { it.id }) { item ->
                            PickerRow(
                                title = item.label.takeIf { it.isNotBlank() } ?: item.username ?: item.chatId,
                                subtitle = item.chatId + if (item.threads.size > 1) {
                                    " · " + stringResource(R.string.target_thread_count, item.threads.size)
                                } else {
                                    ""
                                },
                                active = item.id == current?.chat?.id,
                                onClick = {
                                    onPick(
                                        ActiveSelection(
                                            credentialId = current?.credential?.id,
                                            botId = bot?.id,
                                            chatId = item.id
                                        )
                                    )
                                }
                            )
                        }
                    }
                }

                TargetLevel.THREAD -> {
                    val chat = current?.chat
                    val threads = chat?.threads.orEmpty()
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(threads, key = { it.id }) { item ->
                            PickerRow(
                                title = threadLabel(item),
                                subtitle = item.threadId?.let {
                                    stringResource(R.string.target_thread_id_short, it)
                                } ?: stringResource(R.string.target_thread_main_desc),
                                active = item.id == current?.thread?.id,
                                onClick = {
                                    onPick(
                                        ActiveSelection(
                                            credentialId = current?.credential?.id,
                                            botId = current?.bot?.id,
                                            chatId = chat?.id,
                                            threadId = item.id
                                        )
                                    )
                                }
                            )
                        }
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            TextButton(onClick = onManageTargets, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.targets_title))
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun PickerRow(
    title: String,
    subtitle: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(12.dp))
        if (active) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun threadLabel(thread: ThreadProfile): String {
    if (thread.isMain) return stringResource(R.string.target_thread_main)
    return thread.label.takeIf { it.isNotBlank() } ?: thread.threadId?.toString()
    ?: stringResource(R.string.target_thread_fallback)
}

@Composable
fun chatLabel(chat: ChatProfile): String =
    chat.label.ifBlank { chat.username ?: chat.chatId.ifBlank { stringResource(R.string.conversation_title) } }

fun CredentialProfile.selection(): ActiveSelection {
    val bot = bots.firstOrNull { it.id == lastBotId } ?: bots.firstOrNull()
    val chat = bot?.chats?.firstOrNull { it.id == bot.lastChatId } ?: bot?.chats?.firstOrNull()
    val thread = chat?.threads?.firstOrNull { it.id == chat.lastThreadId } ?: chat?.threads?.firstOrNull()
    return ActiveSelection(
        credentialId = id,
        botId = bot?.id,
        chatId = chat?.id,
        threadId = thread?.id
    )
}
