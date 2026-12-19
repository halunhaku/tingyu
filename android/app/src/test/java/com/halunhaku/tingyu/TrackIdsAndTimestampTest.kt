package com.halunhaku.tingyu

import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.data.repository.PlaylistIds
import com.halunhaku.tingyu.data.repository.Timestamps
import com.halunhaku.tingyu.data.repository.TrackIds
import com.halunhaku.tingyu.data.repository.epochMicros
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Locks the shared identity + timestamp conventions against the desktop
 * client (library.TrackID, NewPlaylistID, TimeLayout).
 */
class TrackIdsAndTimestampTest {

    @Test
    fun trackIdIsSourceIdDoubleColonPath() {
        assertEquals("src-1::/a/b/中文 名字.flac", TrackIds.make("src-1", "/a/b/中文 名字.flac"))
        assertEquals("src-1::/a", TrackIds.make("src-1", "/a"))
        // Paths may themselves contain "::"; the prefix is still deterministic.
        assertEquals("s::https://host/x::y", TrackIds.make("s", "https://host/x::y"))
    }

    @Test
    fun playlistIdIsPlDashEpochMicros() {
        assertEquals("pl-1734580000123456", PlaylistIds.make(1734580000123456L))
        val fixed = Clock.fixed(Instant.ofEpochSecond(1734580000L, 123456_000L), ZoneOffset.UTC)
        assertEquals(1734580000123456L, fixed.epochMicros())
        assertEquals("pl-1734580000123456", PlaylistIds.make(fixed.epochMicros()))
    }

    @Test
    fun timestampsUseSixMicrosecondDigitsWithTrailingZ() {
        val instant = Instant.parse("2026-12-19T05:32:39.123456Z")
        assertEquals("2026-12-19T05:32:39.123456Z", Timestamps.formatUtc(instant))

        val micros = 1_734_580_000_123_456L
        assertEquals("2024-12-19T03:46:40.123456Z", Timestamps.formatUtc(micros))
        assertEquals(instant, Timestamps.parseUtc("2026-12-19T05:32:39.123456Z"))
    }

    @Test
    fun nowUtcHonoursInjectedClock() {
        val fixed = Clock.fixed(Instant.ofEpochSecond(1_734_580_000L, 5_000_000L), ZoneOffset.UTC)
        assertEquals("2024-12-19T03:46:40.005000Z", Timestamps.nowUtc(fixed))
        assertEquals("2024-12-19T03:46:40.005000Z", Timestamps.nowUtcMicros(fixed))
    }

    @Test
    fun parseUtcRejectsBlankAndGarbage() {
        assertNull(Timestamps.parseUtc(null))
        assertNull(Timestamps.parseUtc(""))
        assertNull(Timestamps.parseUtc("not-a-time"))
        assertNotNull(Timestamps.parseUtc("2026-01-01T00:00:00.000000Z"))
    }

    @Test
    fun trackDurationMsConvertedFromSeconds() {
        val track = TrackEntity(
            id = "src-1::/music/a.flac",
            sourceId = "src-1",
            title = "A",
            duration = 245.5,
            filePathOrUrl = "/music/a.flac",
            dateAdded = "2026-12-19T00:00:00.000000Z",
        )
        assertEquals(245_500L, track.durationMs)
        assertEquals("未知艺术家", track.artist)
        assertEquals("未知专辑", track.album)
        assertEquals("mp3", track.fileFormat)
        assertEquals(0L, track.playCount)
        assertEquals(false, track.isFavorite)
    }
}
