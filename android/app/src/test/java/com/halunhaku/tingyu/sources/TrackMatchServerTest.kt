package com.halunhaku.tingyu.sources

import com.halunhaku.tingyu.data.db.TrackEntity
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Server-side manual match contract: complete `GET /lyrics/search` fields,
 * AI suggestion preview with `apply=false`, and the PATCH + PUT-lyrics
 * write-back that refreshes the local Room row.
 */
class TrackMatchServerTest {

    private lateinit var server: MockWebServer
    private lateinit var http: OkHttpClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        http = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun client(): TingyuServerClient =
        TingyuServerClient(http, server.url("/").toString(), "secret-token")

    private fun enqueue(code: Int, body: String) {
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))
    }

    private fun take(): RecordedRequest =
        server.takeRequest(2, TimeUnit.SECONDS) ?: error("no request recorded")

    private fun RecordedRequest.jsonBody() =
        Json.parseToJsonElement(body.readUtf8()).jsonObject

    @Test
    fun searchLyricsKeepsFullCandidateFieldsAndMapsToWorkbenchModel() = runTest {
        enqueue(
            200,
            """{
              "query":{"title":"园游会","artist":"周杰伦","album":"七里香","duration_ms":250000},
              "items":[
                {"provider":"qqmusic","title":"园游会","artist":"周杰伦","album":"七里香",
                 "cover_url":"https://y.gtimg.cn/music/photo_new/T002R800x800M000abc.jpg",
                 "source_id":"0039MnYb0qxYhV","duration_ms":250300,"score":220,
                 "note":"请预览确认歌词版本","text":"[00:00.00]园游会"},
                {"provider":"netease","title":"园游会","artist":"周杰伦","album":"七里香",
                 "cover_url":"https://p1.music.126.net/a.jpg?param=800y800",
                 "source_id":"7","duration_ms":250000,"score":180,
                 "note":"","text":""}
              ],
              "failed_sources":["kugou"],"total":2
            }""",
        )
        val api = client()
        val response = api.searchLyrics(
            title = "园游会",
            artist = "周杰伦",
            album = "七里香",
            durationMs = 250_000L,
            includeText = true,
        ).getOrThrow()

        val req = take()
        assertEquals("GET", req.method)
        val url = req.requestUrl!!
        assertEquals("/api/v1/lyrics/search", url.encodedPath)
        assertEquals("园游会", url.queryParameter("title"))
        assertEquals("周杰伦", url.queryParameter("artist"))
        assertEquals("七里香", url.queryParameter("album"))
        assertEquals("250000", url.queryParameter("duration_ms"))
        assertEquals("true", url.queryParameter("include_text"))

        assertEquals(2, response.total)
        assertEquals(listOf("kugou"), response.failedSources)
        val remote = response.items.first()
        assertEquals("七里香", remote.album)
        assertEquals("https://y.gtimg.cn/music/photo_new/T002R800x800M000abc.jpg", remote.coverUrl)
        assertEquals(220, remote.score)
        assertEquals(250_300L, remote.durationMs)
        assertEquals("请预览确认歌词版本", remote.note)
        assertEquals("0039MnYb0qxYhV", remote.sourceId)

        val mapped = response.items.map(TingyuServerMapper::toLyricsCandidate)
        assertEquals(2, mapped.size)
        val first = mapped[0]
        assertEquals("qqmusic", first.provider)
        assertEquals("七里香", first.album)
        assertEquals("https://y.gtimg.cn/music/photo_new/T002R800x800M000abc.jpg", first.coverUrl)
        assertEquals(220, first.score)
        assertEquals(250_300L, first.durationMs)
        assertEquals("0039MnYb0qxYhV", first.sourceId)
        assertEquals("请预览确认歌词版本", first.note)
        assertTrue(first.isSynced)
        assertEquals("[00:00.00]园游会", first.lyrics)

        // Candidates without preview text are still kept for song-metadata use.
        val second = mapped[1]
        assertEquals("netease", second.provider)
        assertEquals("", second.lyrics)
        assertTrue(!second.isSynced)
        assertNotNull(second.coverUrl)
    }

    @Test
    fun previewAiSuggestionUsesApplyFalseAndReturnsSuggestionOnly() = runTest {
        enqueue(
            200,
            """{
              "track_id":"src-1::/a.flac",
              "suggestion":{"title":"园游会","artist":"周杰伦","album":"七里香"},
              "applied":false,
              "result":null
            }""",
        )
        val api = client()
        val response = api.enrichTrackAi("src-1::/a.flac", apply = false).getOrThrow()

        val req = take()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/tracks/src-1%3A%3A%2Fa.flac/enrich/ai", req.path)
        assertEquals("Bearer secret-token", req.getHeader("Authorization"))
        val body = req.jsonBody()
        assertEquals("false", body["apply"]?.jsonPrimitive?.content)

        assertEquals("false", response.applied.toString())
        assertNull(response.result)
        val suggestion = response.suggestion
        assertNotNull(suggestion)
        assertEquals("园游会", suggestion!!.title)
        assertEquals("周杰伦", suggestion.artist)
        assertEquals("七里香", suggestion.album)
    }

    @Test
    fun applyTrackMatchWritesPatchAndLyricsThenPersistsUpdatedRow() = runTest {
        val remoteId = "src-1::/a.flac"
        val patchedTrackJson = """{
            "id":"$remoteId","source_id":"src-1","title":"园游会","artist":"周杰伦",
            "album":"七里香","duration_ms":250300,"cover_art_path":"",
            "cover_art_url":"https://img.example/new.jpg","file_format":"flac",
            "lyrics":"","date_added":"2026-01-02T03:04:05Z"
        }"""
        enqueue(200, patchedTrackJson)
        enqueue(200, """{"track_id":"$remoteId","changed":true}""")

        val track = TrackEntity(
            id = "local-src::$remoteId",
            sourceId = "local-src",
            title = "旧歌名",
            artist = "旧歌手",
            album = "旧专辑",
            duration = 269.0,
            filePathOrUrl = remoteId,
            coverArtUrl = "http://server/api/v1/tracks/old/cover?v=old",
            lyrics = "[00:00.00]旧歌词",
            dateAdded = "2026-01-02T03:04:05.000000Z",
        )
        val persisted = mutableListOf<TrackEntity>()
        val api = client()
        val remoteCoverPrefix =
            "${server.url("/").toString().trimEnd('/')}/api/v1/tracks/src-1%3A%3A%2Fa.flac/cover?v="

        val updated = TingyuServerTrackMatchWriter.apply(
            client = api,
            track = track,
            remoteId = remoteId,
            title = " 园游会 ",
            artist = "周杰伦",
            album = "七里香",
            coverUrl = "https://img.example/new.jpg",
            lyrics = "[00:00.00]新歌词",
            applyLyrics = true,
            persist = { persisted.add(it) },
        )

        val patchReq = take()
        assertEquals("PATCH", patchReq.method)
        assertEquals("/api/v1/tracks/src-1%3A%3A%2Fa.flac", patchReq.path)
        val patchBody = patchReq.jsonBody()
        assertEquals("园游会", patchBody["title"]?.jsonPrimitive?.content)
        assertEquals("周杰伦", patchBody["artist"]?.jsonPrimitive?.content)
        assertEquals("七里香", patchBody["album"]?.jsonPrimitive?.content)
        assertEquals("https://img.example/new.jpg", patchBody["cover_art_url"]?.jsonPrimitive?.content)

        val putReq = take()
        assertEquals("PUT", putReq.method)
        assertEquals("/api/v1/tracks/src-1%3A%3A%2Fa.flac/lyrics", putReq.path)
        val putBody = putReq.jsonBody()
        assertEquals("[00:00.00]新歌词", putBody["lyrics"]?.jsonPrimitive?.content)
        assertEquals("[00:00.00]旧歌词", putBody["previous_lyrics"]?.jsonPrimitive?.content)

        assertEquals("园游会", updated.title)
        assertEquals("周杰伦", updated.artist)
        assertEquals("七里香", updated.album)
        assertEquals("[00:00.00]新歌词", updated.lyrics)
        assertNull(updated.coverArtPath)
        val coverUrl = updated.coverArtUrl
        assertNotNull(coverUrl)
        assertTrue("expected versioned cover url, got $coverUrl", coverUrl!!.startsWith(remoteCoverPrefix))
        assertTrue(coverUrl.length > remoteCoverPrefix.length)

        // Persisted once after PATCH and again after the lyrics write-back;
        // the last persisted row is the final authoritative state.
        assertEquals(2, persisted.size)
        assertEquals("园游会", persisted.first().title)
        assertEquals("[00:00.00]旧歌词", persisted.first().lyrics)
        assertEquals(updated, persisted.last())
    }

    @Test
    fun applyTrackMatchSkipsPatchWhenOnlyLyricsAreRequested() = runTest {
        val remoteId = "src-1::/a.flac"
        enqueue(200, """{"track_id":"$remoteId","changed":true}""")
        val track = TrackEntity(
            id = "local-src::$remoteId",
            sourceId = "local-src",
            title = "晴天",
            artist = "周杰伦",
            album = "叶惠美",
            duration = 269.0,
            filePathOrUrl = remoteId,
            lyrics = "old",
            dateAdded = "2026-01-02T03:04:05.000000Z",
        )
        val persisted = mutableListOf<TrackEntity>()
        val updated = TingyuServerTrackMatchWriter.apply(
            client = client(),
            track = track,
            remoteId = remoteId,
            lyrics = "[00:00.00]晴",
            applyLyrics = true,
            persist = { persisted.add(it) },
        )

        val req = take()
        assertEquals("PUT", req.method)
        assertEquals("/api/v1/tracks/src-1%3A%3A%2Fa.flac/lyrics", req.path)
        assertEquals("[00:00.00]晴", updated.lyrics)
        assertEquals(1, persisted.size)
        assertEquals("[00:00.00]晴", persisted.single().lyrics)
        assertEquals(1, server.requestCount)
    }
}
