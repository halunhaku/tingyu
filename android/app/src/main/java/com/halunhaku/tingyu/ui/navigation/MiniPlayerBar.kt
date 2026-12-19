package com.halunhaku.tingyu.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.halunhaku.tingyu.domain.model.PlaybackState
import com.halunhaku.tingyu.ui.components.TingyuCoverArt
import com.halunhaku.tingyu.ui.screens.common.TingyuIconButton
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuRadii
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType

/**
 * Persistent mini player shown above the bottom navigation (compact) or at
 * the bottom of the content column (wide). Shows a hairlines + thin progress
 * bar, cover, title/artist and 48dp play/pause & next buttons.
 */
@Composable
fun MiniPlayerBar(
    playback: PlaybackState,
    onTogglePlay: () -> Unit,
    onSkipNext: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    val track = playback.currentTrack ?: return
    val duration = if (playback.durationMs > 0L) playback.durationMs else track.durationMs
    val fraction = if (duration > 0L) {
        (playback.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surface),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.border),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(colors.surfaceSunken),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(2.dp)
                    .background(colors.accent),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp)
                .clickable(onClickLabel = "打开播放页", onClick = onClick)
                .padding(start = TingyuSpace.Space12, end = TingyuSpace.Space4),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TingyuCoverArt(
                model = track.coverArtPath ?: track.coverArtUrl,
                size = 44.dp,
                cornerRadius = TingyuRadii.XS,
                contentDescription = null,
            )
            Spacer(Modifier.width(TingyuSpace.Space12))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = TingyuType.Body,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildString {
                        if (playback.isBuffering) append("缓冲中 · ")
                        append(track.artist.ifBlank { "未知艺术家" })
                    },
                    style = TingyuType.Small,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TingyuIconButton(
                icon = if (playback.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (playback.isPlaying) "暂停" else "播放",
                onClick = onTogglePlay,
                tint = colors.textPrimary,
            )
            TingyuIconButton(
                icon = Icons.Filled.SkipNext,
                contentDescription = "下一曲",
                onClick = onSkipNext,
                tint = colors.textSecondary,
            )
        }
    }
}
