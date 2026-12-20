package com.halunhaku.tingyu.ui.components

import android.content.Context
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode as AnimationRepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.sources.CoverCache
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuMotion
import com.halunhaku.tingyu.ui.theme.TingyuRadii
import com.halunhaku.tingyu.ui.theme.TingyuSizes
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType
import com.halunhaku.tingyu.ui.theme.tingyuElevation
import java.io.File

/**
 * Cover artwork with the design's fixed placeholder: same corner radius and
 * the same "note on coverPlaceholder" tile for a missing or failed image.
 * Never stretches: artwork is cropped to fill a 1:1 box.
 */
@Composable
fun TingyuCoverArt(
    model: Any?,
    modifier: Modifier = Modifier,
    size: Dp = TingyuSizes.TrackRowCover,
    cornerRadius: Dp = TingyuRadii.SM,
    contentDescription: String? = null,
) {
    val colors = LocalTingyuColors.current
    val context = LocalContext.current
    val sizePx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(1) }
    val resolvedModel = remember(model, context) { resolveCoverModel(context, model) }
    val imageRequest = remember(resolvedModel, sizePx, context) {
        if (resolvedModel == null || (resolvedModel is String && resolvedModel.isBlank())) {
            null
        } else {
            ImageRequest.Builder(context)
                .data(resolvedModel)
                .size(sizePx, sizePx)
                .crossfade(false)
                .build()
        }
    }
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(colors.coverPlaceholder),
        contentAlignment = Alignment.Center,
    ) {
        CoverPlaceholderGlyph(colors.textTertiary)
        if (imageRequest != null) {
            AsyncImage(
                model = imageRequest,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * Square cover that fills the width of its slot.
 *
 * Equivalent to `TingyuCoverArt` at the slot's width, but without wrapping a
 * `BoxWithConstraints` (`SubcomposeLayout`) around every card: the square is
 * resolved by a plain `fillMaxWidth().aspectRatio(1f)` modifier, so scrolling
 * a grid of albums never triggers a second subcomposition per card.
 */
@Composable
fun TingyuSquareCoverArt(
    model: Any?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = TingyuRadii.MD,
    contentDescription: String? = null,
    decodeSizePx: Int = 480,
) {
    val colors = LocalTingyuColors.current
    val context = LocalContext.current
    val resolvedModel = remember(model, context) { resolveCoverModel(context, model) }
    val imageRequest = remember(resolvedModel, decodeSizePx, context) {
        if (resolvedModel == null || (resolvedModel is String && resolvedModel.isBlank())) {
            null
        } else {
            ImageRequest.Builder(context)
                .data(resolvedModel)
                .size(decodeSizePx, decodeSizePx)
                .crossfade(false)
                .build()
        }
    }
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(shape)
            .background(colors.coverPlaceholder),
        contentAlignment = Alignment.Center,
    ) {
        CoverPlaceholderGlyph(colors.textTertiary)
        if (imageRequest != null) {
            AsyncImage(
                model = imageRequest,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * Content-addressed covers are stored as bare file names under
 * `filesDir/covers`; remote covers are URLs. Map bare names to a local [File]
 * so Coil can load both kinds through the same model slot.
 */
private fun resolveCoverModel(context: Context, model: Any?): Any? {
    if (model !is String) return model
    val text = model.trim()
    if (text.isEmpty()) return null
    if (text.contains("://") || text.startsWith("content:") || text.startsWith("file:")) return text
    return if (text.startsWith("/")) {
        File(text)
    } else {
        File(File(context.filesDir, CoverCache.DIR_NAME), text)
    }
}

@Composable
private fun CoverPlaceholderGlyph(tint: Color) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Icon(
            imageVector = Icons.Filled.MusicNote,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(TingyuSizes.IconNormal),
        )
    }
}

/**
 * One track row for the mobile list.
 *
 * - minimum height 56.dp, wrapping taller when text scales;
 * - the trailing "more" button keeps a 48.dp touch target;
 * - the current track is tinted with the accent colour and carries a
 *   playing state description instead of relying on colour alone.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TingyuTrackRow(
    track: TrackEntity,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onMoreClick: (() -> Unit)? = null,
    isCurrentTrack: Boolean = false,
    isPlaying: Boolean = false,
    showDuration: Boolean = true,
) {
    val colors = LocalTingyuColors.current
    val titleColor = if (isCurrentTrack) colors.accent else colors.textPrimary
    val subtitle = remember(track.artist, track.album) { subtitleFor(track) }
    val durationLabel = remember(track.durationMs) { formatDurationMs(track.durationMs) }
    val stateText = when {
        !isCurrentTrack -> null
        isPlaying -> "播放中"
        else -> "当前曲目"
    }
    val rowModifier = modifier
        .fillMaxWidth()
        .heightIn(min = TingyuSizes.TrackRowMinHeight)
        .background(if (isCurrentTrack) colors.selected else Color.Transparent)
        .combinedClickable(
            onClick = onClick,
            onLongClick = onLongClick,
        )
        .semantics {
            contentDescription = "${track.title}，${track.artist}"
            if (stateText != null) stateDescription = stateText
        }
        .padding(start = TingyuSpace.Space12, end = TingyuSpace.Space4, top = TingyuSpace.Space6, bottom = TingyuSpace.Space6)

    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TingyuCoverArt(
            model = track.coverArtPath ?: track.coverArtUrl,
            size = TingyuSizes.TrackRowCover,
            cornerRadius = TingyuRadii.XS,
            contentDescription = null,
        )
        Spacer(Modifier.width(TingyuSpace.Space12))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = track.title,
                style = TingyuType.Body,
                color = titleColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isCurrentTrack) {
                    Icon(
                        imageVector = Icons.Filled.GraphicEq,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(TingyuSizes.IconInline),
                    )
                    Spacer(Modifier.width(TingyuSpace.Space4))
                }
                Text(
                    text = subtitle,
                    style = TingyuType.Small,
                    color = if (isCurrentTrack) colors.accent else colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (showDuration) {
            Spacer(Modifier.width(TingyuSpace.Space8))
            Text(
                text = durationLabel,
                style = TingyuType.Num,
                color = colors.textTertiary,
                maxLines = 1,
            )
        }
        Box(
            modifier = Modifier.size(TingyuSizes.TouchTargetMin),
            contentAlignment = Alignment.Center,
        ) {
            if (onMoreClick != null) {
                IconButton(
                    onClick = onMoreClick,
                    modifier = Modifier.size(TingyuSizes.TouchTargetMin),
                ) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = "更多操作",
                        tint = colors.textSecondary,
                    )
                }
            }
        }
    }
}

private fun subtitleFor(track: TrackEntity): String {
    val artist = track.artist.ifBlank { "未知艺术家" }
    val album = track.album.ifBlank { null }
    return if (album == null) artist else "$artist · $album"
}

/** m:ss (or h:mm:ss for long tracks) with tabular figures. */
fun formatDurationMs(ms: Long): String {
    if (ms <= 0L) return "--:--"
    val totalSeconds = ms / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

/** Empty state: icon tile, one title, optional explanation and action. */
@Composable
fun TingyuEmptyState(
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    icon: ImageVector = Icons.Filled.MusicNote,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = LocalTingyuColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(TingyuSpace.Space32),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(TingyuSizes.EmptyIcon)
                .clip(CircleShape)
                .background(colors.surfaceSunken),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(TingyuSpace.Space24),
            )
        }
        Spacer(Modifier.height(TingyuSpace.Space16))
        Text(
            text = title,
            style = TingyuType.H3,
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
        )
        if (!message.isNullOrBlank()) {
            Spacer(Modifier.height(TingyuSpace.Space8))
            Text(
                text = message,
                style = TingyuType.Body,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
            )
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(TingyuSpace.Space20))
            Button(onClick = onAction) {
                Text(text = actionLabel, style = TingyuType.Label)
            }
        }
    }
}

/**
 * Error state: raised card with a hairline border (no shadow in dark mode),
 * the error message and a retry action when the caller can retry.
 */
@Composable
fun TingyuErrorState(
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    retryLabel: String = "重试",
    onRetry: (() -> Unit)? = null,
) {
    val colors = LocalTingyuColors.current
    val shape = RoundedCornerShape(TingyuRadii.MD)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(TingyuSpace.Space20)
            .border(1.dp, colors.border, shape)
            .background(colors.surfaceRaised, shape)
            .padding(TingyuSpace.Space24),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Filled.ErrorOutline,
            contentDescription = null,
            tint = colors.danger,
            modifier = Modifier.size(TingyuSpace.Space32),
        )
        Spacer(Modifier.height(TingyuSpace.Space12))
        Text(
            text = title,
            style = TingyuType.H3,
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
        )
        if (!message.isNullOrBlank()) {
            Spacer(Modifier.height(TingyuSpace.Space8))
            Text(
                text = message,
                style = TingyuType.Small,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
            )
        }
        if (onRetry != null) {
            Spacer(Modifier.height(TingyuSpace.Space16))
            OutlinedButton(onClick = onRetry) {
                Text(text = retryLabel, style = TingyuType.Label)
            }
        }
    }
}

/**
 * Loading skeleton: pulsing placeholder rows (cover + two text bars), using
 * the palette's skeletonBase / skeletonHighlight tokens.
 */
@Composable
fun TingyuLoadingSkeleton(
    modifier: Modifier = Modifier,
    rows: Int = 6,
) {
    val colors = LocalTingyuColors.current
    val transition = rememberInfiniteTransition(label = "tingyu-skeleton")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = TingyuMotion.ShimmerMs.toInt(), easing = LinearEasing),
            repeatMode = AnimationRepeatMode.Reverse,
        ),
        label = "tingyu-skeleton-pulse",
    )
    val blockColor = lerp(colors.skeletonBase, colors.skeletonHighlight, pulse)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = "正在加载" }
            .padding(horizontal = TingyuSpace.Space12),
    ) {
        repeat(rows) { index ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = TingyuSizes.TrackRowMinHeight)
                    .padding(vertical = TingyuSpace.Space8),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TingyuSkeletonBlock(
                    modifier = Modifier.size(TingyuSizes.TrackRowCover),
                    color = blockColor,
                    cornerRadius = TingyuRadii.XS,
                )
                Spacer(Modifier.width(TingyuSpace.Space12))
                Column(modifier = Modifier.weight(1f)) {
                    TingyuSkeletonBlock(
                        modifier = Modifier
                            .fillMaxWidth(if (index % 2 == 0) 0.55f else 0.42f)
                            .height(TingyuSpace.Space12),
                        color = blockColor,
                    )
                    Spacer(Modifier.height(TingyuSpace.Space8))
                    TingyuSkeletonBlock(
                        modifier = Modifier
                            .fillMaxWidth(0.3f)
                            .height(TingyuSpace.Space8),
                        color = blockColor,
                    )
                }
                Spacer(Modifier.width(TingyuSpace.Space8))
                TingyuSkeletonBlock(
                    modifier = Modifier
                        .width(TingyuSpace.Space40)
                        .height(TingyuSpace.Space10),
                    color = blockColor,
                )
            }
        }
    }
}

@Composable
private fun TingyuSkeletonBlock(
    modifier: Modifier,
    color: Color,
    cornerRadius: Dp = TingyuRadii.XS,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(color),
    )
}
