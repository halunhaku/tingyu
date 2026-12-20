package com.halunhaku.tingyu

import com.halunhaku.tingyu.domain.model.LyricsCandidate
import com.halunhaku.tingyu.domain.model.TrackMatchFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Desktop MatchDialog parity for the manual-match workbench labels: match
 * score thresholds, duration-mismatch precedence (5s tolerance) and the
 * signed one-decimal duration delta.
 */
class TrackMatchFormatTest {

    @Test
    fun matchLabelFollowsDesktopThresholdsAndMismatchPrecedence() {
        assertEquals("高匹配", TrackMatchFormat.matchLabel(220, 269.0, 269.0))
        assertEquals("高匹配", TrackMatchFormat.matchLabel(260, 269.0, 269.0))
        assertEquals("较匹配", TrackMatchFormat.matchLabel(180, 269.0, 269.0))
        assertEquals("待核对", TrackMatchFormat.matchLabel(179, 269.0, 269.0))

        // A >5s duration difference wins over a perfect score, exactly like
        // match.go's `Duration diff > 5s ? "时长不同" : score thresholds`.
        assertEquals("时长不同", TrackMatchFormat.matchLabel(230, 275.1, 269.0))
        assertEquals("时长不同", TrackMatchFormat.matchLabel(230, 263.9, 269.0))
        // 5.0s exactly still counts as close enough.
        assertEquals("高匹配", TrackMatchFormat.matchLabel(220, 274.0, 269.0))
        assertTrue(TrackMatchFormat.isDurationMismatch(275.1, 269.0))
        assertFalse(TrackMatchFormat.isDurationMismatch(274.0, 269.0))
    }

    @Test
    fun durationDeltaFormatsSignedOneDecimalSeconds() {
        assertEquals("+0.4s", TrackMatchFormat.formatDurationDelta(0.4))
        assertEquals("-1.2s", TrackMatchFormat.formatDurationDelta(-1.2))
        assertEquals("+3.0s", TrackMatchFormat.formatDurationDelta(3.0))
        assertEquals("+0.0s", TrackMatchFormat.formatDurationDelta(-0.04))
        assertNull(TrackMatchFormat.formatDurationDelta(null))

        assertEquals("+0.3s", TrackMatchFormat.formatDurationDelta(268.3, 268.0))
        assertNull(TrackMatchFormat.formatDurationDelta(268.3, 0.0))
        assertNull(TrackMatchFormat.formatDurationDelta(null, 268.0))
    }

    @Test
    fun durationWithDeltaBuildsDesktopCandidateDetail() {
        assertEquals("4:28 (+0.3s)", TrackMatchFormat.durationWithDeltaLabel(268.3, 268.0))
        assertEquals("4:27 (-1.2s)", TrackMatchFormat.durationWithDeltaLabel(267.8, 269.0))
        assertEquals("4:28", TrackMatchFormat.durationWithDeltaLabel(268.0, 0.0))
        assertEquals("时长未知", TrackMatchFormat.durationWithDeltaLabel(null, 268.0))
    }

    @Test
    fun providerAndLyricFormatLabelsMatchDesktopChineseNames() {
        assertEquals("QQ 音乐", TrackMatchFormat.providerLabel("qqmusic"))
        assertEquals("网易云", TrackMatchFormat.providerLabel("netease"))
        assertEquals("酷狗", TrackMatchFormat.providerLabel("kugou"))
        assertEquals("LRCLIB", TrackMatchFormat.providerLabel("lrclib"))
        assertEquals("逐行 LRC", TrackMatchFormat.lyricsFormatLabel(true))
        assertEquals("纯文本", TrackMatchFormat.lyricsFormatLabel(false))
    }

    @Test
    fun sortCandidatesPreferQQKeepsQQMusicFirstSource() {
        val raw = listOf(
            LyricsCandidate(provider = "lrclib", title = "晴天", artist = "周杰伦", album = null, durationSec = 269.0, lyrics = "[00:01.00]a", isSynced = true, score = 230),
            LyricsCandidate(provider = "netease", title = "晴天", artist = "周杰伦", album = null, durationSec = 269.0, lyrics = "[00:01.00]b", isSynced = true, score = 220),
            LyricsCandidate(provider = "kugou", title = "晴天", artist = "周杰伦", album = null, durationSec = 269.0, lyrics = "[00:01.00]c", isSynced = true, score = 220),
            LyricsCandidate(provider = "qqmusic", title = "晴天", artist = "周杰伦", album = null, durationSec = 269.0, lyrics = "[00:01.00]d", isSynced = true, score = 180),
            LyricsCandidate(provider = "qqmusic", title = "晴天 (原版)", artist = "周杰伦", album = null, durationSec = 269.0, lyrics = "[00:01.00]e", isSynced = true, score = 220),
        )
        val sorted = TrackMatchFormat.sortCandidatesPreferQQ(raw)
        assertEquals("qqmusic", sorted[0].provider)
        assertEquals(220, sorted[0].score)
        assertEquals("qqmusic", sorted[1].provider)
        assertEquals(180, sorted[1].score)
        assertEquals("lrclib", sorted[2].provider)
        assertEquals("netease", sorted[3].provider)
        assertEquals("kugou", sorted[4].provider)
    }
}
