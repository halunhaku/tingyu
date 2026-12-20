package com.halunhaku.tingyu.domain.model

import java.util.Locale
import kotlin.math.abs

/**
 * Presentation helpers for the manual track & lyrics match workbench.
 *
 * The thresholds mirror the desktop client's MatchDialog and
 * `lyricMatchScore`: a candidate whose duration differs by more than 5s is
 * flagged "时长不同" first; otherwise a score of 220+ is "高匹配" (exact
 * title + artist + duration + album), 180+ is "较匹配", anything else
 * "待核对". The duration delta is shown as `+0.3s` / `-1.2s`.
 */
object TrackMatchFormat {
    const val HIGH_MATCH_SCORE = 220
    const val CLOSE_MATCH_SCORE = 180
    const val DURATION_TOLERANCE_SEC = 5.0

    fun providerRank(provider: String): Int = when (provider.trim().lowercase()) {
        "qqmusic", "qq" -> 0
        "netease" -> 1
        "kugou" -> 2
        "lrclib" -> 3
        "itunes" -> 4
        else -> 5
    }

    /**
     * Orders match/lyric candidates with QQ Music strictly in the lead tier
     * (first source), sorted by match score and synced lyrics within each tier.
     */
    fun sortCandidatesPreferQQ(candidates: List<LyricsCandidate>): List<LyricsCandidate> {
        if (candidates.size <= 1) return candidates
        return candidates.sortedWith(
            compareBy<LyricsCandidate> { if (providerRank(it.provider) == 0) 0 else 1 }
                .thenByDescending { it.score }
                .thenBy { providerRank(it.provider) }
                .thenByDescending { it.isSynced },
        )
    }

    fun providerLabel(provider: String): String = when (provider.trim().lowercase()) {
        "kugou" -> "酷狗"
        "qqmusic", "qq" -> "QQ 音乐"
        "netease" -> "网易云"
        "itunes" -> "iTunes"
        "lrclib" -> "LRCLIB"
        "ai" -> "AI"
        "tingyu" -> "听屿服务端"
        "" -> "在线歌词"
        else -> provider.trim()
    }

    fun hasDuration(candidateDurationSec: Double?): Boolean =
        candidateDurationSec != null && candidateDurationSec > 0.0

    fun hasKnownDuration(candidateDurationSec: Double?, trackDurationSec: Double?): Boolean =
        hasDuration(candidateDurationSec) && trackDurationSec != null && trackDurationSec > 0.0

    fun durationDeltaSec(candidateDurationSec: Double?, trackDurationSec: Double?): Double? {
        if (!hasKnownDuration(candidateDurationSec, trackDurationSec)) return null
        return candidateDurationSec!! - trackDurationSec!!
    }

    /** `+0.3s` / `-1.2s` (one decimal, explicit sign), or null when unknown. */
    fun formatDurationDelta(deltaSec: Double?): String? {
        if (deltaSec == null) return null
        val rounded = Math.round(deltaSec * 10.0) / 10.0
        // Avoid "-0.0s" when a tiny negative delta rounds to zero.
        val safe = if (rounded == 0.0) 0.0 else rounded
        return String.format(Locale.US, "%+.1fs", safe)
    }

    fun formatDurationDelta(candidateDurationSec: Double?, trackDurationSec: Double?): String? =
        formatDurationDelta(durationDeltaSec(candidateDurationSec, trackDurationSec))

    fun isDurationMismatch(candidateDurationSec: Double?, trackDurationSec: Double?): Boolean {
        val delta = durationDeltaSec(candidateDurationSec, trackDurationSec) ?: return false
        return abs(delta) > DURATION_TOLERANCE_SEC
    }

    fun matchLabel(score: Int, candidateDurationSec: Double?, trackDurationSec: Double?): String = when {
        isDurationMismatch(candidateDurationSec, trackDurationSec) -> "时长不同"
        score >= HIGH_MATCH_SCORE -> "高匹配"
        score >= CLOSE_MATCH_SCORE -> "较匹配"
        else -> "待核对"
    }

    /** "逐行 LRC" when timestamps parse, otherwise "纯文本". */
    fun lyricsFormatLabel(isSynced: Boolean): String = if (isSynced) "逐行 LRC" else "纯文本"

    fun durationWithDeltaLabel(candidateDurationSec: Double?, trackDurationSec: Double?): String {
        if (!hasDuration(candidateDurationSec)) return "时长未知"
        val base = formatClock((candidateDurationSec!! * 1000.0).toLong())
        val delta = formatDurationDelta(candidateDurationSec, trackDurationSec)
        return if (delta != null) "$base ($delta)" else base
    }

    private fun formatClock(ms: Long): String {
        val totalSeconds = ms.coerceAtLeast(0L) / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}
