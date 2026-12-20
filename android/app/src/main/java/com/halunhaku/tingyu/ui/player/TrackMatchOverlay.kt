package com.halunhaku.tingyu.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.data.db.UNKNOWN_ALBUM
import com.halunhaku.tingyu.data.db.UNKNOWN_ARTIST
import com.halunhaku.tingyu.di.AppContainer
import com.halunhaku.tingyu.domain.model.LyricsCandidate
import com.halunhaku.tingyu.domain.model.SourceKind
import com.halunhaku.tingyu.domain.model.TrackAiSuggestion
import com.halunhaku.tingyu.domain.model.TrackMatchFormat
import com.halunhaku.tingyu.sources.SourceErrorKind
import com.halunhaku.tingyu.sources.SourceOperationException
import com.halunhaku.tingyu.ui.components.TingyuCoverArt
import com.halunhaku.tingyu.ui.screens.common.TingyuBadge
import com.halunhaku.tingyu.ui.screens.common.TingyuChipButton
import com.halunhaku.tingyu.ui.screens.common.TingyuIconButton
import com.halunhaku.tingyu.ui.screens.common.TingyuSegmentedTabs
import com.halunhaku.tingyu.ui.screens.common.lyricsPreview
import com.halunhaku.tingyu.ui.screens.common.rememberNotifier
import com.halunhaku.tingyu.ui.screens.common.tingyuFieldColors
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuRadii
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class MatchTab {
    CANDIDATES,
    LYRICS,
}

private val PLACEHOLDER_ALBUMS = setOf(
    UNKNOWN_ALBUM,
    "WebDAV 曲库",
    "夸克曲库",
    "夸克网盘",
)

private fun initialArtist(track: TrackEntity): String =
    track.artist.takeUnless { it.isBlank() || it == UNKNOWN_ARTIST }.orEmpty()

private fun initialAlbum(track: TrackEntity): String =
    track.album.takeUnless { it.isBlank() || it in PLACEHOLDER_ALBUMS }.orEmpty()

private fun aiFailureMessage(error: Throwable): String {
    val sourceError = error as? SourceOperationException
    return when (sourceError?.code) {
        "ai_not_configured" ->
            "服务端未配置 AI：请先到软路由服务中心的「远端 AI 补全管理」中配置 AI"
        "ai_not_recognized" -> "AI 未能识别这首歌，请先核对标题与歌手"
        else -> {
            val message = error.message?.takeIf { it.isNotBlank() } ?: "未知错误"
            when {
                message.contains("未配置 AI") || message.contains("AI API 密钥") ||
                    message.contains("AI 接口地址") -> message
                else -> "AI 识别失败：$message"
            }
        }
    }
}

/**
 * Full-screen "匹配歌曲与歌词" workbench, the Android counterpart of the
 * desktop `MatchDialog` (client/internal/ui/components/match.go).
 *
 * Hosted at the app root with `safeDrawingPadding` (same pattern as the Quark
 * wizard and Tingyu Server manager) so MIUI gesture bars and the IME never
 * hide the editable fields or the fixed save bar.
 *
 * Flow: edit title/artist/album (or let AI suggest without writing) → search
 * multi-source candidates with full metadata (album, cover, duration delta,
 * match score, LRC/plain format) → adopt a song and/or its lyrics (or paste
 * manually) → 「保存并应用」 writes back through
 * [com.halunhaku.tingyu.domain.model.SourceCoordinator.applyTrackMatch].
 */
@Composable
fun TrackMatchOverlay(
    container: AppContainer,
    track: TrackEntity,
    onDismiss: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    val repository = container.libraryRepository
    val scope = rememberCoroutineScope()
    val notifier = rememberNotifier()

    var title by remember(track.id) { mutableStateOf(track.title) }
    var artist by remember(track.id) { mutableStateOf(initialArtist(track)) }
    var album by remember(track.id) { mutableStateOf(initialAlbum(track)) }
    var candidates by remember(track.id) { mutableStateOf<List<LyricsCandidate>>(emptyList()) }
    var loading by remember(track.id) { mutableStateOf(true) }
    var searchError by remember(track.id) { mutableStateOf<String?>(null) }
    var searchSeq by remember(track.id) { mutableIntStateOf(0) }
    var aiWorking by remember(track.id) { mutableStateOf(false) }
    var aiSuggestion by remember(track.id) { mutableStateOf<TrackAiSuggestion?>(null) }
    var aiMessage by remember(track.id) { mutableStateOf("") }
    var selectedSongIndex by remember(track.id) { mutableIntStateOf(-1) }
    var selectedLyricIndex by remember(track.id) { mutableIntStateOf(-1) }
    var lyricText by remember(track.id) { mutableStateOf("") }
    var includeLyrics by remember(track.id) { mutableStateOf(false) }
    var tab by remember(track.id) { mutableStateOf(MatchTab.CANDIDATES) }
    var saving by remember(track.id) { mutableStateOf(false) }
    var saveError by remember(track.id) { mutableStateOf<String?>(null) }

    val isRemoteServerTrack by produceState(initialValue = false, track.sourceId) {
        value = runCatching { repository.getSource(track.sourceId) }.getOrNull()
            ?.let { SourceKind.fromWire(it.kind) } == SourceKind.TINGYU_SERVER
    }

    fun launchSearch(queryTitle: String, queryArtist: String, queryAlbum: String) {
        val cleanTitle = queryTitle.trim()
        if (cleanTitle.isEmpty()) {
            searchError = "请先填写歌名再搜索"
            loading = false
            return
        }
        val seq = ++searchSeq
        loading = true
        searchError = null
        candidates = emptyList()
        selectedSongIndex = -1
        selectedLyricIndex = -1
        lyricText = ""
        includeLyrics = false
        aiSuggestion = null
        aiMessage = ""
        saveError = null
        scope.launch {
            try {
                val isRemote = runCatching { repository.getSource(track.sourceId) }.getOrNull()
                    ?.let { SourceKind.fromWire(it.kind) } == SourceKind.TINGYU_SERVER
                val cleanArtist = queryArtist.trim()
                val cleanAlbum = queryAlbum.trim()
                val result = if (isRemote) {
                    container.sourceCoordinator.searchRemoteLyrics(
                        track = track,
                        includeText = true,
                        title = cleanTitle,
                        artist = cleanArtist,
                        album = cleanAlbum,
                        durationMs = track.durationMs,
                    ).getOrThrow()
                } else {
                    container.enrichCoordinator.searchLyrics(
                        title = cleanTitle,
                        artist = cleanArtist,
                        album = cleanAlbum.takeIf { it.isNotEmpty() },
                        durationSec = track.duration.takeIf { it > 0.0 },
                    )
                }
                if (seq != searchSeq) return@launch
                candidates = TrackMatchFormat.sortCandidatesPreferQQ(result)
                loading = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (seq != searchSeq) return@launch
                loading = false
                searchError = e.message?.takeIf { it.isNotBlank() } ?: "搜索候选失败"
            }
        }
    }

    fun runAiRecognition() {
        if (aiWorking || loading || saving) return
        aiWorking = true
        aiMessage = "正在识别，尚未修改曲库…"
        aiSuggestion = null
        saveError = null
        scope.launch {
            try {
                val isRemote = runCatching { repository.getSource(track.sourceId) }.getOrNull()
                    ?.let { SourceKind.fromWire(it.kind) } == SourceKind.TINGYU_SERVER
                aiSuggestion = if (isRemote) {
                    val suggestion = container.sourceCoordinator.previewRemoteAiSuggestion(track).getOrThrow()
                    TrackAiSuggestion(
                        title = suggestion.title,
                        artist = suggestion.artist,
                        album = suggestion.album,
                    )
                } else {
                    container.enrichCoordinator.previewAiSuggestion(track).getOrThrow()
                }
                aiMessage = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aiMessage = aiFailureMessage(e)
            } finally {
                aiWorking = false
            }
        }
    }

    fun adoptSuggestion() {
        val suggestion = aiSuggestion ?: return
        if (suggestion.title.isNotBlank()) title = suggestion.title.trim()
        artist = suggestion.artist.trim()
        album = suggestion.album.trim()
        aiSuggestion = null
        tab = MatchTab.CANDIDATES
        launchSearch(title, artist, album)
    }

    fun adoptCandidate(index: Int) {
        val candidate = candidates.getOrNull(index) ?: return
        selectedSongIndex = index
        selectedLyricIndex = index
        title = candidate.title
        artist = candidate.artist
        album = candidate.album.orEmpty()
        lyricText = candidate.lyrics
        includeLyrics = candidate.lyrics.isNotBlank()
        tab = MatchTab.LYRICS
    }

    fun adoptLyricsOnly(index: Int) {
        val candidate = candidates.getOrNull(index) ?: return
        if (candidate.lyrics.isBlank()) return
        selectedLyricIndex = index
        lyricText = candidate.lyrics
        includeLyrics = true
        tab = MatchTab.LYRICS
    }

    LaunchedEffect(track.id) {
        launchSearch(title, artist, album)
    }

    val cleanTitle = title.trim()
    val cleanArtist = artist.trim().takeIf { it.isNotEmpty() }
    val cleanAlbum = album.trim().takeIf { it.isNotEmpty() }
    val chosenCoverUrl = candidates.getOrNull(selectedSongIndex)
        ?.coverUrl
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
    val lyricsToWrite = lyricText.takeIf { includeLyrics && it.isNotBlank() }
    val changedLabels = buildList {
        if (cleanTitle.isNotEmpty() && cleanTitle != track.title) add("标题")
        if (cleanArtist != null && cleanArtist != track.artist) add("歌手")
        if (cleanAlbum != null && cleanAlbum != track.album) add("专辑")
        if (chosenCoverUrl != null && chosenCoverUrl != track.coverArtUrl) add("封面")
        if (lyricsToWrite != null && lyricsToWrite.trim() != track.lyrics?.trim().orEmpty()) add("歌词")
    }
    val summary = when {
        cleanTitle.isEmpty() -> "请先填写标题"
        changedLabels.isEmpty() -> "与当前曲库信息一致，不会产生修改"
        else -> "将更新：" + changedLabels.joinToString("、")
    }

    fun save() {
        if (saving) return
        if (cleanTitle.isEmpty()) {
            saveError = "标题不能为空，请先填写"
            return
        }
        saving = true
        saveError = null
        scope.launch {
            try {
                container.sourceCoordinator.applyTrackMatch(
                    track = track,
                    title = cleanTitle,
                    artist = cleanArtist,
                    album = cleanAlbum,
                    coverUrl = chosenCoverUrl,
                    lyrics = lyricsToWrite,
                    applyLyrics = lyricsToWrite != null,
                ).getOrThrow()
                saving = false
                val done = if (changedLabels.isEmpty()) {
                    "已保存：与曲库原信息一致"
                } else {
                    "已保存并应用：${changedLabels.joinToString("、")}"
                }
                notifier(done)
                onDismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                saving = false
                val sourceError = e as? SourceOperationException
                saveError = when (sourceError?.kind) {
                    SourceErrorKind.READ_ONLY -> "服务端当前为只读模式，无法保存修改"
                    SourceErrorKind.AUTH -> "访问令牌无效或已过期，请更新服务端 Token"
                    else -> when (sourceError?.code) {
                        "lyrics_conflict" -> "服务端歌词已被其他端修改（冲突），请重新搜索后再保存"
                        "track_not_found" -> "服务端找不到该曲目，请先同步曲库"
                        else -> "保存失败：${e.message ?: "未知错误"}"
                    }
                }
            }
        }
    }

    BackHandler(enabled = !saving) { onDismiss() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) {
            // ---- Top bar ---------------------------------------------------
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(start = TingyuSpace.Space4, end = TingyuSpace.Space12),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TingyuIconButton(
                    icon = Icons.Filled.Close,
                    contentDescription = "关闭匹配歌曲与歌词",
                    onClick = onDismiss,
                    enabled = !saving,
                    tint = colors.textPrimary,
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = TingyuSpace.Space4),
                ) {
                    Text(
                        text = "匹配歌曲与歌词",
                        style = TingyuType.H3,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "原曲：${track.title.ifBlank { "未知标题" }} · ${track.artist.ifBlank { "未知艺术家" }}",
                        style = TingyuType.Small,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (saving || aiWorking || loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = colors.accent,
                        strokeWidth = 2.dp,
                    )
                }
            }

            // ---- Scrollable workbench -------------------------------------
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                item(key = "fields") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = TingyuSpace.Space20, vertical = TingyuSpace.Space4),
                        verticalArrangement = Arrangement.spacedBy(TingyuSpace.Space8),
                    ) {
                        OutlinedTextField(
                            value = title,
                            onValueChange = {
                                title = it
                                saveError = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("标题") },
                            placeholder = { Text("输入歌名", style = TingyuType.Small, color = colors.textTertiary) },
                            colors = tingyuFieldColors(),
                            enabled = !saving,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8),
                        ) {
                            OutlinedTextField(
                                value = artist,
                                onValueChange = { artist = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                label = { Text("艺术家") },
                                colors = tingyuFieldColors(),
                                enabled = !saving,
                            )
                            OutlinedTextField(
                                value = album,
                                onValueChange = { album = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                label = { Text("专辑") },
                                colors = tingyuFieldColors(),
                                enabled = !saving,
                            )
                        }
                    }
                }

                item(key = "actions") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = TingyuSpace.Space20, vertical = TingyuSpace.Space4),
                        horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TingyuChipButton(
                            label = if (loading) "搜索中…" else "重新搜索",
                            icon = Icons.Filled.Refresh,
                            filled = true,
                            enabled = !loading && !aiWorking && !saving,
                            onClick = { launchSearch(title, artist, album) },
                        )
                        TingyuChipButton(
                            label = if (aiWorking) "AI 识别中…" else "AI 识别",
                            icon = Icons.Filled.AutoAwesome,
                            enabled = !loading && !aiWorking && !saving,
                            onClick = { runAiRecognition() },
                        )
                        Text(
                            text = if (isRemoteServerTrack) "听屿服务端搜索" else "多源在线搜索",
                            style = TingyuType.Label,
                            color = colors.textTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                if (aiMessage.isNotBlank()) {
                    item(key = "ai-message") {
                        Text(
                            text = aiMessage,
                            style = TingyuType.Small,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(
                                horizontal = TingyuSpace.Space20,
                                vertical = TingyuSpace.Space4,
                            ),
                        )
                    }
                }

                aiSuggestion?.let { suggestion ->
                    item(key = "ai-suggestion") {
                        val shape = RoundedCornerShape(TingyuRadii.MD)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = TingyuSpace.Space20, vertical = TingyuSpace.Space4)
                                .clip(shape)
                                .background(colors.accentSoft)
                                .border(1.dp, colors.accent.copy(alpha = 0.35f), shape)
                                .padding(TingyuSpace.Space12),
                            verticalArrangement = Arrangement.spacedBy(TingyuSpace.Space6),
                        ) {
                            Text(
                                text = "AI 建议（尚未写入）",
                                style = TingyuType.Caption,
                                color = colors.accent,
                            )
                            val details = listOfNotNull(
                                suggestion.title.trim().takeIf { it.isNotEmpty() }?.let { "标题：$it" },
                                suggestion.artist.trim().takeIf { it.isNotEmpty() }?.let { "歌手：$it" },
                                suggestion.album.trim().takeIf { it.isNotEmpty() }?.let { "专辑：$it" },
                            )
                            Text(
                                text = details.joinToString(" · ").ifEmpty { "AI 未返回可用的歌曲信息" },
                                style = TingyuType.Small,
                                color = colors.textPrimary,
                            )
                            TingyuChipButton(
                                label = "采用建议并搜索",
                                filled = true,
                                enabled = !aiWorking && !loading && !saving,
                                onClick = { adoptSuggestion() },
                            )
                        }
                    }
                }

                item(key = "tabs") {
                    TingyuSegmentedTabs(
                        tabs = listOf("候选列表", "歌词预览与粘贴"),
                        selectedIndex = tab.ordinal,
                        onSelected = { tab = MatchTab.entries[it] },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = TingyuSpace.Space4),
                    )
                }

                if (tab == MatchTab.CANDIDATES) {
                    item(key = "candidate-status") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = TingyuSpace.Space20,
                                    end = TingyuSpace.Space20,
                                    top = TingyuSpace.Space8,
                                    bottom = TingyuSpace.Space4,
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8),
                        ) {
                            if (loading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    color = colors.accent,
                                    strokeWidth = 2.dp,
                                )
                            }
                            val status = when {
                                loading -> "正在搜索候选歌曲…"
                                searchError != null -> searchError.orEmpty()
                                else -> "候选歌曲 · ${candidates.size}"
                            }
                            Text(
                                text = status,
                                style = TingyuType.Caption,
                                color = if (searchError != null && !loading) colors.danger else colors.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (!loading && searchError == null && candidates.isEmpty()) {
                        item(key = "empty") {
                            Text(
                                text = "没有找到候选：可以手动填写标题 / 艺术家 / 专辑后保存，或调整关键词后重新搜索。",
                                style = TingyuType.Small,
                                color = colors.textTertiary,
                                modifier = Modifier.padding(
                                    horizontal = TingyuSpace.Space20,
                                    vertical = TingyuSpace.Space8,
                                ),
                            )
                        }
                    }
                    itemsIndexed(
                        items = candidates,
                        key = { index, candidate -> "${candidate.provider}-${candidate.sourceId}-$index" },
                        contentType = { _, _ -> "candidate" },
                    ) { index, candidate ->
                        MatchCandidateCard(
                            candidate = candidate,
                            track = track,
                            selectedForSong = selectedSongIndex == index,
                            selectedForLyrics = selectedLyricIndex == index,
                            enabled = !saving && !loading,
                            onAdoptSong = { adoptCandidate(index) },
                            onAdoptLyricsOnly = { adoptLyricsOnly(index) },
                            modifier = Modifier.padding(
                                horizontal = TingyuSpace.Space16,
                                vertical = TingyuSpace.Space4,
                            ),
                        )
                    }
                    item(key = "candidate-bottom-space") {
                        Spacer(Modifier.height(TingyuSpace.Space8))
                    }
                } else {
                    item(key = "lyrics-editor") {
                        val lyricCandidate = candidates.getOrNull(selectedLyricIndex)
                        MatchLyricsEditor(
                            container = container,
                            track = track,
                            title = title,
                            artist = artist,
                            candidate = lyricCandidate,
                            lyricText = lyricText,
                            includeLyrics = includeLyrics,
                            enabled = !saving,
                            onLyricTextChange = { value ->
                                lyricText = value
                                includeLyrics = value.isNotBlank()
                                saveError = null
                            },
                            onClearLyrics = {
                                lyricText = ""
                                includeLyrics = false
                                selectedLyricIndex = -1
                            },
                        )
                    }
                }
            }

            // ---- Fixed bottom save bar ------------------------------------
            HorizontalDivider(color = colors.border)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface)
                    .padding(horizontal = TingyuSpace.Space20, vertical = TingyuSpace.Space10),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space12),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = saveError ?: summary,
                        style = TingyuType.Small,
                        color = if (saveError != null) colors.danger else colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = when {
                            saving -> "正在写入曲库…"
                            isRemoteServerTrack -> "确认后写回本地曲库并同步到听屿服务端"
                            else -> "确认后写回本地曲库"
                        },
                        style = TingyuType.Label,
                        color = colors.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TingyuChipButton(
                    label = if (saving) "保存中…" else "保存并应用",
                    filled = true,
                    enabled = !saving && cleanTitle.isNotEmpty(),
                    onClick = { save() },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MatchCandidateCard(
    candidate: LyricsCandidate,
    track: TrackEntity,
    selectedForSong: Boolean,
    selectedForLyrics: Boolean,
    enabled: Boolean,
    onAdoptSong: () -> Unit,
    onAdoptLyricsOnly: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    val shape = RoundedCornerShape(TingyuRadii.MD)
    val selected = selectedForSong || selectedForLyrics
    val mismatch = TrackMatchFormat.isDurationMismatch(candidate.durationSec, track.duration)
    val matchLabel = TrackMatchFormat.matchLabel(candidate.score, candidate.durationSec, track.duration)
    val matchTint = when {
        mismatch -> colors.danger
        candidate.score >= TrackMatchFormat.HIGH_MATCH_SCORE -> colors.success
        candidate.score >= TrackMatchFormat.CLOSE_MATCH_SCORE -> colors.accent
        else -> colors.warning
    }
    val hasLyrics = candidate.lyrics.isNotBlank()
    val previewSnippet = remember(candidate.provider, candidate.sourceId, candidate.lyrics) {
        if (hasLyrics) lyricsPreview(candidate.lyrics, maxLines = 2) else ""
    }
    val metaLine = remember(
        candidate.durationSec,
        candidate.coverUrl,
        candidate.isSynced,
        hasLyrics,
        track.duration,
    ) {
        buildList {
            if (candidate.durationSec != null && candidate.durationSec > 0.0) {
                add(TrackMatchFormat.durationWithDeltaLabel(candidate.durationSec, track.duration))
            }
            if (!candidate.coverUrl.isNullOrBlank()) {
                add("有封面")
            }
            add(if (hasLyrics) TrackMatchFormat.lyricsFormatLabel(candidate.isSynced) else "暂无歌词")
        }.joinToString(" · ")
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) colors.selected else colors.surfaceRaised)
            .border(
                1.dp,
                if (selected) colors.accent.copy(alpha = 0.55f) else colors.border,
                shape,
            )
            .padding(TingyuSpace.Space12),
        verticalArrangement = Arrangement.spacedBy(TingyuSpace.Space6),
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            TingyuCoverArt(
                model = candidate.coverUrl,
                size = 48.dp,
                cornerRadius = TingyuRadii.SM,
                contentDescription = "${candidate.title.ifBlank { "候选歌曲" }} 封面",
            )
            Spacer(Modifier.width(TingyuSpace.Space12))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${candidate.title.ifBlank { "未知标题" }} · ${candidate.artist.ifBlank { "未知艺术家" }}",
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
                Spacer(Modifier.height(TingyuSpace.Space4))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space6),
                ) {
                    TingyuBadge(text = TrackMatchFormat.providerLabel(candidate.provider))
                    TingyuBadge(
                        text = matchLabel,
                        tint = matchTint,
                        container = colors.surfaceSunken,
                    )
                    Text(
                        text = metaLine,
                        style = TingyuType.Label,
                        color = if (mismatch) colors.danger else colors.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                if (candidate.note.isNotBlank()) {
                    Spacer(Modifier.height(TingyuSpace.Space4))
                    Text(
                        text = candidate.note,
                        style = TingyuType.Label,
                        color = colors.textTertiary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (previewSnippet.isNotEmpty()) {
            Text(
                text = previewSnippet,
                style = TingyuType.Small,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TingyuChipButton(
                label = if (selectedForLyrics && !selectedForSong) "已选歌词" else "只选歌词",
                enabled = enabled && hasLyrics,
                onClick = onAdoptLyricsOnly,
            )
            TingyuChipButton(
                label = if (selectedForSong) "已采用" else "采用歌曲",
                filled = true,
                enabled = enabled,
                onClick = onAdoptSong,
            )
        }
    }
}

@Composable
private fun MatchLyricsEditor(
    container: AppContainer,
    track: TrackEntity,
    title: String,
    artist: String,
    candidate: LyricsCandidate?,
    lyricText: String,
    includeLyrics: Boolean,
    enabled: Boolean,
    onLyricTextChange: (String) -> Unit,
    onClearLyrics: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    val isSynced = remember(lyricText) {
        lyricText.isNotBlank() && container.enrichCoordinator.parseLyrics(lyricText).synced.isNotEmpty()
    }
    val previewCover = candidate?.coverUrl?.trim()?.takeIf { it.isNotEmpty() }
        ?: track.coverArtPath
        ?: track.coverArtUrl
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = TingyuSpace.Space20, vertical = TingyuSpace.Space8),
        verticalArrangement = Arrangement.spacedBy(TingyuSpace.Space10),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TingyuCoverArt(
                model = previewCover,
                size = 56.dp,
                cornerRadius = TingyuRadii.SM,
                contentDescription = "${title.ifBlank { track.title }} 封面",
            )
            Spacer(Modifier.width(TingyuSpace.Space12))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${title.trim().ifBlank { "未填写标题" }} · ${artist.trim().ifBlank { "未知艺术家" }}",
                    style = TingyuType.Caption,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val heading = when {
                    candidate != null -> buildString {
                        append("歌词来源：")
                        append(TrackMatchFormat.providerLabel(candidate.provider))
                        if (candidate.lyrics.isNotBlank()) {
                            append(" · ")
                            append(TrackMatchFormat.lyricsFormatLabel(isSynced))
                        }
                    }
                    includeLyrics -> "手动编辑歌词"
                    else -> "不修改歌词"
                }
                Text(
                    text = heading,
                    style = TingyuType.Small,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val candidateAlbum = candidate?.album?.takeIf { it.isNotBlank() }
                if (candidateAlbum != null) {
                    Text(
                        text = candidateAlbum,
                        style = TingyuType.Small,
                        color = colors.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8),
        ) {
            TingyuBadge(
                text = if (includeLyrics) "将写入歌词" else "不修改歌词",
                tint = if (includeLyrics) colors.accent else colors.textSecondary,
                container = if (includeLyrics) colors.accentSoft else colors.surfaceSunken,
            )
            if (lyricText.isNotBlank()) {
                TingyuBadge(
                    text = TrackMatchFormat.lyricsFormatLabel(isSynced),
                    tint = colors.textSecondary,
                    container = colors.surfaceSunken,
                )
            }
            Spacer(Modifier.weight(1f))
            if (includeLyrics || lyricText.isNotBlank()) {
                TingyuChipButton(
                    label = "不修改歌词",
                    enabled = enabled,
                    onClick = onClearLyrics,
                )
            }
        }
        OutlinedTextField(
            value = lyricText,
            onValueChange = onLyricTextChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 200.dp),
            label = { Text("歌词（可编辑或粘贴 LRC / 纯文本）") },
            placeholder = {
                Text(
                    text = "选择候选歌曲的「只选歌词」，或直接粘贴 LRC / TXT 歌词…",
                    style = TingyuType.Small,
                    color = colors.textTertiary,
                )
            },
            textStyle = TingyuType.Small.copy(color = colors.textPrimary),
            colors = tingyuFieldColors(),
            enabled = enabled,
            minLines = 10,
            maxLines = 22,
        )
    }
}
