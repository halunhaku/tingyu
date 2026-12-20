package com.halunhaku.tingyu.ui.screens.library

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.halunhaku.tingyu.data.db.AlbumSummary
import com.halunhaku.tingyu.data.db.ArtistSummary
import com.halunhaku.tingyu.data.db.PlaylistWithCount
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.di.AppContainer
import com.halunhaku.tingyu.ui.components.TingyuCoverArt
import com.halunhaku.tingyu.ui.components.TingyuEmptyState
import com.halunhaku.tingyu.ui.components.TingyuSquareCoverArt
import com.halunhaku.tingyu.ui.components.TingyuErrorState
import com.halunhaku.tingyu.ui.components.TingyuLoadingSkeleton
import com.halunhaku.tingyu.ui.components.TingyuTrackRow
import com.halunhaku.tingyu.ui.screens.common.ListUiState
import com.halunhaku.tingyu.ui.screens.common.TingyuChipButton
import com.halunhaku.tingyu.ui.screens.common.TingyuConfirmDialog
import com.halunhaku.tingyu.ui.screens.common.TingyuIconButton
import com.halunhaku.tingyu.ui.screens.common.TingyuPageHeader
import com.halunhaku.tingyu.ui.screens.common.TingyuSegmentedTabs
import com.halunhaku.tingyu.ui.screens.common.TingyuTextInputDialog
import com.halunhaku.tingyu.ui.screens.common.collectUiList
import com.halunhaku.tingyu.ui.screens.common.playShuffled
import com.halunhaku.tingyu.ui.screens.common.rememberActiveTrackState
import com.halunhaku.tingyu.ui.screens.common.rememberNotifier
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuRadii
import com.halunhaku.tingyu.ui.theme.TingyuSizes
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType
import kotlinx.coroutines.launch

private val LIBRARY_TABS = listOf("歌曲", "专辑", "艺术家", "喜欢", "歌单")

private const val TAB_TRACKS = 0
private const val TAB_ALBUMS = 1
private const val TAB_ARTISTS = 2
private const val TAB_FAVORITES = 3
private const val TAB_PLAYLISTS = 4

@Composable
fun LibraryScreen(
    container: AppContainer,
    onOpenAlbum: (album: String, artist: String) -> Unit,
    onOpenArtist: (artist: String) -> Unit,
    onOpenPlaylist: (playlistId: String) -> Unit,
    onOpenSources: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    val repository = container.libraryRepository
    val scope = rememberCoroutineScope()
    val notifier = rememberNotifier()

    var tabIndex by rememberSaveable { mutableIntStateOf(TAB_TRACKS) }
    var sortByTitle by rememberSaveable { mutableStateOf(false) }
    var actionTrack by remember { mutableStateOf<TrackEntity?>(null) }

    var showCreatePlaylist by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<PlaylistWithCount?>(null) }
    var deleteTarget by remember { mutableStateOf<PlaylistWithCount?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            TingyuPageHeader(
                title = "曲库",
                subtitle = "本地、WebDAV 与夸克网盘的音乐合集",
            )
            TingyuSegmentedTabs(
                tabs = LIBRARY_TABS,
                selectedIndex = tabIndex,
                onSelected = { tabIndex = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = TingyuSpace.Space8, bottom = TingyuSpace.Space4),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            when (tabIndex) {
                TAB_TRACKS -> TracksTab(
                    container = container,
                    sortByTitle = sortByTitle,
                    onToggleSort = { sortByTitle = !sortByTitle },
                    onOpenSources = onOpenSources,
                    onTrackAction = { actionTrack = it },
                )

                TAB_ALBUMS -> AlbumsTab(
                    container = container,
                    onOpenAlbum = onOpenAlbum,
                )

                TAB_ARTISTS -> ArtistsTab(
                    container = container,
                    onOpenArtist = onOpenArtist,
                )

                TAB_FAVORITES -> FavoritesTab(
                    container = container,
                    onTrackAction = { actionTrack = it },
                )

                else -> PlaylistsTab(
                    container = container,
                    onOpenPlaylist = onOpenPlaylist,
                    onCreatePlaylist = { showCreatePlaylist = true },
                    onRenamePlaylist = { renameTarget = it },
                    onDeletePlaylist = { deleteTarget = it },
                )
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

    if (showCreatePlaylist) {
        TingyuTextInputDialog(
            title = "新建歌单",
            initialValue = "",
            label = "歌单名称",
            confirmLabel = "创建",
            onDismiss = { showCreatePlaylist = false },
            onConfirm = { name ->
                showCreatePlaylist = false
                scope.launch {
                    repository.createPlaylist(name)
                        .onSuccess { notifier("已创建歌单「${it.name}」") }
                        .onFailure { notifier("创建失败：${it.message ?: "未知错误"}") }
                }
            },
        )
    }

    renameTarget?.let { target ->
        TingyuTextInputDialog(
            title = "重命名歌单",
            initialValue = target.name,
            label = "歌单名称",
            confirmLabel = "保存",
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                renameTarget = null
                scope.launch {
                    repository.renamePlaylist(target.id, name)
                        .onSuccess { notifier("已重命名为「$name」") }
                        .onFailure { notifier("重命名失败：${it.message ?: "未知错误"}") }
                }
            },
        )
    }

    deleteTarget?.let { target ->
        TingyuConfirmDialog(
            title = "删除歌单",
            message = "确定要删除歌单「${target.name}」吗？歌单中的歌曲不会被删除。",
            confirmLabel = "删除",
            destructive = true,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                deleteTarget = null
                scope.launch {
                    runCatching { repository.deletePlaylist(target.id) }
                        .onSuccess { notifier("已删除歌单「${target.name}」") }
                        .onFailure { notifier("删除失败：${it.message ?: "未知错误"}") }
                }
            },
        )
    }
}

// ---- Songs tab ------------------------------------------------------------

@Composable
private fun TracksTab(
    container: AppContainer,
    sortByTitle: Boolean,
    onToggleSort: () -> Unit,
    onOpenSources: () -> Unit,
    onTrackAction: (TrackEntity) -> Unit,
) {
    val colors = LocalTingyuColors.current
    val repository = container.libraryRepository
    val controller = container.playbackController
    val activeTrack by rememberActiveTrackState(controller)

    val tracksFlow = remember(repository, sortByTitle) {
        if (sortByTitle) repository.observeTracksByTitle() else repository.observeTracksByDateAdded()
    }
    val holder = collectUiList(tracksFlow, sortByTitle)
    val items = (holder.state as? ListUiState.Data)?.items.orEmpty()

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = TingyuSpace.Space16, vertical = TingyuSpace.Space4),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8),
        ) {
            TingyuChipButton(
                label = if (sortByTitle) "按歌名" else "按添加时间",
                icon = Icons.AutoMirrored.Filled.Sort,
                onClick = onToggleSort,
            )
            TingyuChipButton(
                label = "全部播放",
                icon = Icons.Filled.PlayArrow,
                filled = true,
                enabled = items.isNotEmpty(),
                onClick = { controller.playQueue(items, 0) },
            )
            TingyuChipButton(
                label = "随机",
                icon = Icons.Filled.Shuffle,
                enabled = items.isNotEmpty(),
                onClick = { playShuffled(controller, items) },
            )
        }

        when (val state = holder.state) {
            is ListUiState.Loading -> TingyuLoadingSkeleton(
                rows = 6,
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
                        title = "还没有歌曲",
                        message = "在「来源」中添加本地文件夹、WebDAV 或夸克网盘后，歌曲会出现在这里。",
                        icon = Icons.Filled.LibraryMusic,
                        actionLabel = "去添加来源",
                        onAction = onOpenSources,
                        modifier = Modifier.padding(top = TingyuSpace.Space24),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = TingyuSpace.Space4),
                        contentPadding = PaddingValues(bottom = TingyuSpace.Space8),
                    ) {
                        itemsIndexed(
                            state.items,
                            key = { _, track -> track.id },
                            contentType = { _, _ -> "track" },
                        ) { index, track ->
                            TingyuTrackRow(
                                track = track,
                                onClick = { controller.playQueue(state.items, index) },
                                onLongClick = { onTrackAction(track) },
                                onMoreClick = { onTrackAction(track) },
                                isCurrentTrack = activeTrack.currentTrackId == track.id,
                                isPlaying = activeTrack.isPlaying && activeTrack.currentTrackId == track.id,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---- Albums tab -----------------------------------------------------------

@Composable
private fun AlbumsTab(
    container: AppContainer,
    onOpenAlbum: (album: String, artist: String) -> Unit,
) {
    val repository = container.libraryRepository
    val albumsFlow = remember(repository) { repository.observeAlbums() }
    val holder = collectUiList(albumsFlow)

    when (val state = holder.state) {
        is ListUiState.Loading -> TingyuLoadingSkeleton(
            rows = 4,
            modifier = Modifier.padding(top = TingyuSpace.Space8),
        )

        is ListUiState.Error -> TingyuErrorState(
            title = "专辑加载失败",
            message = state.message,
            onRetry = holder.retry,
            modifier = Modifier.padding(horizontal = TingyuSpace.Space8, vertical = TingyuSpace.Space16),
        )

        is ListUiState.Data -> {
            if (state.items.isEmpty()) {
                TingyuEmptyState(
                    title = "还没有专辑",
                    message = "添加音乐来源并完成同步后，专辑会按艺术家聚合展示。",
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    modifier = Modifier.padding(top = TingyuSpace.Space24),
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 156.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = TingyuSpace.Space16, vertical = TingyuSpace.Space12),
                    horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space12),
                    verticalArrangement = Arrangement.spacedBy(TingyuSpace.Space16),
                ) {
                    gridItems(
                        state.items,
                        key = { album -> "${album.name}\u0000${album.artist}" },
                        contentType = { "album" },
                    ) { album ->
                        AlbumGridCard(album = album, onClick = { onOpenAlbum(album.name, album.artist) })
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumGridCard(
    album: AlbumSummary,
    onClick: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(TingyuRadii.MD))
            .clickable(onClick = onClick)
            .padding(bottom = TingyuSpace.Space4),
    ) {
        TingyuSquareCoverArt(
            model = album.coverArtPath ?: album.coverArtUrl,
            cornerRadius = TingyuRadii.MD,
            contentDescription = "${album.name} 封面",
        )
        Spacer(Modifier.height(TingyuSpace.Space8))
        Text(
            text = album.name,
            style = TingyuType.Caption,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "${album.artist} · ${album.trackCount} 首",
            style = TingyuType.NumSm,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ---- Artists tab ----------------------------------------------------------

@Composable
private fun ArtistsTab(
    container: AppContainer,
    onOpenArtist: (artist: String) -> Unit,
) {
    val colors = LocalTingyuColors.current
    val repository = container.libraryRepository
    val artistsFlow = remember(repository) { repository.observeArtists() }
    val holder = collectUiList(artistsFlow)

    when (val state = holder.state) {
        is ListUiState.Loading -> TingyuLoadingSkeleton(
            rows = 5,
            modifier = Modifier.padding(top = TingyuSpace.Space8),
        )

        is ListUiState.Error -> TingyuErrorState(
            title = "艺术家加载失败",
            message = state.message,
            onRetry = holder.retry,
            modifier = Modifier.padding(horizontal = TingyuSpace.Space8, vertical = TingyuSpace.Space16),
        )

        is ListUiState.Data -> {
            if (state.items.isEmpty()) {
                TingyuEmptyState(
                    title = "还没有艺术家",
                    message = "添加音乐来源并完成同步后，艺术家会出现在这里。",
                    icon = Icons.Filled.LibraryMusic,
                    modifier = Modifier.padding(top = TingyuSpace.Space24),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = TingyuSpace.Space8,
                        end = TingyuSpace.Space8,
                        top = TingyuSpace.Space4,
                        bottom = TingyuSpace.Space8,
                    ),
                ) {
                    items(
                        state.items,
                        key = { it.name },
                        contentType = { "artist" },
                    ) { artist ->
                        ArtistRow(artist = artist, onClick = { onOpenArtist(artist.name) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistRow(
    artist: ArtistSummary,
    onClick: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(TingyuRadii.MD))
            .clickable(onClick = onClick)
            .padding(horizontal = TingyuSpace.Space8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TingyuCoverArt(
            model = artist.coverArtPath ?: artist.coverArtUrl,
            size = 44.dp,
            cornerRadius = TingyuRadii.Full,
            contentDescription = null,
        )
        Spacer(Modifier.width(TingyuSpace.Space12))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = artist.name,
                style = TingyuType.Body,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${artist.albumCount} 张专辑 · ${artist.trackCount} 首",
                style = TingyuType.Small,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.textTertiary,
            modifier = Modifier.size(TingyuSizes.IconNormal),
        )
    }
}

// ---- Favorites tab --------------------------------------------------------

@Composable
private fun FavoritesTab(
    container: AppContainer,
    onTrackAction: (TrackEntity) -> Unit,
) {
    val colors = LocalTingyuColors.current
    val repository = container.libraryRepository
    val controller = container.playbackController
    val activeTrack by rememberActiveTrackState(controller)

    val favoritesFlow = remember(repository) { repository.observeFavorites() }
    val holder = collectUiList(favoritesFlow)
    val items = (holder.state as? ListUiState.Data)?.items.orEmpty()

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = TingyuSpace.Space16, vertical = TingyuSpace.Space4),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8),
        ) {
            TingyuChipButton(
                label = "播放全部",
                icon = Icons.Filled.PlayArrow,
                filled = true,
                enabled = items.isNotEmpty(),
                onClick = { controller.playQueue(items, 0) },
            )
            TingyuChipButton(
                label = "随机播放",
                icon = Icons.Filled.Shuffle,
                enabled = items.isNotEmpty(),
                onClick = { playShuffled(controller, items) },
            )
        }

        when (val state = holder.state) {
            is ListUiState.Loading -> TingyuLoadingSkeleton(
                rows = 5,
                modifier = Modifier.padding(top = TingyuSpace.Space8),
            )

            is ListUiState.Error -> TingyuErrorState(
                title = "收藏加载失败",
                message = state.message,
                onRetry = holder.retry,
                modifier = Modifier.padding(horizontal = TingyuSpace.Space8, vertical = TingyuSpace.Space16),
            )

            is ListUiState.Data -> {
                if (state.items.isEmpty()) {
                    TingyuEmptyState(
                        title = "还没有收藏的歌曲",
                        message = "在歌曲的「更多」菜单中点击「加入收藏」，喜欢的歌会出现在这里。",
                        icon = Icons.Filled.Favorite,
                        modifier = Modifier.padding(top = TingyuSpace.Space24),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = TingyuSpace.Space4),
                        contentPadding = PaddingValues(bottom = TingyuSpace.Space8),
                    ) {
                        itemsIndexed(
                            state.items,
                            key = { _, track -> track.id },
                            contentType = { _, _ -> "track" },
                        ) { index, track ->
                            TingyuTrackRow(
                                track = track,
                                onClick = { controller.playQueue(state.items, index) },
                                onLongClick = { onTrackAction(track) },
                                onMoreClick = { onTrackAction(track) },
                                isCurrentTrack = activeTrack.currentTrackId == track.id,
                                isPlaying = activeTrack.isPlaying && activeTrack.currentTrackId == track.id,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---- Playlists tab --------------------------------------------------------

@Composable
private fun PlaylistsTab(
    container: AppContainer,
    onOpenPlaylist: (playlistId: String) -> Unit,
    onCreatePlaylist: () -> Unit,
    onRenamePlaylist: (PlaylistWithCount) -> Unit,
    onDeletePlaylist: (PlaylistWithCount) -> Unit,
) {
    val colors = LocalTingyuColors.current
    val repository = container.libraryRepository
    val playlistsFlow = remember(repository) { repository.observePlaylists() }
    val holder = collectUiList(playlistsFlow)

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = TingyuSpace.Space16, vertical = TingyuSpace.Space4),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "歌单",
                style = TingyuType.H3,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            TingyuChipButton(
                label = "新建歌单",
                icon = Icons.Filled.Add,
                filled = true,
                onClick = onCreatePlaylist,
            )
        }

        when (val state = holder.state) {
            is ListUiState.Loading -> TingyuLoadingSkeleton(
                rows = 4,
                modifier = Modifier.padding(top = TingyuSpace.Space8),
            )

            is ListUiState.Error -> TingyuErrorState(
                title = "歌单加载失败",
                message = state.message,
                onRetry = holder.retry,
                modifier = Modifier.padding(horizontal = TingyuSpace.Space8, vertical = TingyuSpace.Space16),
            )

            is ListUiState.Data -> {
                if (state.items.isEmpty()) {
                    TingyuEmptyState(
                        title = "还没有歌单",
                        message = "把喜欢的歌曲整理成歌单，随时一键播放。",
                        icon = Icons.AutoMirrored.Filled.QueueMusic,
                        actionLabel = "新建歌单",
                        onAction = onCreatePlaylist,
                        modifier = Modifier.padding(top = TingyuSpace.Space24),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = TingyuSpace.Space8,
                            end = TingyuSpace.Space8,
                            top = TingyuSpace.Space4,
                            bottom = TingyuSpace.Space8,
                        ),
                    ) {
                        items(
                            state.items,
                            key = { it.id },
                            contentType = { "playlist" },
                        ) { playlist ->
                            PlaylistRow(
                                playlist = playlist,
                                onClick = { onOpenPlaylist(playlist.id) },
                                onRename = { onRenamePlaylist(playlist) },
                                onDelete = { onDeletePlaylist(playlist) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistRow(
    playlist: PlaylistWithCount,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    var menuOpen by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(TingyuRadii.MD)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(shape)
            .clickable(onClick = onClick)
            .padding(start = TingyuSpace.Space8, end = TingyuSpace.Space4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(TingyuRadii.SM))
                .background(colors.surfaceSunken),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(TingyuSizes.IconNormal),
            )
        }
        Spacer(Modifier.width(TingyuSpace.Space12))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlist.name,
                style = TingyuType.Body,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${playlist.trackCount} 首歌曲",
                style = TingyuType.NumSm,
                color = colors.textSecondary,
            )
        }
        Box {
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier.size(TingyuSizes.TouchTargetMin),
            ) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = "歌单「${playlist.name}」的更多操作",
                    tint = colors.textSecondary,
                )
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = colors.surfaceRaised,
            ) {
                DropdownMenuItem(
                    text = { Text("重命名", style = TingyuType.Body, color = colors.textPrimary) },
                    leadingIcon = {
                        Icon(Icons.Filled.Edit, contentDescription = null, tint = colors.textSecondary)
                    },
                    onClick = {
                        menuOpen = false
                        onRename()
                    },
                )
                DropdownMenuItem(
                    text = { Text("删除", style = TingyuType.Body, color = colors.danger) },
                    leadingIcon = {
                        Icon(Icons.Filled.Delete, contentDescription = null, tint = colors.danger)
                    },
                    onClick = {
                        menuOpen = false
                        onDelete()
                    },
                )
            }
        }
    }
}
