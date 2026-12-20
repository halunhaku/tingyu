package com.halunhaku.tingyu.sources

import com.halunhaku.tingyu.data.db.MusicSourceEntity
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.data.repository.PlaylistGuards
import com.halunhaku.tingyu.domain.model.ServerTrack
import com.halunhaku.tingyu.domain.model.SourceKind
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Wave A Android regression coverage: versioned token-free cover URLs, private
 * LAN/Tailscale cleartext HTTP policy, authoritative server metadata merge and
 * cross-source playlist protection.
 */
class WaveAAndroidFixesTest {

    // ---- Cleartext HTTP / base URL policy ---------------------------------

    @Test
    fun cleartextHttpAllowedOnlyForLanAndTailscaleHosts() {
        val allowed = listOf(
            "http://100.84.76.16:8787" to "http://100.84.76.16:8787",
            "http://100.64.0.1:8787/" to "http://100.64.0.1:8787",
            "http://192.168.10.1:8787" to "http://192.168.10.1:8787",
            "http://10.0.0.5:8787" to "http://10.0.0.5:8787",
            "http://172.20.1.2:8787" to "http://172.20.1.2:8787",
            "http://127.0.0.1:8787" to "http://127.0.0.1:8787",
            "http://localhost:8787" to "http://localhost:8787",
            "http://istoreos:8787" to "http://istoreos:8787",
            "http://tingyu-router:8787" to "http://tingyu-router:8787",
            "http://router.local:8787" to "http://router.local:8787",
            "http://nas.lan:8787" to "http://nas.lan:8787",
            "http://box.tail1234.ts.net:8787" to "http://box.tail1234.ts.net:8787",
            "https://example.com/" to "https://example.com",
        )
        for ((raw, expected) in allowed) {
            assertEquals(raw, expected, TingyuServerClient.normalizeBaseUrl(raw))
        }
    }

    @Test
    fun publicCleartextHttpIsRejectedWithClearChineseMessage() {
        val rejected = listOf(
            "http://example.com",
            "http://example.com:8787",
            "http://8.8.8.8:8787",
            "http://100.128.0.1:8787", // just outside 100.64.0.0/10
            "http://172.32.0.1:8787", // just outside RFC1918 172.16/12
        )
        for (raw in rejected) {
            try {
                TingyuServerClient.normalizeBaseUrl(raw)
                fail("expected cleartext rejection: $raw")
            } catch (e: SourceOperationException) {
                assertEquals(SourceErrorKind.OTHER, e.kind)
                assertEquals(SourceErrorMessages.TINGYU_SERVER_HTTPS_REQUIRED, e.message)
            }
        }
    }

    @Test
    fun baseUrlWithNonEmptyPathIsRejected() {
        val rejected = listOf(
            "https://example.com/api/v1",
            "http://100.84.76.16:8787/api/v1",
            "http://192.168.10.1:8787/tingyu/",
        )
        for (raw in rejected) {
            try {
                TingyuServerClient.normalizeBaseUrl(raw)
                fail("expected path rejection: $raw")
            } catch (e: SourceOperationException) {
                assertEquals(SourceErrorKind.OTHER, e.kind)
                assertEquals(SourceErrorMessages.TINGYU_SERVER_BASE_PATH_NOT_ALLOWED, e.message)
            }
        }
    }

    // ---- Versioned, token-free cover URL ----------------------------------

    @Test
    fun coverUrlIsVersionedAndNeverContainsToken() {
        val client = TingyuServerClient(OkHttpClient(), "http://100.84.76.16:8787", "super-secret-token")
        val url = client.coverUrl("src-1::/mnt/a b.flac", "v9f8e7d")
        assertEquals(
            "http://100.84.76.16:8787/api/v1/tracks/src-1%3A%3A%2Fmnt%2Fa%20b.flac/cover?v=v9f8e7d",
            url,
        )
        assertFalse(url.contains("token="))
        assertFalse(url.contains("super-secret-token"))

        val unversioned = client.coverUrl("t-1")
        assertEquals("http://100.84.76.16:8787/api/v1/tracks/t-1/cover", unversioned)
        assertFalse(unversioned.contains("token="))
    }

    @Test
    fun coverVersionIsStableAndChangesWhenCoverSourceChanges() {
        val pathCover = ServerTrack(id = "t-1", coverArtPath = "abc.jpg", coverArtUrl = "")
        val same = ServerTrack(id = "t-1", coverArtPath = "abc.jpg", coverArtUrl = "ignored.jpg")
        val changed = ServerTrack(id = "t-1", coverArtPath = "def.jpg", coverArtUrl = "")
        val urlOnly = ServerTrack(id = "t-1", coverArtPath = "", coverArtUrl = "https://img.example/a.jpg")
        val urlChanged = ServerTrack(id = "t-1", coverArtPath = "", coverArtUrl = "https://img.example/b.jpg")

        val version = TingyuServerMapper.coverVersion(pathCover)
        assertNotNull(version)
        assertEquals(16, version!!.length)
        assertEquals(version, TingyuServerMapper.coverVersion(same))
        assertNotEquals(version, TingyuServerMapper.coverVersion(changed))
        assertNotEquals(
            TingyuServerMapper.coverVersion(urlOnly),
            TingyuServerMapper.coverVersion(urlChanged),
        )
        assertNull(TingyuServerMapper.coverVersion(ServerTrack(id = "t-1")))
    }

    @Test
    fun coverInterceptorAddsBearerOnlyOnTingyuCoverRequests() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            val base = server.url("/").toString().trimEnd('/')
            val token = "tok-123"
            val http = OkHttpClient.Builder()
                .addInterceptor(
                    TingyuServerCoverAuthInterceptor { url ->
                        if (url.toString().startsWith(base)) token else null
                    },
                )
                .connectTimeout(2, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()

            val coverReq = Request.Builder()
                .url("$base/api/v1/tracks/src-1%3A%3A%2Fa.flac/cover?v=abc")
                .get()
                .build()
            http.newCall(coverReq).execute().use { assertEquals(200, it.code) }
            val coverRecorded = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("Bearer $token", coverRecorded.getHeader("Authorization"))

            val otherReq = Request.Builder()
                .url("$base/api/v1/info")
                .get()
                .build()
            http.newCall(otherReq).execute().use { assertEquals(200, it.code) }
            val otherRecorded = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertNull(otherRecorded.getHeader("Authorization"))
        } finally {
            server.shutdown()
        }
    }

    // ---- Authoritative server metadata merge ------------------------------

    @Test
    fun remoteServerMergeOverwritesMetadataCoverAndPlayStats() {
        val existing = TrackEntity(
            id = "src-ts::src-1::/a.flac",
            sourceId = "src-ts",
            title = "旧歌名",
            artist = "旧歌手",
            album = "旧专辑",
            duration = 100.0,
            trackNumber = 1,
            coverArtPath = "legacy-cover.jpg",
            coverArtUrl = "http://100.64.0.1:8787/api/v1/tracks/src-1::/a.flac/cover?token=OLD",
            isFavorite = false,
            dateAdded = "2025-01-01T00:00:00.000000Z",
            playCount = 1L,
            lastPlayedAt = "2025-01-02T00:00:00.000000Z",
            lyrics = "旧歌词",
            filePathOrUrl = "src-1::/a.flac",
        )
        val incoming = ScannedTrack(
            filePathOrUrl = "src-1::/a.flac",
            title = "新歌名",
            artist = "新歌手",
            album = "新专辑",
            duration = 200.0,
            trackNumber = 3,
            coverArtPath = null,
            coverArtUrl = "http://100.64.0.1:8787/api/v1/tracks/src-1::/a.flac/cover?v=newhash",
            isFavorite = true,
            dateAdded = "2026-02-03T04:05:06.000000Z",
            playCount = 9L,
            lastPlayedAt = "2026-12-20T10:00:00.000000Z",
        )
        val merged = TrackMerge.merge(existing, incoming, authoritativeRemote = true)
        assertEquals("新歌名", merged.title)
        assertEquals("新歌手", merged.artist)
        assertEquals("新专辑", merged.album)
        assertEquals(200.0, merged.duration, 0.0)
        assertEquals(3, merged.trackNumber)
        assertNull(merged.coverArtPath)
        assertEquals(incoming.coverArtUrl, merged.coverArtUrl)
        assertFalse(merged.coverArtUrl!!.contains("token="))
        assertTrue(merged.isFavorite)
        assertEquals("2026-02-03T04:05:06.000000Z", merged.dateAdded)
        assertEquals(9L, merged.playCount)
        assertEquals("2026-12-20T10:00:00.000000Z", merged.lastPlayedAt)
        assertEquals("旧歌词", merged.lyrics)

        // Server cleared the cover: local cover must be cleared too.
        val cleared = TrackMerge.merge(
            merged,
            incoming.copy(coverArtPath = null, coverArtUrl = null),
            authoritativeRemote = true,
        )
        assertNull(cleared.coverArtPath)
        assertNull(cleared.coverArtUrl)
    }

    @Test
    fun localMergeStillKeepsUserOwnedFields() {
        val existing = TrackEntity(
            id = "src-local::/a.mp3",
            sourceId = "src-local",
            title = "本地歌名",
            artist = "本地歌手",
            album = "本地专辑",
            duration = 100.0,
            coverArtUrl = "http://local/cover.jpg",
            isFavorite = true,
            dateAdded = "2025-01-01T00:00:00.000000Z",
            lyrics = "本地歌词",
            filePathOrUrl = "/a.mp3",
        )
        val incoming = ScannedTrack(
            filePathOrUrl = "/a.mp3",
            title = "标签歌名",
            artist = "标签歌手",
            album = "标签专辑",
            duration = 120.0,
            coverArtUrl = "http://remote/other.jpg",
            isFavorite = false,
            lyrics = "新歌词",
        )
        val merged = TrackMerge.merge(existing, incoming, authoritativeRemote = false)
        assertEquals("本地歌名", merged.title)
        assertEquals("本地歌手", merged.artist)
        assertEquals("本地专辑", merged.album)
        assertEquals(120.0, merged.duration, 0.0)
        assertEquals("http://local/cover.jpg", merged.coverArtUrl)
        assertTrue(merged.isFavorite)
        assertEquals("本地歌词", merged.lyrics)
        assertEquals("2025-01-01T00:00:00.000000Z", merged.dateAdded)
    }

    // ---- Cross-source playlist protection ---------------------------------

    @Test
    fun serverPlaylistRejectsTracksFromOtherSources() {
        val owner = "src-tingyu_server-1"
        fun track(sourceId: String, id: String) = TrackEntity(
            id = "$sourceId::$id",
            sourceId = sourceId,
            title = "t",
            filePathOrUrl = id,
            dateAdded = "2026-12-19T00:00:00.000000Z",
        )
        val sameSource = track(owner, "remote-1")
        val crossSource = track("src-quark-1", "fid-1")

        assertNull(PlaylistGuards.validateAddTracks(owner, listOf(sameSource)))
        assertEquals(
            PlaylistGuards.CROSS_SOURCE_MESSAGE,
            PlaylistGuards.validateAddTracks(owner, listOf(sameSource, crossSource)),
        )
        assertEquals("该歌单归属软路由服务端，仅支持添加同一服务端的曲目", PlaylistGuards.CROSS_SOURCE_MESSAGE)
        // Pure local playlists (no owner) accept anything.
        assertNull(PlaylistGuards.validateAddTracks(null, listOf(crossSource)))
    }

    // ---- Duplicate source hints -------------------------------------------

    @Test
    fun duplicateServerAndQuarkSourcesProduceFriendlyHints() {
        val server = MusicSourceEntity(
            id = "src-ts-1",
            name = "软路由",
            kind = SourceKind.TINGYU_SERVER.wireValue,
            webdavUrl = "http://100.84.76.16:8787",
        )
        val duplicateServer = server.copy(id = "src-ts-2", name = "软路由副本", webdavUrl = "http://100.84.76.16:8787/")
        val hint = SourceDuplicateHints.hintForAddedSource(duplicateServer, listOf(server, duplicateServer))
        assertNotNull(hint)
        assertTrue(hint!!.contains("软路由"))

        val quark = MusicSourceEntity(
            id = "src-quark-1",
            name = "夸克网盘",
            kind = SourceKind.QUARK.wireValue,
            quarkAccountName = "alice",
            quarkFolderFid = "100",
            quarkFolderPath = "/Music",
        )
        val duplicateQuark = quark.copy(id = "src-quark-2", name = "夸克副本")
        val quarkHint = SourceDuplicateHints.hintForAddedSource(duplicateQuark, listOf(quark, duplicateQuark))
        assertNotNull(quarkHint)
        assertTrue(quarkHint!!.contains("夸克"))
        assertNull(
            SourceDuplicateHints.hintForAddedSource(
                duplicateQuark.copy(quarkAccountName = "bob", quarkFolderFid = "200"),
                listOf(quark, duplicateQuark),
            ),
        )
    }
}
