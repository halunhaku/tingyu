package com.halunhaku.tingyu.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.data.prefs.PlaybackMode
import com.halunhaku.tingyu.data.prefs.SettingsStore
import com.halunhaku.tingyu.data.repository.LibraryRepository
import com.halunhaku.tingyu.domain.model.PlaybackController
import com.halunhaku.tingyu.domain.model.PlaybackError
import com.halunhaku.tingyu.domain.model.PlaybackErrorKind
import com.halunhaku.tingyu.domain.model.PlaybackState
import com.halunhaku.tingyu.domain.model.StreamResolver
import com.halunhaku.tingyu.domain.model.StreamSpec
import com.halunhaku.tingyu.sources.CoverCache
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * Media3 ExoPlayer implementation of [PlaybackController].
 *
 * Queue rules live in [QueueEngine]; this class only resolves stream specs
 * (on IO), feeds the shared [ExoPlayer] one item at a time, mirrors player
 * events into [state], prefetches the next two remote tracks, and persists
 * playback mode / last track / progress to [SettingsStore] with a debounce.
 *
 * Like every Media3 player consumer, the public [PlaybackController] methods
 * are expected to be called from the main thread (UI and MediaSessionService
 * both do). Async work hops to IO and resumes on the injected [scope] which
 * defaults to `Dispatchers.Main.immediate`.
 */
class TingyuExoPlayerController(
    context: Context,
    private val streamResolver: StreamResolver,
    private val libraryRepository: LibraryRepository,
    private val settingsStore: SettingsStore,
    httpClient: OkHttpClient,
    private val recoverer: QuarkLinkRecoverer = QuarkLinkRecoverer(streamResolver),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    onSetCookie: ((sourceId: String, setCookies: List<String>) -> Unit)? = null,
    private val remotePlaybackReporter: (suspend (TrackEntity, Long) -> Unit)? = null,
) : PlaybackController {

    private val appContext: Context = context.applicationContext
    private val playbackHttpClient: OkHttpClient = httpClient

    private val engine = QueueEngine()
    private val resolvedSpecs = HashMap<Int, StreamSpec>()

    private val _state = MutableStateFlow(
        PlaybackState(
            repeatMode = engine.repeatMode,
            shuffleEnabled = engine.shuffleEnabled,
        ),
    )
    override val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private var playerRef: ExoPlayer? = null
    private var headerRegistryRef: StreamHeaderRegistry? = null
    private var currentSpec: StreamSpec? = null
    private var currentLoadedIndex: Int = -1

    /** Guards async track loads: only the latest request may touch the player. */
    private var playGeneration: Long = 0L

    /** Guards queue-structure changes so stale prefetches are inert. */
    private var queueGeneration: Long = 0L

    private var lastRecordedTrackId: String? = null
    private var playedMsForTrack: Long = 0L
    private var pendingSeekMs: Long? = null
    private var pendingSeekTrackId: String? = null
    private var networkRetryCount: Int = 0
    private var progressJob: Job? = null
    private var persistJob: Job? = null

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            onNetworkRestored()
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> _state.update { it.copy(isBuffering = true) }

                Player.STATE_READY -> {
                    val player = playerRef
                    val duration = player?.duration?.takeIf { it > 0L } ?: _state.value.durationMs
                    _state.update { state ->
                        state.copy(
                            isBuffering = false,
                            durationMs = if (duration > 0L) duration else state.durationMs,
                            isPlaying = player?.playWhenReady ?: state.isPlaying,
                        )
                    }
                    networkRetryCount = 0
                }

                Player.STATE_ENDED -> {
                    _state.update { it.copy(isBuffering = false) }
                    handleTrackEnded()
                }

                else -> Unit
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val player = playerRef
            val playWhenReady = player?.playWhenReady ?: isPlaying
            _state.update { state ->
                state.copy(
                    isPlaying = playWhenReady,
                    isBuffering = if (isPlaying) false else state.isBuffering,
                )
            }
            if (isPlaying) {
                startProgressTicker()
            } else {
                schedulePersist()
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            _state.update { state ->
                state.copy(
                    isPlaying = playWhenReady,
                    isBuffering = if (!playWhenReady) false else state.isBuffering,
                )
            }
            if (!playWhenReady) {
                progressJob?.cancel()
                schedulePersist()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            handlePlayerError(error)
        }
    }

    init {
        if (onSetCookie != null) {
            PlaybackPlayerHolder.onSetCookie = onSetCookie
        }
        restoreSettings()
        registerNetworkCallback()
    }

    /** Clears cached resolved stream specs (e.g. after editing a server token/URL). */
    fun invalidateResolvedSpecs() {
        resolvedSpecs.clear()
        if (playerRef?.isPlaying != true) {
            currentSpec = null
        }
    }

    private fun registerNetworkCallback() {
        try {
            val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            manager?.registerDefaultNetworkCallback(networkCallback)
        } catch (_: Throwable) {
            // Connectivity callbacks are a resilience enhancement; playback
            // remains usable when they cannot be registered.
        }
    }

    private fun onNetworkRestored() {
        if (!scope.isActive) return
        scope.launch {
            val snapshot = _state.value
            if (snapshot.error?.kind != PlaybackErrorKind.NETWORK) return@launch
            if (snapshot.currentTrack == null) return@launch
            if (networkRetryCount >= MAX_NETWORK_AUTO_RETRIES) return@launch
            val index = engine.currentIndex
            if (index !in engine.queue.indices) return@launch
            networkRetryCount++
            _state.update { it.copy(error = null) }
            resolvedSpecs.remove(index)
            requestPlay(index, snapshot.positionMs, playWhenReady = true)
        }
    }

    // ---- PlaybackController ------------------------------------------------

    override fun playQueue(tracks: List<TrackEntity>, startIndex: Int) {
        resolvedSpecs.clear()
        queueGeneration++
        networkRetryCount = 0
        pendingSeekMs = null
        pendingSeekTrackId = null
        if (tracks.isEmpty()) {
            engine.clear()
            playGeneration++
            progressJob?.cancel()
            playerRef?.let { player ->
                player.stop()
                player.clearMediaItems()
            }
            currentSpec = null
            currentLoadedIndex = -1
            lastRecordedTrackId = null
            _state.value = PlaybackState(
                repeatMode = engine.repeatMode,
                shuffleEnabled = engine.shuffleEnabled,
            )
            schedulePersist(delayMs = 0L)
            return
        }
        engine.playQueue(tracks, startIndex)
        val index = engine.currentIndex
        if (index !in engine.queue.indices) return
        requestPlay(index, 0L, playWhenReady = true)
    }

    override fun togglePlayPause() {
        if (_state.value.currentTrack == null) {
            if (engine.queue.isNotEmpty()) play()
            return
        }
        if (_state.value.isPlaying) pause() else play()
    }

    override fun play() {
        val snapshot = _state.value
        if (snapshot.currentTrack == null) {
            if (engine.queue.isNotEmpty()) {
                requestPlay(engine.currentIndex.coerceAtLeast(0), 0L, playWhenReady = true)
            }
            return
        }
        val player = playerRef
        if (player == null || currentSpec == null || snapshot.error != null) {
            if (snapshot.error != null) {
                resolvedSpecs.remove(engine.currentIndex)
            }
            requestPlay(
                index = engine.currentIndex.coerceAtLeast(0),
                startPositionMs = snapshot.positionMs,
                playWhenReady = true,
            )
            return
        }
        if (player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0L)
            player.prepare()
        }
        player.play()
        TingyuPlaybackService.start(appContext)
        _state.update { it.copy(isPlaying = true, error = null) }
        startProgressTicker()
        schedulePersist()
    }

    override fun pause() {
        playerRef?.pause()
        progressJob?.cancel()
        _state.update { it.copy(isPlaying = false, isBuffering = false) }
        schedulePersist()
    }

    override fun seekTo(positionMs: Long) {
        val duration = _state.value.durationMs
        val max = if (duration > 0L) duration else Long.MAX_VALUE
        val target = positionMs.coerceIn(0L, max)
        val player = playerRef
        if (player == null || currentSpec == null) {
            // Still resolving the stream (or no player yet): remember the
            // target so startPlayback begins from it instead of dropping it.
            pendingSeekMs = target
            pendingSeekTrackId = _state.value.currentTrack?.id
            _state.update { it.copy(positionMs = target) }
            schedulePersist()
            return
        }
        player.seekTo(target)
        _state.update { it.copy(positionMs = target) }
        schedulePersist()
    }

    override fun skipNext() {
        if (engine.queue.isEmpty()) return
        val next = engine.nextIndex(isManualSkip = true)
        if (next < 0) {
            stopAtQueueEnd()
            return
        }
        requestPlay(next, 0L, playWhenReady = true)
    }

    override fun skipPrevious() {
        if (engine.queue.isEmpty()) return
        val target = engine.previousIndex(currentPositionMs())
        if (target < 0) return
        if (target == engine.currentIndex) {
            val wasPlaying = _state.value.isPlaying
            val player = playerRef
            if (player != null && currentSpec != null) {
                player.seekTo(0L)
                if (player.playbackState == Player.STATE_ENDED) player.prepare()
                if (wasPlaying) player.play()
                _state.update { it.copy(positionMs = 0L, isPlaying = wasPlaying) }
                schedulePersist()
            } else {
                requestPlay(engine.currentIndex, 0L, playWhenReady = wasPlaying)
            }
            return
        }
        requestPlay(target, 0L, playWhenReady = _state.value.isPlaying)
    }

    override fun playAt(index: Int) {
        if (index !in engine.queue.indices) return
        requestPlay(index, 0L, playWhenReady = true)
    }

    override fun addToQueue(track: TrackEntity) {
        if (engine.queue.isEmpty()) {
            playQueue(listOf(track), 0)
            return
        }
        engine.addToQueue(track)
        queueGeneration++
        _state.update { it.copy(queue = engine.queue) }
        schedulePersist()
        prefetchUpcoming(queueGeneration)
    }

    override fun removeFromQueue(index: Int) {
        if (index !in engine.queue.indices) return
        val previousCurrentIndex = engine.currentIndex
        val previousTrackId = engine.currentTrack?.id
        val wasPlaying = _state.value.isPlaying
        if (!engine.removeFromQueue(index)) return
        resolvedSpecs.clear()
        queueGeneration++

        if (engine.queue.isEmpty()) {
            playGeneration++
            progressJob?.cancel()
            playerRef?.let { player ->
                player.stop()
                player.clearMediaItems()
            }
            currentSpec = null
            currentLoadedIndex = -1
            lastRecordedTrackId = null
            _state.update { state ->
                state.copy(
                    currentTrack = null,
                    queue = emptyList(),
                    currentIndex = -1,
                    isPlaying = false,
                    isBuffering = false,
                    positionMs = 0L,
                    durationMs = 0L,
                    error = null,
                )
            }
            schedulePersist(delayMs = 0L)
            return
        }

        val newIndex = engine.currentIndex
        val newTrack = engine.currentTrack
        if (index == previousCurrentIndex || previousTrackId != newTrack?.id) {
            currentSpec = null
            requestPlay(newIndex, 0L, playWhenReady = wasPlaying)
        } else {
            currentLoadedIndex = newIndex
            _state.update { state ->
                state.copy(
                    currentTrack = newTrack,
                    queue = engine.queue,
                    currentIndex = newIndex,
                )
            }
            prefetchUpcoming(queueGeneration)
            schedulePersist()
        }
    }

    override fun moveQueueItem(from: Int, to: Int) {
        if (!engine.moveQueueItem(from, to)) return
        resolvedSpecs.clear()
        queueGeneration++
        currentLoadedIndex = engine.currentIndex
        _state.update { state ->
            state.copy(
                queue = engine.queue,
                currentIndex = engine.currentIndex,
                currentTrack = engine.currentTrack,
            )
        }
        prefetchUpcoming(queueGeneration)
        schedulePersist()
    }

    override fun cycleRepeatMode() {
        engine.cycleRepeatMode()
        _state.update { it.copy(repeatMode = engine.repeatMode) }
        schedulePersist()
        if (engine.currentTrack != null) {
            prefetchUpcoming(queueGeneration)
        }
    }

    override fun toggleShuffle() {
        engine.toggleShuffle()
        resolvedSpecs.clear()
        queueGeneration++
        currentLoadedIndex = engine.currentIndex
        _state.update { state ->
            state.copy(
                queue = engine.queue,
                currentIndex = engine.currentIndex,
                currentTrack = engine.currentTrack,
                shuffleEnabled = engine.shuffleEnabled,
            )
        }
        schedulePersist()
        if (engine.currentTrack != null) {
            prefetchUpcoming(queueGeneration)
        }
    }

    override fun clearError() {
        _state.update { it.copy(error = null) }
    }

    // ---- Loading / playback ------------------------------------------------

    private fun requestPlay(index: Int, startPositionMs: Long, playWhenReady: Boolean) {
        if (index !in engine.queue.indices) return
        if (engine.currentIndex != index && !engine.playAt(index)) return
        val track = engine.currentTrack ?: return
        val token = ++playGeneration
        val startPos = startPositionMs.coerceAtLeast(0L)
        lastRecordedTrackId = null
        playedMsForTrack = 0L
        publishTrackLoading(track, startPos, playWhenReady)

        val cached = resolvedSpecs[index]
        if (cached != null) {
            startPlayback(track, index, cached, startPos, playWhenReady, token)
            return
        }

        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    streamResolver.resolve(track)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Result.failure(e)
                }
            }
            if (token != playGeneration) return@launch
            val spec = result.getOrNull()
            if (spec != null) {
                resolvedSpecs[index] = spec
                startPlayback(track, index, spec, startPos, playWhenReady, token)
            } else {
                val error = result.exceptionOrNull() ?: IllegalStateException("无法解析音频流")
                val playbackError = PlaybackErrorMapper.map(
                    error = error,
                    isQuark = isQuarkTrack(track, null),
                )
                failPlayback(playbackError)
            }
        }
    }

    private fun publishTrackLoading(track: TrackEntity, positionMs: Long, playWhenReady: Boolean) {
        _state.update { state ->
            state.copy(
                currentTrack = track,
                queue = engine.queue,
                currentIndex = engine.currentIndex,
                isPlaying = playWhenReady,
                isBuffering = true,
                positionMs = positionMs,
                durationMs = if (track.durationMs > 0L) track.durationMs else state.durationMs,
                repeatMode = engine.repeatMode,
                shuffleEnabled = engine.shuffleEnabled,
                error = null,
            )
        }
    }

    private fun startPlayback(
        track: TrackEntity,
        index: Int,
        spec: StreamSpec,
        startPositionMs: Long,
        playWhenReady: Boolean,
        token: Long,
    ) {
        if (token != playGeneration) return
        currentSpec = spec
        currentLoadedIndex = index
        val player = ensurePlayer()
        registerSpecHeaders(track, spec)

        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.album)
        artworkUri(track)?.let { metadataBuilder.setArtworkUri(it) }

        val item = MediaItem.Builder()
            .setUri(spec.uri)
            .setMediaId(track.id)
            .setMediaMetadata(metadataBuilder.build())
            .build()

        val pending = pendingSeekMs
        val usePending = pending != null &&
            (pendingSeekTrackId == null || pendingSeekTrackId == track.id)
        val position = (if (usePending) pending!! else startPositionMs).coerceAtLeast(0L)
        if (usePending || pendingSeekTrackId != track.id) {
            pendingSeekMs = null
            pendingSeekTrackId = null
        }
        player.setMediaItem(item, position)
        player.prepare()
        if (playWhenReady) {
            player.play()
            TingyuPlaybackService.start(appContext)
        } else {
            player.pause()
        }

        _state.update { state ->
            state.copy(
                currentTrack = track,
                queue = engine.queue,
                currentIndex = index,
                isPlaying = playWhenReady,
                isBuffering = true,
                positionMs = position,
                durationMs = if (track.durationMs > 0L) track.durationMs else state.durationMs,
                repeatMode = engine.repeatMode,
                shuffleEnabled = engine.shuffleEnabled,
                error = null,
            )
        }
        startProgressTicker()
        schedulePersist()
        prefetchUpcoming(queueGeneration)
    }

    private fun handleTrackEnded() {
        if (engine.queue.isEmpty()) return
        val current = engine.currentIndex
        val next = engine.nextIndex(isManualSkip = false)
        when {
            next < 0 -> stopAtQueueEnd()

            next == current -> {
                // RepeatOne natural completion: loop the loaded item.
                val player = playerRef
                if (player != null && currentSpec != null) {
                    playGeneration++
                    player.seekTo(0L)
                    player.prepare()
                    player.play()
                    _state.update {
                        it.copy(
                            isPlaying = true,
                            isBuffering = true,
                            positionMs = 0L,
                            error = null,
                        )
                    }
                    startProgressTicker()
                    schedulePersist()
                } else {
                    requestPlay(current, 0L, playWhenReady = true)
                }
            }

            else -> requestPlay(next, 0L, playWhenReady = true)
        }
    }

    private fun stopAtQueueEnd() {
        playGeneration++
        progressJob?.cancel()
        playerRef?.let { player ->
            player.pause()
            player.seekTo(0L)
        }
        _state.update { it.copy(isPlaying = false, isBuffering = false, positionMs = 0L) }
        schedulePersist(delayMs = 0L)
    }

    private fun failPlayback(error: PlaybackError) {
        progressJob?.cancel()
        _state.update { it.copy(isPlaying = false, isBuffering = false, error = error) }
        schedulePersist(delayMs = 0L)
    }

    // ---- Error handling / Quark recovery -----------------------------------

    private fun handlePlayerError(error: PlaybackException) {
        val track = _state.value.currentTrack ?: engine.currentTrack
        val isQuark = track != null && isQuarkTrack(track, currentSpec)
        val mapped = PlaybackErrorMapper.mapPlaybackException(
            error,
            isQuark,
            isTingyuServerTrack(track),
        )
        if (track != null && isQuark && mapped.kind == PlaybackErrorKind.LINK_EXPIRED) {
            val recoverTrack = track
            val savedPosition = savedPositionForRecovery()
            val fid = currentSpec?.quarkFid ?: QuarkLinkRecoverer.fidOf(recoverTrack.filePathOrUrl)
            val token = playGeneration
            progressJob?.cancel()
            _state.update { it.copy(isPlaying = false, isBuffering = true, error = null) }
            scope.launch {
                val outcome = withContext(Dispatchers.IO) {
                    recoverer.recover(
                        track = recoverTrack,
                        httpCode = mapped.httpCode,
                        savedPositionMs = savedPosition,
                        fid = fid,
                    )
                }
                if (token != playGeneration) return@launch
                when (outcome) {
                    is QuarkRecoveryOutcome.Recovered -> {
                        val index = engine.currentIndex
                        if (index !in engine.queue.indices) return@launch
                        resolvedSpecs[index] = outcome.spec
                        currentSpec = outcome.spec
                        val newToken = ++playGeneration
                        startPlayback(
                            track = recoverTrack,
                            index = index,
                            spec = outcome.spec,
                            startPositionMs = outcome.savedPositionMs,
                            playWhenReady = true,
                            token = newToken,
                        )
                    }

                    is QuarkRecoveryOutcome.Failed -> failPlayback(outcome.playbackError)

                    is QuarkRecoveryOutcome.CoolingDown,
                    QuarkRecoveryOutcome.NotApplicable -> failPlayback(mapped)
                }
            }
        } else {
            failPlayback(mapped)
        }
    }

    private fun savedPositionForRecovery(): Long {
        val fromPlayer = playerRef?.currentPosition?.takeIf { it > 0L }
        val fromState = _state.value.positionMs.takeIf { it > 0L }
        return (fromPlayer ?: fromState ?: 0L).coerceAtLeast(0L)
    }

    // ---- Prefetch / ticker / persistence -----------------------------------

    private fun prefetchUpcoming(queueGenerationSnapshot: Long) {
        val indices = engine.prefetchIndices(PREFETCH_COUNT)
        if (indices.isEmpty()) return
        scope.launch {
            for (index in indices) {
                if (queueGenerationSnapshot != queueGeneration) return@launch
                if (resolvedSpecs.containsKey(index)) continue
                val track = engine.queue.getOrNull(index) ?: continue
                val result = withContext(Dispatchers.IO) {
                    try {
                        streamResolver.resolve(track)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Result.failure(e)
                    }
                }
                if (queueGenerationSnapshot != queueGeneration) return@launch
                result.onSuccess { spec ->
                    resolvedSpecs[index] = spec
                }
            }
        }
    }

    private fun startProgressTicker() {
        progressJob?.cancel()
        progressJob = scope.launch {
            var tick = 0
            while (isActive) {
                val player = playerRef
                if (player != null) {
                    if (player.isPlaying) {
                        playedMsForTrack += PROGRESS_INTERVAL_MS
                        maybeRecordPlayIfNeeded(player)
                    }
                    val position = player.currentPosition.coerceAtLeast(0L)
                    val playerDuration = player.duration
                    _state.update { state ->
                        state.copy(
                            positionMs = position,
                            durationMs = if (playerDuration > 0L) playerDuration else state.durationMs,
                        )
                    }
                }
                tick++
                if (tick % 10 == 0) {
                    schedulePersist()
                }
                delay(PROGRESS_INTERVAL_MS)
            }
        }
    }

    private fun schedulePersist(delayMs: Long = PERSIST_DEBOUNCE_MS) {
        persistJob?.cancel()
        persistJob = scope.launch {
            if (delayMs > 0L) delay(delayMs)
            val mode = PlaybackMode.fromRepeatMode(engine.repeatMode)
            val shuffle = engine.shuffleEnabled
            val trackId = _state.value.currentTrack?.id
            val positionMs = _state.value.positionMs
            withContext(Dispatchers.IO) {
                try {
                    settingsStore.setPlaybackMode(mode)
                    settingsStore.setShuffleEnabled(shuffle)
                    settingsStore.setLastPlayed(trackId, positionMs)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Persistence is best-effort and must never break playback.
                }
            }
        }
    }

    private fun restoreSettings() {
        try {
            scope.launch {
                try {
                    val snapshot = settingsStore.snapshot()
                    if (engine.queue.isEmpty() && playGeneration == 0L) {
                        val mode = snapshot.playbackMode.toRepeatMode()
                        engine.setRepeatMode(mode)
                        engine.setShuffleEnabled(snapshot.shuffleEnabled)
                        _state.update {
                            it.copy(
                                repeatMode = engine.repeatMode,
                                shuffleEnabled = engine.shuffleEnabled,
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Keep defaults when DataStore cannot be read.
                }
            }
        } catch (_: Throwable) {
            // A missing Main dispatcher (pure JVM tests) must not break init.
        }
    }

    private fun maybeRecordPlayIfNeeded(player: ExoPlayer) {
        if (!player.isPlaying) return
        val track = _state.value.currentTrack ?: return
        if (lastRecordedTrackId == track.id) return
        val durationMs = player.duration.takeIf { it > 0L }
            ?: _state.value.durationMs.takeIf { it > 0L }
            ?: track.durationMs
        if (playedMsForTrack < playRecordThresholdMs(durationMs)) return
        lastRecordedTrackId = track.id
        val reporter = remotePlaybackReporter
        scope.launch {
            withContext(Dispatchers.IO) {
                try {
                    libraryRepository.recordPlay(track.id)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Play count is best-effort.
                }
                if (reporter != null) {
                    try {
                        reporter(track, durationMs)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        // Remote play report is fire-and-forget: log and continue.
                        android.util.Log.w("TingyuPlayer", "远程播放记录回传失败", e)
                    }
                }
            }
        }
    }

    // ---- Helpers -----------------------------------------------------------

    private fun ensurePlayer(): ExoPlayer {
        playerRef?.let { return it }
        val components = PlaybackPlayerHolder.ensure(appContext, playbackHttpClient)
        headerRegistryRef = components.registry
        val player = components.player
        player.addListener(playerListener)
        playerRef = player
        return player
    }

    private fun headerRegistry(): StreamHeaderRegistry {
        headerRegistryRef?.let { return it }
        return PlaybackPlayerHolder.ensure(appContext, playbackHttpClient).registry.also {
            headerRegistryRef = it
        }
    }

    private fun registerSpecHeaders(track: TrackEntity, spec: StreamSpec) {
        val registry = headerRegistry()
        registry.register(
            uri = spec.uri,
            headers = spec.headers,
            sourceId = spec.sourceId,
            key = track.id,
        )
        val keep = HashSet<String>()
        keep.add(spec.uri)
        for (entry in resolvedSpecs.values) {
            keep.add(entry.uri)
        }
        registry.pruneExcept(keep)
    }

    private fun artworkUri(track: TrackEntity): Uri? {
        val url = track.coverArtUrl?.trim()?.takeIf { it.isNotEmpty() }
        if (url != null) {
            return runCatching { Uri.parse(url) }.getOrNull()
        }
        val path = track.coverArtPath?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            if (path.contains("://") || path.startsWith("content:")) {
                Uri.parse(path)
            } else {
                val file = if (path.startsWith("/")) {
                    File(path)
                } else {
                    File(File(appContext.filesDir, CoverCache.DIR_NAME), path)
                }
                Uri.fromFile(file)
            }
        }.getOrNull()
    }

    private fun currentPositionMs(): Long {
        val player = playerRef
        if (player != null) {
            val position = player.currentPosition
            if (position > 0L) return position
        }
        return _state.value.positionMs
    }

    private fun isQuarkTrack(track: TrackEntity, spec: StreamSpec?): Boolean {
        if (spec?.quarkFid != null) return true
        return track.filePathOrUrl.trim().startsWith(QuarkLinkRecoverer.QUARK_SCHEME)
    }

    private fun isTingyuServerTrack(track: TrackEntity?): Boolean {
        if (track == null) return false
        val uri = currentSpec?.uri.orEmpty()
        return uri.contains("/api/v1/tracks/") && uri.endsWith("/stream")
    }

    companion object {
        const val PROGRESS_INTERVAL_MS: Long = 500L
        const val PERSIST_DEBOUNCE_MS: Long = 600L
        const val PREFETCH_COUNT: Int = 2

        /** Play count is only reported after 5s of actual playback. */
        const val PLAY_RECORD_MS: Long = 5_000L

        /** Short tracks (< 25s) report after 20% has actually played. */
        const val PLAY_RECORD_SHORT_RATIO: Double = 0.2

        /** Maximum automatic retries for one connectivity outage. */
        const val MAX_NETWORK_AUTO_RETRIES: Int = 2

        fun playRecordThresholdMs(durationMs: Long): Long {
            if (durationMs <= 0L) return PLAY_RECORD_MS
            val twentyPercent = (durationMs * PLAY_RECORD_SHORT_RATIO).toLong()
            return minOf(PLAY_RECORD_MS, twentyPercent).coerceAtLeast(1L)
        }
    }
}
