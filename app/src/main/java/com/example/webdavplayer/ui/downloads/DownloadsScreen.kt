@file:OptIn(ExperimentalFoundationApi::class)

package com.example.webdavplayer.ui.downloads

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
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.OfflinePin
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.webdavplayer.domain.common.FileFormatter
import com.example.webdavplayer.domain.model.CachedMedia
import com.example.webdavplayer.ui.common.EmptyView
import com.example.webdavplayer.ui.common.MediaCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    onBack: () -> Unit,
    viewModel: DownloadsViewModel = hiltViewModel(),
    onPlay: ((CachedMedia) -> Unit)? = null,
) {
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val totalSize = remember(downloads) { FileFormatter.formatSize(downloads.sumOf { it.size.coerceAtLeast(0L) }) }
    val error by viewModel.error.collectAsStateWithLifecycle()
    val recovering by viewModel.recovering.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var toDelete by remember { mutableStateOf<CachedMedia?>(null) }
    LaunchedEffect(error) {
        error?.let { snackbar.showSnackbar(it); viewModel.consumeError() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Column {
                    Text("离线媒体")
                    Text("已下载到本地的文件", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "返回") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        AnimatedContent(
            targetState = downloads.isEmpty(),
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                fadeIn(tween(200, easing = FastOutSlowInEasing)) togetherWith
                    fadeOut(tween(120, easing = FastOutSlowInEasing))
            },
            label = "downloadsContent",
        ) { isEmpty ->
            if (isEmpty) {
                EmptyView(
                    message = "还没有离线媒体\n在媒体库中打开文件菜单，选择「下载到本地」",
                    icon = Icons.Default.DownloadDone,
                    modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item(key = "download-summary") {
                        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                            Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.OfflinePin, null, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                Column {
                                    Text("${downloads.size} 个文件 · $totalSize", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                                    Text("删除仅移除离线副本，保留服务器原文件", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                                }
                            }
                        }
                    }
                    items(downloads, key = { it.id }) { item ->
                        DownloadRow(
                            item = item,
                            onPlay = if (item.localPath == null) null else onPlay?.let { play -> { play(item) } },
                            onDelete = { toDelete = item },
                            onRecover = if (item.localPath == null) ({ viewModel.redownload(item) }) else null,
                            recovering = item.id in recovering,
                            modifier = Modifier.animateItemPlacement(),
                        )
                    }
                }
            }
        }
    }

    toDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("移除离线副本？") },
            text = { Text("将移除「${item.name}」的本地下载，释放 ${FileFormatter.formatSize(item.size)}。服务器原文件不受影响。") },
            confirmButton = {
                TextButton(onClick = { viewModel.delete(item.id); toDelete = null }) { Text("移除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("保留") } },
        )
    }
}

@Composable
private fun DownloadRow(item: CachedMedia, onPlay: (() -> Unit)?, onDelete: () -> Unit, onRecover: (() -> Unit)?, recovering: Boolean, modifier: Modifier = Modifier) {
    val dateFormatter = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    MediaCard(onClick = onPlay, modifier = modifier) {
        Box(Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.DownloadDone, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${FileFormatter.formatSize(item.size)} · ${dateFormatter.format(Date(item.downloadedAt))}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (onRecover != null) Text("需重新下载以恢复离线播放，原文件已保留", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onPlay != null) IconButton(onClick = onPlay) { Icon(Icons.Default.PlayArrow, "播放${item.name}", tint = MaterialTheme.colorScheme.primary) }
        if (onRecover != null) TextButton(onClick = onRecover, enabled = !recovering) {
            Text(if (recovering) "下载中…" else "重新下载")
        }
        if (onRecover == null) IconButton(onClick = onDelete) { Icon(Icons.Default.DeleteOutline, "移除${item.name}的离线副本", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
