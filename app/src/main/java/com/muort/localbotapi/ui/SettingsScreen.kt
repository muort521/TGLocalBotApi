package com.muort.localbotapi.ui

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.muort.localbotapi.BuildConfig
import com.muort.localbotapi.R
import com.muort.localbotapi.config.AppConfigV2
import com.muort.localbotapi.config.ConfigStore
import com.muort.localbotapi.config.ProxyMode
import com.muort.localbotapi.config.ServerSettings

@Composable
fun SettingsScreen(
    appConfig: AppConfigV2,
    appearanceStore: AppearanceStore,
    onBack: () -> Unit,
    onOpenTargets: () -> Unit,
    onOpenLogs: () -> Unit,
    onConfigChanged: (AppConfigV2) -> Unit
) {
    val context = LocalContext.current
    val store = remember { ConfigStore(context) }
    val target = appConfig.resolveTarget()
    val appearance by appearanceStore.settings.collectAsStateWithLifecycle()
    var message by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
    ) {
        ScreenHeader(
            title = stringResource(R.string.title_settings),
            onBack = onBack
        )
        Column(
            modifier = Modifier.padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            SettingsCard(
                title = stringResource(R.string.targets_title),
                subtitle = stringResource(R.string.settings_targets_desc),
                icon = Icons.Rounded.Hub,
                onClick = onOpenTargets
            ) {
                if (target == null) {
                    Text(
                        text = stringResource(R.string.targets_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    Text(
                        text = "${target.credential.label} › " +
                            "${target.bot.label.takeIf { it.isNotBlank() } ?: target.bot.username ?: stringResource(R.string.target_bot_fallback)} › " +
                            "${chatLabel(target.chat)} › ${threadLabel(target.thread)}",
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2
                    )
                    Text(
                        text = stringResource(
                            R.string.settings_target_counts,
                            appConfig.credentials.size,
                            appConfig.credentials.sumOf { it.bots.size }
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            ServerSection(
                appConfig = appConfig,
                onSave = { server ->
                    val next = store.update { it.copy(server = server) }
                    onConfigChanged(next)
                    message = context.getString(R.string.toast_saved)
                }
            )

            DisplayAndAppearanceSection(
                appearance = appearance,
                appearanceStore = appearanceStore
            )

            SettingsCard(
                title = stringResource(R.string.chat_logs),
                subtitle = stringResource(R.string.section_logs),
                icon = Icons.AutoMirrored.Rounded.Article,
                onClick = onOpenLogs
            )

            SettingsCard(
                title = stringResource(R.string.app_name),
                subtitle = stringResource(R.string.app_version, BuildConfig.VERSION_NAME),
                icon = Icons.Rounded.Settings,
            ) {
                Text(
                    text = stringResource(R.string.description_tdlib),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            message?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    subtitle: String? = null,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: (() -> Unit)? = null,
    content: @Composable (() -> Unit)? = null
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(text = title, style = MaterialTheme.typography.titleMedium)
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (onClick != null) {
                    Icon(
                        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (content != null) {
                Spacer(Modifier.height(10.dp))
                content()
            }
        }
    }
}

@Composable
private fun ServerSection(
    appConfig: AppConfigV2,
    onSave: (ServerSettings) -> Unit
) {
    var port by remember(appConfig.server.port) { mutableStateOf(appConfig.server.port) }
    var bindLan by remember(appConfig.server.bindLan) { mutableStateOf(appConfig.server.bindLan) }
    var secret by remember(appConfig.server.localSecret) { mutableStateOf(appConfig.server.localSecret) }
    var autoStart by remember(appConfig.server.autoStart) { mutableStateOf(appConfig.server.autoStart) }
    val validPort = port.toIntOrNull() in 1024..65535

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Dns, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.section_server), style = MaterialTheme.typography.titleMedium)
            }
            OutlinedTextField(
                value = port,
                onValueChange = { port = it.filter(Char::isDigit).take(5) },
                label = { Text(stringResource(R.string.field_port)) },
                supportingText = {
                    Text(
                        if (validPort) stringResource(R.string.support_port)
                        else stringResource(R.string.error_port)
                    )
                },
                isError = !validPort,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { bindLan = !bindLan }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.option_bind_lan), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.support_bind_lan),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = bindLan, onCheckedChange = null)
            }
            OutlinedTextField(
                value = secret,
                onValueChange = { secret = it },
                label = { Text(stringResource(R.string.field_secret)) },
                supportingText = { Text(stringResource(R.string.support_secret)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            ToggleRow(
                title = stringResource(R.string.option_auto_start),
                checked = autoStart,
                onCheckedChange = { autoStart = it }
            )
            Button(
                onClick = {
                    onSave(
                        appConfig.server.copy(
                            port = port,
                            bindLan = bindLan,
                            localSecret = secret,
                            autoStart = autoStart
                        )
                    )
                },
                enabled = validPort,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}

@Composable
private fun DisplayAndAppearanceSection(
    appearance: AppearanceSettings,
    appearanceStore: AppearanceStore
) {
    val scales = listOf(
        0.85f to stringResource(R.string.display_size_small),
        1.00f to stringResource(R.string.display_size_standard),
        1.15f to stringResource(R.string.display_size_large)
    )
    val themes = listOf(
        ThemeMode.SYSTEM to stringResource(R.string.appearance_system),
        ThemeMode.LIGHT to stringResource(R.string.appearance_light),
        ThemeMode.DARK to stringResource(R.string.appearance_dark)
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.FormatSize, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.section_display), style = MaterialTheme.typography.titleMedium)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                scales.forEach { (scale, label) ->
                    FilterChip(
                        modifier = Modifier.weight(1f),
                        selected = kotlin.math.abs(appearance.scale - scale) < 0.01f,
                        onClick = { appearanceStore.setScale(scale) },
                        label = {
                            Text(
                                text = label,
                                modifier = Modifier.fillMaxWidth(),
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp
                                ),
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.section_appearance), style = MaterialTheme.typography.titleMedium)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                themes.forEach { (mode, label) ->
                    FilterChip(
                        modifier = Modifier.weight(1f),
                        selected = appearance.themeMode == mode,
                        onClick = { appearanceStore.setThemeMode(mode) },
                        label = {
                            Text(
                                text = label,
                                modifier = Modifier.fillMaxWidth(),
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp
                                ),
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }
            ToggleRow(
                title = stringResource(R.string.appearance_dynamic),
                subtitle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    stringResource(R.string.appearance_dynamic_hint)
                } else {
                    stringResource(R.string.appearance_dynamic_unavailable)
                },
                checked = appearance.dynamicColor,
                enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
                onCheckedChange = appearanceStore::setDynamicColor
            )
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled
        )
    }
}

@Composable
fun proxyDescription(mode: ProxyMode, host: String, port: String): String = when (mode) {
    ProxyMode.NONE -> stringResource(R.string.proxy_none)
    ProxyMode.HTTP -> "HTTP · $host:$port"
    ProxyMode.SOCKS5 -> "SOCKS5 · $host:$port"
}
