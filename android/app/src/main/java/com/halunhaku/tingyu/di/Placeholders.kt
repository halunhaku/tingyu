package com.halunhaku.tingyu.di

import com.halunhaku.tingyu.data.db.MusicSourceEntity
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.data.prefs.CredentialStore
import com.halunhaku.tingyu.data.repository.LibraryRepository
import com.halunhaku.tingyu.domain.enrich.LrcParser
import com.halunhaku.tingyu.domain.model.EnrichCoordinator
import com.halunhaku.tingyu.domain.model.EnrichResult
import com.halunhaku.tingyu.domain.model.LyricsCandidate
import com.halunhaku.tingyu.domain.model.ParsedLyrics
import com.halunhaku.tingyu.domain.model.ServerAiEnrichSuggestion
import com.halunhaku.tingyu.domain.model.TrackAiSuggestion
import com.halunhaku.tingyu.domain.model.PlaybackController
import com.halunhaku.tingyu.domain.model.PlaybackError
import com.halunhaku.tingyu.domain.model.PlaybackState
import com.halunhaku.tingyu.domain.model.QuarkFolderEntry
import com.halunhaku.tingyu.domain.model.QuarkQrPollResult
import com.halunhaku.tingyu.domain.model.QuarkQrSession
import com.halunhaku.tingyu.domain.model.RepeatMode
import com.halunhaku.tingyu.domain.model.SourceCoordinator
import com.halunhaku.tingyu.domain.model.StreamSpec
import com.halunhaku.tingyu.domain.model.SyncProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * In-memory PlaybackController used until stage 4's Media3 controller lands.
 *
 * It owns the full state machine the UI needs (queue, index, repeat, shuffle,
 * error clearing) but produces no audio and never touches ExoPlayer, so the
 * scaffold compiles, runs and can be unit-tested on the JVM.
 */
class PlaceholderPlaybackController : PlaybackController {

    private val _state = MutableStateFlow(PlaybackState())
    override val state: StateFlow<PlaybackState> = _state.asStateFlow()

    override fun playQueue(tracks: List<TrackEntity>, startIndex: Int) {
        if (tracks.isEmpty()) {
            _state.value = PlaybackState(repeatMode = _state.value.repeatMode, shuffleEnabled = _state.value.shuffleEnabled)
            return
        }
        val index = startIndex.coerceIn(0, tracks.lastIndex)
        val track = tracks[index]
        _state.update {
            it.copy(
                currentTrack = track,
                queue = tracks,
                currentIndex = index,
                isPlaying = true,
                isBuffering = false,
                positionMs = 0L,
                durationMs = track.durationMs,
                error = null,
            )
        }
    }

    override fun togglePlayPause() {
        _state.update { current ->
            if (current.currentTrack == null) current else current.copy(isPlaying = !current.isPlaying)
        }
    }

    override fun play() {
        _state.update { if (it.currentTrack == null) it else it.copy(isPlaying = true) }
    }

    override fun pause() {
        _state.update { it.copy(isPlaying = false) }
    }

    override fun seekTo(positionMs: Long) {
        _state.update { current ->
            val max = if (current.durationMs > 0) current.durationMs else Long.MAX_VALUE
            current.copy(positionMs = positionMs.coerceIn(0L, max))
        }
    }

    override fun skipNext() {
        _state.update { current ->
            if (current.queue.isEmpty()) return@update current
            if (current.repeatMode == RepeatMode.ONE) {
                return@update current.copy(positionMs = 0L)
            }
            val nextIndex = current.currentIndex + 1
            if (nextIndex > current.queue.lastIndex) {
                if (current.repeatMode == RepeatMode.ALL) {
                    current.withIndex(0)
                } else {
                    current.copy(isPlaying = false, positionMs = 0L)
                }
            } else {
                current.withIndex(nextIndex)
            }
        }
    }

    override fun skipPrevious() {
        _state.update { current ->
            if (current.queue.isEmpty()) return@update current
            if (current.positionMs > RESTART_THRESHOLD_MS) {
                return@update current.copy(positionMs = 0L)
            }
            val prevIndex = if (current.currentIndex > 0) {
                current.currentIndex - 1
            } else {
                current.queue.lastIndex
            }
            current.withIndex(prevIndex)
        }
    }

    override fun playAt(index: Int) {
        _state.update { current ->
            if (index !in current.queue.indices) return@update current
            current.withIndex(index)
        }
    }

    override fun addToQueue(track: TrackEntity) {
        _state.update { current ->
            val queue = current.queue + track
            if (current.currentIndex < 0) {
                current.copy(
                    queue = queue,
                    currentIndex = 0,
                    currentTrack = track,
                    durationMs = track.durationMs,
                )
            } else {
                current.copy(queue = queue)
            }
        }
    }

    override fun removeFromQueue(index: Int) {
        _state.update { current ->
            if (index !in current.queue.indices) return@update current
            val queue = current.queue.toMutableList().also { it.removeAt(index) }
            if (queue.isEmpty()) {
                return@update current.copy(
                    queue = emptyList(),
                    currentIndex = -1,
                    currentTrack = null,
                    isPlaying = false,
                    positionMs = 0L,
                    durationMs = 0L,
                )
            }
            val newIndex = when {
                index < current.currentIndex -> current.currentIndex - 1
                index == current.currentIndex -> current.currentIndex.coerceAtMost(queue.lastIndex)
                else -> current.currentIndex
            }
            val trackChanged = index <= current.currentIndex
            current.copy(
                queue = queue,
                currentIndex = newIndex,
                currentTrack = queue[newIndex],
                positionMs = if (trackChanged) 0L else current.positionMs,
                durationMs = if (trackChanged) queue[newIndex].durationMs else current.durationMs,
            )
        }
    }

    override fun moveQueueItem(from: Int, to: Int) {
        _state.update { current ->
            if (from !in current.queue.indices || to !in current.queue.indices || from == to) {
                return@update current
            }
            val queue = current.queue.toMutableList()
            val item = queue.removeAt(from)
            queue.add(to, item)
            val index = current.currentIndex
            val newIndex = when {
                index == from -> to
                from < index && to >= index -> index - 1
                from > index && to <= index -> index + 1
                else -> index
            }
            current.copy(queue = queue, currentIndex = newIndex, currentTrack = queue.getOrNull(newIndex))
        }
    }

    override fun cycleRepeatMode() {
        _state.update { current ->
            val next = when (current.repeatMode) {
                RepeatMode.OFF -> RepeatMode.ALL
                RepeatMode.ALL -> RepeatMode.ONE
                RepeatMode.ONE -> RepeatMode.OFF
            }
            current.copy(repeatMode = next)
        }
    }

    override fun toggleShuffle() {
        _state.update { it.copy(shuffleEnabled = !it.shuffleEnabled) }
    }

    override fun clearError() {
        _state.update { it.copy(error = null) }
    }

    /** Test/UI helper: publish an error without a real player. */
    fun setError(error: PlaybackError?) {
        _state.update { it.copy(error = error) }
    }

    private fun PlaybackState.withIndex(index: Int): PlaybackState {
        val track = queue.getOrNull(index) ?: return this
        return copy(
            currentIndex = index,
            currentTrack = track,
            positionMs = 0L,
            durationMs = track.durationMs,
            isPlaying = true,
            error = null,
        )
    }

    companion object {
        const val RESTART_THRESHOLD_MS = 3_000L
    }
}

/**
 * Placeholder StreamResolver/SourceCoordinator. Local-file resolution works
 * (so a hand-seeded local track can be inspected); every remote operation
 * returns Result.failure(NotImplementedError) naming the stage 4 contract.
 * deleteSource already works because it is pure Room + CredentialStore.
 */
class PlaceholderSourceCoordinator(
    private val repository: LibraryRepository,
    private val credentialStore: CredentialStore,
) : SourceCoordinator {

    private val _syncProgress = MutableStateFlow<Map<String, SyncProgress>>(emptyMap())
    override val syncProgress: StateFlow<Map<String, SyncProgress>> = _syncProgress.asStateFlow()

    override suspend fun resolve(track: TrackEntity): Result<StreamSpec> =
        Result.success(
            StreamSpec(
                uri = track.filePathOrUrl,
                sourceId = track.sourceId,
            ),
        )

    override suspend fun invalidateQuark(sourceId: String, fid: String) = Unit

    override suspend fun addLocalSource(name: String, treeUri: String): Result<MusicSourceEntity> =
        notImplemented("addLocalSource")

    override suspend fun testWebDav(
        url: String,
        username: String,
        password: String,
        rootPath: String,
    ): Result<Unit> = notImplemented("testWebDav")

    override suspend fun addWebDavSource(
        name: String,
        url: String,
        username: String,
        password: String,
        rootPath: String,
    ): Result<MusicSourceEntity> = notImplemented("addWebDavSource")

    override suspend fun startQuarkQrLogin(): Result<QuarkQrSession> =
        notImplemented("startQuarkQrLogin")

    override suspend fun pollQuarkQrLogin(token: String): QuarkQrPollResult =
        QuarkQrPollResult.Error("夸克扫码登录将在阶段 4 接入")

    override suspend fun validateQuarkCookie(cookie: String): Result<String> =
        notImplemented("validateQuarkCookie")

    override suspend fun listQuarkFolders(
        cookie: String,
        parentFid: String,
    ): Result<List<QuarkFolderEntry>> = notImplemented("listQuarkFolders")

    override suspend fun addQuarkSource(
        name: String,
        cookie: String,
        accountName: String?,
        folderFid: String,
        folderPath: String,
    ): Result<MusicSourceEntity> = notImplemented("addQuarkSource")

    override suspend fun testTingyuServer(
        baseUrl: String,
        token: String,
    ): Result<com.halunhaku.tingyu.domain.model.ServerInfo> =
        notImplemented("testTingyuServer")

    override suspend fun addTingyuServerSource(
        name: String,
        baseUrl: String,
        token: String,
    ): Result<MusicSourceEntity> = notImplemented("addTingyuServerSource")

    override suspend fun updateTingyuServerSource(
        sourceId: String,
        baseUrl: String,
        token: String?,
    ): Result<MusicSourceEntity> = notImplemented("updateTingyuServerSource")

    override suspend fun enrichRemoteTrack(
        track: TrackEntity,
        title: String?,
        artist: String?,
        album: String?,
    ): Result<TrackEntity> = notImplemented("enrichRemoteTrack")

    override suspend fun enrichRemoteTrackAi(track: TrackEntity): Result<TrackEntity> =
        notImplemented("enrichRemoteTrackAi")

    override suspend fun previewRemoteAiSuggestion(
        track: TrackEntity,
    ): Result<ServerAiEnrichSuggestion> = notImplemented("previewRemoteAiSuggestion")

    override suspend fun updateRemoteTrack(
        track: TrackEntity,
        title: String?,
        artist: String?,
        album: String?,
        coverArtUrl: String?,
    ): Result<TrackEntity> = notImplemented("updateRemoteTrack")

    override suspend fun searchRemoteLyrics(
        track: TrackEntity,
        includeText: Boolean,
        title: String,
        artist: String,
        album: String?,
        durationMs: Long,
    ): Result<List<com.halunhaku.tingyu.domain.model.LyricsCandidate>> =
        Result.success(emptyList())

    override suspend fun applyTrackMatch(
        track: TrackEntity,
        title: String?,
        artist: String?,
        album: String?,
        coverUrl: String?,
        lyrics: String?,
        applyLyrics: Boolean,
    ): Result<TrackEntity> = notImplemented("applyTrackMatch")

    override suspend fun fetchRemoteLyrics(track: TrackEntity): Result<String?> =
        Result.success(null)

    override suspend fun triggerRemoteScan(
        sourceId: String,
    ): Result<com.halunhaku.tingyu.domain.model.ServerJob> =
        notImplemented("triggerRemoteScan")

    override suspend fun matchRemoteLyrics(track: TrackEntity): Result<String?> =
        Result.success(null)

    override suspend fun syncSource(sourceId: String): Result<Int> =
        notImplemented("syncSource")

    override suspend fun deleteSource(sourceId: String) {
        repository.deleteSource(sourceId)
        credentialStore.clearForSource(sourceId)
    }

    private fun <T> notImplemented(op: String): Result<T> =
        Result.failure(NotImplementedError("$op 将在阶段 4 实现"))
}

/**
 * Placeholder EnrichCoordinator. LRC parsing and lyric persistence already
 * work; online search, metadata enrichment and AI enrichment are stage 4.
 */
class PlaceholderEnrichCoordinator(
    private val repository: LibraryRepository,
) : EnrichCoordinator {

    override fun parseLyrics(raw: String?): ParsedLyrics = LrcParser.parse(raw)

    override suspend fun searchLyrics(
        title: String,
        artist: String,
        album: String?,
        durationSec: Double?,
    ): List<LyricsCandidate> = emptyList()

    override suspend fun enrichTrack(track: TrackEntity): Result<EnrichResult> =
        Result.failure(NotImplementedError("enrichTrack 将在阶段 4 实现"))

    override suspend fun saveTrackLyrics(trackId: String, rawLyrics: String) {
        repository.updateLyrics(trackId, rawLyrics)
    }

    override suspend fun enrichWithAi(track: TrackEntity): Result<EnrichResult> =
        Result.failure(NotImplementedError("enrichWithAi 将在阶段 4 实现"))

    override suspend fun previewAiSuggestion(track: TrackEntity): Result<TrackAiSuggestion> =
        Result.failure(NotImplementedError("previewAiSuggestion 将在阶段 4 实现"))
}
