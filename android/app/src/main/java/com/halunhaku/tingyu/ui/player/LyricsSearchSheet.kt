package com.halunhaku.tingyu.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import com.halunhaku.tingyu.di.AppContainer
import com.halunhaku.tingyu.domain.model.LyricsCandidate
import com.halunhaku.tingyu.domain.model.SourceKind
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

    LaunchedEffect(tab, retryToken) {
        if (tab != LyricsSearchTab.SEARCH) return@LaunchedEffect
        if (fetchedToken == retryToken && (candidates != null || error != null)) return@LaunchedEffect
        fetchedToken = retryToken
        loading = true
        error = null
        try {
            val source = runCatching {
                container.libraryRepository.getSource(track.sourceId)
            }.getOrNull()
            val isRemoteServer = SourceKind.fromWire(source?.kind.orEmpty()) == SourceKind.TINGYU_SERVER
            candidates = if (isRemoteServer) {
                container.sourceCoordinator.searchRemoteLyrics(track, includeText = true).getOrThrow()
            } else {
                container.enrichCoordinator.searchLyrics(
                    title = track.title,
                    artist = track.artist,
                    album = track.album.takeIf { it.isNotBlank() && it != UNKNOWN_ALBUM },
                    durationSec = track.duration.takeIf { it > 0.0 },
                )
            }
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
                        .heightIn(min = 240.dp, max = 460.dp),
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
                            itemsIndexed(list, key = { index, _ -> index }) { _, candidate ->
                                LyricsCandidateCard(
                                    candidate = candidate,
                                    enabled = !saving,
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

@Composable
private fun LyricsCandidateCard(
    candidate: LyricsCandidate,
    enabled: Boolean,
    onApply: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    val shape = RoundedCornerShape(TingyuRadii.MD)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceRaised, shape)
            .border(1.dp, colors.border, shape)
            .padding(TingyuSpace.Space12),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TingyuBadge(text = candidate.provider.ifBlank { "在线歌词" })
            Spacer(Modifier.width(TingyuSpace.Space8))
            if (candidate.isSynced) {
                TingyuBadge(text = "同步歌词", tint = colors.success, container = colors.surfaceSunken)
            } else {
                TingyuBadge(text = "纯文本", tint = colors.textSecondary, container = colors.surfaceSunken)
            }
            Spacer(Modifier.weight(1f))
            val durationSec = candidate.durationSec
            if (durationSec != null && durationSec > 0.0) {
                Text(
                    text = formatClock((durationSec * 1000.0).toLong()),
                    style = TingyuType.Num,
                    color = colors.textTertiary,
                )
            }
        }
        Spacer(Modifier.height(TingyuSpace.Space6))
        Text(
            text = "${candidate.title.ifBlank { "未知标题" }} — ${candidate.artist.ifBlank { "未知艺术家" }}",
            style = TingyuType.H3,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!candidate.album.isNullOrBlank()) {
            Text(
                text = candidate.album.orEmpty(),
                style = TingyuType.Small,
                color = colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(TingyuSpace.Space6))
        Text(
            text = lyricsPreview(candidate.lyrics),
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
