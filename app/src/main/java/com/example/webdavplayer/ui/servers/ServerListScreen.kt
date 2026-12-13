@file:OptIn(ExperimentalFoundationApi::class)

package com.example.webdavplayer.ui.servers

import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.example.webdavplayer.domain.model.ServerConfig
import com.example.webdavplayer.ui.common.MediaCard
import com.example.webdavplayer.ui.common.MediaTopBar
import com.example.webdavplayer.ui.player.PlayerViewModel
import com.example.webdavplayer.ui.playlist.PlaylistViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerListScreen(
    navController: NavHostController,
    playerVm: PlayerViewModel,
    playlistVm: PlaylistViewModel,
    viewModel: ServerListViewModel = hiltViewModel(),
    onOpenTab: (String) -> Unit = { navController.navigate(it) },
) {
    val servers by viewModel.servers.collectAsStateWithLifecycle()
    val currentId by viewModel.currentServerId.collectAsStateWithLifecycle()
    val loadError by viewModel.error.collectAsStateWithLifecycle()
    var toDelete by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            MediaTopBar {
                Text("媒体空间", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).padding(start = 8.dp))
                IconButton(onClick = { onOpenTab("downloads") }) { Icon(Icons.Default.OfflinePin, "离线媒体") }
                IconButton(onClick = { onOpenTab("settings") }) { Icon(Icons.Default.Settings, "设置") }
                IconButton(onClick = { navController.navigate("log") }) { Icon(Icons.Default.Info, "诊断日志") }
            }
        },
        floatingActionButton = {
            if (servers.isNotEmpty()) ExtendedFloatingActionButton(
                onClick = { navController.navigate("server_config") },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text("添加媒体源") },
            )
        },
    ) { padding ->
        // Cross-fade between the empty state and the list so adding the first server
        // does not pop the whole screen.
        Column(Modifier.fillMaxSize().padding(padding)) {
            loadError?.let { message ->
                Surface(color = MaterialTheme.colorScheme.errorContainer) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(message, Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer)
                        TextButton(onClick = { viewModel.retryLoad() }) { Text("重试") }
                    }
                }
            }
        AnimatedContent(
            targetState = servers.isEmpty(),
            modifier = Modifier.weight(1f),
            transitionSpec = {
                fadeIn(tween(220, easing = FastOutSlowInEasing)) togetherWith
                    fadeOut(tween(140, easing = FastOutSlowInEasing))
            },
            label = "serverListContent",
        ) { isEmpty ->
            if (isEmpty) {
                Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Box(Modifier.size(88.dp).clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.CloudQueue, null, Modifier.size(42.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                    Spacer(Modifier.height(24.dp))
                    Text(if (loadError == null) "连接你的媒体库" else "暂时无法读取媒体源", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(8.dp))
                    Text("添加 WebDAV 媒体源，在这里浏览和播放云端视频、音乐与图片。", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(24.dp))
                    Button(onClick = { navController.navigate("server_config") }, enabled = loadError == null) {
                        Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("添加第一个媒体源")
                    }
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 112.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "library-intro") {
                        Column(Modifier.padding(horizontal = 4.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("你的云端媒体库", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                            Text("${servers.size} 个媒体来源 · 轻触即可浏览", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    items(servers, key = { it.id }) { server ->
                        ServerRow(
                            server = server,
                            isCurrent = server.id == currentId,
                            onOpen = { viewModel.selectServer(server.id) { navController.navigate("browse/${server.id}") } },
                            onEdit = { navController.navigate("server_config?serverId=${server.id}") },
                            onDelete = { toDelete = server.id },
                            modifier = Modifier.animateItemPlacement(),
                        )
                    }
                }
            }
        }
        }
    }

    toDelete?.let { id ->
        val name = servers.firstOrNull { it.id == id }?.name?.ifBlank { "此媒体源" } ?: "此媒体源"
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("移除媒体源？") },
            text = { Text("将移除「$name」的服务器配置。服务器中的原始文件不受影响。") },
            confirmButton = { TextButton(onClick = { viewModel.removeServer(id); toDelete = null }) { Text("移除", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("保留") } },
        )
    }
}

@Composable
private fun ServerRow(server: ServerConfig, isCurrent: Boolean, onOpen: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, modifier: Modifier = Modifier) {
    var menuExpanded by remember(server.id) { mutableStateOf(false) }
    val uri = remember(server.baseUrl) { Uri.parse(server.baseUrl) }
    // Show a useful endpoint without exposing URL credentials or query parameters.
    val address = remember(server.baseUrl) {
        uri.host?.let { host -> host + if (uri.port > 0) ":${uri.port}" else "" } ?: "WebDAV 媒体源"
    }
    val secure = uri.scheme.equals("https", ignoreCase = true)
    MediaCard(selected = isCurrent, onClick = onOpen, onLongClick = { menuExpanded = true }, modifier = modifier) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Storage, null, tint = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.weight(1f).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(server.name.ifBlank { address }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (secure) "HTTPS" else "HTTP", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (isCurrent) Text("上次使用", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
        Box {
            IconButton(onClick = { menuExpanded = true }) { Icon(Icons.Default.MoreVert, "${server.name}的操作") }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                DropdownMenuItem(text = { Text("编辑配置") }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = { menuExpanded = false; onEdit() })
                DropdownMenuItem(text = { Text("移除媒体源", color = MaterialTheme.colorScheme.error) }, leadingIcon = { Icon(Icons.Default.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) }, onClick = { menuExpanded = false; onDelete() })
            }
        }
    }
}
