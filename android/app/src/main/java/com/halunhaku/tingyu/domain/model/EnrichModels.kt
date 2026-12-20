package com.halunhaku.tingyu.domain.model

import com.halunhaku.tingyu.data.db.TrackEntity

/** One timed lyric line. */
data class LrcLine(
    val timeMs: Long,
    val text: String,
)

/**
 * Parsed lyrics. [synced] is ordered by timeMs and empty for plain lyrics;
 * [plainText] is the newline-joined text usable when no timestamps exist.
 */
data class ParsedLyrics(
    val synced: List<LrcLine>,
    val plainText: String,
)

/** One lyric search hit from a provider (desktop MatchCandidate parity). */
data class LyricsCandidate(
    val provider: String,
    val title: String,
    val artist: String,
    val album: String?,
    val durationSec: Double?,
    val lyrics: String,
    val isSynced: Boolean,
    val coverUrl: String? = null,
    val score: Int = 0,
    val sourceId: String = "",
    val note: String = "",
) {
    val durationMs: Long get() = ((durationSec ?: 0.0) * 1000.0).toLong()
}

/** AI metadata suggestion preview (never written until the user confirms). */
data class TrackAiSuggestion(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
)

/** What enrichment produced for a track; null fields mean "unchanged". */
data class EnrichResult(
    val title: String?,
    val artist: String?,
    val album: String?,
    val coverUrl: String?,
    val lyrics: String?,
    val provider: String,
)

/**
 * Metadata and lyrics enrichment (online providers + AI fallback). Implemented
 * by stage 4's enrich layer.
 */
interface EnrichCoordinator {
    fun parseLyrics(raw: String?): ParsedLyrics

    suspend fun searchLyrics(
        title: String,
        artist: String,
        album: String? = null,
        durationSec: Double? = null,
    ): List<LyricsCandidate>

    suspend fun enrichTrack(track: TrackEntity): Result<EnrichResult>

    suspend fun saveTrackLyrics(trackId: String, rawLyrics: String)

    suspend fun enrichWithAi(track: TrackEntity): Result<EnrichResult>

    /** AI metadata suggestion preview that does not write back to the library. */
    suspend fun previewAiSuggestion(track: TrackEntity): Result<TrackAiSuggestion> =
        Result.failure(UnsupportedOperationException("当前补全实现不支持 AI 建议预览"))
}
