package com.halunhaku.tingyu.domain.model

import com.halunhaku.tingyu.data.db.TrackEntity
import kotlinx.coroutines.flow.StateFlow

/** Playback repeat behaviour. Stored as REPEAT_OFF / REPEAT_ALL / REPEAT_ONE. */
enum class RepeatMode {
    OFF,
    ALL,
    ONE,
}

/** Coarse classification of a playback failure, so UI can pick the right copy. */
enum class PlaybackErrorKind {
    /** A Quark direct link expired; the resolver must invalidate and refresh. */
    LINK_EXPIRED,
    NOT_FOUND,
    NETWORK,
    DECODE,
    SERVER_REJECTED,
    UNKNOWN,
}

data class PlaybackError(
    val kind: PlaybackErrorKind,
    val message: String,
    val httpCode: Int? = null,
)

data class PlaybackState(
    val currentTrack: TrackEntity? = null,
    val queue: List<TrackEntity> = emptyList(),
    /** Index into [queue]; -1 when the queue is empty. */
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val shuffleEnabled: Boolean = false,
    val error: PlaybackError? = null,
)

/**
 * The playable form of a track: a URI plus any request headers the source
 * needs (okhttp sees them through media3-datasource-okhttp).
 */
data class StreamSpec(
    val uri: String,
    val headers: Map<String, String> = emptyMap(),
    /** Quark fid when [uri] is a Quark direct link, so it can be invalidated. */
    val quarkFid: String? = null,
    val sourceId: String,
)

/**
 * Turns a library track into a playable [StreamSpec]. Implemented by the
 * source layer (stage 4) for local files, WebDAV and Quark.
 */
interface StreamResolver {
    suspend fun resolve(track: TrackEntity): Result<StreamSpec>

    /** Forget a cached Quark direct link after it reported LINK_EXPIRED. */
    suspend fun invalidateQuark(sourceId: String, fid: String)
}

/**
 * The single playback surface the UI drives and observes. Implemented by the
 * playback layer (stage 4) on top of Media3 ExoPlayer.
 */
interface PlaybackController {
    val state: StateFlow<PlaybackState>

    fun playQueue(tracks: List<TrackEntity>, startIndex: Int = 0)

    fun togglePlayPause()

    fun play()

    fun pause()

    fun seekTo(positionMs: Long)

    fun skipNext()

    fun skipPrevious()

    fun playAt(index: Int)

    fun addToQueue(track: TrackEntity)

    fun removeFromQueue(index: Int)

    fun moveQueueItem(from: Int, to: Int)

    fun cycleRepeatMode()

    fun toggleShuffle()

    fun clearError()
}
