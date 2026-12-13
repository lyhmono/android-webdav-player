package com.example.webdavplayer.ui.player

import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.text.CueGroup
import androidx.media3.ui.SubtitleView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_SURFACE_VIEW
import androidx.navigation.NavHostController
import com.example.webdavplayer.domain.model.MediaType
import com.example.webdavplayer.domain.model.PlayMode
import com.example.webdavplayer.domain.model.PlaybackState
import com.example.webdavplayer.ui.common.findActivity
import com.example.webdavplayer.ui.common.modeLabel
import com.example.webdavplayer.ui.common.stateLabel
import com.example.webdavplayer.ui.playlist.PlaylistViewModel
import kotlinx.coroutines.delay

private val PlayerBackground = Color(0xFF090E18)
private val PlayerPanel = Color(0xFF141E2D)
private val PlayerAccent = Color(0xFF91D6CA)

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlayerScreen(
    navController: NavHostController,
    playerVm: PlayerViewModel,
    playlistVm: PlaylistViewModel,
) {
    val title by playerVm.title.collectAsStateWithLifecycle()
    val state by playerVm.state.collectAsStateWithLifecycle()
    val playRequested by playerVm.playRequested.collectAsStateWithLifecycle()
    val items by playerVm.items.collectAsStateWithLifecycle()
    val mode by playerVm.mode.collectAsStateWithLifecycle()
    val mediaType by playerVm.currentMediaType.collectAsStateWithLifecycle()
    val currentItemId by playerVm.currentItemId.collectAsStateWithLifecycle()
    val isOnline by playerVm.isOnline.collectAsStateWithLifecycle()
    val speed by playerVm.speed.collectAsStateWithLifecycle()
    val player by playerVm.player.collectAsStateWithLifecycle()
    val videoAspect by playerVm.videoAspect.collectAsStateWithLifecycle()
    val imageBitmap by playerVm.imageBitmap.collectAsStateWithLifecycle()
    val isVideo = mediaType == MediaType.VIDEO
    val isImage = mediaType == MediaType.IMAGE
    val isPlaying = state == PlaybackState.PLAYING
    val hasItem = currentItemId != null

    var fullScreenRequested by rememberSaveable(currentItemId) { mutableStateOf(false) }
    val fullscreen = fullScreenRequested && isVideo
    var controlsVisible by rememberSaveable { mutableStateOf(true) }
    var interactionToken by remember { mutableIntStateOf(0) }
    var menuExpanded by remember { mutableStateOf(false) }
    var modeMenuExpanded by remember { mutableStateOf(false) }
    var subtitlesVisible by remember { mutableStateOf(false) }
    var scrubbing by remember { mutableStateOf(false) }
    var speedMenuExpanded by remember { mutableStateOf(false) }
    val showControls = controlsVisible || !isPlaying || !isVideo
    val snackbar = remember { SnackbarHostState() }

    fun interact() { interactionToken++; controlsVisible = true }
    fun back() { if (fullscreen) fullScreenRequested = false else navController.popBackStack() }
    fun retry() { items.firstOrNull { it.id == currentItemId }?.let(playerVm::playItem) }

    BackHandler(enabled = fullscreen) { fullScreenRequested = false }
    val activity = LocalContext.current.findActivity()
    DisposableEffect(activity, fullscreen, videoAspect) {
        activity?.requestedOrientation = when {
            !fullscreen -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            videoAspect in 0.001f..0.999f -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    ImmersiveModeEffect(enabled = fullscreen)
    // Playback belongs to the activity ViewModel. Leaving this destination must not pause audio.
    LaunchedEffect(currentItemId) {
        controlsVisible = true
    }
    LaunchedEffect(items, currentItemId) {
        if (items.isNotEmpty() && currentItemId == null) playerVm.playItem(items.first())
    }
    LaunchedEffect(showControls, interactionToken, isPlaying, isVideo, menuExpanded, modeMenuExpanded, subtitlesVisible, scrubbing, speedMenuExpanded) {
        if (showControls && isPlaying && isVideo && !menuExpanded && !modeMenuExpanded &&
            !subtitlesVisible && !scrubbing && !speedMenuExpanded) {
            delay(4000)
            controlsVisible = false
        }
    }
    var previousOnline by remember { mutableStateOf(isOnline) }
    LaunchedEffect(isOnline) {
        if (isOnline != previousOnline) {
            previousOnline = isOnline
            snackbar.showSnackbar(if (isOnline) "网络已恢复" else "网络已断开，可继续播放本地媒体")
        }
    }

    Box(Modifier.fillMaxSize().background(PlayerBackground)) {
        Column(Modifier.fillMaxSize()) {
            Box(
                Modifier.fillMaxWidth().weight(if (fullscreen) 1f else .48f).clipToBounds()
                    .background(Color.Black),
            ) {
                when {
                    isVideo && player != null -> {
                        // Fit within both available axes, including tall videos on landscape screens.
                        BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
                            val ratio = videoAspect.takeIf { it.isFinite() && it > 0f } ?: (16f / 9f)
                            val availableRatio = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else ratio
                            val fitted = if (ratio >= availableRatio)
                                Modifier.fillMaxWidth().aspectRatio(ratio)
                            else Modifier.fillMaxHeight().aspectRatio(ratio, matchHeightConstraintsFirst = true)
                            Box(fitted) {
                                PlayerSurface(player = player, surfaceType = SURFACE_TYPE_SURFACE_VIEW, modifier = Modifier.fillMaxSize())
                                SubtitleLayer(player = player!!, modifier = Modifier.fillMaxSize())
                            }
                        }
                        VideoGestureLayer(
                            modifier = Modifier.fillMaxSize(), isVideo = true,
                            gesturesEnabled = !showControls,
                            currentPosition = { playerVm.position.value },
                            onSeekTo = { target ->
                                val duration = playerVm.duration.value
                                if (duration > 0) playerVm.seekTo(target.coerceIn(0L, duration))
                            },
                            onToggleControls = { controlsVisible = !showControls; interactionToken++ },
                        )
                    }
                    isImage && imageBitmap != null -> Image(
                        bitmap = imageBitmap!!.asImageBitmap(), contentDescription = title,
                        modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                    )
                    hasItem && !isVideo && !isImage -> {
                        Box(
                            Modifier.fillMaxSize().background(
                                Brush.radialGradient(listOf(Color(0xFF234641), Color(0xFF101C2C), PlayerBackground)),
                            ), contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Default.GraphicEq, null, Modifier.size(150.dp), tint = PlayerAccent.copy(alpha = .2f))
                        }
                    }
                }

                // Fade + a short rise instead of a hard cut. The 4s auto-hide timer above is
                // untouched: it still owns `controlsVisible`, this only animates the result.
                // 必须写全限定名：这里在 BoxScope 里，隐式接收者会优先命中 ColumnScope 的同名
                // 扩展函数，而它要求 ColumnScope 接收者，直接调用会编译失败。
                androidx.compose.animation.AnimatedVisibility(
                    visible = showControls,
                    modifier = Modifier.fillMaxSize(),
                    enter = fadeIn(tween(200, easing = FastOutSlowInEasing)) +
                        slideInVertically(tween(220, easing = FastOutSlowInEasing)) { -it / 16 },
                    exit = fadeOut(tween(150, easing = FastOutSlowInEasing)) +
                        slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { -it / 16 },
                ) {
                    key(currentItemId) {
                        PlayerControls(
                            title = title, isPlaying = if (state == PlaybackState.PREPARING) playRequested else isPlaying,
                            positionState = playerVm.position.collectAsStateWithLifecycle(),
                            durationState = playerVm.duration.collectAsStateWithLifecycle(),
                            currentSpeed = speed,
                            onBack = { back() }, onTogglePlay = { playerVm.togglePlay() },
                            onSeekRequested = playerVm::seekTo,
                            onPrev = playerVm::previous, onNext = playerVm::next,
                            onMore = { menuExpanded = true }, onSpeedSelected = playerVm::setSpeed,
                            onToggleFullscreen = { fullScreenRequested = !fullscreen },
                            isFullscreen = fullscreen,
                            moreMenuExpanded = menuExpanded, onMoreMenuDismiss = { menuExpanded = false; interact() },
                            moreMenuContent = {
                                DropdownMenuItem(text = { Text("播放模式") }, onClick = { menuExpanded = false; modeMenuExpanded = true })
                                if (isVideo) DropdownMenuItem(text = { Text("字幕") },
                                    onClick = { menuExpanded = false; subtitlesVisible = true })
                                if (!isImage && hasItem) DropdownMenuItem(text = { Text("从头播放") },
                                    onClick = { menuExpanded = false; playerVm.clearProgressAndRestart(); interact() })
                                if (hasItem) DropdownMenuItem(text = { Text("重新加载") },
                                    onClick = { menuExpanded = false; retry(); interact() })
                            },
                            modeMenuExpanded = modeMenuExpanded,
                            onModeMenuDismiss = { modeMenuExpanded = false; interact() },
                            modeMenuContent = {
                                PlayMode.values().forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(modeLabel(option) + if (mode == option) "  ✓" else "") },
                                        onClick = { playerVm.setMode(option); modeMenuExpanded = false; interact() },
                                    )
                                }
                            },
                            showTransport = hasItem && !isImage && state != PlaybackState.ERROR,
                            showFullscreen = isVideo,
                            showNavigation = hasItem && state != PlaybackState.ERROR,
                            onInteraction = { interact() },
                            onScrubbingChanged = { scrubbing = it },
                            onSpeedMenuVisibilityChanged = { speedMenuExpanded = it },
                        )
                    }
                }
                if (!hasItem || state == PlaybackState.ERROR) {
                    Box(
                        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                            .padding(start = 16.dp, end = 16.dp, top = 52.dp, bottom = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(20.dp))
                                .background(PlayerPanel).verticalScroll(rememberScrollState()).padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(if (hasItem) Icons.Default.ErrorOutline else Icons.Default.PlaylistPlay,
                                null, Modifier.size(28.dp), tint = PlayerAccent)
                            Spacer(Modifier.height(8.dp))
                            Text(if (hasItem) "媒体加载失败" else "播放队列为空", color = Color.White,
                                style = MaterialTheme.typography.titleMedium)
                            Text(if (hasItem) "请检查网络、访问权限或文件格式" else "从文件浏览器添加视频、音乐或图片",
                                color = Color.White.copy(alpha = .65f), style = MaterialTheme.typography.bodySmall)
                            if (hasItem && items.any { it.id == currentItemId }) {
                                TextButton(onClick = { retry() }) { Text("重试", color = PlayerAccent) }
                            }
                        }
                    }
                } else if (state == PlaybackState.PREPARING ||
                    (isVideo && player == null) || (isImage && imageBitmap == null)) {
                    CircularProgressIndicator(
                        Modifier.align(Alignment.Center).size(32.dp), color = PlayerAccent, strokeWidth = 3.dp,
                    )
                }
            }

            if (!fullscreen) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(.52f),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "heading") {
                        Column {
                            Text("正在播放", color = PlayerAccent, style = MaterialTheme.typography.labelMedium)
                            Spacer(Modifier.height(6.dp))
                            Text(title.ifBlank { "准备好下一场放映" }, color = Color.White,
                                style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(6.dp))
                            Text(stateLabel(state) + " · " + if (isImage) "图片预览" else "Media3 · ${speed}×",
                                color = Color.White.copy(alpha = .55f), style = MaterialTheme.typography.bodySmall)
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PlayMode.values().forEach { option ->
                                    FilterChip(
                                        selected = mode == option, onClick = { playerVm.setMode(option) },
                                        label = { Text(modeLabel(option)) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            labelColor = Color.White.copy(alpha = .7f),
                                            selectedContainerColor = PlayerAccent.copy(alpha = .15f), selectedLabelColor = PlayerAccent,
                                        ),
                                    )
                                }
                            }
                            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("播放队列", color = Color.White, style = MaterialTheme.typography.titleMedium)
                                Text("${items.size} 项", color = Color.White.copy(alpha = .5f), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    if (items.isEmpty()) item(key = "empty") {
                        Text("添加媒体后会显示在这里", color = Color.White.copy(alpha = .5f), modifier = Modifier.padding(vertical = 16.dp))
                    }
                    itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                        val selected = item.id == currentItemId
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                .background(if (selected) PlayerAccent.copy(alpha = .12f) else PlayerPanel)
                                .combinedClickable(onClick = { playerVm.playItem(item) },
                                    onLongClick = { playlistVm.removeItem(item.id) }, onLongClickLabel = "从播放队列移除")
                                .padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                when (item.mediaType) {
                                    MediaType.IMAGE -> Icons.Default.Photo
                                    MediaType.AUDIO -> Icons.Default.MusicNote
                                    else -> Icons.Default.Movie
                                }, null, tint = if (selected) PlayerAccent else Color.White.copy(alpha = .45f),
                            )
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(item.name, color = if (selected) PlayerAccent else Color.White,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                Text(if (selected) stateLabel(state) else "第 ${index + 1} 项",
                                    color = Color.White.copy(alpha = .4f), style = MaterialTheme.typography.labelSmall)
                            }
                            IconButton(onClick = { playlistVm.removeItem(item.id) }) {
                                Icon(Icons.Default.Close, "移除 ${item.name}", tint = Color.White.copy(alpha = .5f))
                            }
                        }
                    }
                    item(key = "navigationInset") { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.safeDrawing)) }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing))
    }
    if (subtitlesVisible) {
        SubtitleDialog(player = player, onDismiss = { subtitlesVisible = false; interact() })
    }
}

@Composable
private fun SubtitleDialog(player: Player?, onDismiss: () -> Unit) {
    val textGroups = player?.currentTracks?.groups?.filter { it.type == C.TRACK_TYPE_TEXT }.orEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("字幕") },
        text = {
            LazyColumn {
                item {
                    TextButton(onClick = {
                        player?.let {
                            it.trackSelectionParameters = it.trackSelectionParameters.buildUpon()
                                .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build()
                        }
                        onDismiss()
                    }) { Text("自动选择") }
                    TextButton(onClick = {
                        player?.let {
                            it.trackSelectionParameters = it.trackSelectionParameters.buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                        }
                        onDismiss()
                    }) { Text("关闭字幕") }
                }
                if (textGroups.isEmpty()) item { Text("当前媒体没有可用的内嵌字幕", style = MaterialTheme.typography.bodySmall) }
                textGroups.forEach { group ->
                    items(group.length) { index ->
                        val format = group.getTrackFormat(index)
                        val supported = group.isTrackSupported(index)
                        TextButton(
                            enabled = supported,
                            onClick = {
                                player?.let {
                                    it.trackSelectionParameters = it.trackSelectionParameters.buildUpon()
                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).build()
                                }
                                onDismiss()
                            },
                        ) {
                            Text((format.label ?: format.language ?: "字幕 ${index + 1}") +
                                if (!supported) "（设备不支持）" else if (group.isTrackSelected(index)) "  ✓" else "")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
}

/** Media3 Compose 1.7.0 的 PlayerSurface 仅提供视频表面；字幕由独立 View 消费。 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun SubtitleLayer(player: Player, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val subtitleView = remember(context, player) {
        SubtitleView(context).apply {
            setUserDefaultStyle()
            setUserDefaultTextSize()
        }
    }
    DisposableEffect(player, subtitleView) {
        subtitleView.setCues(player.currentCues.cues)
        val listener = object : Player.Listener {
            override fun onCues(cueGroup: CueGroup) { subtitleView.setCues(cueGroup.cues) }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            subtitleView.setCues(emptyList())
        }
    }
    key(subtitleView) {
        AndroidView(factory = { subtitleView }, modifier = modifier)
    }
}
