package com.example.webdavplayer.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.webdavplayer.ui.common.formatDuration

/** Progress is read here so playback ticks do not recompose the video surface. */
@Composable
fun PlayerControls(
    title: String,
    isPlaying: Boolean,
    positionState: State<Long>,
    durationState: State<Long>,
    currentSpeed: Float = 1f,
    onBack: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekRequested: (Long) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onMore: () -> Unit,
    onSpeedSelected: (Float) -> Unit = {},
    speedOptions: List<Float> = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f),
    onToggleFullscreen: () -> Unit = {},
    isFullscreen: Boolean = false,
    moreMenuExpanded: Boolean = false,
    onMoreMenuDismiss: () -> Unit = {},
    moreMenuContent: @Composable () -> Unit = {},
    modeMenuExpanded: Boolean = false,
    onModeMenuDismiss: () -> Unit = {},
    modeMenuContent: @Composable () -> Unit = {},
    modifier: Modifier = Modifier,
    showTransport: Boolean = true,
    showFullscreen: Boolean = true,
    showNavigation: Boolean = true,
    onInteraction: () -> Unit = {},
    onScrubbingChanged: (Boolean) -> Unit = {},
    onSpeedMenuVisibilityChanged: (Boolean) -> Unit = {},
) {
    var seekPosition by remember { mutableStateOf<Long?>(null) }
    var speedMenuExpanded by remember { mutableStateOf(false) }
    val duration = durationState.value.coerceAtLeast(0)
    val position = (seekPosition ?: positionState.value).coerceIn(0, duration.coerceAtLeast(0))
    LaunchedEffect(duration) { seekPosition = null; onScrubbingChanged(false) }
    DisposableEffect(Unit) {
        onDispose { onScrubbingChanged(false); onSpeedMenuVisibilityChanged(false) }
    }
    fun interact(action: () -> Unit) { onInteraction(); action() }

    BoxWithConstraints(
        modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .65f), Color.Transparent, Color.Black.copy(alpha = .85f))))
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 8.dp),
    ) {
        val compact = maxHeight < 260.dp
        Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { interact(onBack) }) {
                Icon(Icons.Default.ArrowBack, if (isFullscreen) "退出全屏" else "返回", tint = Color.White)
            }
            Text(
                title.ifBlank { "未选择媒体" }, Modifier.weight(1f),
                color = Color.White, style = MaterialTheme.typography.titleSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Box {
                IconButton(onClick = { interact(onMore) }) {
                    Icon(Icons.Default.MoreVert, "更多播放选项", tint = Color.White)
                }
                DropdownMenu(expanded = moreMenuExpanded, onDismissRequest = onMoreMenuDismiss) { moreMenuContent() }
                DropdownMenu(expanded = modeMenuExpanded, onDismissRequest = onModeMenuDismiss) { modeMenuContent() }
            }
            if (showFullscreen) {
                IconButton(onClick = { interact(onToggleFullscreen) }) {
                    Icon(
                        if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                        if (isFullscreen) "退出全屏" else "进入全屏", tint = Color.White,
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        if (showNavigation && !compact) Row(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { interact(onPrev) }) {
                Icon(Icons.Default.SkipPrevious, "上一项", tint = Color.White, modifier = Modifier.size(30.dp))
            }
            if (showTransport) {
                FilledIconButton(
                    onClick = { interact(onTogglePlay) }, modifier = Modifier.size(56.dp),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.White, contentColor = Color(0xFF10141E)),
                ) {
                    Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        if (isPlaying) "暂停" else "播放", Modifier.size(32.dp))
                }
            }
            IconButton(onClick = { interact(onNext) }) {
                Icon(Icons.Default.SkipNext, "下一项", tint = Color.White, modifier = Modifier.size(30.dp))
            }
        }
        Spacer(Modifier.weight(1f))
        if (showTransport) {
            Slider(
                value = if (duration > 0) position.toFloat() / duration else 0f,
                onValueChange = {
                    onInteraction()
                    onScrubbingChanged(true)
                    seekPosition = (it * duration).toLong()
                },
                onValueChangeFinished = {
                    val target = seekPosition
                    seekPosition = null
                    onScrubbingChanged(false)
                    onInteraction()
                    if (target != null && duration > 0) onSeekRequested(target)
                },
                enabled = duration > 0,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "播放进度" },
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = .25f)),
            )
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                if (compact && showNavigation) {
                    IconButton(onClick = { interact(onPrev) }) { Icon(Icons.Default.SkipPrevious, "上一项", tint = Color.White) }
                    IconButton(onClick = { interact(onTogglePlay) }) {
                        Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            if (isPlaying) "暂停" else "播放", tint = Color.White)
                    }
                    IconButton(onClick = { interact(onNext) }) { Icon(Icons.Default.SkipNext, "下一项", tint = Color.White) }
                }
                Text(formatDuration(position) + " / " + formatDuration(duration), color = Color.White,
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall)
                Box {
                    Surface(
                        onClick = {
                            onInteraction()
                            speedMenuExpanded = true
                            onSpeedMenuVisibilityChanged(true)
                        },
                        shape = RoundedCornerShape(12.dp), color = Color.White.copy(alpha = .14f),
                    ) {
                        Text("${currentSpeed}×", Modifier.padding(horizontal = 14.dp, vertical = 10.dp), color = Color.White)
                    }
                    DropdownMenu(
                        expanded = speedMenuExpanded,
                        onDismissRequest = { speedMenuExpanded = false; onSpeedMenuVisibilityChanged(false); onInteraction() },
                    ) {
                        speedOptions.forEach { speed ->
                            DropdownMenuItem(
                                text = { Text("${speed}×${if (speed == currentSpeed) "  ✓" else ""}") },
                                onClick = {
                                    onSpeedSelected(speed)
                                    speedMenuExpanded = false
                                    onSpeedMenuVisibilityChanged(false)
                                    onInteraction()
                                },
                            )
                        }
                    }
                }
            }
        } else {
            if (showNavigation && compact) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                IconButton(onClick = { interact(onPrev) }) { Icon(Icons.Default.SkipPrevious, "上一项", tint = Color.White) }
                IconButton(onClick = { interact(onNext) }) { Icon(Icons.Default.SkipNext, "下一项", tint = Color.White) }
            }
            Spacer(Modifier.height(16.dp))
        }
        }
    }
}
