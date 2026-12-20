package com.halunhaku.tingyu.ui.navigation

import android.util.Base64
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.di.AppContainer
import com.halunhaku.tingyu.sources.SourceDuplicateHints
import com.halunhaku.tingyu.ui.player.NowPlayingScreen
import com.halunhaku.tingyu.ui.player.TrackMatchOverlay
import com.halunhaku.tingyu.ui.screens.common.LocalQuarkWizardOpener
import com.halunhaku.tingyu.ui.screens.common.LocalTingyuAppScope
import com.halunhaku.tingyu.ui.screens.common.LocalTingyuServerManagerOpener
import com.halunhaku.tingyu.ui.screens.common.LocalTrackMatchOpener
import com.halunhaku.tingyu.ui.screens.common.LocalTingyuSnackbar
import com.halunhaku.tingyu.ui.screens.common.PlaybackErrorBar
import com.halunhaku.tingyu.ui.screens.common.rememberNotifier
import com.halunhaku.tingyu.ui.screens.library.AlbumDetailScreen
import com.halunhaku.tingyu.ui.screens.library.ArtistDetailScreen
import com.halunhaku.tingyu.ui.screens.library.LibraryScreen
import com.halunhaku.tingyu.ui.screens.library.PlaylistDetailScreen
import com.halunhaku.tingyu.ui.screens.search.SearchScreen
import com.halunhaku.tingyu.ui.screens.settings.SettingsScreen
import com.halunhaku.tingyu.ui.screens.sources.QuarkSourceWizard
import com.halunhaku.tingyu.ui.screens.sources.SourcesScreen
import com.halunhaku.tingyu.ui.screens.sources.TingyuServerManagementOverlay
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuMotion
import com.halunhaku.tingyu.ui.theme.TingyuRadii
import com.halunhaku.tingyu.ui.theme.TingyuType
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Routes. Detail routes carry Base64-URL keys (only [A-Za-z0-9_-]) so album /
 * artist / playlist names never need URL escaping and survive any navigation
 * deep-link decoding untouched.
 */
object TingyuRoutes {
    const val LIBRARY = "library"
    const val SEARCH = "search"
    const val SOURCES = "sources"
    const val SETTINGS = "settings"

    const val ALBUM = "album/{albumKey}/{artistKey}"
    const val ARTIST = "artist/{artistKey}"
    const val PLAYLIST = "playlist/{playlistKey}"

    private const val EMPTY_KEY = "~"
    private const val ENCODE_FLAGS = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
    private const val DECODE_FLAGS = Base64.URL_SAFE or Base64.NO_WRAP

    fun album(album: String, artist: String): String =
        "album/${encodeKey(album)}/${encodeKey(artist)}"

    fun artist(artist: String): String = "artist/${encodeKey(artist)}"

    fun playlist(playlistId: String): String = "playlist/${encodeKey(playlistId)}"

    fun encodeKey(value: String): String {
        if (value.isEmpty()) return EMPTY_KEY
        return Base64.encodeToString(value.toByteArray(Charsets.UTF_8), ENCODE_FLAGS)
    }

    fun decodeKey(value: String?): String {
        if (value.isNullOrEmpty() || value == EMPTY_KEY) return ""
        return runCatching { String(Base64.decode(value, DECODE_FLAGS), Charsets.UTF_8) }
            .getOrDefault("")
    }
}

enum class TingyuTab(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    LIBRARY(TingyuRoutes.LIBRARY, "曲库", Icons.Filled.LibraryMusic),
    SEARCH(TingyuRoutes.SEARCH, "搜索", Icons.Filled.Search),
    SOURCES(TingyuRoutes.SOURCES, "来源", Icons.Filled.Folder),
    SETTINGS(TingyuRoutes.SETTINGS, "设置", Icons.Filled.Settings),
}

/**
 * Root Composable of the Tingyu Android UI.
 *
 * Stage 5 wires it from MainActivity inside TingyuTheme:
 * ```
 * val container = (application as TingyuApplication).container
 * setContent {
 *     val themeMode by container.settingsStore.themeMode.collectAsStateWithLifecycle(...)
 *     TingyuTheme(darkTheme = ...) { TingyuApp(container) }
 * }
 * ```
 *
 * The shell is responsive: compact (< 640.dp) uses a bottom tab bar with the
 * mini player sitting right above it; wide (>= 640.dp) uses a left
 * NavigationRail with the mini player along the bottom of the content column.
 */
@Composable
fun TingyuApp(container: AppContainer) {
    val colors = LocalTingyuColors.current
    val navController = rememberNavController()
    val playbackController = container.playbackController
    val hasTrack by remember(playbackController) {
        playbackController.state
            .map { it.currentTrack != null }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = playbackController.state.value.currentTrack != null,
    )
    val playbackError by remember(playbackController) {
        playbackController.state
            .map { it.error }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = playbackController.state.value.error,
    )
    val snackbarHostState = remember { SnackbarHostState() }
    val appScope = rememberCoroutineScope()
    var showNowPlaying by rememberSaveable { mutableStateOf(false) }
    var showQuarkWizard by rememberSaveable { mutableStateOf(false) }
    var managerSourceId by rememberSaveable { mutableStateOf<String?>(null) }
    var matchTrack by remember { mutableStateOf<TrackEntity?>(null) }
    val openQuarkWizard = remember { { showQuarkWizard = true } }
    val openServerManager = remember { { sourceId: String -> managerSourceId = sourceId } }
    val openTrackMatch = remember { { track: TrackEntity -> matchTrack = track } }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val isTopLevel = currentRoute == null || TingyuTab.entries.any { it.route == currentRoute }
    val selectedTab = TingyuTab.entries.firstOrNull { it.route == currentRoute } ?: TingyuTab.LIBRARY

    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    LaunchedEffect(hasTrack) {
        if (!hasTrack) showNowPlaying = false
    }

    CompositionLocalProvider(
        LocalTingyuSnackbar provides snackbarHostState,
        LocalTingyuAppScope provides appScope,
        LocalQuarkWizardOpener provides openQuarkWizard,
        LocalTingyuServerManagerOpener provides openServerManager,
        LocalTrackMatchOpener provides openTrackMatch,
    ) {
        val notifier = rememberNotifier()
        val hasFullScreenOverlay =
            showQuarkWizard || managerSourceId != null || matchTrack != null || (showNowPlaying && hasTrack)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.canvas),
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (hasFullScreenOverlay) Modifier.clearAndSetSemantics {} else Modifier),
            ) {
                val compact = maxWidth < 640.dp

                if (compact) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        ) {
                            TingyuNavHost(navController = navController, container = container)
                        }
                        if (hasTrack && !imeVisible) {
                            MiniPlayerSlot(
                                container = container,
                                onClick = { showNowPlaying = true },
                            )
                        }
                        if (isTopLevel) {
                            if (!imeVisible) {
                                TingyuBottomBar(
                                    selected = selectedTab,
                                    onSelect = { navigateTab(navController, it) },
                                    modifier = Modifier.navigationBarsPadding(),
                                )
                            }
                        } else if (!imeVisible) {
                            Spacer(modifier = Modifier.fillMaxWidth().navigationBarsPadding())
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .navigationBarsPadding(),
                    ) {
                        TingyuNavigationRail(
                            selected = selectedTab,
                            onSelect = { navigateTab(navController, it) },
                            modifier = Modifier.statusBarsPadding(),
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(colors.border),
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            ) {
                                TingyuNavHost(navController = navController, container = container)
                            }
                            if (hasTrack && !imeVisible) {
                                MiniPlayerSlot(
                                    container = container,
                                    onClick = { showNowPlaying = true },
                                )
                            }
                        }
                    }
                }

                // Playback error bar (hidden while the Now Playing stage is
                // open; the stage renders its own copy below the top bar).
                val error = playbackError
                if (error != null && !showNowPlaying) {
                    PlaybackErrorBar(
                        error = error,
                        onRetry = {
                            container.playbackController.clearError()
                            container.playbackController.play()
                        },
                        onDismiss = { container.playbackController.clearError() },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }

                val snackbarBottom = 16.dp +
                    (if (hasTrack && !imeVisible) 65.dp else 0.dp) +
                    (if (compact && isTopLevel && !imeVisible) 64.dp else 0.dp)
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(start = 12.dp, end = 12.dp, bottom = snackbarBottom),
                )
            }

            AnimatedVisibility(
                visible = showNowPlaying && hasTrack,
                modifier = Modifier.fillMaxSize(),
                enter = fadeIn(tween(TingyuMotion.StageMs.toInt())) +
                    slideInVertically(tween(TingyuMotion.StageMs.toInt())) { height -> height / 6 },
                exit = fadeOut(tween(TingyuMotion.BaseMs.toInt())) +
                    slideOutVertically(tween(TingyuMotion.BaseMs.toInt())) { height -> height / 6 },
            ) {
                NowPlayingScreen(
                    container = container,
                    onDismiss = { showNowPlaying = false },
                )
            }

            // Full-screen Quark wizard overlay. Lives at the app root so it
            // shares the activity's edge-to-edge window and real system-bar
            // insets (a Dialog window is constrained/clipped on MIUI 17).
            if (showQuarkWizard) {
                QuarkSourceWizard(
                    container = container,
                    onDismiss = { showQuarkWizard = false },
                    onAdded = { source ->
                        appScope.launch {
                            val hint = runCatching { container.libraryRepository.getSources() }
                                .getOrNull()
                                ?.let { SourceDuplicateHints.hintForAddedSource(source, it) }
                            val base = "已添加夸克网盘「${source.name}」，开始同步"
                            notifier(if (hint != null) "$base。$hint" else base)
                            container.sourceCoordinator.syncSource(source.id)
                                .onSuccess { count -> notifier("「${source.name}」同步完成，共 $count 首") }
                                .onFailure { notifier("同步失败：${it.message ?: "未知错误"}") }
                        }
                    },
                )
            }

            // Full-screen remote Tingyu Server management center. Same root
            // overlay pattern as the Quark wizard (safeDrawingPadding).
            val activeManagerSourceId = managerSourceId
            if (activeManagerSourceId != null) {
                TingyuServerManagementOverlay(
                    container = container,
                    localSourceId = activeManagerSourceId,
                    onDismiss = { managerSourceId = null },
                )
            }

            // Full-screen track & lyrics match workbench (desktop MatchDialog
            // parity). Same root overlay so gesture bars / IME never clip it.
            val activeMatchTrack = matchTrack
            if (activeMatchTrack != null) {
                TrackMatchOverlay(
                    container = container,
                    track = activeMatchTrack,
                    onDismiss = { matchTrack = null },
                )
            }
        }
    }
}

@Composable
private fun MiniPlayerSlot(
    container: AppContainer,
    onClick: () -> Unit,
) {
    val playback by container.playbackController.state.collectAsStateWithLifecycle()
    if (playback.currentTrack == null) return
    MiniPlayerBar(
        playback = playback,
        onTogglePlay = { container.playbackController.togglePlayPause() },
        onSkipNext = { container.playbackController.skipNext() },
        onClick = onClick,
    )
}

@Composable
private fun TingyuNavHost(
    navController: NavHostController,
    container: AppContainer,
) {
    NavHost(
        navController = navController,
        startDestination = TingyuRoutes.LIBRARY,
        modifier = Modifier.fillMaxSize(),
    ) {
        composable(TingyuRoutes.LIBRARY) {
            LibraryScreen(
                container = container,
                onOpenAlbum = { album, artist ->
                    navController.navigate(TingyuRoutes.album(album, artist))
                },
                onOpenArtist = { artist ->
                    navController.navigate(TingyuRoutes.artist(artist))
                },
                onOpenPlaylist = { playlistId ->
                    navController.navigate(TingyuRoutes.playlist(playlistId))
                },
                onOpenSources = { navigateTab(navController, TingyuTab.SOURCES) },
            )
        }
        composable(TingyuRoutes.SEARCH) {
            SearchScreen(
                container = container,
                onOpenAlbum = { album, artist ->
                    navController.navigate(TingyuRoutes.album(album, artist))
                },
                onOpenArtist = { artist ->
                    navController.navigate(TingyuRoutes.artist(artist))
                },
            )
        }
        composable(TingyuRoutes.SOURCES) {
            SourcesScreen(container = container)
        }
        composable(TingyuRoutes.SETTINGS) {
            SettingsScreen(container = container)
        }
        composable(
            route = TingyuRoutes.ALBUM,
            arguments = listOf(
                navArgument("albumKey") { type = NavType.StringType },
                navArgument("artistKey") { type = NavType.StringType },
            ),
        ) { entry ->
            val album = TingyuRoutes.decodeKey(entry.arguments?.getString("albumKey"))
            val artist = TingyuRoutes.decodeKey(entry.arguments?.getString("artistKey"))
            AlbumDetailScreen(
                container = container,
                album = album,
                artist = artist,
                onBack = { navController.popBackStack() },
            )
        }
        composable(
            route = TingyuRoutes.ARTIST,
            arguments = listOf(
                navArgument("artistKey") { type = NavType.StringType },
            ),
        ) { entry ->
            val artist = TingyuRoutes.decodeKey(entry.arguments?.getString("artistKey"))
            ArtistDetailScreen(
                container = container,
                artist = artist,
                onBack = { navController.popBackStack() },
            )
        }
        composable(
            route = TingyuRoutes.PLAYLIST,
            arguments = listOf(
                navArgument("playlistKey") { type = NavType.StringType },
            ),
        ) { entry ->
            val playlistId = TingyuRoutes.decodeKey(entry.arguments?.getString("playlistKey"))
            PlaylistDetailScreen(
                container = container,
                playlistId = playlistId,
                onBack = { navController.popBackStack() },
            )
        }
    }
}

private fun navigateTab(navController: NavHostController, tab: TingyuTab) {
    navController.navigate(tab.route) {
        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

// ---- Compact bottom navigation bar ---------------------------------------

@Composable
private fun TingyuBottomBar(
    selected: TingyuTab,
    onSelect: (TingyuTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    Column(modifier = modifier.fillMaxWidth().background(colors.surface)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.border),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TingyuTab.entries.forEach { tab ->
                TingyuTabItem(
                    tab = tab,
                    selected = tab == selected,
                    onClick = { onSelect(tab) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

// ---- Wide navigation rail -------------------------------------------------

@Composable
private fun TingyuNavigationRail(
    selected: TingyuTab,
    onSelect: (TingyuTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    Column(
        modifier = modifier
            .width(84.dp)
            .fillMaxHeight()
            .background(colors.surface)
            .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
    ) {
        TingyuTab.entries.forEach { tab ->
            TingyuTabItem(
                tab = tab,
                selected = tab == selected,
                onClick = { onSelect(tab) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun TingyuTabItem(
    tab: TingyuTab,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    val pillShape = RoundedCornerShape(TingyuRadii.Full)
    Column(
        modifier = modifier
            .heightIn(min = 64.dp)
            .selectable(selected = selected, onClick = onClick, role = Role.Tab)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .width(56.dp)
                .height(30.dp)
                .clip(pillShape)
                .background(if (selected) colors.accentSoft else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = tab.icon,
                contentDescription = null,
                tint = if (selected) colors.accent else colors.textSecondary,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = tab.label,
            style = TingyuType.Label,
            color = if (selected) colors.accent else colors.textSecondary,
            maxLines = 1,
        )
    }
}
