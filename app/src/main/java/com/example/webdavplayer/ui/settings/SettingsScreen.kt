package com.example.webdavplayer.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.example.webdavplayer.domain.model.BufferProfile
import com.example.webdavplayer.domain.model.TrustedCert
import com.example.webdavplayer.ui.player.PlayerViewModel
import com.example.webdavplayer.ui.playlist.PlaylistViewModel

@Suppress("UNUSED_PARAMETER")
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    navController: NavHostController,
    playerVm: PlayerViewModel,
    playlistVm: PlaylistViewModel,
    viewModel: SettingsViewModel = hiltViewModel(),
    appearanceViewModel: com.example.webdavplayer.ui.theme.AppearanceViewModel = hiltViewModel(),
    onBack: () -> Unit = { navController.popBackStack() },
    onOpenDownloads: () -> Unit = { navController.navigate("downloads") { launchSingleTop = true } },
) {
    val preferences by viewModel.playbackPreferences.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val isSaving by viewModel.isSaving.collectAsStateWithLifecycle()
    val readFailed by viewModel.readFailed.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val certs by viewModel.certs.collectAsStateWithLifecycle()
    val downloadDir by viewModel.downloadDir.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var showDirectoryDialog by remember { mutableStateOf(false) }
    var certToRemove by remember { mutableStateOf<TrustedCert?>(null) }
    val controlsEnabled = !isLoading && !isSaving && !readFailed

    LaunchedEffect(errorMessage) {
        errorMessage?.let { message ->
            snackbar.showSnackbar(message)
            viewModel.clearError()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { scaffoldPadding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(scaffoldPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 840.dp).fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item(key = "intro") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("为每一次播放调好节奏", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "播放偏好、离线内容与连接信任，在这里管理。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                item(key = "appearance") {
                    AppearanceSettings(appearanceViewModel)
                }
                item(key = "engine") {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Column(Modifier.fillMaxWidth().padding(20.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(32.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("Media3", style = MaterialTheme.typography.titleLarge)
                                    Text("当前播放内核", style = MaterialTheme.typography.labelMedium)
                                }
                                Icon(Icons.Default.Check, contentDescription = "已启用")
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(
                                "由 AndroidX Media3 驱动。本版本提供 Media3 内核，格式支持取决于设备可用的解码器。",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
                item(key = "playback-status") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            when {
                                readFailed -> "播放设置读取失败，已暂停修改。"
                                isLoading -> "正在读取播放设置…"
                                isSaving -> "正在保存播放设置…"
                                else -> "播放设置自动保存；调整缓冲或解码选项会重建当前播放器。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (readFailed) {
                            TextButton(onClick = { viewModel.retryLoadPlaybackPreferences() }) {
                                Text("重试读取播放设置")
                            }
                        }
                        if (isLoading || isSaving) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                }
                item(key = "buffer") {
                    SettingsGroup(
                        title = "网络与缓冲",
                        subtitle = "按连接情况选择起播与缓冲的平衡。",
                        icon = Icons.Default.Tune,
                    ) {
                        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            BufferProfile.entries.forEach { profile ->
                                BufferOption(
                                    profile = profile,
                                    selected = preferences.bufferProfile == profile,
                                    enabled = controlsEnabled,
                                    onSelect = { viewModel.setBufferProfile(profile) },
                                )
                            }
                        }
                    }
                }
                item(key = "decoder") {
                    SettingsGroup(
                        title = "解码兼容性",
                        subtitle = "让设备尝试其他可用的解码方案。",
                        icon = Icons.Default.PlayArrow,
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .toggleable(
                                    value = preferences.decoderFallbackEnabled,
                                    enabled = controlsEnabled,
                                    role = Role.Switch,
                                    onValueChange = viewModel::setDecoderFallback,
                                )
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("解码器回退", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "硬件解码器初始化失败时尝试其他可用解码器，不保证软件解码。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = preferences.decoderFallbackEnabled,
                                onCheckedChange = null,
                                enabled = controlsEnabled,
                            )
                        }
                    }
                }
                item(key = "speed") {
                    SettingsGroup(
                        title = "默认播放速度",
                        subtitle = "当前偏好 ${speedLabel(preferences.defaultSpeed)}，新内容按此速度播放。",
                        icon = Icons.Default.Speed,
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f).forEach { speed ->
                                FilterChip(
                                    selected = preferences.defaultSpeed == speed,
                                    onClick = { viewModel.setDefaultSpeed(speed) },
                                    enabled = controlsEnabled,
                                    label = { Text(speedLabel(speed)) },
                                )
                            }
                        }
                    }
                }
                item(key = "downloads") {
                    SettingsGroup(
                        title = "下载与存储",
                        subtitle = "管理离线内容和默认保存位置。",
                        icon = Icons.Default.Download,
                    ) {
                        Surface(
                            onClick = onOpenDownloads,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(14.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null)
                                Column(Modifier.weight(1f)) {
                                    Text("下载管理", style = MaterialTheme.typography.titleSmall)
                                    Text("查看下载任务与离线文件", style = MaterialTheme.typography.bodySmall)
                                }
                                Icon(Icons.Default.ChevronRight, contentDescription = null)
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(top = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Default.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("默认下载目录", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    downloadDir ?: "应用私有缓存目录",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(onClick = { showDirectoryDialog = true }, enabled = controlsEnabled) {
                                Text("修改")
                            }
                        }
                    }
                }
                item(key = "certificates-header") {
                    SettingsGroup(
                        title = "连接与证书",
                        subtitle = "已手动信任的自签证书 · ${certs.size} 项",
                        icon = Icons.Default.Security,
                    ) {
                        Text(
                            if (certs.isEmpty()) "暂无已信任证书。连接需要信任的服务器时，可在确认后添加。"
                            else "仅保留你确认信任的证书。移除后，再次连接时需要重新确认。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(certs, key = { "certificate:${it.id}" }) { cert ->
                    CertificateCard(cert = cert, enabled = controlsEnabled, onRemove = { certToRemove = cert })
                }
            }
        }
    }

    if (showDirectoryDialog) {
        DownloadDirectoryDialog(
            currentDirectory = downloadDir,
            enabled = controlsEnabled,
            onDismiss = { showDirectoryDialog = false },
            onConfirm = { directory ->
                viewModel.setDownloadDir(directory)
                showDirectoryDialog = false
            },
        )
    }
    certToRemove?.let { cert ->
        AlertDialog(
            onDismissRequest = { certToRemove = null },
            icon = { Icon(Icons.Default.Security, contentDescription = null) },
            title = { Text("移除证书信任？") },
            text = { Text("移除后，连接此服务器需要重新确认其自签证书。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.removeCert(cert.id)
                        certToRemove = null
                    },
                    enabled = controlsEnabled,
                ) { Text("移除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { certToRemove = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun SettingsGroup(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            content()
        }
    }
}

@Composable
private fun BufferOption(profile: BufferProfile, selected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    val title = when (profile) {
        BufferProfile.QUICK_START -> "快速起播"
        BufferProfile.BALANCED -> "均衡体验"
        BufferProfile.RESILIENT -> "弱网优先"
    }
    val description = when (profile) {
        BufferProfile.QUICK_START -> "较少等待开始播放，适合稳定的局域网连接。"
        BufferProfile.BALANCED -> "兼顾起播速度与连续播放，适合日常观看。"
        BufferProfile.RESILIENT -> "预留更长缓冲，适合速度波动较大的连接。"
    }
    Surface(
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RadioButton(selected = selected, onClick = null, enabled = enabled)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(description, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun CertificateCard(cert: TrustedCert, enabled: Boolean, onRemove: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, top = 14.dp, bottom = 14.dp, end = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(cert.serverId, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("颁发者：${cert.issuer}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("SHA-256", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(cert.sha256Fingerprint, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
            IconButton(onClick = onRemove, enabled = enabled) {
                Icon(Icons.Default.Delete, contentDescription = "移除 ${cert.serverId} 的证书信任", tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun DownloadDirectoryDialog(
    currentDirectory: String?,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String?) -> Unit,
) {
    // 路径草稿仅存在于此对话框，不写入 SavedState 或其他持久化存储。
    var directory by remember { mutableStateOf(currentDirectory.orEmpty()) }
    val trimmed = directory.trim()
    val valid = trimmed.isEmpty() || (trimmed.startsWith('/') && trimmed.none { it == '\u0000' || it == '\n' || it == '\r' })
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Folder, contentDescription = null) },
        title = { Text("默认下载目录") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "输入应用可写入的绝对路径。留空使用应用私有缓存目录；系统可能清理其中的缓存文件。",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = directory,
                    onValueChange = { directory = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("目录绝对路径") },
                    placeholder = { Text("留空使用默认目录") },
                    singleLine = true,
                    enabled = enabled,
                    isError = !valid,
                    supportingText = { if (!valid) Text("请输入以 / 开头的有效绝对路径，或留空。") },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(trimmed.ifEmpty { null }) }, enabled = valid && enabled) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private fun speedLabel(speed: Float): String = "${if (speed % 1f == 0f) speed.toInt().toString() else speed.toString()}×"
