package com.halunhaku.tingyu.ui.screens.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.di.AppContainer
import com.halunhaku.tingyu.ui.components.TingyuCoverArt
import com.halunhaku.tingyu.ui.components.TingyuEmptyState
import com.halunhaku.tingyu.ui.components.TingyuErrorState
import com.halunhaku.tingyu.ui.components.TingyuLoadingSkeleton
import com.halunhaku.tingyu.ui.components.TingyuTrackRow
import com.halunhaku.tingyu.ui.screens.common.ListUiState
import com.halunhaku.tingyu.ui.screens.common.TingyuBackTopBar
import com.halunhaku.tingyu.ui.screens.common.TingyuChipButton
import com.halunhaku.tingyu.ui.screens.common.collectUiList
import com.halunhaku.tingyu.ui.screens.common.formatTotalDuration
import com.halunhaku.tingyu.ui.screens.common.playShuffled
import com.halunhaku.tingyu.ui.screens.common.rememberActiveTrackState
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuRadii
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType

// ---- Album detail ---------------------------------------------------------

@Composable
fun AlbumDetailScreen(
    container: AppContainer,
    album: String,
    artist: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    val repository = container.libraryRepository
    val controller = container.playbackController
    val activeTrack by rememberActiveTrackState(controller)
    var actionTrack by remember { mutableStateOf<TrackEntity?>(null) }

    val tracksFlow = remember(repository, album, artist) { repository.observeByAlbum(album, artist) }
    val holder = collectUiList(tracksFlow, album, artist)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        TingyuBackTopBar(title = "专辑", onBack = onBack)

        when (val state = holder.state) {
            is ListUiState.Loading -> TingyuLoadingSkeleton(rows = 6)

            is ListUiState.Error -> TingyuErrorState(
                title = "专辑加载失败",
                message = state.message,
                onRetry = holder.retry,
                modifier = Modifier.padding(horizontal = TingyuSpace.Space8, vertical = TingyuSpace.Space16),
            )

            is ListUiState.Data -> {
                if (state.items.isEmpty()) {
                    TingyuEmptyState(
                        title = "没有找到这个专辑的曲目",
                        message = "专辑可能已被移除或尚未同步完成。",
                        icon = Icons.AutoMirrored.Filled.QueueMusic,
                    )
                } else {
                    val tracks = state.items
                    val coverModel = tracks.firstNotNullOfOrNull { it.coverArtPath ?: it.coverArtUrl }
                    val year = tracks.firstNotNullOfOrNull { it.year }
                    val totalSeconds = tracks.sumOf { it.duration }
                    val meta = buildString {
                        if (year != null) append("$year · ")
                        append("${tracks.size} 首曲目 · ")
                        append(formatTotalDuration(totalSeconds))
                    }
                    DetailTrackList(
                        tracks = tracks,
                        playbackTrackId = activeTrack.currentTrackId,
                        isPlaying = activeTrack.isPlaying,
                        header = {
                            DetailHero(
                                coverModel = coverModel,
                                circleCover = false,
                                title = album,
                                subtitle = artist,
                                meta = meta,
                                onPlayAll = { controller.playQueue(tracks, 0) },
                                onShuffle = { playShuffled(controller, tracks) },
                            )
                        },
                        onTrackClick = { index -> controller.playQueue(tracks, index) },
                        onTrackAction = { track, _ -> actionTrack = track },
                    )
                }
            }
        }
    }

    actionTrack?.let { track ->
        TrackActionSheet(
            container = container,
            track = track,
            onDismiss = { actionTrack = null },
        )
    }
}

// ---- Artist detail --------------------------------------------------------

@Composable
fun ArtistDetailScreen(
    container: AppContainer,
    artist: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    val repository = container.libraryRepository
    val controller = container.playbackController
    val activeTrack by rememberActiveTrackState(controller)
    var actionTrack by remember { mutableStateOf<TrackEntity?>(null) }

    val tracksFlow = remember(repository, artist) { repository.observeByArtist(artist) }
    val holder = collectUiList(tracksFlow, artist)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        TingyuBackTopBar(title = "艺术家", onBack = onBack)

        when (val state = holder.state) {
            is ListUiState.Loading -> TingyuLoadingSkeleton(rows = 6)

            is ListUiState.Error -> TingyuErrorState(
                title = "艺术家加载失败",
                message = state.message,
                onRetry = holder.retry,
                modifier = Modifier.padding(horizontal = TingyuSpace.Space8, vertical = TingyuSpace.Space16),
            )

            is ListUiState.Data -> {
                if (state.items.isEmpty()) {
                    TingyuEmptyState(
                        title = "没有找到这位艺术家的曲目",
                        message = "曲库可能已发生变化，请返回后重试。",
                    )
                } else {
                    val tracks = state.items
                    val coverModel = tracks.firstNotNullOfOrNull { it.coverArtPath ?: it.coverArtUrl }
                    val albumCount = tracks.map { it.album }.distinct().size
                    val totalSeconds = tracks.sumOf { it.duration }
                    val meta = "${albumCount} 张专辑 · ${tracks.size} 首曲目 · ${formatTotalDuration(totalSeconds)}"
                    DetailTrackList(
                        tracks = tracks,
                        playbackTrackId = activeTrack.currentTrackId,
                        isPlaying = activeTrack.isPlaying,
                        header = {
                            DetailHero(
                                coverModel = coverModel,
                                circleCover = true,
                                title = artist,
                                subtitle = "艺术家",
                                meta = meta,
                                onPlayAll = { controller.playQueue(tracks, 0) },
                                onShuffle = { playShuffled(controller, tracks) },
                            )
                        },
                        onTrackClick = { index -> controller.playQueue(tracks, index) },
                        onTrackAction = { track, _ -> actionTrack = track },
                    )
                }
            }
        }
    }

    actionTrack?.let { track ->
        TrackActionSheet(
            container = container,
            track = track,
            onDismiss = { actionTrack = null },
        )
    }
}

// ---- Playlist detail ------------------------------------------------------

@Composable
fun PlaylistDetailScreen(
    container: AppContainer,
    playlistId: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    val repository = container.libraryRepository
    val controller = container.playbackController
    val activeTrack by rememberActiveTrackState(controller)
    var actionTrack by remember { mutableStateOf<TrackEntity?>(null) }
    var actionIndex by remember { mutableStateOf<Int?>(null) }

    val playlistsFlow = remember(repository) { repository.observePlaylists() }
    val playlistsHolder = collectUiList(playlistsFlow)

    val tracksFlow = remember(repository, playlistId) { repository.observePlaylistTracks(playlistId) }
    val tracksHolder = collectUiList(tracksFlow, playlistId)

    val playlistName = (playlistsHolder.state as? ListUiState.Data)
        ?.items
        ?.firstOrNull { it.id == playlistId }
        ?.name
    val playlistMissing = playlistsHolder.state is ListUiState.Data && playlistName == null

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        TingyuBackTopBar(title = playlistName ?: "歌单", onBack = onBack)

        when {
            playlistMissing -> TingyuErrorState(
                title = "歌单不存在",
                message = "该歌单可能已被删除。",
                retryLabel = "返回",
                onRetry = onBack,
                modifier = Modifier.padding(horizontal = TingyuSpace.Space8, vertical = TingyuSpace.Space16),
            )

            else -> when (val state = tracksHolder.state) {
                is ListUiState.Loading -> TingyuLoadingSkeleton(rows = 6)

                is ListUiState.Error -> TingyuErrorState(
                    title = "歌单加载失败",
                    message = state.message,
                    onRetry = tracksHolder.retry,
                    modifier = Modifier.padding(horizontal = TingyuSpace.Space8, vertical = TingyuSpace.Space16),
                )

                is ListUiState.Data -> {
                    if (state.items.isEmpty()) {
                        TingyuEmptyState(
                            title = "歌单还是空的",
                            message = "在歌曲的「更多」菜单中点击「添加到歌单」，就能把歌加进来。",
                            icon = Icons.AutoMirrored.Filled.QueueMusic,
                        )
                    } else {
                        val tracks = state.items
                        val coverModel = tracks.firstNotNullOfOrNull { it.coverArtPath ?: it.coverArtUrl }
                        val totalSeconds = tracks.sumOf { it.duration }
                        val meta = "${tracks.size} 首曲目 · ${formatTotalDuration(totalSeconds)}"
                        DetailTrackList(
                            tracks = tracks,
                            playbackTrackId = activeTrack.currentTrackId,
                            isPlaying = activeTrack.isPlaying,
                            header = {
                                DetailHero(
                                    coverModel = coverModel,
                                    circleCover = false,
                                    title = playlistName ?: "歌单",
                                    subtitle = playlistName?.let { "歌单" } ?: "正在加载…",
                                    meta = meta,
                                    onPlayAll = { controller.playQueue(tracks, 0) },
                                    onShuffle = { playShuffled(controller, tracks) },
                                )
                            },
                            onTrackClick = { index -> controller.playQueue(tracks, index) },
                            onTrackAction = { track, index ->
                                actionTrack = track
                                actionIndex = index
                            },
                        )
                    }
                }
            }
        }
    }

    actionTrack?.let { track ->
        TrackActionSheet(
            container = container,
            track = track,
            onDismiss = {
                actionTrack = null
                actionIndex = null
            },
            playlistId = playlistId,
            playlistIndex = actionIndex,
        )
    }
}

// ---- Shared detail pieces -------------------------------------------------

@Composable
private fun DetailTrackList(
    tracks: List<TrackEntity>,
    playbackTrackId: String?,
    isPlaying: Boolean,
    header: @Composable () -> Unit,
    onTrackClick: (Int) -> Unit,
    onTrackAction: (TrackEntity, Int) -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = TingyuSpace.Space4),
        contentPadding = PaddingValues(bottom = TingyuSpace.Space12),
    ) {
        item(key = "detail-hero") {
            header()
        }
        itemsIndexed(
            tracks,
            key = { _, track -> track.id },
            contentType = { _, _ -> "track" },
        ) { index, track ->
            TingyuTrackRow(
                track = track,
                onClick = { onTrackClick(index) },
                onLongClick = { onTrackAction(track, index) },
                onMoreClick = { onTrackAction(track, index) },
                isCurrentTrack = playbackTrackId == track.id,
                isPlaying = isPlaying && playbackTrackId == track.id,
            )
        }
    }
}

@Composable
private fun DetailHero(
    coverModel: Any?,
    circleCover: Boolean,
    title: String,
    subtitle: String,
    meta: String,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = TingyuSpace.Space16, vertical = TingyuSpace.Space16),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TingyuCoverArt(
            model = coverModel,
            size = 140.dp,
            cornerRadius = if (circleCover) TingyuRadii.Full else TingyuRadii.LG,
            contentDescription = "$title 封面",
        )
        Spacer(Modifier.height(TingyuSpace.Space16))
        Text(
            text = title,
            style = TingyuType.H1,
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(TingyuSpace.Space4))
        Text(
            text = subtitle,
            style = TingyuType.Small,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(TingyuSpace.Space4))
        Text(
            text = meta,
            style = TingyuType.NumSm,
            color = colors.textTertiary,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(TingyuSpace.Space16))
        Row(
            horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space12),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TingyuChipButton(
                label = "播放全部",
                icon = Icons.Filled.PlayArrow,
                filled = true,
                onClick = onPlayAll,
            )
            TingyuChipButton(
                label = "随机播放",
                icon = Icons.Filled.Shuffle,
                onClick = onShuffle,
            )
        }
    }
}
