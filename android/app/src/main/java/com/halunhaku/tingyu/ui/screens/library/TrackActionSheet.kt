package com.halunhaku.tingyu.ui.screens.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlaylistRemove
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.halunhaku.tingyu.data.db.MusicSourceEntity
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.di.AppContainer
import com.halunhaku.tingyu.domain.model.SourceKind
import com.halunhaku.tingyu.ui.components.TingyuCoverArt
import com.halunhaku.tingyu.ui.screens.common.EditRemoteTrackDialog
import com.halunhaku.tingyu.ui.screens.common.PlaylistPickerPanel
import com.halunhaku.tingyu.ui.screens.common.TingyuActionRow
import com.halunhaku.tingyu.ui.screens.common.LocalTrackMatchOpener
import com.halunhaku.tingyu.ui.screens.common.TingyuIconButton
import com.halunhaku.tingyu.ui.screens.common.applyEnrichResult
import com.halunhaku.tingyu.ui.screens.common.formatBytes
import com.halunhaku.tingyu.ui.screens.common.formatClock
import com.halunhaku.tingyu.ui.screens.common.rememberNotifier
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuRadii
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType
import com.halunhaku.tingyu.sources.SourceOperationException
import kotlinx.coroutines.launch

/**
 * Single-track action sheet: favorite, queue, playlist, metadata/lyrics
 * enrichment, AI recognition and track details.
 *
 * [playlistId] + [playlistIndex] enable the "从此歌单移除" entry when opened
 * from a playlist detail page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackActionSheet(
    container: AppContainer,
    track: TrackEntity,
    onDismiss: () -> Unit,
    playlistId: String? = null,
    playlistIndex: Int? = null,
) {
    val colors = LocalTingyuColors.current
    val repository = container.libraryRepository
    val scope = rememberCoroutineScope()
    val notifier = rememberNotifier()
    val openTrackMatch = LocalTrackMatchOpener.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val trackFlow = remember(repository, track.id) { repository.observeTrack(track.id) }
    val liveTrack by trackFlow.collectAsStateWithLifecycle(initialValue = track)
    val current = liveTrack ?: track
    val sourcesFlow = remember(repository) { repository.observeSources() }
    val sources by sourcesFlow.collectAsStateWithLifecycle(initialValue = emptyList<MusicSourceEntity>())
    val isRemoteServerTrack = SourceKind.fromWire(
        sources.firstOrNull { it.id == current.sourceId }?.kind.orEmpty(),
    ) == SourceKind.TINGYU_SERVER

    var pickingPlaylist by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    var showEdit by remember { mutableStateOf(false) }
    var busyAction by remember { mutableStateOf<String?>(null) }
    fun remoteAiFailureMessage(error: Throwable): String {
        val sourceError = error as? SourceOperationException
        return when (sourceError?.code) {
            "ai_not_configured" ->
                "服务端未配置 AI：请先到软路由服务中心的「远端 AI 补全管理」中配置 AI"
            else -> "AI 识别失败：${error.message ?: "未知错误"}"
        }
    }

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
                .imePadding()
                .padding(horizontal = TingyuSpace.Space12)
                .padding(bottom = TingyuSpace.Space8),
        ) {
            if (pickingPlaylist) {
                BackHandler(enabled = true) { pickingPlaylist = false }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TingyuIconButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回操作菜单",
                        onClick = { pickingPlaylist = false },
                        tint = colors.textPrimary,
                    )
                    Text(
                        text = "选择歌单",
                        style = TingyuType.H3,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(start = TingyuSpace.Space4),
                    )
                }
                PlaylistPickerPanel(
                    container = container,
                    track = current,
                    onAdded = { name ->
                        notifier("已添加到歌单「$name」")
                        onDismiss()
                    },
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = TingyuSpace.Space8, end = TingyuSpace.Space8, bottom = TingyuSpace.Space8),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TingyuCoverArt(
                        model = current.coverArtPath ?: current.coverArtUrl,
                        size = 48.dp,
                        cornerRadius = TingyuRadii.SM,
                        contentDescription = "${current.title} 封面",
                    )
                    Spacer(Modifier.width(TingyuSpace.Space12))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = current.title,
                            style = TingyuType.H3,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = current.artist.ifBlank { "未知艺术家" },
                            style = TingyuType.Small,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                HorizontalDivider(color = colors.border)
                Spacer(Modifier.height(TingyuSpace.Space4))

                val busy = busyAction != null
                if (busy) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = TingyuSpace.Space12, vertical = TingyuSpace.Space8),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = colors.accent,
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(TingyuSpace.Space8))
                        Text(
                            text = when (busyAction) {
                                "ai" -> "正在进行 AI 元数据识别…"
                                "lyrics" -> "正在请求服务端匹配歌词…"
                                else -> "正在多源补全元数据与歌词…"
                            },
                            style = TingyuType.Small,
                            color = colors.textSecondary,
                        )
                    }
                }

                TingyuActionRow(
                    icon = Icons.Filled.TravelExplore,
                    label = "匹配歌曲与歌词",
                    supportingText = "搜索候选歌曲、预览歌词并手动写回标题 / 歌手 / 专辑 / 封面",
                    tint = colors.accent,
                    labelColor = colors.accent,
                    enabled = !busy,
                    onClick = {
                        openTrackMatch(current)
                        onDismiss()
                    },
                )
                TingyuActionRow(
                    icon = if (current.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    label = if (current.isFavorite) "取消收藏" else "加入收藏",
                    tint = if (current.isFavorite) colors.accent else colors.textSecondary,
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            val next = repository.toggleFavorite(current.id)
                            notifier(if (next == true) "已加入收藏" else "已取消收藏")
                            onDismiss()
                        }
                    },
                )
                TingyuActionRow(
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    label = "加入播放队列",
                    enabled = !busy,
                    onClick = {
                        container.playbackController.addToQueue(current)
                        notifier("已加入播放队列")
                        onDismiss()
                    },
                )
                TingyuActionRow(
                    icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                    label = "添加到歌单",
                    enabled = !busy,
                    onClick = { pickingPlaylist = true },
                )
                if (playlistId != null && playlistIndex != null) {
                    TingyuActionRow(
                        icon = Icons.Filled.PlaylistRemove,
                        label = "从此歌单移除",
                        enabled = !busy,
                        tint = colors.danger,
                        labelColor = colors.danger,
                        onClick = {
                            val pid = playlistId
                            val index = playlistIndex
                            scope.launch {
                                repository.removePlaylistItemAt(pid, index)
                                    .onSuccess {
                                        notifier("已从歌单移除")
                                        onDismiss()
                                    }
                                    .onFailure { notifier("移除失败：${it.message ?: "未知错误"}") }
                            }
                        },
                    )
                }
                if (isRemoteServerTrack) {
                    TingyuActionRow(
                        icon = Icons.Filled.TravelExplore,
                        label = "服务端匹配歌词",
                        supportingText = "让听屿服务端多源匹配并写回曲库",
                        enabled = !busy,
                        onClick = {
                            busyAction = "lyrics"
                            scope.launch {
                                container.sourceCoordinator.matchRemoteLyrics(current)
                                    .onSuccess { lyrics ->
                                        busyAction = null
                                        notifier(
                                            if (lyrics.isNullOrBlank()) {
                                                "服务端未找到新的匹配歌词"
                                            } else {
                                                "已从服务端匹配并保存歌词"
                                            },
                                        )
                                        onDismiss()
                                    }
                                    .onFailure {
                                        busyAction = null
                                        notifier("服务端歌词匹配失败：${it.message ?: "未知错误"}")
                                    }
                            }
                        },
                    )
                }
                TingyuActionRow(
                    icon = Icons.Filled.TravelExplore,
                    label = "多源补全元数据与歌词",
                    supportingText = if (isRemoteServerTrack) {
                        "由听屿服务端多源匹配并写回曲库"
                    } else {
                        "按曲名 / 艺术家在线匹配元数据与歌词"
                    },
                    enabled = !busy,
                    onClick = {
                        busyAction = "enrich"
                        scope.launch {
                            if (isRemoteServerTrack) {
                                container.sourceCoordinator.enrichRemoteTrack(current)
                                    .onSuccess {
                                        busyAction = null
                                        notifier("已从服务端补全歌曲信息")
                                        onDismiss()
                                    }
                                    .onFailure {
                                        busyAction = null
                                        notifier("服务端补全失败：${it.message ?: "未知错误"}")
                                    }
                            } else {
                                container.enrichCoordinator.enrichTrack(current)
                                    .onSuccess { result ->
                                        applyEnrichResult(repository, current, result)
                                        busyAction = null
                                        notifier("已补全：${result.provider}")
                                        onDismiss()
                                    }
                                    .onFailure {
                                        busyAction = null
                                        notifier("补全失败：${it.message ?: "未知错误"}")
                                    }
                            }
                        }
                    },
                )
                TingyuActionRow(
                    icon = Icons.Filled.AutoAwesome,
                    label = "AI 元数据识别",
                    supportingText = "使用已配置的 AI 服务识别歌曲信息",
                    enabled = !busy,
                    onClick = {
                        busyAction = "ai"
                        scope.launch {
                            if (isRemoteServerTrack) {
                                container.sourceCoordinator.enrichRemoteTrackAi(current)
                                    .onSuccess {
                                        busyAction = null
                                        notifier("服务端 AI 识别完成")
                                        onDismiss()
                                    }
                                    .onFailure {
                                        busyAction = null
                                        notifier(remoteAiFailureMessage(it))
                                    }
                            } else {
                                container.enrichCoordinator.enrichWithAi(current)
                                    .onSuccess { result ->
                                        applyEnrichResult(repository, current, result)
                                        busyAction = null
                                        notifier("AI 识别完成：${result.provider}")
                                        onDismiss()
                                    }
                                    .onFailure {
                                        busyAction = null
                                        notifier("AI 识别失败：${it.message ?: "未知错误"}")
                                    }
                            }
                        }
                    },
                )
                if (isRemoteServerTrack) {
                    TingyuActionRow(
                        icon = Icons.Filled.Edit,
                        label = "编辑歌曲信息",
                        supportingText = "修改歌名 / 歌手 / 专辑 / 封面 URL 并写回服务端",
                        enabled = !busy,
                        onClick = { showEdit = true },
                    )
                }
                TingyuActionRow(
                    icon = Icons.Filled.Info,
                    label = "查看曲目详情",
                    supportingText = "格式、码率、采样率、文件大小与路径",
                    enabled = !busy,
                    onClick = { showDetails = true },
                )
                Spacer(Modifier.height(TingyuSpace.Space8))
            }
        }
    }

    if (showDetails) {
        TrackDetailDialog(track = current, onDismiss = { showDetails = false })
    }

    if (showEdit) {
        EditRemoteTrackDialog(
            container = container,
            track = current,
            onDismiss = { showEdit = false },
            onSaved = {
                showEdit = false
                notifier("歌曲信息已更新并同步到本机")
            },
        )
    }
}

@Composable
fun TrackDetailDialog(
    track: TrackEntity,
    onDismiss: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceRaised,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textPrimary,
        shape = RoundedCornerShape(TingyuRadii.LG),
        title = { Text(text = "曲目详情", style = TingyuType.H3, color = colors.textPrimary) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                DetailLine("标题", track.title)
                DetailLine("艺术家", track.artist.ifBlank { "未知艺术家" })
                DetailLine("专辑", track.album.ifBlank { "未知专辑" })
                DetailLine("格式", track.fileFormat.uppercase().ifBlank { "未知" })
                DetailLine("码率", track.bitrate?.let { "$it kbps" } ?: "未知")
                DetailLine("采样率", track.sampleRate?.let { "$it Hz" } ?: "未知")
                DetailLine("大小", if (track.fileSize > 0L) formatBytes(track.fileSize) else "未知")
                DetailLine("时长", formatClock(track.durationMs))
                DetailLine("来源", track.sourceId)
                DetailLine("路径", track.filePathOrUrl)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "关闭", style = TingyuType.Label, color = colors.accent)
            }
        },
    )
}

@Composable
private fun DetailLine(label: String, value: String) {
    val colors = LocalTingyuColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Text(
            text = label,
            style = TingyuType.Small,
            color = colors.textTertiary,
            modifier = Modifier.width(60.dp),
        )
        Text(
            text = value,
            style = TingyuType.Small,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
    }
}

