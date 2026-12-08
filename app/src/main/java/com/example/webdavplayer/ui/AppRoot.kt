package com.example.webdavplayer.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.webdavplayer.domain.model.MediaType
import com.example.webdavplayer.domain.model.MediaTypeClassifier
import com.example.webdavplayer.domain.model.PlaybackState
import com.example.webdavplayer.domain.model.PlaylistItem
import com.example.webdavplayer.ui.browse.BrowseScreen
import com.example.webdavplayer.ui.common.formatDuration
import com.example.webdavplayer.ui.common.stateLabel
import com.example.webdavplayer.ui.downloads.DownloadsScreen
import com.example.webdavplayer.ui.log.LogScreen
import com.example.webdavplayer.ui.player.PlayerScreen
import com.example.webdavplayer.ui.player.PlayerViewModel
import com.example.webdavplayer.ui.playlist.PlaylistScreen
import com.example.webdavplayer.ui.playlist.PlaylistViewModel
import com.example.webdavplayer.ui.servers.ServerConfigScreen
import com.example.webdavplayer.ui.servers.ServerListScreen
import com.example.webdavplayer.ui.settings.SettingsScreen
import com.example.webdavplayer.ui.theme.WebDavPlayerTheme

private data class AppDestination(val route: String, val label: String, val icon: ImageVector)

private val appDestinations = listOf(
    AppDestination("servers", "服务器", Icons.Filled.Dns),
    AppDestination("playlist", "播放列表", Icons.AutoMirrored.Filled.QueueMusic),
    AppDestination("downloads", "下载", Icons.Filled.Download),
    AppDestination("settings", "设置", Icons.Filled.Settings),
)

/** Destinations reachable from the bottom bar / rail. */
private val topLevelRoutes = setOf("servers", "playlist", "downloads", "settings")

/** Decelerating curve shared by every screen transition so motion feels like one system. */
private val AppEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

private fun tabForRoute(route: String?): String? = when {
    route != null && route in topLevelRoutes -> route
    route?.startsWith("browse/") == true -> "servers"
    route == "log" -> "settings"
    else -> null
}

/** Cross-tab navigation fades even when a saved tab restores a browse or log page. */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.isTabSwitch(): Boolean {
    val from = tabForRoute(initialState.destination.route)
    val to = tabForRoute(targetState.destination.route)
    return from != null && to != null && from != to
}

/** Activity-scoped playback stays alive while moving between the four library destinations. */
@Composable
fun AppRoot() {
    WebDavPlayerTheme {
        val navController = rememberNavController()
        val playerVm: PlayerViewModel = hiltViewModel()
        val playlistVm: PlaylistViewModel = hiltViewModel()
        val backStackEntry by navController.currentBackStackEntryAsState()
        val route = backStackEntry?.destination?.route.orEmpty()
        val showNavigation = route != "player" && !route.startsWith("server_config")
        val selectedRoute = tabForRoute(route) ?: route.ifEmpty { "servers" }

        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val useRail = maxWidth >= 600.dp
                Row(
                    Modifier.fillMaxSize().then(
                        if (showNavigation) {
                            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        } else Modifier,
                    ),
                ) {
                    if (showNavigation && useRail) {
                        AppNavigationRail(selectedRoute) { navController.openDestination(it) }
                    }
                    Scaffold(
                        modifier = Modifier.weight(1f),
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                        containerColor = MaterialTheme.colorScheme.background,
                        bottomBar = {
                            if (showNavigation) {
                                Column(
                                    modifier = if (useRail) Modifier.navigationBarsPadding() else Modifier,
                                ) {
                                    NowPlayingBar(playerVm) {
                                        navController.navigate("player") { launchSingleTop = true }
                                    }
                                    if (!useRail) {
                                        AppNavigationBar(selectedRoute) { navController.openDestination(it) }
                                    }
                                }
                            }
                        },
                    ) { padding ->
                        AppNavHost(
                            navController = navController,
                            playerVm = playerVm,
                            playlistVm = playlistVm,
                            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
                        )
                    }
                }
            }
        }
    }
}

private fun NavHostController.openDestination(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
private fun AppNavigationBar(selectedRoute: String, onSelect: (String) -> Unit) {
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        appDestinations.forEach { destination ->
            NavigationBarItem(
                selected = destination.route == selectedRoute,
                onClick = { onSelect(destination.route) },
                icon = { Icon(destination.icon, contentDescription = null) },
                label = { Text(destination.label, maxLines = 1) },
            )
        }
    }
}

@Composable
private fun AppNavigationRail(selectedRoute: String, onSelect: (String) -> Unit) {
    NavigationRail(
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)),
        containerColor = MaterialTheme.colorScheme.surface,
        windowInsets = WindowInsets(0, 0, 0, 0),
        header = {
            Icon(
                Icons.Filled.GraphicEq,
                contentDescription = "WebDAV Player",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(vertical = 20.dp).size(30.dp),
            )
        },
    ) {
        appDestinations.forEach { destination ->
            NavigationRailItem(
                selected = destination.route == selectedRoute,
                onClick = { onSelect(destination.route) },
                icon = { Icon(destination.icon, contentDescription = null) },
                label = { Text(destination.label) },
            )
        }
    }
}

/**
 * Real media state only: no sample artwork, artificial equalizer, or unsupported image controls.
 *
 * The bar grows/shrinks into place instead of popping, and the whole surface dips slightly
 * while pressed so the mini player feels tappable.
 */
@Composable
private fun NowPlayingBar(playerVm: PlayerViewModel, onOpen: () -> Unit) {
    // State is collected outside AnimatedVisibility so the bar keeps tracking playback while hidden.
    val currentId by playerVm.currentItemId.collectAsStateWithLifecycle()
    val title by playerVm.title.collectAsStateWithLifecycle()
    val mediaType by playerVm.currentMediaType.collectAsStateWithLifecycle()
    val state by playerVm.state.collectAsStateWithLifecycle()
    val visible = currentId != null && title.isNotBlank()

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.98f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "nowPlayingBarScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (pressed) 2.dp else 6.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "nowPlayingBarElevation",
    )
    val shape = MaterialTheme.shapes.large

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(200)) + expandVertically(tween(220), expandFrom = Alignment.Bottom),
        exit = fadeOut(tween(140)) + shrinkVertically(tween(180), shrinkTowards = Alignment.Bottom),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                // clip = false keeps the cast shadow outside the card outline; Surface's own
                // shape still clips the content. tonalElevation would do nothing here because
                // the container is primaryContainer, not surface.
                .shadow(elevation = elevation, shape = shape, clip = false)
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClick = onOpen,
                ),
            shape = shape,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = when (mediaType) {
                            MediaType.AUDIO -> Icons.Filled.MusicNote
                            MediaType.IMAGE -> Icons.Filled.Image
                            else -> Icons.Filled.Movie
                        },
                        contentDescription = null,
                        modifier = Modifier.size(26.dp),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        NowPlayingStatus(playerVm, state, mediaType)
                    }
                    when {
                        state == PlaybackState.PREPARING -> CircularProgressIndicator(
                            modifier = Modifier.padding(12.dp).size(24.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        mediaType != MediaType.IMAGE && state != PlaybackState.ERROR && state != PlaybackState.IDLE -> {
                            IconButton(onClick = playerVm::togglePlay) {
                                Icon(
                                    if (state == PlaybackState.PLAYING) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = if (state == PlaybackState.PLAYING) "暂停" else "播放",
                                )
                            }
                        }
                    }
                    Icon(Icons.Filled.ChevronRight, contentDescription = "打开播放器", modifier = Modifier.size(20.dp))
                }
                if (mediaType != MediaType.IMAGE) {
                    NowPlayingProgress(playerVm)
                }
            }
        }
    }
}

/** Progress ticks invalidate only the status text and progress drawing, not the whole bar. */
@Composable
private fun NowPlayingStatus(playerVm: PlayerViewModel, state: PlaybackState, mediaType: MediaType) {
    val position by playerVm.position.collectAsStateWithLifecycle()
    val duration by playerVm.duration.collectAsStateWithLifecycle()
    Text(
        text = when {
            mediaType == MediaType.IMAGE && state == PlaybackState.PLAYING -> "查看图片"
            mediaType != MediaType.IMAGE && duration > 0L ->
                "${stateLabel(state)} · ${formatDuration(position.coerceAtLeast(0))} / ${formatDuration(duration)}"
            else -> stateLabel(state)
        },
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun NowPlayingProgress(playerVm: PlayerViewModel) {
    val duration by playerVm.duration.collectAsStateWithLifecycle()
    if (duration > 0L) {
        val position = playerVm.position.collectAsStateWithLifecycle()
        LinearProgressIndicator(
            progress = { (position.value.toDouble() / duration).toFloat().coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(2.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f),
        )
    }
}

@Composable
private fun AppNavHost(
    navController: NavHostController,
    playerVm: PlayerViewModel,
    playlistVm: PlaylistViewModel,
    modifier: Modifier = Modifier,
) {
    NavHost(
        navController = navController,
        startDestination = "servers",
        modifier = modifier,
        // Tab switches cross-fade in place; only deeper navigation uses the horizontal push.
        enterTransition = {
            if (isTabSwitch()) {
                fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.98f)
            } else {
                slideIntoContainer(
                    AnimatedContentTransitionScope.SlideDirection.Left,
                    tween(280, easing = AppEasing),
                ) + fadeIn(tween(200))
            }
        },
        exitTransition = { fadeOut(tween(if (isTabSwitch()) 140 else 160)) },
        popEnterTransition = {
            if (isTabSwitch()) {
                fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.98f)
            } else {
                slideIntoContainer(
                    AnimatedContentTransitionScope.SlideDirection.Right,
                    tween(260, easing = AppEasing),
                ) + fadeIn(tween(200))
            }
        },
        popExitTransition = {
            if (isTabSwitch()) {
                fadeOut(tween(140))
            } else {
                slideOutOfContainer(
                    AnimatedContentTransitionScope.SlideDirection.Right,
                    tween(240, easing = AppEasing),
                ) + fadeOut(tween(160))
            }
        },
    ) {
        composable("servers") { ServerListScreen(navController, playerVm, playlistVm) }
        composable(
            route = "server_config?serverId={serverId}",
            arguments = listOf(
                navArgument("serverId") {
                    nullable = true
                    defaultValue = null
                    type = NavType.StringType
                },
            ),
        ) { backStackEntry ->
            ServerConfigScreen(navController, backStackEntry.arguments?.getString("serverId"))
        }
        composable(
            route = "browse/{serverId}?path={path}",
            arguments = listOf(
                navArgument("serverId") { type = NavType.StringType },
                navArgument("path") {
                    nullable = true
                    defaultValue = null
                    type = NavType.StringType
                },
            ),
        ) { backStackEntry -> BrowseScreen(navController, playerVm, playlistVm, backStackEntry) }
        composable("player") { PlayerScreen(navController, playerVm, playlistVm) }
        composable("playlist") { PlaylistScreen(navController, playerVm, playlistVm) }
        composable("settings") { SettingsScreen(navController, playerVm, playlistVm) }
        composable("downloads") {
            DownloadsScreen(
                onBack = { navController.popBackStack() },
                onPlay = { cached ->
                    val item = PlaylistItem(
                        id = cached.id,
                        serverId = cached.serverId,
                        path = cached.path,
                        name = cached.name,
                        mediaType = MediaTypeClassifier.fromExtension(cached.name) ?: MediaType.OTHER,
                        durationMs = 0L,
                        addedAt = cached.downloadedAt,
                    )
                    playerVm.playFromDownloads(item) {
                        navController.navigate("player") { launchSingleTop = true }
                    }
                },
            )
        }
        composable("log") { LogScreen(navController) }
    }
}
