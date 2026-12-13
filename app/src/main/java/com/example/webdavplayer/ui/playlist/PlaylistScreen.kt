@file:OptIn(ExperimentalFoundationApi::class)

package com.example.webdavplayer.ui.playlist

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.example.webdavplayer.domain.model.MediaType
import com.example.webdavplayer.domain.model.PlayMode
import com.example.webdavplayer.domain.model.PlaybackState
import com.example.webdavplayer.domain.model.PlaylistItem
import com.example.webdavplayer.ui.common.MediaCard
import com.example.webdavplayer.ui.common.modeLabel
import com.example.webdavplayer.ui.player.PlayerViewModel
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistScreen(
    navController: NavHostController,
    playerVm: PlayerViewModel,
    playlistVm: PlaylistViewModel,
    onBack: () -> Unit = { navController.popBackStack() },
    onOpenLibrary: () -> Unit = { navController.navigate("servers") { launchSingleTop = true } },
) {
    val items by playlistVm.items.collectAsStateWithLifecycle()
    val mode by playlistVm.mode.collectAsStateWithLifecycle()
    val error by playlistVm.error.collectAsStateWithLifecycle()
    val readFailed by playlistVm.readFailed.collectAsStateWithLifecycle()
    val snackbarHost = remember { SnackbarHostState() }
    LaunchedEffect(error, readFailed) {
        if (!readFailed) error?.let {
            snackbarHost.showSnackbar(it)
            playlistVm.clearError()
        }
    }
    val currentItemId by playerVm.currentItemId.collectAsStateWithLifecycle()
    val playerState by playerVm.state.collectAsStateWithLifecycle()
    val latestItems by rememberUpdatedState(items)
    val listState = rememberLazyListState()
    var clearTarget by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var draggedId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(0f) }
    var dragStartCenter by remember { mutableStateOf(0f) }

    fun finishDrag(commit: Boolean) {
        val id = draggedId
        if (commit && id != null) {
            val from = latestItems.indexOfFirst { it.id == id }
            val targetKey = listState.layoutInfo.visibleItemsInfo.minByOrNull {
                abs(it.offset + it.size / 2f - (dragStartCenter + dragOffset))
            }?.key
            val to = latestItems.indexOfFirst { it.id == targetKey }
            if (from >= 0 && to >= 0 && from != to) playlistVm.reorder(from, to)
        }
        draggedId = null
        dragOffset = 0f
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbarHost) }, topBar = {
        TopAppBar(
            title = { Column {
                Text("播放队列")
                Text("${items.size} 个媒体 · ${modeLabel(mode)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "返回") } },
            actions = { IconButton(onClick = { items.firstOrNull()?.serverId?.let { clearTarget = it to items.size } }, enabled = items.isNotEmpty() && !readFailed) { Icon(Icons.Default.ClearAll, "清空队列") } },
        )
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (readFailed) {
                Surface(color = MaterialTheme.colorScheme.errorContainer) {
                    Text(error ?: "读取播放队列失败，请重新启动应用后重试。", Modifier.fillMaxWidth().padding(16.dp))
                }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PlayMode.values().forEach { candidate ->
                    FilterChip(selected = mode == candidate, enabled = !readFailed, onClick = { playlistVm.setMode(candidate) }, label = { Text(modeLabel(candidate)) })
                }
            }
            AnimatedContent(
                targetState = items.isEmpty(),
                modifier = Modifier.fillMaxWidth().weight(1f),
                transitionSpec = {
                    fadeIn(tween(200, easing = FastOutSlowInEasing)) togetherWith
                        fadeOut(tween(120, easing = FastOutSlowInEasing))
                },
                label = "playlistContent",
            ) { isEmpty ->
                if (readFailed && isEmpty) {
                    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text("播放队列暂不可用", style = MaterialTheme.typography.titleLarge)
                    }
                } else if (isEmpty) {
                    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(Icons.Default.QueueMusic, null, modifier = Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(20.dp))
                        Text("下一部精彩，等你加入", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(8.dp))
                        Text("在媒体库中播放文件，或打开目录菜单，将其中的视频加入队列。", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(24.dp))
                        Button(onClick = onOpenLibrary) { Text("前往媒体库") }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("接下来播放", style = MaterialTheme.typography.titleSmall)
                            Text("拖动手柄调整顺序", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                                val isCurrent = item.id == currentItemId
                                val isDragging = draggedId == item.id
                                PlaylistRow(
                                    item = item,
                                    position = index + 1,
                                    isCurrent = isCurrent,
                                    isPlaying = isCurrent && playerState == PlaybackState.PLAYING,
                                    canMoveUp = index > 0,
                                    canMoveDown = index < items.lastIndex,
                                    onMove = { offset ->
                                        val from = latestItems.indexOfFirst { it.id == item.id }
                                        val to = from + offset
                                        if (from >= 0 && to in latestItems.indices) playlistVm.reorder(from, to)
                                    },
                                    modifier = Modifier.fillMaxWidth().zIndex(if (isDragging) 1f else 0f).graphicsLayer {
                                        translationY = if (isDragging) dragOffset else 0f
                                        alpha = if (isDragging) 0.9f else 1f
                                    }.animateItemPlacement(),
                                    onClick = { playerVm.playItem(item); navController.navigate("player") },
                                    onRemove = { playlistVm.removeItem(item.id) },
                                    // Use stable identity and the latest list at both gesture boundaries.
                                    // A pointerInput(Unit) closure would keep the original row index after reorder.
                                    dragModifier = Modifier.pointerInput(item.id) {
                                        detectVerticalDragGestures(
                                            onDragStart = {
                                                draggedId = item.id
                                                dragOffset = 0f
                                                val visible = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == item.id }
                                                dragStartCenter = visible?.let { it.offset + it.size / 2f } ?: 0f
                                            },
                                            onDragEnd = { finishDrag(true) },
                                            onDragCancel = { finishDrag(false) },
                                            onVerticalDrag = { change, amount -> change.consume(); dragOffset += amount },
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    clearTarget?.let { (serverId, count) -> AlertDialog(
        onDismissRequest = { clearTarget = null },
        title = { Text("清空播放队列？") },
        text = { Text("将从此服务器的队列移除全部 $count 个项目，媒体文件不会被删除。") },
        confirmButton = { TextButton(onClick = { playlistVm.clear(serverId); clearTarget = null }) { Text("清空", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { clearTarget = null }) { Text("保留") } },
    ) }
}

@Composable
private fun PlaylistRow(
    item: PlaylistItem,
    position: Int,
    isCurrent: Boolean,
    isPlaying: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMove: (Int) -> Unit,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    dragModifier: Modifier = Modifier,
) {
    var menuExpanded by remember(item.id) { mutableStateOf(false) }
    MediaCard(selected = isCurrent, onClick = onClick, modifier = modifier) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(13.dp)).background(if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            if (isPlaying) Icon(Icons.Default.Equalizer, "正在播放", tint = MaterialTheme.colorScheme.primary)
            else Text(position.toString().padStart(2, '0'), style = MaterialTheme.typography.labelLarge, color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text((if (isCurrent) "当前项目 · " else "") + when (item.mediaType) { MediaType.VIDEO -> "视频"; MediaType.AUDIO -> "音频"; MediaType.IMAGE -> "图片"; MediaType.OTHER -> "文件" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(Modifier.size(40.dp).then(dragModifier), contentAlignment = Alignment.Center) { Icon(Icons.Default.DragHandle, "拖动${item.name}调整顺序", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        Box {
            IconButton(onClick = { menuExpanded = true }) { Icon(Icons.Default.MoreVert, "${item.name}的队列操作") }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                DropdownMenuItem(text = { Text("上移") }, leadingIcon = { Icon(Icons.Default.ArrowUpward, null) }, enabled = canMoveUp, onClick = { menuExpanded = false; onMove(-1) })
                DropdownMenuItem(text = { Text("下移") }, leadingIcon = { Icon(Icons.Default.ArrowDownward, null) }, enabled = canMoveDown, onClick = { menuExpanded = false; onMove(1) })
                DropdownMenuItem(text = { Text("从队列移除") }, leadingIcon = { Icon(Icons.Default.DeleteOutline, null) }, onClick = { menuExpanded = false; onRemove() })
            }
        }
    }
}
