package com.halunhaku.tingyu.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.data.db.UNKNOWN_ALBUM
import com.halunhaku.tingyu.data.db.UNKNOWN_ARTIST
import com.halunhaku.tingyu.di.AppContainer
import com.halunhaku.tingyu.domain.model.LyricsCandidate
import com.halunhaku.tingyu.domain.model.SourceKind
import com.halunhaku.tingyu.domain.model.TrackMatchFormat
import com.halunhaku.tingyu.ui.components.TingyuCoverArt
import com.halunhaku.tingyu.ui.components.TingyuEmptyState
import com.halunhaku.tingyu.ui.components.TingyuErrorState
import com.halunhaku.tingyu.ui.screens.common.TingyuBadge
import com.halunhaku.tingyu.ui.screens.common.TingyuChipButton
import com.halunhaku.tingyu.ui.screens.common.TingyuSegmentedTabs
import com.halunhaku.tingyu.ui.screens.common.formatClock
import com.halunhaku.tingyu.ui.screens.common.lyricsPreview
import com.halunhaku.tingyu.ui.screens.common.rememberNotifier
import com.halunhaku.tingyu.ui.screens.common.tingyuFieldColors
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuRadii
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

enum class LyricsSearchTab {
    SEARCH,
    PASTE,
}

/**
 * Lyrics search sheet: online multi-provider results (provider badge, synced
 * or plain flag, preview snippet, one-tap apply) plus a manual LRC paste tab.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyricsSearchSheet(
    container: AppContainer,
    track: TrackEntity,
    onDismiss: () -> Unit,
    initialTab: LyricsSearchTab = LyricsSearchTab.SEARCH,
) {
    val colors = LocalTingyuColors.current
    val scope = rememberCoroutineScope()
    val notifier = rememberNotifier()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var tab by remember { mutableStateOf(initialTab) }
    var candidates by remember { mutableStateOf<List<LyricsCandidate>?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var retryToken by remember { mutableIntStateOf(0) }
    var fetchedToken by remember { mutableIntStateOf(-1) }
    var pasteText by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var queryTitle by remember(track.id) { mutableStateOf(track.title) }
    var queryArtist by remember(track.id) {
        mutableStateOf(track.artist.takeUnless { it.isBlank() || it == UNKNOWN_ARTIST }.orEmpty())
    }

    LaunchedEffect(tab, retryToken) {
        if (tab != LyricsSearchTab.SEARCH) return@LaunchedEffect
        if (fetchedToken == retryToken && (candidates != null || error != null)) return@LaunchedEffect
        val cleanTitle = queryTitle.trim()
        val cleanArtist = queryArtist.trim()
        if (cleanTitle.isEmpty()) {
            fetchedToken = retryToken
            candidates = emptyList()
            error = "请先填写歌名后再搜索"
            loading = false
            return@LaunchedEffect
        }
        fetchedToken = retryToken
        loading = true
        error = null
        try {
            val source = runCatching {
                container.libraryRepository.getSource(track.sourceId)
            }.getOrNull()
            val isRemoteServer = SourceKind.fromWire(source?.kind.orEmpty()) == SourceKind.TINGYU_SERVER
            val albumQuery = track.album.takeIf { it.isNotBlank() && it != UNKNOWN_ALBUM }
            val raw = if (isRemoteServer) {
                container.sourceCoordinator.searchRemoteLyrics(
                    track = track,
                    includeText = true,
                    title = cleanTitle,
                    artist = cleanArtist,
                    album = albumQuery,
                    durationMs = track.durationMs,
                ).getOrThrow()
            } else {
                container.enrichCoordinator.searchLyrics(
                    title = cleanTitle,
                    artist = cleanArtist,
                    album = albumQuery,
                    durationSec = track.duration.takeIf { it > 0.0 },
                )
            }
            candidates = TrackMatchFormat.sortCandidatesPreferQQ(raw)
            loading = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message?.takeIf { it.isNotBlank() } ?: "歌词搜索失败"
            loading = false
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
                .padding(bottom = TingyuSpace.Space8),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = TingyuSpace.Space20),
            ) {
                Text(
                    text = "搜索歌词",
                    style = TingyuType.H3,
                    color = colors.textPrimary,
                )
                Text(
                    text = "${track.title} — ${track.artist.ifBlank { "未知艺术家" }}",
                    style = TingyuType.Small,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = TingyuSpace.Space20, vertical = TingyuSpace.Space8),
                horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8),
            ) {
                OutlinedTextField(
                    value = queryTitle,
                    onValueChange = {
                        queryTitle = it
                        error = null
                    },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    label = { Text("歌名") },
                    colors = tingyuFieldColors(),
                    enabled = !saving,
                )
                OutlinedTextField(
                    value = queryArtist,
                    onValueChange = {
                        queryArtist = it
                        error = null
                    },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    label = { Text("歌手") },
                    colors = tingyuFieldColors(),
                    enabled = !saving,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = TingyuSpace.Space20),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8),
            ) {
                Text(
                    text = "可修改关键词后重新搜索，候选会展示专辑、时长差与来源。",
                    style = TingyuType.Label,
                    color = colors.textTertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TingyuChipButton(
                    label = if (loading) "搜索中…" else "重新搜索",
                    icon = Icons.Filled.Search,
                    filled = true,
                    enabled = !loading && !saving,
                    onClick = { retryToken += 1 },
                )
            }
            TingyuSegmentedTabs(
                tabs = listOf("在线搜索", "手动粘贴"),
                selectedIndex = tab.ordinal,
                onSelected = { tab = LyricsSearchTab.entries[it] },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = TingyuSpace.Space8, bottom = TingyuSpace.Space4),
            )

            when (tab) {
                LyricsSearchTab.SEARCH -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 220.dp, max = 400.dp),
                ) {
                    val currentError = error
                    val list = candidates
                    if (loading) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp)
                            Spacer(Modifier.height(TingyuSpace.Space12))
                            Text(
                                text = "正在搜索歌词…",
                                style = TingyuType.Small,
                                color = colors.textSecondary,
                            )
                        }
                    } else if (currentError != null) {
                        TingyuErrorState(
                            title = "歌词搜索失败",
                            message = currentError,
                            onRetry = { retryToken += 1 },
                            modifier = Modifier.padding(horizontal = TingyuSpace.Space8, vertical = TingyuSpace.Space8),
                        )
                    } else if (list == null) {
                        TingyuLoadingSpinner()
                    } else if (list.isEmpty()) {
                        TingyuEmptyState(
                            title = "没有找到歌词",
                            message = "可以试试手动粘贴 LRC 歌词。",
                            icon = Icons.Filled.Lyrics,
                            actionLabel = "手动粘贴",
                            onAction = { tab = LyricsSearchTab.PASTE },
                            modifier = Modifier.padding(top = TingyuSpace.Space16),
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = TingyuSpace.Space16, vertical = TingyuSpace.Space8),
                            verticalArrangement = Arrangement.spacedBy(TingyuSpace.Space10),
                        ) {
                            itemsIndexed(
                                items = list,
                                key = { index, item -> "${item.provider}-${item.sourceId}-$index" },
                                contentType = { _, _ -> "lyric-candidate" },
                            ) { _, candidate ->
                                LyricsCandidateCard(
                                    candidate = candidate,
                                    trackDurationSec = track.duration.takeIf { it > 0.0 },
                                    enabled = !saving && candidate.lyrics.isNotBlank(),
                                    onApply = {
                                        saving = true
                                        scope.launch {
                                            runCatching {
                                                container.enrichCoordinator.saveTrackLyrics(track.id, candidate.lyrics)
                                            }
                                                .onSuccess {
                                                    saving = false
                                                    notifier("已应用歌词（${candidate.provider}）")
                                                    onDismiss()
                                                }
                                                .onFailure {
                                                    saving = false
                                                    notifier("保存歌词失败：${it.message ?: "未知错误"}")
                                                }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                LyricsSearchTab.PASTE -> Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = TingyuSpace.Space16),
                ) {
                    OutlinedTextField(
                        value = pasteText,
                        onValueChange = { pasteText = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 160.dp, max = 280.dp),
                        placeholder = {
                            Text(
                                text = "粘贴 LRC 或纯文本歌词…",
                                style = TingyuType.Small,
                                color = colors.textTertiary,
                            )
                        },
                        textStyle = TingyuType.Small.copy(color = colors.textPrimary),
                        colors = tingyuFieldColors(),
                        minLines = 6,
                        maxLines = 12,
                    )
                    Spacer(Modifier.height(TingyuSpace.Space8))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TingyuChipButton(
                            label = if (saving) "保存中…" else "保存歌词",
                            filled = true,
                            enabled = pasteText.isNotBlank() && !saving,
                            onClick = {
                                saving = true
                                scope.launch {
                                    runCatching {
                                        container.enrichCoordinator.saveTrackLyrics(track.id, pasteText)
                                    }
                                        .onSuccess {
                                            saving = false
                                            notifier("歌词已保存")
                                            onDismiss()
                                        }
                                        .onFailure {
                                            saving = false
                                            notifier("保存失败：${it.message ?: "未知错误"}")
                                        }
                                }
                            },
                        )
                    }
                    Spacer(Modifier.height(TingyuSpace.Space4))
                }
            }
        }
    }
}

@Composable
private fun TingyuLoadingSpinner() {
    val colors = LocalTingyuColors.current
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LyricsCandidateCard(
    candidate: LyricsCandidate,
    trackDurationSec: Double?,
    enabled: Boolean,
    onApply: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    val shape = RoundedCornerShape(TingyuRadii.MD)
    val mismatch = TrackMatchFormat.isDurationMismatch(candidate.durationSec, trackDurationSec)
    val matchLabel = TrackMatchFormat.matchLabel(candidate.score, candidate.durationSec, trackDurationSec)
    val matchTint = when {
        mismatch -> colors.danger
        candidate.score >= TrackMatchFormat.HIGH_MATCH_SCORE -> colors.success
        candidate.score >= TrackMatchFormat.CLOSE_MATCH_SCORE -> colors.accent
        else -> colors.warning
    }
    val hasLyrics = candidate.lyrics.isNotBlank()
    val previewText = remember(candidate.provider, candidate.sourceId, candidate.lyrics) {
        if (hasLyrics) lyricsPreview(candidate.lyrics) else "该候选暂无歌词，只能作为歌曲信息参考。"
    }
    val metaLine = remember(
        candidate.durationSec,
        candidate.coverUrl,
        candidate.isSynced,
        hasLyrics,
        trackDurationSec,
    ) {
        buildList {
            if (candidate.durationSec != null && candidate.durationSec > 0.0) {
                add(TrackMatchFormat.durationWithDeltaLabel(candidate.durationSec, trackDurationSec))
            }
            if (!candidate.coverUrl.isNullOrBlank()) {
                add("有封面")
            }
            if (hasLyrics) {
                add(TrackMatchFormat.lyricsFormatLabel(candidate.isSynced))
            }
        }.joinToString(" · ")
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceRaised, shape)
            .border(1.dp, colors.border, shape)
            .padding(TingyuSpace.Space12),
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            TingyuCoverArt(
                model = candidate.coverUrl,
                size = 48.dp,
                cornerRadius = TingyuRadii.SM,
                contentDescription = "${candidate.title.ifBlank { "候选歌词" }} 封面",
            )
            Spacer(Modifier.width(TingyuSpace.Space10))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space6),
                ) {
                    TingyuBadge(text = TrackMatchFormat.providerLabel(candidate.provider))
                    if (candidate.score > 0 || candidate.durationSec != null) {
                        TingyuBadge(
                            text = matchLabel,
                            tint = matchTint,
                            container = colors.surfaceSunken,
                        )
                    }
                    if (metaLine.isNotEmpty()) {
                        Text(
                            text = metaLine,
                            style = TingyuType.Label,
                            color = if (mismatch) colors.danger else colors.textTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                }
                Spacer(Modifier.height(TingyuSpace.Space6))
                Text(
                    text = "${candidate.title.ifBlank { "未知标题" }} — ${candidate.artist.ifBlank { "未知艺术家" }}",
                    style = TingyuType.Body,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!candidate.album.isNullOrBlank()) {
                    Text(
                        text = candidate.album,
                        style = TingyuType.Small,
                        color = colors.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(TingyuSpace.Space6))
        Text(
            text = previewText,
            style = TingyuType.Small,
            color = colors.textSecondary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(TingyuSpace.Space8))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TingyuChipButton(
                label = "应用歌词",
                filled = true,
                enabled = enabled,
                onClick = onApply,
            )
        }
    }
}
