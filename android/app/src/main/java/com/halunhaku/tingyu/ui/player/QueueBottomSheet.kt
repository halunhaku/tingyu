package com.halunhaku.tingyu.ui.player

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.domain.model.PlaybackState
import com.halunhaku.tingyu.ui.components.TingyuCoverArt
import com.halunhaku.tingyu.ui.components.TingyuEmptyState
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuRadii
import com.halunhaku.tingyu.ui.theme.TingyuSizes
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType

/**
 * Play queue sheet: highlights the current track, taps switch tracks, and
 * each row can be moved up/down or removed from the queue.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueBottomSheet(
    playback: PlaybackState,
    onPlayAt: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val queue = playback.queue

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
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
                .padding(bottom = TingyuSpace.Space8),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = TingyuSpace.Space20, end = TingyuSpace.Space20, top = TingyuSpace.Space4, bottom = TingyuSpace.Space8),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "播放队列",
                    style = TingyuType.H3,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.width(TingyuSpace.Space8))
                Text(
                    text = "${queue.size} 首",
                    style = TingyuType.NumSm,
                    color = colors.textTertiary,
                )
            }

            if (queue.isEmpty()) {
                TingyuEmptyState(
                    title = "播放队列为空",
                    message = "从曲库中选择歌曲开始播放。",
                    modifier = Modifier.padding(vertical = TingyuSpace.Space24),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                ) {
                    itemsIndexed(queue, key = { index, _ -> index }) { index, track ->
                        QueueRow(
                            track = track,
                            index = index,
                            isCurrent = index == playback.currentIndex,
                            isPlaying = index == playback.currentIndex && playback.isPlaying,
                            canMoveUp = index > 0,
                            canMoveDown = index < queue.lastIndex,
                            onClick = { onPlayAt(index) },
                            onMoveUp = { onMove(index, index - 1) },
                            onMoveDown = { onMove(index, index + 1) },
                            onRemove = { onRemove(index) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueRow(
    track: TrackEntity,
    index: Int,
    isCurrent: Boolean,
    isPlaying: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onClick: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(if (isCurrent) colors.selected else colors.surface)
            .clickable(onClick = onClick)
            .padding(start = TingyuSpace.Space16, end = TingyuSpace.Space4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TingyuCoverArt(
            model = track.coverArtPath ?: track.coverArtUrl,
            size = 40.dp,
            cornerRadius = TingyuRadii.XS,
            contentDescription = null,
        )
        Spacer(Modifier.width(TingyuSpace.Space10))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = TingyuType.Body,
                color = if (isCurrent) colors.accent else colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = buildString {
                    if (isCurrent) {
                        append(if (isPlaying) "播放中 · " else "已暂停 · ")
                    }
                    append(track.artist.ifBlank { "未知艺术家" })
                },
                style = TingyuType.Small,
                color = if (isCurrent) colors.accent else colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(
            onClick = onMoveUp,
            enabled = canMoveUp,
            modifier = Modifier.size(TingyuSizes.TouchTargetMin),
        ) {
            Icon(
                imageVector = Icons.Filled.KeyboardArrowUp,
                contentDescription = "上移「${track.title}」",
                tint = if (canMoveUp) colors.textSecondary else colors.textDisabled,
            )
        }
        IconButton(
            onClick = onMoveDown,
            enabled = canMoveDown,
            modifier = Modifier.size(TingyuSizes.TouchTargetMin),
        ) {
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = "下移「${track.title}」",
                tint = if (canMoveDown) colors.textSecondary else colors.textDisabled,
            )
        }
        IconButton(
            onClick = onRemove,
            modifier = Modifier.size(TingyuSizes.TouchTargetMin),
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "从队列移除「${track.title}」",
                tint = colors.textSecondary,
            )
        }
    }
}
