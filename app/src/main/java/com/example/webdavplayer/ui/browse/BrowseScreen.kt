@file:OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class, ExperimentalMaterialApi::class)

package com.example.webdavplayer.ui.browse

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import com.example.webdavplayer.data.remote.WebDavPath
import com.example.webdavplayer.domain.common.FileFormatter
import com.example.webdavplayer.domain.model.MediaType
import com.example.webdavplayer.domain.model.RemoteFile
import com.example.webdavplayer.ui.common.EmptyView
import com.example.webdavplayer.ui.common.LoadingView
import com.example.webdavplayer.ui.common.MediaCard
import com.example.webdavplayer.ui.common.MediaTopBar
import com.example.webdavplayer.ui.player.PlayerViewModel
import com.example.webdavplayer.ui.playlist.PlaylistViewModel
import com.example.webdavplayer.ui.theme.Spacing
import kotlinx.coroutines.launch
import okio.source

/** Which of the three mutually exclusive browse bodies is showing, used to cross-fade between them. */
private enum class BrowseContentState { Loading, Error, Content }

@Composable
fun BrowseScreen(
    navController: NavHostController,
    playerVm: PlayerViewModel,
    playlistVm: PlaylistViewModel,
    backStackEntry: NavBackStackEntry,
    viewModel: BrowseViewModel = hiltViewModel(),
    onOpenTab: (String) -> Unit = { navController.navigate(it) },
) {
    val path by viewModel.path.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val videosAdded by viewModel.videosAdded.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val lastRefreshedAt by viewModel.lastRefreshedAt.collectAsStateWithLifecycle()
    val lazyItems = viewModel.directoryFlow.collectAsLazyPagingItems()
    val resolver = LocalContext.current.contentResolver
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var fileAction by remember(path) { mutableStateOf<RemoteFile?>(null) }
    var action by remember(path) { mutableStateOf<String?>(null) }
    var actionText by remember(path) { mutableStateOf("") }
    var searchQuery by remember(path) { mutableStateOf("") }
    var sortMode by remember { mutableStateOf(SortMode.NAME) }
    var sortAscending by remember { mutableStateOf(true) }

    // Navigation already decodes URI arguments. Decoding again corrupts literal '+' / '%'.
    val initialPath = backStackEntry.arguments?.getString("path") ?: "/"
    LaunchedEffect(viewModel.serverId, initialPath) { viewModel.loadDirectory(initialPath) }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); viewModel.consumeMessage() }
    }
    // Errors are shown inline (see the error card below) so a failing refresh does not
    // re-toast on every retry. Snackbar stays reserved for one-shot operation results.
    LaunchedEffect(videosAdded) {
        videosAdded?.let {
            snackbar.showSnackbar(if (it > 0) "已将 $it 个视频加入播放列表" else "该目录未找到视频文件")
            viewModel.consumeVideosAdded()
        }
    }

    val uploadLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                var name: String? = null
                var size: Long? = null
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIndex >= 0 && !cursor.isNull(nameIndex)) name = cursor.getString(nameIndex)
                        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex).takeIf { it >= 0L }
                    }
                }
                val fileName = name?.takeIf { it.isNotBlank() } ?: "upload-${System.currentTimeMillis()}.bin"
                require(fileName != "." && fileName != ".." && '/' !in fileName && '\\' !in fileName) { "文件名称不合法" }
                val input = resolver.openInputStream(uri) ?: throw IllegalStateException("无法读取所选文件")
                // BrowseViewModel owns the source after this handoff.
                viewModel.upload(path, fileName, input.source(), size)
            } catch (e: Exception) {
                scope.launch { snackbar.showSnackbar("无法上传：${e.message ?: "无法读取所选文件"}") }
            }
        }
    }

    fun openDirectory(target: String) {
        navController.navigate("browse/${viewModel.serverId}?path=${Uri.encode(target)}")
    }
    fun openFile(file: RemoteFile) {
        if (file.isDirectory) openDirectory(viewModel.fullPath(file.name))
        else if (file.mediaType != MediaType.OTHER) {
            val item = com.example.webdavplayer.domain.model.PlaylistItem(
                id = "${file.serverId}:${viewModel.fullPath(file.name)}",
                serverId = file.serverId,
                path = viewModel.fullPath(file.name),
                name = file.name,
                mediaType = file.mediaType,
                durationMs = 0L,
                addedAt = System.currentTimeMillis(),
            )
            playerVm.playFromDownloads(item) { navController.navigate("player") }
        } else fileAction = file
    }

    // Read the loaded snapshot without touching every Paging index, which would eagerly
    // trigger every append. Search/sort explicitly operate on loaded items only.
    val loadedFiles = lazyItems.itemSnapshotList.items
    val files = remember(loadedFiles, searchQuery, sortMode, sortAscending) {
        loadedFiles.filter { it.name.contains(searchQuery, ignoreCase = true) }
            .sortedBy(sortMode, sortAscending)
    }
    val canLoadMore = !lazyItems.loadState.append.endOfPaginationReached
    val refreshing = isLoading || lazyItems.loadState.refresh is LoadState.Loading
    val pullState = rememberPullRefreshState(refreshing, onRefresh = { viewModel.refreshCurrentDir() })

    Scaffold(
        topBar = {
            MediaTopBar {
                IconButton(onClick = {
                    if (path == "/") {
                        if (!navController.popBackStack("servers", false)) navController.navigate("servers") { launchSingleTop = true }
                    } else {
                        val parent = WebDavPath.parentOf(path)
                        val previous = navController.previousBackStackEntry
                        val previousPath = previous?.arguments?.getString("path") ?: "/"
                        if (previous?.arguments?.getString("serverId") == viewModel.serverId && WebDavPath.normalize(previousPath) == parent) {
                            navController.popBackStack()
                        } else {
                            navController.navigate("browse/${viewModel.serverId}?path=${Uri.encode(parent)}") {
                                popUpTo(backStackEntry.destination.id) { inclusive = true }
                                launchSingleTop = true
                            }
                        }
                    }
                }) { Icon(Icons.Default.ArrowBack, "返回上级") }
                Column(Modifier.weight(1f)) {
                    Text(if (path == "/") "媒体库" else WebDavPath.nameOf(path), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (path == "/") "全部文件" else path, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { viewModel.refreshCurrentDir() }, enabled = !refreshing) { Icon(Icons.Default.Refresh, "刷新目录") }
                IconButton(onClick = { onOpenTab("playlist") }) { Icon(Icons.Default.QueueMusic, "播放列表") }
                IconButton(onClick = { onOpenTab("settings") }) { Icon(Icons.Default.Settings, "设置") }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { uploadLauncher.launch("*/*") }, icon = { Icon(Icons.Default.Upload, null) }, text = { Text("上传文件") })
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (!isOnline) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md, vertical = Spacing.xs)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.WifiOff, null, Modifier.size(18.dp))
                        Text("当前离线 · 正在显示已缓存的目录", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            // Persistent inline error card: a refresh failure stays visible instead of
            // flashing a snackbar on every attempt, and it never auto-dismisses.
            // lastError keeps the text on screen while the exit animation plays, since
            // `error` is already null by then.
            var lastError by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(error) { if (error != null) lastError = error }
            AnimatedVisibility(
                visible = error != null,
                enter = fadeIn(tween(200, easing = FastOutSlowInEasing)) +
                    expandVertically(tween(220, easing = FastOutSlowInEasing)),
                exit = fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                    shrinkVertically(tween(180, easing = FastOutSlowInEasing)),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md, vertical = Spacing.xs),
                ) {
                    Row(
                        Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Default.ErrorOutline, null, Modifier.size(20.dp))
                        Text(
                            text = lastError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(onClick = { viewModel.refreshCurrentDir() }) { Text("重试") }
                        IconButton(onClick = { viewModel.consumeError() }) {
                            Icon(Icons.Default.Close, "关闭错误提示", Modifier.size(18.dp))
                        }
                    }
                }
            }
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("搜索已加载文件") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (searchQuery.isNotEmpty()) IconButton(onClick = { searchQuery = "" }) { Icon(Icons.Default.Close, "清除搜索") } },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md, vertical = Spacing.sm),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Spacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SortMode.values().forEach { mode ->
                    FilterChip(selected = sortMode == mode, onClick = { sortMode = mode }, label = { Text(mode.label) })
                }
                IconButton(onClick = { sortAscending = !sortAscending }) {
                    Icon(if (sortAscending) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward, if (sortAscending) "当前升序，切换降序" else "当前降序，切换升序")
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.xs), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("已加载 ${loadedFiles.size} 项" + if (searchQuery.isNotBlank()) " · 匹配 ${files.size} 项" else "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if (lastRefreshedAt != null) "支持下拉刷新" else "从服务器同步目录", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box(Modifier.fillMaxSize().pullRefresh(pullState)) {
                // Cross-fade between the three content states instead of swapping instantly.
                val contentState = when {
                    refreshing && loadedFiles.isEmpty() -> BrowseContentState.Loading
                    lazyItems.loadState.refresh is LoadState.Error && loadedFiles.isEmpty() -> BrowseContentState.Error
                    else -> BrowseContentState.Content
                }
                AnimatedContent(
                    targetState = contentState,
                    transitionSpec = {
                        fadeIn(tween(200, easing = FastOutSlowInEasing)) togetherWith
                            fadeOut(tween(120, easing = FastOutSlowInEasing))
                    },
                    label = "browseContent",
                ) { state ->
                    when (state) {
                        BrowseContentState.Loading -> LoadingView()
                        BrowseContentState.Error -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Text("目录暂时无法加载", style = MaterialTheme.typography.titleMedium)
                            TextButton(onClick = { lazyItems.retry(); viewModel.refreshCurrentDir() }) { Text("重新加载") }
                        }
                        BrowseContentState.Content -> LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = Spacing.md, end = Spacing.md, top = Spacing.sm, bottom = 100.dp),
                            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                        ) {
                            if (files.isEmpty()) item {
                                EmptyView(if (searchQuery.isNotBlank()) "已加载文件中没有匹配项" else "目录还是空的，上传文件后即可在此浏览", modifier = Modifier.fillMaxWidth().height(220.dp))
                            }
                            items(files, key = { it.id }) { file ->
                                FileRow(file, onClick = { openFile(file) }, onActions = { fileAction = file }, modifier = Modifier.animateItemPlacement())
                            }
                            if (lazyItems.loadState.append is LoadState.Loading) item { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) } }
                            else if (lazyItems.loadState.append is LoadState.Error) item {
                                TextButton(onClick = { lazyItems.retry() }, modifier = Modifier.fillMaxWidth()) { Text("加载更多失败，点击重试") }
                            }
                            else if (canLoadMore && loadedFiles.isNotEmpty()) item {
                                TextButton(onClick = { lazyItems[lazyItems.itemCount - 1] }, modifier = Modifier.fillMaxWidth()) { Text("载入更多文件") }
                            }
                        }
                    }
                }
                PullRefreshIndicator(refreshing, pullState, Modifier.align(Alignment.TopCenter))
            }
        }
    }

    fileAction?.let { file ->
        fun dismiss() { fileAction = null; action = null; actionText = "" }
        when (action) {
            "rename", "move" -> {
                val rename = action == "rename"
                val valid = if (rename) actionText.isNotBlank() && actionText != "." && actionText != ".." && '/' !in actionText && '\\' !in actionText else actionText.startsWith("/")
                AlertDialog(
                    onDismissRequest = { dismiss() },
                    title = { Text(if (rename) "重命名" else "移动文件") },
                    text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(file.name, style = MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(value = actionText, onValueChange = { actionText = it }, label = { Text(if (rename) "新名称" else "目标目录路径") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    } },
                    confirmButton = { TextButton(enabled = valid, onClick = {
                        if (rename) viewModel.rename(viewModel.fullPath(file.name), actionText) else viewModel.move(viewModel.fullPath(file.name), actionText)
                        dismiss()
                    }) { Text("确认") } },
                    dismissButton = { TextButton(onClick = { dismiss() }) { Text("取消") } },
                )
            }
            "delete" -> AlertDialog(
                onDismissRequest = { dismiss() },
                title = { Text(if (file.isDirectory) "删除目录？" else "删除文件？") },
                text = { Text("将从服务器删除「${file.name}」${if (file.isDirectory) "及其内容" else ""}，此操作无法撤销。") },
                confirmButton = { TextButton(onClick = { viewModel.delete(viewModel.fullPath(file.name)); dismiss() }) { Text("删除", color = MaterialTheme.colorScheme.error) } },
                dismissButton = { TextButton(onClick = { dismiss() }) { Text("取消") } },
            )
            else -> AlertDialog(
                onDismissRequest = { dismiss() },
                title = { Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                text = {
                    Column {
                        if (file.isDirectory) TextButton(onClick = { viewModel.onDirLongClick(file); dismiss() }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.PlaylistAdd, null); Spacer(Modifier.width(8.dp)); Text("将目录视频加入队列") }
                        else TextButton(onClick = { viewModel.downloadFile(viewModel.fullPath(file.name)); dismiss() }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Download, null); Spacer(Modifier.width(8.dp)); Text("下载到本地") }
                        TextButton(onClick = { actionText = file.name; action = "rename" }, modifier = Modifier.fillMaxWidth()) { Text("重命名") }
                        TextButton(onClick = { actionText = path; action = "move" }, modifier = Modifier.fillMaxWidth()) { Text("移动") }
                        TextButton(onClick = { action = "delete" }, modifier = Modifier.fillMaxWidth()) { Text("从服务器删除", color = MaterialTheme.colorScheme.error) }
                    }
                },
                confirmButton = { TextButton(onClick = { dismiss() }) { Text("关闭") } },
            )
        }
    }
}

enum class SortMode(val label: String) { NAME("名称"), SIZE("大小"), MODIFIED("修改时间") }

private fun List<RemoteFile>.sortedBy(mode: SortMode, ascending: Boolean): List<RemoteFile> {
    val byDirectory = compareByDescending<RemoteFile> { it.isDirectory }
    return sortedWith(when (mode) {
        SortMode.NAME -> if (ascending) byDirectory.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name } else byDirectory.thenByDescending(String.CASE_INSENSITIVE_ORDER) { it.name }
        SortMode.SIZE -> if (ascending) byDirectory.thenBy { it.size } else byDirectory.thenByDescending { it.size }
        SortMode.MODIFIED -> if (ascending) byDirectory.thenBy { it.lastModified } else byDirectory.thenByDescending { it.lastModified }
    })
}

@Composable
private fun FileRow(file: RemoteFile, onClick: () -> Unit, onActions: () -> Unit, modifier: Modifier = Modifier) {
    MediaCard(onClick = onClick, onLongClick = onActions, modifier = modifier) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(if (file.isDirectory) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Icon(when {
                file.isDirectory -> Icons.Default.Folder
                file.mediaType == MediaType.VIDEO -> Icons.Default.Movie
                file.mediaType == MediaType.AUDIO -> Icons.Default.MusicNote
                file.mediaType == MediaType.IMAGE -> Icons.Default.Image
                else -> Icons.Default.InsertDriveFile
            }, null, tint = if (file.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(file.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (file.isDirectory) "文件夹 · 长按可加入视频队列" else "${FileFormatter.mediaTypeLabel(file.mediaType)} · ${FileFormatter.formatSize(file.size)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onActions) { Icon(Icons.Default.MoreVert, "${file.name}的操作") }
    }
}
