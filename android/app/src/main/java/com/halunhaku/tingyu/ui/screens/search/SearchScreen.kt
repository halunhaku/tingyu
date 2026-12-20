package com.halunhaku.tingyu.ui.screens.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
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
import com.halunhaku.tingyu.ui.screens.common.TingyuIconButton
import com.halunhaku.tingyu.ui.screens.common.TingyuPageHeader
import com.halunhaku.tingyu.ui.screens.common.TingyuSectionLabel
import com.halunhaku.tingyu.ui.screens.common.collectUiList
import com.halunhaku.tingyu.ui.screens.common.formatTotalDuration
import com.halunhaku.tingyu.ui.screens.common.rememberActiveTrackState
import com.halunhaku.tingyu.ui.screens.common.tingyuFieldColors
import com.halunhaku.tingyu.ui.screens.library.TrackActionSheet
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuMotion
import com.halunhaku.tingyu.ui.theme.TingyuRadii
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

@Composable
fun SearchScreen(
    container: AppContainer,
    onOpenAlbum: (album: String, artist: String) -> Unit,
    onOpenArtist: (artist: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    val repository = container.libraryRepository
    val controller = container.playbackController
    val activeTrack by rememberActiveTrackState(controller)

    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<TrackEntity>?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var retryToken by remember { mutableIntStateOf(0) }
    var actionTrack by remember { mutableStateOf<TrackEntity?>(null) }

    LaunchedEffect(query, retryToken) {
        val q = query.trim()
        if (q.isEmpty()) {
            results = null
            loading = false
            error = null
            return@LaunchedEffect
        }
        loading = true
        error = null
        delay(TingyuMotion.SearchDebounceMs)
        try {
            results = repository.searchTracks(q)
            loading = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            results = null
            error = e.message?.takeIf { it.isNotBlank() } ?: "搜索失败"
            loading = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            TingyuPageHeader(title = "搜索")
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = TingyuSpace.Space16, vertical = TingyuSpace.Space8),
                singleLine = true,
                placeholder = {
                    Text(
                        text = "搜索歌曲、专辑或艺术家",
                        style = TingyuType.Body,
                        color = colors.textTertiary,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                        tint = colors.textSecondary,
                    )
                },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        TingyuIconButton(
                            icon = Icons.Filled.Close,
                            contentDescription = "清空搜索",
                            onClick = { query = "" },
                            tint = colors.textSecondary,
                        )
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { retryToken += 1 }),
                shape = RoundedCornerShape(TingyuRadii.MD),
                colors = tingyuFieldColors(),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .imePadding(),
        ) {
            val q = query.trim()
            if (q.isEmpty()) {
                SearchIdleContent(
                    container = container,
                    onTrackAction = { actionTrack = it },
                )
            } else {
                when {
                    loading -> TingyuLoadingSkeleton(
                        rows = 4,
                        modifier = Modifier.padding(top = TingyuSpace.Space8),
                    )

                    error != null -> TingyuErrorState(
                        title = "搜索失败",
                        message = error,
                        onRetry = { retryToken += 1 },
                        modifier = Modifier.padding(horizontal = TingyuSpace.Space8, vertical = TingyuSpace.Space16),
                    )

                    results != null -> {
                        val items = results.orEmpty()
                        val songs = items.filter { it.title.contains(q, ignoreCase = true) }
                        val albumMatches = items
                            .filter { it.album.contains(q, ignoreCase = true) || it.artist.contains(q, ignoreCase = true) }
                            .distinctBy { it.album to it.artist }
                        val artists = items
                            .filter { it.artist.contains(q, ignoreCase = true) }
                            .distinctBy { it.artist }

                        if (songs.isEmpty() && albumMatches.isEmpty() && artists.isEmpty()) {
                            TingyuEmptyState(
                                title = "没有找到相关内容",
                                message = "换个关键词试试，例如歌曲名、专辑或艺术家。",
                                icon = Icons.Filled.Search,
                                modifier = Modifier.padding(top = TingyuSpace.Space24),
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(bottom = TingyuSpace.Space12),
                            ) {
                                if (songs.isNotEmpty()) {
                                    item(key = "header-songs") {
                                        TingyuSectionLabel("歌曲 · ${songs.size}")
                                    }
                                    itemsIndexed(
                                        songs,
                                        key = { _, track -> "song-${track.id}" },
                                        contentType = { _, _ -> "track" },
                                    ) { index, track ->
                                        TingyuTrackRow(
                                            track = track,
                                            onClick = { controller.playQueue(songs, index) },
                                            onLongClick = { actionTrack = track },
                                            onMoreClick = { actionTrack = track },
                                            isCurrentTrack = activeTrack.currentTrackId == track.id,
                                            isPlaying = activeTrack.isPlaying && activeTrack.currentTrackId == track.id,
                                            modifier = Modifier.padding(horizontal = TingyuSpace.Space4),
                                        )
                                    }
                                }
                                if (albumMatches.isNotEmpty()) {
                                    item(key = "header-albums") {
                                        TingyuSectionLabel("专辑 · ${albumMatches.size}")
                                    }
                                    items(
                                        albumMatches,
                                        key = { "album-${it.album}\u0000${it.artist}" },
                                        contentType = { "album" },
                                    ) { track ->
                                        val count = items.count { it.album == track.album && it.artist == track.artist }
                                        SearchAlbumRow(
                                            album = track.album,
                                            artist = track.artist,
                                            coverModel = track.coverArtPath ?: track.coverArtUrl,
                                            trackCount = count,
                                            onClick = { onOpenAlbum(track.album, track.artist) },
                                        )
                                    }
                                }
                                if (artists.isNotEmpty()) {
                                    item(key = "header-artists") {
                                        TingyuSectionLabel("艺术家 · ${artists.size}")
                                    }
                                    items(
                                        artists,
                                        key = { "artist-${it.artist}" },
                                        contentType = { "artist" },
                                    ) { track ->
                                        val count = items.count { it.artist == track.artist }
                                        SearchArtistRow(
                                            artist = track.artist,
                                            coverModel = track.coverArtPath ?: track.coverArtUrl,
                                            trackCount = count,
                                            onClick = { onOpenArtist(track.artist) },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    else -> TingyuLoadingSkeleton(
                        rows = 3,
                        modifier = Modifier.padding(top = TingyuSpace.Space8),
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

@Composable
private fun SearchIdleContent(
    container: AppContainer,
    onTrackAction: (TrackEntity) -> Unit,
) {
    val colors = LocalTingyuColors.current
    val repository = container.libraryRepository
    val controller = container.playbackController
    val activeTrack by rememberActiveTrackState(controller)

    val recentFlow = remember(repository) { repository.observeRecentlyPlayed() }
    val recentHolder = collectUiList(recentFlow)

    when (val recentState = recentHolder.state) {
        is ListUiState.Loading -> TingyuLoadingSkeleton(
            rows = 4,
            modifier = Modifier.padding(top = TingyuSpace.Space8),
        )

        is ListUiState.Error -> TingyuErrorState(
            title = "加载失败",
            message = recentState.message,
            onRetry = recentHolder.retry,
            modifier = Modifier.padding(horizontal = TingyuSpace.Space8, vertical = TingyuSpace.Space16),
        )

        is ListUiState.Data -> {
            if (recentState.items.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = TingyuSpace.Space12),
                ) {
                    item(key = "header-recent") {
                        TingyuSectionLabel("最近播放")
                    }
                    itemsIndexed(
                        recentState.items,
                        key = { _, track -> "recent-${track.id}" },
                        contentType = { _, _ -> "track" },
                    ) { index, track ->
                        TingyuTrackRow(
                            track = track,
                            onClick = { controller.playQueue(recentState.items, index) },
                            onLongClick = { onTrackAction(track) },
                            onMoreClick = { onTrackAction(track) },
                            isCurrentTrack = activeTrack.currentTrackId == track.id,
                            isPlaying = activeTrack.isPlaying && activeTrack.currentTrackId == track.id,
                            modifier = Modifier.padding(horizontal = TingyuSpace.Space4),
                        )
                    }
                }
            } else {
                LibraryOverviewContent(
                    container = container,
                    onTrackAction = onTrackAction,
                )
            }
        }
    }
}

@Composable
private fun LibraryOverviewContent(
    container: AppContainer,
    onTrackAction: (TrackEntity) -> Unit,
) {
    val colors = LocalTingyuColors.current
    val repository = container.libraryRepository
    val controller = container.playbackController
    val activeTrack by rememberActiveTrackState(controller)

    val tracksFlow = remember(repository) { repository.observeTracksByTitle() }
    val holder = collectUiList(tracksFlow)

    when (val state = holder.state) {
        is ListUiState.Loading -> TingyuLoadingSkeleton(
            rows = 4,
            modifier = Modifier.padding(top = TingyuSpace.Space8),
        )

        is ListUiState.Error -> TingyuErrorState(
            title = "曲库加载失败",
            message = state.message,
            onRetry = holder.retry,
            modifier = Modifier.padding(horizontal = TingyuSpace.Space8, vertical = TingyuSpace.Space16),
        )

        is ListUiState.Data -> {
            if (state.items.isEmpty()) {
                TingyuEmptyState(
                    title = "曲库还是空的",
                    message = "在「来源」中添加本地文件夹、WebDAV 或夸克网盘，同步后即可搜索。",
                    icon = Icons.Filled.LibraryMusic,
                    modifier = Modifier.padding(top = TingyuSpace.Space24),
                )
            } else {
                val tracks = state.items
                val albumCount = tracks.map { it.album }.distinct().size
                val artistCount = tracks.map { it.artist }.distinct().size
                val totalSeconds = tracks.sumOf { it.duration }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = TingyuSpace.Space12),
                ) {
                    item(key = "header-overview") {
                        TingyuSectionLabel("曲库概览")
                    }
                    item(key = "overview-card") {
                        OverviewCard(
                            trackCount = tracks.size,
                            albumCount = albumCount,
                            artistCount = artistCount,
                            totalLabel = formatTotalDuration(totalSeconds),
                        )
                    }
                    item(key = "header-all-songs") {
                        TingyuSectionLabel("全部歌曲")
                    }
                    itemsIndexed(
                        tracks,
                        key = { _, track -> "overview-${track.id}" },
                        contentType = { _, _ -> "track" },
                    ) { index, track ->
                        TingyuTrackRow(
                            track = track,
                            onClick = { controller.playQueue(tracks, index) },
                            onLongClick = { onTrackAction(track) },
                            onMoreClick = { onTrackAction(track) },
                            isCurrentTrack = activeTrack.currentTrackId == track.id,
                            isPlaying = activeTrack.isPlaying && activeTrack.currentTrackId == track.id,
                            modifier = Modifier.padding(horizontal = TingyuSpace.Space4),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OverviewCard(
    trackCount: Int,
    albumCount: Int,
    artistCount: Int,
    totalLabel: String,
) {
    val colors = LocalTingyuColors.current
    val shape = RoundedCornerShape(TingyuRadii.MD)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = TingyuSpace.Space16, vertical = TingyuSpace.Space4)
            .clip(shape)
            .background(colors.surfaceRaised)
            .border(1.dp, colors.border, shape)
            .padding(TingyuSpace.Space16),
    ) {
        OverviewStat("歌曲", "$trackCount 首")
        Spacer(Modifier.height(TingyuSpace.Space8))
        OverviewStat("专辑", "$albumCount 张")
        Spacer(Modifier.height(TingyuSpace.Space8))
        OverviewStat("艺术家", "$artistCount 位")
        Spacer(Modifier.height(TingyuSpace.Space8))
        OverviewStat("总时长", totalLabel)
    }
}

@Composable
private fun OverviewStat(label: String, value: String) {
    val colors = LocalTingyuColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = TingyuType.Small,
            color = colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = TingyuType.Num,
            color = colors.textPrimary,
        )
    }
}

@Composable
private fun SearchAlbumRow(
    album: String,
    artist: String,
    coverModel: Any?,
    trackCount: Int,
    onClick: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = TingyuSpace.Space16),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TingyuCoverArt(
            model = coverModel,
            size = 44.dp,
            cornerRadius = TingyuRadii.SM,
            contentDescription = "$album 封面",
        )
        Spacer(Modifier.width(TingyuSpace.Space12))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = album,
                style = TingyuType.Body,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "$artist · $trackCount 首",
                style = TingyuType.NumSm,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.textTertiary,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SearchArtistRow(
    artist: String,
    coverModel: Any?,
    trackCount: Int,
    onClick: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = TingyuSpace.Space16),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (coverModel != null) {
            TingyuCoverArt(
                model = coverModel,
                size = 44.dp,
                cornerRadius = TingyuRadii.Full,
                contentDescription = null,
            )
        } else {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(TingyuRadii.Full))
                    .background(colors.surfaceSunken),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Person,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Spacer(Modifier.width(TingyuSpace.Space12))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = artist,
                style = TingyuType.Body,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "$trackCount 首歌曲",
                style = TingyuType.NumSm,
                color = colors.textSecondary,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.textTertiary,
            modifier = Modifier.size(20.dp),
        )
    }
}
