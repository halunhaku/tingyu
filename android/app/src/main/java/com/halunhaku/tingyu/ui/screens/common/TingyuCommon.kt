package com.halunhaku.tingyu.ui.screens.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.data.repository.LibraryRepository
import com.halunhaku.tingyu.data.repository.Timestamps
import com.halunhaku.tingyu.domain.model.EnrichResult
import com.halunhaku.tingyu.domain.model.PlaybackController
import com.halunhaku.tingyu.domain.model.PlaybackError
import com.halunhaku.tingyu.domain.model.SourceKind
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuRadii
import com.halunhaku.tingyu.ui.theme.TingyuSizes
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

// ---- Composition locals shared by the whole UI shell ----------------------

/** Snackbar host the screens post non-blocking notices to. */
val LocalTingyuSnackbar = staticCompositionLocalOf { SnackbarHostState() }

/** App-lifetime scope: survives tab switches, used for source sync and toasts. */
val LocalTingyuAppScope = staticCompositionLocalOf<CoroutineScope> {
    CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
}

/**
 * Opens the full-screen Quark wizard hosted at the app root so it shares the
 * activity's edge-to-edge window and real system-bar insets.
 */
val LocalQuarkWizardOpener = staticCompositionLocalOf<() -> Unit> { {} }

/**
 * Opens the full-screen remote Tingyu Server management center at the app
 * root for the given local `tingyu_server` source ID.
 */
val LocalTingyuServerManagerOpener = staticCompositionLocalOf<(String) -> Unit> { {} }

/**
 * Opens the full-screen "匹配歌曲与歌词" workbench at the app root for a
 * track (desktop MatchDialog parity, safe from MIUI gesture bars / IME).
 */
val LocalTrackMatchOpener = staticCompositionLocalOf<(TrackEntity) -> Unit> { {} }

@Composable
fun rememberNotifier(): (String) -> Unit {
    val scope = LocalTingyuAppScope.current
    val host = LocalTingyuSnackbar.current
    return remember(scope, host) {
        { message ->
            scope.launch {
                host.currentSnackbarData?.dismiss()
                host.showSnackbar(message = message, duration = SnackbarDuration.Short)
            }
        }
    }
}

// ---- Flow -> UI state with loading / error / data -------------------------

sealed interface ListUiState<out T> {
    data object Loading : ListUiState<Nothing>

    data class Error(val message: String) : ListUiState<Nothing>

    data class Data<T>(val items: List<T>) : ListUiState<T>
}

class UiListHolder<T>(
    val state: ListUiState<T>,
    val retry: () -> Unit,
)

/**
 * Collects a cold repository flow into a [ListUiState] without subscribing a
 * new coroutine on every recomposition: the subscription only restarts when
 * [keys] change or [UiListHolder.retry] is invoked.
 */
@Composable
fun <T> collectUiList(flow: Flow<List<T>>, vararg keys: Any?): UiListHolder<T> {
    var retryCount by remember { mutableIntStateOf(0) }
    val latestFlow by rememberUpdatedState(flow)
    val state by produceState<ListUiState<T>>(
        initialValue = ListUiState.Loading,
        retryCount,
        *keys,
    ) {
        value = ListUiState.Loading
        try {
            latestFlow.collect { value = ListUiState.Data(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            value = ListUiState.Error(e.message?.takeIf { it.isNotBlank() } ?: "读取数据失败")
        }
    }
    val retry = remember { { retryCount += 1 } }
    return remember(state, retry) { UiListHolder(state, retry) }
}

// ---- Playback play-state isolation ----------------------------------------

/**
 * Only the two playback fields a track list row actually renders.
 *
 * Collecting the full [com.halunhaku.tingyu.domain.model.PlaybackState] in a
 * screen observes `positionMs`/`durationMs` ticks (4-5 Hz while playing) and
 * recomposes the whole screen and every visible list row. Mapping the flow to
 * this tiny immutable snapshot with `distinctUntilChanged` keeps those ticks
 * out of the list screens entirely.
 */
@Immutable
data class ActiveTrackState(
    val currentTrackId: String? = null,
    val isPlaying: Boolean = false,
)

@Composable
fun rememberActiveTrackState(controller: PlaybackController): State<ActiveTrackState> =
    remember(controller) {
        controller.state
            .map { ActiveTrackState(it.currentTrack?.id, it.isPlaying) }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = ActiveTrackState(
            currentTrackId = controller.state.value.currentTrack?.id,
            isPlaying = controller.state.value.isPlaying,
        ),
    )

// ---- Buttons, badges, tabs ------------------------------------------------

@Composable
fun TingyuIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalTingyuColors.current.textSecondary,
    enabled: Boolean = true,
) {
    val colors = LocalTingyuColors.current
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(TingyuSizes.TouchTargetMin),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else colors.textDisabled,
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
fun TingyuChipButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    filled: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = LocalTingyuColors.current
    val shape = RoundedCornerShape(TingyuRadii.Full)
    val background = when {
        !enabled -> colors.surfaceSunken
        filled -> colors.accent
        else -> colors.surfaceRaised
    }
    val contentColor = when {
        !enabled -> colors.textDisabled
        filled -> colors.onAccent
        else -> colors.textPrimary
    }
    val borderColor = when {
        filled -> Color.Transparent
        enabled -> colors.border
        else -> colors.border.copy(alpha = 0.5f)
    }
    Box(
        modifier = modifier
            .heightIn(min = TingyuSizes.TouchTargetMin)
            .clip(RoundedCornerShape(TingyuRadii.Full))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .clip(shape)
                .background(background)
                .border(1.dp, borderColor, shape)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(TingyuSpace.Space6))
            }
            Text(
                text = label,
                style = TingyuType.Label,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun TingyuBadge(
    text: String,
    modifier: Modifier = Modifier,
    tint: Color = LocalTingyuColors.current.accent,
    container: Color = LocalTingyuColors.current.accentSoft,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(TingyuRadii.XS))
            .background(container)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = TingyuType.Label,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun TingyuSegmentedTabs(
    tabs: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val shape = RoundedCornerShape(TingyuRadii.Full)
            Box(
                modifier = Modifier
                    .padding(horizontal = 2.dp)
                    .heightIn(min = TingyuSizes.TouchTargetMin)
                    .clip(shape)
                    .selectable(selected = selected, onClick = { onSelected(index) }, role = Role.Tab),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .clip(shape)
                        .background(if (selected) colors.accentSoft else Color.Transparent)
                        .border(
                            1.dp,
                            if (selected) colors.accent.copy(alpha = 0.35f) else Color.Transparent,
                            shape,
                        )
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = label,
                        style = TingyuType.Label,
                        color = if (selected) colors.accent else colors.textSecondary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

// ---- Headers and rows -----------------------------------------------------

/** Page header used by the four top-level tabs; respects the status bar. */
@Composable
fun TingyuPageHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = LocalTingyuColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = TingyuSpace.Space20, end = TingyuSpace.Space8, top = TingyuSpace.Space16),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = TingyuType.H1, color = colors.textPrimary)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = TingyuType.Small,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        actions()
    }
}

/** Secondary page top bar with a 48dp back button and status bar padding. */
@Composable
fun TingyuBackTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = LocalTingyuColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .heightIn(min = 56.dp)
            .padding(start = TingyuSpace.Space4, end = TingyuSpace.Space8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TingyuIconButton(
            icon = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = "返回",
            onClick = onBack,
            tint = colors.textPrimary,
        )
        Text(
            text = title,
            style = TingyuType.H3,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = TingyuSpace.Space4),
        )
        actions()
    }
}

@Composable
fun TingyuActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    tint: Color = LocalTingyuColors.current.textSecondary,
    labelColor: Color = LocalTingyuColors.current.textPrimary,
    enabled: Boolean = true,
) {
    val colors = LocalTingyuColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = TingyuSpace.Space12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) tint else colors.textDisabled,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(TingyuSpace.Space16))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = TingyuType.Body,
                color = if (enabled) labelColor else colors.textDisabled,
            )
            if (!supportingText.isNullOrBlank()) {
                Text(
                    text = supportingText,
                    style = TingyuType.Small,
                    color = colors.textTertiary,
                )
            }
        }
    }
}

@Composable
fun TingyuSectionLabel(text: String, modifier: Modifier = Modifier) {
    val colors = LocalTingyuColors.current
    Text(
        text = text,
        style = TingyuType.Overline,
        color = colors.textTertiary,
        modifier = modifier.padding(
            start = TingyuSpace.Space20,
            end = TingyuSpace.Space20,
            top = TingyuSpace.Space16,
            bottom = TingyuSpace.Space6,
        ),
    )
}

/** Slim progress bar: determinate when [progress] is given, else indeterminate. */
@Composable
fun TingyuProgressBar(progress: Float?, modifier: Modifier = Modifier) {
    val colors = LocalTingyuColors.current
    if (progress == null) {
        LinearProgressIndicator(
            modifier = modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(TingyuRadii.Full)),
            color = colors.accent,
            trackColor = colors.surfaceSunken,
        )
    } else {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(TingyuRadii.Full))
                .background(colors.surfaceSunken),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .background(colors.accent),
            )
        }
    }
}

// ---- Dialogs --------------------------------------------------------------

@Composable
fun TingyuConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
) {
    val colors = LocalTingyuColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceRaised,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        shape = RoundedCornerShape(TingyuRadii.LG),
        title = { Text(text = title, style = TingyuType.H3, color = colors.textPrimary) },
        text = { Text(text = message, style = TingyuType.Body, color = colors.textSecondary) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = confirmLabel,
                    style = TingyuType.Label,
                    color = if (destructive) colors.danger else colors.accent,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "取消", style = TingyuType.Label, color = colors.textSecondary)
            }
        },
    )
}

@Composable
fun TingyuTextInputDialog(
    title: String,
    initialValue: String,
    label: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    message: String? = null,
) {
    val colors = LocalTingyuColors.current
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceRaised,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        shape = RoundedCornerShape(TingyuRadii.LG),
        title = { Text(text = title, style = TingyuType.H3, color = colors.textPrimary) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().imePadding()) {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(label) },
                    colors = tingyuFieldColors(),
                )
                if (!message.isNullOrBlank()) {
                    Spacer(Modifier.height(TingyuSpace.Space8))
                    Text(text = message, style = TingyuType.Small, color = colors.danger)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(value.trim()) },
                enabled = value.isNotBlank(),
            ) {
                Text(
                    text = confirmLabel,
                    style = TingyuType.Label,
                    color = if (value.isNotBlank()) colors.accent else colors.textDisabled,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "取消", style = TingyuType.Label, color = colors.textSecondary)
            }
        },
    )
}

/** Centered form dialog shell that stays clear of IME and system bars. */
@Composable
fun TingyuFormDialogShell(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = LocalTingyuColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .background(colors.scrim)
            // safeDrawing covers status bar, cutout, gesture nav bar and IME
            // together, matching the root-overlay fix used by the wizards.
            .safeDrawingPadding()
            .padding(horizontal = TingyuSpace.Space16, vertical = TingyuSpace.Space16),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(TingyuRadii.LG))
                .background(colors.surfaceRaised)
                .border(1.dp, colors.border, RoundedCornerShape(TingyuRadii.LG)),
        ) {
            content()
        }
    }
}

// ---- Playback error bar ---------------------------------------------------

@Composable
fun PlaybackErrorBar(
    error: PlaybackError,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    val shape = RoundedCornerShape(TingyuRadii.MD)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceRaised)
            .border(1.dp, colors.danger.copy(alpha = 0.5f), shape)
            .padding(start = TingyuSpace.Space12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.ErrorOutline,
            contentDescription = null,
            tint = colors.danger,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(TingyuSpace.Space8))
        Text(
            text = error.message.ifBlank { "播放失败" },
            style = TingyuType.Small,
            color = colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRetry) {
            Text(text = "重试", style = TingyuType.Label, color = colors.accent)
        }
        TingyuIconButton(
            icon = Icons.Filled.Close,
            contentDescription = "关闭错误提示",
            onClick = onDismiss,
            tint = colors.textSecondary,
        )
    }
}

// ---- Theme-colored text fields / switches / sliders -----------------------

@Composable
fun tingyuFieldColors(): TextFieldColors {
    val colors = LocalTingyuColors.current
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.textPrimary,
        unfocusedTextColor = colors.textPrimary,
        disabledTextColor = colors.textDisabled,
        focusedContainerColor = colors.surface,
        unfocusedContainerColor = colors.surface,
        disabledContainerColor = colors.surfaceSunken,
        cursorColor = colors.accent,
        focusedBorderColor = colors.accent,
        unfocusedBorderColor = colors.border,
        disabledBorderColor = colors.border,
        focusedLabelColor = colors.accent,
        unfocusedLabelColor = colors.textSecondary,
        focusedPlaceholderColor = colors.textTertiary,
        unfocusedPlaceholderColor = colors.textTertiary,
        focusedLeadingIconColor = colors.textSecondary,
        unfocusedLeadingIconColor = colors.textSecondary,
        focusedTrailingIconColor = colors.textSecondary,
        unfocusedTrailingIconColor = colors.textSecondary,
    )
}

@Composable
fun tingyuSwitchColors(): SwitchColors {
    val colors = LocalTingyuColors.current
    return SwitchDefaults.colors(
        checkedThumbColor = colors.onAccent,
        checkedTrackColor = colors.accent,
        checkedBorderColor = colors.accent,
        uncheckedThumbColor = colors.textSecondary,
        uncheckedTrackColor = colors.surfaceSunken,
        uncheckedBorderColor = colors.border,
    )
}

@Composable
fun tingyuSliderColors(): SliderColors {
    val colors = LocalTingyuColors.current
    return SliderDefaults.colors(
        thumbColor = colors.accent,
        activeTrackColor = colors.accent,
        inactiveTrackColor = colors.surfaceSunken,
        activeTickColor = colors.onAccent,
        inactiveTickColor = colors.border,
    )
}

// ---- Track actions --------------------------------------------------------

suspend fun applyEnrichResult(
    repository: LibraryRepository,
    track: TrackEntity,
    result: EnrichResult,
) {
    repository.updateMetadata(
        id = track.id,
        title = result.title?.takeIf { it.isNotBlank() } ?: track.title,
        artist = result.artist?.takeIf { it.isNotBlank() } ?: track.artist,
        album = result.album?.takeIf { it.isNotBlank() } ?: track.album,
        coverArtUrl = result.coverUrl?.takeIf { it.isNotBlank() } ?: track.coverArtUrl,
        coverArtPath = track.coverArtPath,
    )
    if (result.lyrics != null) {
        repository.updateLyrics(track.id, result.lyrics)
    }
}

fun playShuffled(controller: PlaybackController, tracks: List<TrackEntity>) {
    if (tracks.isEmpty()) return
    if (!controller.state.value.shuffleEnabled) controller.toggleShuffle()
    controller.playQueue(tracks.shuffled(), 0)
}

// ---- Formatting and source labels -----------------------------------------

fun formatClock(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

fun formatBytes(bytes: Long): String {
    val b = bytes.coerceAtLeast(0L)
    return when {
        b < 1024L -> "$b B"
        b < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", b / 1024.0)
        b < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", b / (1024.0 * 1024.0 * 1024.0))
    }
}

/**
 * Sums a list of track durations (seconds) into a compact "x 小时 y 分钟"
 * style label. Under a minute reads "不到 1 分钟".
 */
fun formatTotalDuration(seconds: Double): String {
    val total = seconds.coerceAtLeast(0.0).toLong()
    val hours = total / 3600L
    val minutes = (total % 3600L) / 60L
    return when {
        hours > 0 -> "${hours} 小时 ${minutes} 分钟"
        minutes > 0 -> "${minutes} 分钟"
        else -> "不到 1 分钟"
    }
}

fun formatIsoToLocal(iso: String?): String? {
    val instant = Timestamps.parseUtc(iso) ?: return null
    return DateTimeFormatter
        .ofPattern("yyyy-MM-dd HH:mm")
        .withZone(ZoneId.systemDefault())
        .format(instant)
}

fun sourceKindLabel(kind: String): String = when (SourceKind.fromWire(kind)) {
    SourceKind.LOCAL -> "本地文件夹"
    SourceKind.WEBDAV -> "WebDAV"
    SourceKind.QUARK -> "夸克网盘"
    SourceKind.TINGYU_SERVER -> "听屿服务端"
    null -> kind.ifBlank { "来源" }
}

fun sourceKindIcon(kind: String): ImageVector = when (SourceKind.fromWire(kind)) {
    SourceKind.LOCAL -> Icons.Filled.Folder
    SourceKind.WEBDAV -> Icons.Filled.Cloud
    SourceKind.QUARK -> Icons.Filled.CloudQueue
    SourceKind.TINGYU_SERVER -> Icons.Filled.Dns
    null -> Icons.Filled.Folder
}

private val LRC_TAG_REGEX = Regex("\\[[^\\]]*]")

/** Strips LRC timestamps and returns the first [maxLines] non-empty lines. */
fun lyricsPreview(raw: String, maxLines: Int = 3): String {
    val lines = raw.lines()
        .map { it.replace(LRC_TAG_REGEX, "").trim() }
        .filter { it.isNotEmpty() }
    if (lines.isEmpty()) return raw.trim().take(80)
    return lines.take(maxLines).joinToString("\n")
}
