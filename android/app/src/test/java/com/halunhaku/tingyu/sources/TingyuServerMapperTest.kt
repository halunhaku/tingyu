package com.halunhaku.tingyu.sources

import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.data.db.UNKNOWN_ALBUM
import com.halunhaku.tingyu.data.db.UNKNOWN_ARTIST
import com.halunhaku.tingyu.domain.model.ServerPlaylist
import com.halunhaku.tingyu.domain.model.ServerTrack
import com.halunhaku.tingyu.domain.model.SourceKind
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
        val coverCalls = mutableListOf<Pair<String, String>>()
        val scanned = TingyuServerMapper.toScannedTrack(remote) { id, version ->
            coverCalls.add(id to version)
            "http://100.64.0.1:8787/api/v1/tracks/$id/cover?v=$version"
        }!!
        val remoteId = remote.id
        val expectedVersion = TingyuServerMapper.coverVersion(remote)!!
        assertEquals(listOf(remoteId to expectedVersion), coverCalls)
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
        assertTrue(scanned.coverArtUrl!!.endsWith("/cover?v=$expectedVersion"))
        assertFalse(scanned.coverArtUrl!!.contains("token="))
        assertTrue(scanned.isFavorite)
        assertNull(scanned.lyrics)
        assertEquals("2026-01-02T03:04:05.000000Z", scanned.dateAdded)
        assertEquals(3L, scanned.playCount)
        assertEquals("2026-12-18T22:10:00.000000Z", scanned.lastPlayedAt)
    }

    @Test
    fun externalCoverAlsoRoutsThroughVersionedServerCoverUrl() {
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
        val version = TingyuServerMapper.coverVersion(remote)!!
        val scanned = TingyuServerMapper.toScannedTrack(remote) { id, v ->
            assertEquals(remote.id, id)
            assertEquals(version, v)
            "http://100.64.0.1:8787/api/v1/tracks/$id/cover?v=$v"
        }!!
        assertEquals(UNKNOWN_ARTIST, scanned.artist)
        assertEquals(UNKNOWN_ALBUM, scanned.album)
        assertEquals(0.0, scanned.duration, 0.0)
        assertNull(scanned.trackNumber)
        assertNull(scanned.discNumber)
        assertNull(scanned.year)
        assertEquals("mp3", scanned.fileFormat)
        assertTrue(scanned.coverArtUrl!!.startsWith("http://100.64.0.1:8787/api/v1/tracks/"))
        assertTrue(scanned.coverArtUrl!!.endsWith("/cover?v=$version"))
        assertFalse(scanned.coverArtUrl!!.contains("token="))
        assertFalse(scanned.isFavorite)
    }

    @Test
    fun noCoverPathOrUrlMapsToNullCover() {
        val scanned = TingyuServerMapper.toScannedTrack(
            ServerTrack(id = "src-1::/a.flac", title = "A", coverArtPath = "", coverArtUrl = ""),
        ) { _, _ -> error("should-not-be-used") }!!
        assertNull(scanned.coverArtUrl)
        assertNull(TingyuServerMapper.coverVersion(ServerTrack(id = "x", coverArtUrl = "  ")))
    }

    // ---- Bidirectional sync mapping ---------------------------------------

    @Test
    fun remotePlaylistMapsToStableLocalRowWithNormalizedTimestamp() {
        val local = TingyuServerMapper.toLocalPlaylist(
            ServerPlaylist(
                id = " pl-1734567890123456 ",
                name = " 通勤 ",
                createdAt = "2026-01-02T03:04:05Z",
                trackCount = 3,
            ),
        )
        assertEquals("pl-1734567890123456", local.id)
        assertEquals("通勤", local.name)
        assertEquals("2026-01-02T03:04:05.000000Z", local.createdAt)
        assertEquals("pl-1734567890123456", TingyuServerMapper.localPlaylistIdFor("pl-1734567890123456"))

        val fractional = TingyuServerMapper.toLocalPlaylist(
            ServerPlaylist(id = "pl-2", name = "A", createdAt = "2026-01-02T03:04:05.123456Z"),
        )
        assertEquals("2026-01-02T03:04:05.123456Z", fractional.createdAt)

        val invalid = TingyuServerMapper.toLocalPlaylist(
            ServerPlaylist(id = "pl-3", name = "B", createdAt = "not-a-time"),
        )
        assertEquals("not-a-time", invalid.createdAt)
        assertEquals("", TingyuServerMapper.normalizeTimestamp(null))
    }

    @Test
    fun remotePlaylistTracksMapToLocalIdsPreservingOrderAndDuplicates() {
        val tracks = listOf(
            ServerTrack(id = "src-1::/a.flac", title = "A"),
            ServerTrack(id = "src-1::/b.flac", title = "B"),
            ServerTrack(id = "src-1::/a.flac", title = "A"),
            ServerTrack(id = " ", title = "bad"),
        )
        val ids = TingyuServerMapper.toLocalPlaylistTrackIds(
            remoteTracks = tracks,
            localSourceId = "src-ts",
            exists = { it != "src-ts::src-1::/b.flac" },
        )
        assertEquals(
            listOf("src-ts::src-1::/a.flac", "src-ts::src-1::/a.flac"),
            ids,
        )
    }

    @Test
    fun remoteTrackIdMappingOnlyAppliesToTingyuServerSources() {
        fun track(sourceId: String, path: String) = TrackEntity(
            id = "$sourceId::$path",
            sourceId = sourceId,
            title = "t",
            filePathOrUrl = path,
            dateAdded = "2026-12-19T00:00:00.000000Z",
        )

        val remote = track("src-ts", "src-1::/a.flac")
        val local = track("src-local", "/music/a.flac")
        val blank = track("src-ts", "  ")

        assertEquals("src-1::/a.flac", TingyuServerMapper.toRemoteTrackId(remote, SourceKind.TINGYU_SERVER.wireValue))
        assertNull(TingyuServerMapper.toRemoteTrackId(local, SourceKind.LOCAL.wireValue))
        assertNull(TingyuServerMapper.toRemoteTrackId(remote, null))
        assertNull(TingyuServerMapper.toRemoteTrackId(blank, SourceKind.TINGYU_SERVER.wireValue))

        val mapped = TingyuServerMapper.toRemoteTrackIds(
            tracks = listOf(remote, local),
            sourceKindBySourceId = mapOf(
                "src-ts" to SourceKind.TINGYU_SERVER.wireValue,
                "src-local" to SourceKind.LOCAL.wireValue,
            ),
        )
        assertEquals(listOf("src-1::/a.flac"), mapped)
    }

    @Test
    fun favoriteMergeUsesRemoteStateForServerSourcesOnly() {
        assertTrue(TingyuServerMapper.mergeFavorite(existing = false, incomingRemote = true, isRemoteServerSource = true))
        assertFalse(TingyuServerMapper.mergeFavorite(existing = true, incomingRemote = false, isRemoteServerSource = true))
        assertTrue(TingyuServerMapper.mergeFavorite(existing = true, incomingRemote = false, isRemoteServerSource = false))
        assertFalse(TingyuServerMapper.mergeFavorite(existing = false, incomingRemote = true, isRemoteServerSource = false))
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
