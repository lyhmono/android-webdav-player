package com.example.webdavplayer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.webdavplayer.domain.model.AppearancePreferences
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
import com.example.webdavplayer.ui.theme.AppSystemBars
import com.example.webdavplayer.ui.theme.AppearanceViewModel
import com.example.webdavplayer.ui.theme.WebDavPlayerTheme
import kotlinx.coroutines.launch

private data class AppDestination(val route: String, val label: String, val icon: ImageVector)

private val appDestinations = listOf(
    AppDestination("servers", "服务器", Icons.Filled.Dns),
    AppDestination("playlist", "播放列表", Icons.AutoMirrored.Filled.QueueMusic),
    AppDestination("downloads", "下载", Icons.Filled.Download),
    AppDestination("settings", "设置", Icons.Filled.Settings),
)

/** Activity-scoped playback and appearance outlive each tab's navigation stack. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppRoot() {
    val appearanceVm: AppearanceViewModel = hiltViewModel()
    val appearance by appearanceVm.appearance.collectAsStateWithLifecycle()
    val loadingAppearance by appearanceVm.isLoading.collectAsStateWithLifecycle()
    WebDavPlayerTheme(appearance = appearance ?: AppearancePreferences()) {
        if (loadingAppearance) {
            AppSystemBars(darkIcons = MaterialTheme.colorScheme.background.luminance() > 0.5f)
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        } else {
            MainPages(appearanceVm)
        }
    }
}

/** Each page owns a back stack, so returning to a tab restores its directory and scroll state. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MainPages(appearanceVm: AppearanceViewModel) {
    val pagerState = rememberPagerState(pageCount = { appDestinations.size })
    val serversNav = rememberNavController()
    val playlistNav = rememberNavController()
    val downloadsNav = rememberNavController()
    val settingsNav = rememberNavController()
    val controllers = remember(serversNav, playlistNav, downloadsNav, settingsNav) {
        listOf(serversNav, playlistNav, downloadsNav, settingsNav)
    }
    // Owners must live as long as the controllers, including when a distant page is not composed.
    val lifecycleOwners = listOf(
        rememberTabLifecycleOwner(active = pagerState.currentPage == 0),
        rememberTabLifecycleOwner(active = pagerState.currentPage == 1),
        rememberTabLifecycleOwner(active = pagerState.currentPage == 2),
        rememberTabLifecycleOwner(active = pagerState.currentPage == 3),
    )
    val scope = rememberCoroutineScope()
    val playerVm: PlayerViewModel = hiltViewModel()
    val playlistVm: PlaylistViewModel = hiltViewModel()
    val navController = controllers[pagerState.currentPage]
    val backStackEntry by navController.currentBackStackEntryAsState()
    val route = backStackEntry?.destination?.route.orEmpty()
    AppSystemBars(darkIcons = route != "player" && MaterialTheme.colorScheme.background.luminance() > 0.5f)
    val showNavigation = route != "player" && !route.startsWith("server_config")
    val selectedRoute = appDestinations[pagerState.currentPage].route
    val openTab: (String) -> Unit = remember(pagerState, scope) {
        { destination ->
            val page = appDestinations.indexOfFirst { it.route == destination }
            if (page >= 0) {
                scope.launch { pagerState.animateScrollToPage(page, animationSpec = tween(240)) }
            }
        }
    }
    val backFromTab: () -> Unit = remember(openTab) { { openTab("servers") } }
    // NavHost handles detail back actions. At a tab root, Back returns to the media library.
    BackHandler(enabled = pagerState.currentPage != 0 && navController.previousBackStackEntry == null) {
        openTab("servers")
    }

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
                if (showNavigation && useRail) AppNavigationRail(selectedRoute, openTab)
                Scaffold(
                    modifier = Modifier.weight(1f),
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = {
                        if (showNavigation) {
                            Column(modifier = if (useRail) Modifier.navigationBarsPadding() else Modifier) {
                                NowPlayingBar(playerVm) {
                                    navController.navigate("player") { launchSingleTop = true }
                                }
                                if (!useRail) AppNavigationBar(selectedRoute, openTab)
                            }
                        }
                    },
                ) { padding ->
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
                        key = { appDestinations[it].route },
                        beyondViewportPageCount = 1,
                        userScrollEnabled = showNavigation,
                    ) { page ->
                        // Off-screen NavHosts cannot consume Back or collect foreground UI flows.
                        CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwners[page]) {
                            AppNavHost(
                                navController = controllers[page],
                                startDestination = appDestinations[page].route,
                                playerVm = playerVm,
                                playlistVm = playlistVm,
                                appearanceVm = appearanceVm,
                                onOpenTab = openTab,
                                onBackFromTab = backFromTab,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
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

/** Tab movement is drawn by Pager; detail routes use a short fade without scaling whole lists. */
@Composable
private fun AppNavHost(
    navController: NavHostController,
    startDestination: String,
    playerVm: PlayerViewModel,
    playlistVm: PlaylistViewModel,
    appearanceVm: AppearanceViewModel,
    onOpenTab: (String) -> Unit,
    onBackFromTab: () -> Unit,
    modifier: Modifier = Modifier,
) {
    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = modifier,
        enterTransition = { fadeIn(tween(160)) },
        exitTransition = { fadeOut(tween(120)) },
        popEnterTransition = { fadeIn(tween(160)) },
        popExitTransition = { fadeOut(tween(120)) },
    ) {
        composable(startDestination) {
            when (startDestination) {
                "servers" -> ServerListScreen(navController, playerVm, playlistVm, onOpenTab = onOpenTab)
                "playlist" -> PlaylistScreen(
                    navController, playerVm, playlistVm,
                    onBack = onBackFromTab, onOpenLibrary = { onOpenTab("servers") },
                )
                "settings" -> SettingsScreen(
                    navController, playerVm, playlistVm, appearanceViewModel = appearanceVm,
                    onBack = onBackFromTab, onOpenDownloads = { onOpenTab("downloads") },
                )
                "downloads" -> DownloadsScreen(
                    onBack = onBackFromTab,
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
        }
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
        ) { backStackEntry ->
            BrowseScreen(navController, playerVm, playlistVm, backStackEntry, onOpenTab = onOpenTab)
        }
        composable("player") { PlayerScreen(navController, playerVm, playlistVm) }
        composable("log") { LogScreen(navController) }
    }
}
