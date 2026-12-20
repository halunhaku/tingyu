package com.halunhaku.tingyu.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode as AnimationRepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.halunhaku.tingyu.data.db.MusicSourceEntity
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.data.db.UNKNOWN_ALBUM
import com.halunhaku.tingyu.di.AppContainer
import com.halunhaku.tingyu.domain.model.LrcLine
import com.halunhaku.tingyu.domain.model.PlaybackState
import com.halunhaku.tingyu.domain.model.SourceKind
import com.halunhaku.tingyu.sources.SourceOperationException
import com.halunhaku.tingyu.domain.model.RepeatMode
import com.halunhaku.tingyu.ui.components.TingyuCoverArt
import com.halunhaku.tingyu.ui.components.TingyuEmptyState
import com.halunhaku.tingyu.ui.screens.common.EditRemoteTrackDialog
import com.halunhaku.tingyu.ui.screens.common.LocalTrackMatchOpener
import com.halunhaku.tingyu.ui.screens.common.PlaybackErrorBar
import com.halunhaku.tingyu.ui.screens.common.PlaylistPickerPanel
import com.halunhaku.tingyu.ui.screens.common.TingyuBadge
import com.halunhaku.tingyu.ui.screens.common.TingyuIconButton
import com.halunhaku.tingyu.ui.screens.common.applyEnrichResult
import com.halunhaku.tingyu.ui.screens.common.formatClock
import com.halunhaku.tingyu.ui.screens.common.rememberNotifier
import com.halunhaku.tingyu.ui.screens.common.tingyuSliderColors
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuMotion
import com.halunhaku.tingyu.ui.theme.TingyuRadii
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType
import kotlinx.coroutines.launch

/**
 * Full-screen Now Playing stage: ambient background, cover / synced lyrics
 * modes, draggable progress slider with accessible state description, the
 * transport row and the queue / lyrics-search / add-to-playlist sheets.
 *
 * Drag the top bar (or the cover in cover mode) down to dismiss, and the
 * system back gesture collapses the stage instead of leaving the app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(
    container: AppContainer,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    val repository = container.libraryRepository
    val controller = container.playbackController
    val playback by controller.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val notifier = rememberNotifier()
    val openTrackMatch = LocalTrackMatchOpener.current
    val onDismissState = rememberUpdatedState(onDismiss)

    val snapshotTrack = playback.currentTrack
    LaunchedEffect(snapshotTrack == null) {
        if (snapshotTrack == null) onDismissState.value()
    }
    if (snapshotTrack == null) return

    val trackFlow = remember(repository, snapshotTrack.id) { repository.observeTrack(snapshotTrack.id) }
    val liveTrack by trackFlow.collectAsStateWithLifecycle(initialValue = snapshotTrack)
    val track = liveTrack ?: snapshotTrack

    // A remote Tingyu Server can hold lyrics that the list endpoint omits
    // (lyrics is always "" there). Pull them lazily when the track has none.
    LaunchedEffect(track.id, track.lyrics.isNullOrBlank()) {
        if (track.lyrics.isNullOrBlank()) {
            container.sourceCoordinator.fetchRemoteLyrics(track)
                .onSuccess { lyrics ->
                    if (!lyrics.isNullOrBlank()) {
                        repository.updateLyrics(track.id, lyrics, syncRemote = false)
                    }
                }
        }
    }

    val sourcesFlow = remember(repository) { repository.observeSources() }
    val sources by sourcesFlow.collectAsStateWithLifecycle(initialValue = emptyList<MusicSourceEntity>())
    val sourceName = sources.firstOrNull { it.id == track.sourceId }?.name

    var showLyrics by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var showLyricsSearch by remember { mutableStateOf(false) }
    var lyricsTab by remember { mutableStateOf(LyricsSearchTab.SEARCH) }
    var showAddToPlaylist by remember { mutableStateOf(false) }
    var showEdit by remember { mutableStateOf(false) }
    var busyAi by remember { mutableStateOf(false) }
    val isRemoteServerTrack = SourceKind.fromWire(
        sources.firstOrNull { it.id == track.sourceId }?.kind.orEmpty(),
    ) == SourceKind.TINGYU_SERVER

    val anySheetOpen = showQueue || showLyricsSearch || showAddToPlaylist
    BackHandler(enabled = !anySheetOpen) { onDismissState.value() }

    val dragOffset = remember { Animatable(0f) }
    val density = LocalDensity.current
    val dismissThresholdPx = remember(density) { with(density) { 120.dp.toPx() } }
    val swipeModifier = Modifier.pointerInput(Unit) {
        detectVerticalDragGestures(
            onDragEnd = {
                if (dragOffset.value > dismissThresholdPx) {
                    onDismissState.value()
                } else {
                    scope.launch { dragOffset.animateTo(0f) }
                }
            },
            onDragCancel = {
                scope.launch { dragOffset.animateTo(0f) }
            },
            onVerticalDrag = { change, dragAmount ->
                change.consume()
                scope.launch {
                    dragOffset.snapTo((dragOffset.value + dragAmount).coerceAtLeast(0f))
                }
            },
        )
    }

    val transition = rememberInfiniteTransition(label = "now-playing-ambient")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = TingyuMotion.AmbientMs.toInt(), easing = LinearEasing),
            repeatMode = AnimationRepeatMode.Reverse,
        ),
        label = "now-playing-phase",
    )

    val toggleFavorite: () -> Unit = {
        scope.launch {
            val next = repository.toggleFavorite(track.id)
            notifier(if (next == true) "已加入收藏" else "已取消收藏")
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .graphicsLayer { translationY = dragOffset.value },
    ) {
        // Ambient wash: canvas/surface gradient plus a slow accent glow.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(brush = Brush.verticalGradient(listOf(colors.surface, colors.canvas)))
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                colors.accent.copy(alpha = 0.16f + 0.08f * phase),
                                colors.accent.copy(alpha = 0.04f),
                                Color.Transparent,
                            ),
                            center = Offset(size.width * 0.5f, size.height * 0.26f),
                            radius = size.maxDimension * 0.75f,
                        ),
                    )
                },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = TingyuSpace.Space4)
                    .then(swipeModifier),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TingyuIconButton(
                    icon = Icons.Filled.KeyboardArrowDown,
                    contentDescription = "收起播放页",
                    onClick = { onDismissState.value() },
                    tint = colors.textPrimary,
                )
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!sourceName.isNullOrBlank()) {
                        TingyuBadge(text = sourceName)
                        Spacer(Modifier.width(TingyuSpace.Space6))
                    }
                    TingyuBadge(
                        text = track.fileFormat.uppercase().ifBlank { "AUDIO" },
                        tint = colors.textSecondary,
                        container = colors.surfaceSunken,
                    )
                    val bitrate = track.bitrate
                    if (bitrate != null && bitrate > 0) {
                        Spacer(Modifier.width(TingyuSpace.Space6))
                        TingyuBadge(
                            text = "${bitrate / 1000}kbps",
                            tint = colors.textSecondary,
                            container = colors.surfaceSunken,
                        )
                    }
                }
                TingyuIconButton(
                    icon = if (showLyrics) Icons.Filled.Album else Icons.Filled.Lyrics,
                    contentDescription = if (showLyrics) "切换到封面" else "切换到歌词",
                    onClick = { showLyrics = !showLyrics },
                    tint = if (showLyrics) colors.accent else colors.textSecondary,
                )
                TingyuIconButton(
                    icon = Icons.Filled.Search,
                    contentDescription = "匹配歌曲与歌词",
                    onClick = { openTrackMatch(track) },
                    tint = colors.textSecondary,
                )
                Box {
                    TingyuIconButton(
                        icon = Icons.Filled.MoreVert,
                        contentDescription = "更多操作",
                        onClick = { menuOpen = true },
                        tint = colors.textSecondary,
                    )
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                        containerColor = colors.surfaceRaised,
                    ) {
                        DropdownMenuItem(
                            text = { Text("补全歌词", style = TingyuType.Body, color = colors.textPrimary) },
                            onClick = {
                                menuOpen = false
                                lyricsTab = LyricsSearchTab.SEARCH
                                showLyricsSearch = true
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("匹配歌曲与歌词", style = TingyuType.Body, color = colors.textPrimary) },
                            onClick = {
                                menuOpen = false
                                openTrackMatch(track)
                            },
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (busyAi) "AI 识别中…" else "AI 元数据识别",
                                    style = TingyuType.Body,
                                    color = colors.textPrimary,
                                )
                            },
                            enabled = !busyAi,
                            onClick = {
                                menuOpen = false
                                busyAi = true
                                scope.launch {
                                    if (isRemoteServerTrack) {
                                        container.sourceCoordinator.enrichRemoteTrackAi(track)
                                            .onSuccess { notifier("服务端 AI 识别完成") }
                                            .onFailure { error ->
                                                val code = (error as? SourceOperationException)?.code
                                                notifier(
                                                    if (code == "ai_not_configured") {
                                                        "服务端未配置 AI：请先到软路由服务中心配置"
                                                    } else {
                                                        "AI 识别失败：${error.message ?: "未知错误"}"
                                                    },
                                                )
                                            }
                                    } else {
                                        container.enrichCoordinator.enrichWithAi(track)
                                            .onSuccess { result ->
                                                applyEnrichResult(repository, track, result)
                                                notifier("AI 识别完成：${result.provider}")
                                            }
                                            .onFailure { notifier("AI 识别失败：${it.message ?: "未知错误"}") }
                                    }
                                    busyAi = false
                                }
                            },
                        )
                        if (isRemoteServerTrack) {
                            DropdownMenuItem(
                                text = { Text("编辑歌曲信息", style = TingyuType.Body, color = colors.textPrimary) },
                                onClick = {
                                    menuOpen = false
                                    showEdit = true
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("加入歌单", style = TingyuType.Body, color = colors.textPrimary) },
                            onClick = {
                                menuOpen = false
                                showAddToPlaylist = true
                            },
                        )
                    }
                }
            }

            val playbackError = playback.error
            if (playbackError != null) {
                PlaybackErrorBar(
                    error = playbackError,
                    onRetry = {
                        controller.clearError()
                        controller.play()
                    },
                    onDismiss = { controller.clearError() },
                    modifier = Modifier.padding(horizontal = TingyuSpace.Space16, vertical = TingyuSpace.Space4),
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                if (showLyrics) {
                    LyricsPanel(
                        container = container,
                        track = track,
                        positionMs = playback.positionMs,
                        onSeek = { controller.seekTo(it) },
                        onSearch = {
                            lyricsTab = LyricsSearchTab.SEARCH
                            showLyricsSearch = true
                        },
                        onImport = {
                            lyricsTab = LyricsSearchTab.PASTE
                            showLyricsSearch = true
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    CoverPanel(
                        track = track,
                        dragModifier = swipeModifier,
                        onToggleFavorite = toggleFavorite,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            ProgressAndControls(
                playback = playback,
                track = track,
                onSeek = { controller.seekTo(it) },
                onTogglePlay = { controller.togglePlayPause() },
                onPrevious = { controller.skipPrevious() },
                onNext = { controller.skipNext() },
                onCycleRepeat = { controller.cycleRepeatMode() },
                onToggleShuffle = { controller.toggleShuffle() },
                onToggleFavorite = toggleFavorite,
                onSearchLyrics = {
                    lyricsTab = LyricsSearchTab.SEARCH
                    showLyricsSearch = true
                },
                onOpenQueue = { showQueue = true },
            )
        }
    }

    if (showQueue) {
        QueueBottomSheet(
            playback = playback,
            onPlayAt = { controller.playAt(it) },
            onRemove = { controller.removeFromQueue(it) },
            onMove = { from, to -> controller.moveQueueItem(from, to) },
            onDismiss = { showQueue = false },
        )
    }

    if (showEdit) {
        EditRemoteTrackDialog(
            container = container,
            track = track,
            onDismiss = { showEdit = false },
            onSaved = {
                showEdit = false
                notifier("歌曲信息已更新并同步到本机")
            },
        )
    }

    if (showLyricsSearch) {
        LyricsSearchSheet(
            container = container,
            track = track,
            initialTab = lyricsTab,
            onDismiss = { showLyricsSearch = false },
        )
    }

    if (showAddToPlaylist) {
        ModalBottomSheet(
            onDismissRequest = { showAddToPlaylist = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surface,
            contentColor = colors.textPrimary,
            shape = RoundedCornerShape(topStart = TingyuRadii.XL, topEnd = TingyuRadii.XL),
            dragHandle = { BottomSheetDefaults.DragHandle(color = colors.borderStrong) },
            contentWindowInsets = { WindowInsets(0) },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(bottom = TingyuSpace.Space8),
            ) {
                PlaylistPickerPanel(
                    container = container,
                    track = track,
                    onAdded = { name ->
                        notifier("已添加到歌单「$name」")
                        showAddToPlaylist = false
                    },
                )
            }
        }
    }
}

// ---- Cover mode -----------------------------------------------------------

@Composable
private fun CoverPanel(
    track: TrackEntity,
    dragModifier: Modifier,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    BoxWithConstraints(modifier = modifier.then(dragModifier)) {
        val coverSize = minOf(maxWidth - 64.dp, maxHeight - 172.dp, 320.dp).coerceAtLeast(96.dp)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = TingyuSpace.Space24),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            TingyuCoverArt(
                model = track.coverArtPath ?: track.coverArtUrl,
                size = coverSize,
                cornerRadius = TingyuRadii.XL,
                contentDescription = "${track.title} 封面",
            )
            Spacer(Modifier.height(TingyuSpace.Space24))
            Text(
                text = track.title,
                style = TingyuType.H2,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(TingyuSpace.Space6))
            val subtitle = listOfNotNull(
                track.artist.ifBlank { "未知艺术家" },
                track.album.takeIf { it.isNotBlank() && it != UNKNOWN_ALBUM },
            ).joinToString(" · ")
            Text(
                text = subtitle,
                style = TingyuType.Small,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(TingyuSpace.Space4))
            TingyuIconButton(
                icon = if (track.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                contentDescription = if (track.isFavorite) "取消收藏" else "加入收藏",
                onClick = onToggleFavorite,
                tint = if (track.isFavorite) colors.accent else colors.textSecondary,
            )
        }
    }
}

// ---- Lyrics mode ----------------------------------------------------------

@Composable
private fun LyricsPanel(
    container: AppContainer,
    track: TrackEntity,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    onSearch: () -> Unit,
    onImport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    val parsed = remember(track.id, track.lyrics) {
        container.enrichCoordinator.parseLyrics(track.lyrics)
    }
    when {
        parsed.synced.isNotEmpty() -> SyncedLyricsList(
            lines = parsed.synced,
            positionMs = positionMs,
            onSeek = onSeek,
            modifier = modifier,
        )

        parsed.plainText.isNotBlank() -> Column(
            modifier = modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = TingyuSpace.Space24, vertical = TingyuSpace.Space16),
        ) {
            Text(
                text = parsed.plainText,
                style = TingyuType.Lyric,
                color = colors.textSecondary,
            )
        }

        else -> Column(
            modifier = modifier,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            TingyuEmptyState(
                title = "暂无歌词",
                message = "可以搜索在线歌词，或手动粘贴 LRC 歌词。",
                icon = Icons.Filled.Lyrics,
                actionLabel = "搜索歌词",
                onAction = onSearch,
            )
            OutlinedButton(onClick = onImport) {
                Text(text = "手动导入", style = TingyuType.Label)
            }
        }
    }
}

@Composable
private fun SyncedLyricsList(
    lines: List<LrcLine>,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    val listState = rememberLazyListState()
    val currentIndex = remember(lines, positionMs) {
        lines.indexOfLast { it.timeMs <= positionMs }
    }
    var pauseAutoScrollUntil by remember { mutableLongStateOf(0L) }

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) {
                pauseAutoScrollUntil = System.currentTimeMillis() + TingyuMotion.LyricsManualPauseMs
            }
        }
    }

    LaunchedEffect(currentIndex) {
        if (currentIndex >= 0 && System.currentTimeMillis() >= pauseAutoScrollUntil) {
            val target = (currentIndex - 1).coerceAtLeast(0)
            if (target in lines.indices) {
                listState.animateScrollToItem(target)
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = TingyuSpace.Space24, vertical = TingyuSpace.Space24),
    ) {
        itemsIndexed(lines, key = { index, line -> "$index-${line.timeMs}" }) { index, line ->
            val active = index == currentIndex
            val textColor = when {
                active -> colors.accent
                index < currentIndex -> colors.textSecondary
                else -> colors.textTertiary
            }
            Text(
                text = line.text.ifBlank { "♪" },
                style = if (active) TingyuType.LyricActive else TingyuType.Lyric,
                color = textColor,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(TingyuRadii.SM))
                    .clickable { onSeek(line.timeMs) }
                    .padding(vertical = TingyuSpace.Space10),
            )
        }
    }
}

// ---- Progress + transport controls ---------------------------------------

@Composable
private fun ProgressAndControls(
    playback: PlaybackState,
    track: TrackEntity,
    onSeek: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleFavorite: () -> Unit,
    onSearchLyrics: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }

    val durationMs = (if (playback.durationMs > 0L) playback.durationMs else track.durationMs).coerceAtLeast(1L)
    val positionMs = if (dragging) {
        dragValue.toLong().coerceIn(0L, durationMs)
    } else {
        playback.positionMs.coerceIn(0L, durationMs)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = TingyuSpace.Space20, vertical = TingyuSpace.Space8),
    ) {
        Slider(
            value = positionMs.toFloat(),
            onValueChange = { value ->
                dragging = true
                dragValue = value
            },
            onValueChangeFinished = {
                val target = dragValue.toLong().coerceIn(0L, durationMs)
                dragging = false
                onSeek(target)
            },
            valueRange = 0f..durationMs.toFloat(),
            colors = tingyuSliderColors(),
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    stateDescription = "${formatClock(positionMs)} / ${formatClock(durationMs)}"
                },
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = TingyuSpace.Space4),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = formatClock(positionMs), style = TingyuType.Num, color = colors.textTertiary)
            Text(text = formatClock(durationMs), style = TingyuType.Num, color = colors.textTertiary)
        }
        Spacer(Modifier.height(TingyuSpace.Space8))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            TingyuIconButton(
                icon = if (playback.repeatMode == RepeatMode.ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                contentDescription = when (playback.repeatMode) {
                    RepeatMode.OFF -> "循环播放：关闭"
                    RepeatMode.ALL -> "循环播放：列表循环"
                    RepeatMode.ONE -> "循环播放：单曲循环"
                },
                onClick = onCycleRepeat,
                tint = if (playback.repeatMode == RepeatMode.OFF) colors.textSecondary else colors.accent,
            )
            TingyuIconButton(
                icon = Icons.Filled.SkipPrevious,
                contentDescription = "上一曲",
                onClick = onPrevious,
                tint = colors.textPrimary,
            )
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(colors.accent)
                    .clickable(onClick = onTogglePlay)
                    .semantics {
                        contentDescription = if (playback.isPlaying) "暂停" else "播放"
                        role = Role.Button
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (playback.isBuffering) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = colors.onAccent,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        imageVector = if (playback.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = colors.onAccent,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
            TingyuIconButton(
                icon = Icons.Filled.SkipNext,
                contentDescription = "下一曲",
                onClick = onNext,
                tint = colors.textPrimary,
            )
            TingyuIconButton(
                icon = Icons.Filled.Shuffle,
                contentDescription = if (playback.shuffleEnabled) "随机播放：开" else "随机播放：关",
                onClick = onToggleShuffle,
                tint = if (playback.shuffleEnabled) colors.accent else colors.textSecondary,
            )
        }
        Spacer(Modifier.height(TingyuSpace.Space4))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            TingyuIconButton(
                icon = if (track.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                contentDescription = if (track.isFavorite) "取消收藏" else "加入收藏",
                onClick = onToggleFavorite,
                tint = if (track.isFavorite) colors.accent else colors.textSecondary,
            )
            TingyuIconButton(
                icon = Icons.Filled.TravelExplore,
                contentDescription = "搜索歌词",
                onClick = onSearchLyrics,
                tint = colors.textSecondary,
            )
            TingyuIconButton(
                icon = Icons.AutoMirrored.Filled.QueueMusic,
                contentDescription = "播放队列",
                onClick = onOpenQueue,
                tint = colors.textSecondary,
            )
        }
    }
}
