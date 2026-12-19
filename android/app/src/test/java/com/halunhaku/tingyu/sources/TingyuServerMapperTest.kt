package com.halunhaku.tingyu.sources

import com.halunhaku.tingyu.data.db.UNKNOWN_ALBUM
import com.halunhaku.tingyu.data.db.UNKNOWN_ARTIST
import com.halunhaku.tingyu.domain.model.ServerTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sync mapping from docs/server-api.md Track JSON to the local scanner row. */
class TingyuServerMapperTest {

    @Test
    fun mapsFullServerTrackToScannedTrack() {
        val remote = ServerTrack(
            id = "src-abc::/mnt/usb/周杰伦/七里香/01 我的地盘.flac",
            sourceId = "src-abc",
            title = "我的地盘",
            artist = "周杰伦",
            album = "七里香",
            durationMs = 241999,
            trackNumber = 1,
            discNumber = 2,
            year = 2004,
            genre = "Pop",
            bitrate = 1000,
            sampleRate = 44100,
            fileFormat = "flac",
            filePath = "/mnt/usb/周杰伦/七里香/01 我的地盘.flac",
            fileSize = 32123456,
            lastModified = "2024-05-01T12:00:00Z",
            coverArtPath = "0a1b2c3d4e5f6071.jpg",
            coverArtUrl = "https://example.com/ignored.jpg",
            lyrics = "",
            isFavorite = true,
            dateAdded = "2026-01-02T03:04:05Z",
            playCount = 3,
            lastPlayedAt = "2026-12-18T22:10:00Z",
        )
        val coverCalls = mutableListOf<String>()
        val scanned = TingyuServerMapper.toScannedTrack(remote) { id ->
            coverCalls.add(id)
            "http://100.64.0.1:8787/api/v1/tracks/$id/cover?token=t"
        }!!
        val remoteId = remote.id
        assertEquals(listOf(remoteId), coverCalls)
        assertEquals(remoteId, scanned.filePathOrUrl)
        assertEquals("我的地盘", scanned.title)
        assertEquals("周杰伦", scanned.artist)
        assertEquals("七里香", scanned.album)
        assertEquals(241.999, scanned.duration, 0.0001)
        assertEquals(1, scanned.trackNumber)
        assertEquals(2, scanned.discNumber)
        assertEquals(2004, scanned.year)
        assertEquals("Pop", scanned.genre)
        assertEquals(1000, scanned.bitrate)
        assertEquals(44100, scanned.sampleRate)
        assertEquals("flac", scanned.fileFormat)
        assertEquals(32123456L, scanned.fileSize)
        assertEquals("2024-05-01T12:00:00Z", scanned.lastModified)
        assertNull(scanned.coverArtPath)
        assertTrue(scanned.coverArtUrl!!.startsWith("http://100.64.0.1:8787/api/v1/tracks/"))
        assertTrue(scanned.coverArtUrl!!.endsWith("/cover?token=t"))
        assertTrue(scanned.isFavorite)
        assertNull(scanned.lyrics)
    }

    @Test
    fun usesExternalCoverWhenNoCachedCoverAndFallsBackToPlaceholders() {
        val remote = ServerTrack(
            id = "src-1::/a.mp3",
            title = "未知曲目",
            artist = "",
            album = "",
            durationMs = 0,
            trackNumber = 0,
            discNumber = 0,
            year = 0,
            fileFormat = "",
            coverArtPath = "",
            coverArtUrl = "https://img.example/cover.jpg",
        )
        val scanned = TingyuServerMapper.toScannedTrack(remote) { error("must not call cover endpoint") }!!
        assertEquals(UNKNOWN_ARTIST, scanned.artist)
        assertEquals(UNKNOWN_ALBUM, scanned.album)
        assertEquals(0.0, scanned.duration, 0.0)
        assertNull(scanned.trackNumber)
        assertNull(scanned.discNumber)
        assertNull(scanned.year)
        assertEquals("mp3", scanned.fileFormat)
        assertEquals("https://img.example/cover.jpg", scanned.coverArtUrl)
        assertFalse(scanned.isFavorite)
    }

    @Test
    fun noCoverPathOrUrlMapsToNullCover() {
        val scanned = TingyuServerMapper.toScannedTrack(
            ServerTrack(id = "src-1::/a.flac", title = "A", coverArtPath = "", coverArtUrl = ""),
        ) { "should-not-be-used" }!!
        assertNull(scanned.coverArtUrl)
    }

    @Test
    fun skipsRowsWithoutIdAndKeepsOrder() {
        val mapped = TingyuServerMapper.toScannedTracks(
            listOf(
                ServerTrack(id = " ", title = "bad"),
                ServerTrack(id = "t-1", title = "一"),
                ServerTrack(id = "t-2", title = "二"),
            ),
        )
        assertEquals(listOf("t-1", "t-2"), mapped.map { it.filePathOrUrl })
    }
}
