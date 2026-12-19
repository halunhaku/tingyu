package com.halunhaku.tingyu.ui.screens.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.halunhaku.tingyu.data.db.PlaylistWithCount
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.di.AppContainer
import com.halunhaku.tingyu.ui.components.TingyuEmptyState
import com.halunhaku.tingyu.ui.components.TingyuErrorState
import com.halunhaku.tingyu.ui.components.TingyuLoadingSkeleton
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType
import kotlinx.coroutines.launch

/**
 * Playlist chooser used by TrackActionSheet and the Now Playing "加入歌单"
 * menu. Lists playlists with live counts and lets the user create a new one
 * (which the track is then added to).
 */
@Composable
fun PlaylistPickerPanel(
    container: AppContainer,
    track: TrackEntity,
    onAdded: (playlistName: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    val repository = container.libraryRepository
    val scope = rememberCoroutineScope()
    val notifier = rememberNotifier()
    val playlistsFlow = remember(repository) { repository.observePlaylists() }
    val holder = collectUiList(playlistsFlow)
    var showCreateDialog by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = TingyuSpace.Space20, end = TingyuSpace.Space16, bottom = TingyuSpace.Space4),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "添加到歌单",
                style = TingyuType.H3,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            TingyuChipButton(
                label = "新建歌单",
                icon = Icons.Filled.Add,
                onClick = { showCreateDialog = true },
            )
        }

        when (val state = holder.state) {
            is ListUiState.Loading -> TingyuLoadingSkeleton(rows = 3)

            is ListUiState.Error -> TingyuErrorState(
                title = "歌单加载失败",
                message = state.message,
                onRetry = holder.retry,
                modifier = Modifier.padding(horizontal = TingyuSpace.Space16, vertical = TingyuSpace.Space8),
            )

            is ListUiState.Data -> {
                if (state.items.isEmpty()) {
                    TingyuEmptyState(
                        title = "还没有歌单",
                        message = "新建一个歌单来收藏这首歌。",
                        icon = Icons.AutoMirrored.Filled.QueueMusic,
                        actionLabel = "新建歌单",
                        onAction = { showCreateDialog = true },
                        modifier = Modifier.padding(vertical = TingyuSpace.Space16),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                        contentPadding = PaddingValues(bottom = TingyuSpace.Space8),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(state.items, key = { it.id }) { playlist ->
                            PlaylistPickerRow(
                                playlist = playlist,
                                onClick = {
                                    scope.launch {
                                        repository.addTracksToPlaylist(playlist.id, listOf(track.id))
                                            .onSuccess { onAdded(playlist.name) }
                                            .onFailure { notifier("添加失败：${it.message ?: "未知错误"}") }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        TingyuTextInputDialog(
            title = "新建歌单",
            initialValue = "",
            label = "歌单名称",
            confirmLabel = "创建",
            onDismiss = { showCreateDialog = false },
            onConfirm = { name ->
                showCreateDialog = false
                scope.launch {
                    repository.createPlaylist(name)
                        .onSuccess { playlist ->
                            val added = repository.addTracksToPlaylist(playlist.id, listOf(track.id))
                            if (added.isSuccess) {
                                onAdded(playlist.name)
                            } else {
                                notifier("歌单已创建，但添加歌曲失败：${added.exceptionOrNull()?.message ?: "未知错误"}")
                            }
                        }
                        .onFailure { notifier("创建失败：${it.message ?: "未知错误"}") }
                }
            },
        )
    }
}

@Composable
private fun PlaylistPickerRow(
    playlist: PlaylistWithCount,
    onClick: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = TingyuSpace.Space20),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.QueueMusic,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.size(TingyuSpace.Space12))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlist.name,
                style = TingyuType.Body,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${playlist.trackCount} 首",
                style = TingyuType.NumSm,
                color = colors.textTertiary,
            )
        }
    }
}
