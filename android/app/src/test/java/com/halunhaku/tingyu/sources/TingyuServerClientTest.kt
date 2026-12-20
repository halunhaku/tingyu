package com.halunhaku.tingyu.sources

import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * TingyuServerClient against MockWebServer, covering the docs/server-api.md v1
 * contract: base URL normalization, bearer auth, path-segment escaping,
 * pagination, job/played calls and error classification.
 */
class TingyuServerClientTest {

    private lateinit var server: MockWebServer
    private lateinit var http: OkHttpClient
    private val requests: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf<RecordedRequest>())

    @Before
    fun setUp() {
        requests.clear()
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

    private fun client(token: String = "secret-token"): TingyuServerClient =
        TingyuServerClient(http, server.url("/").toString(), token)

    private fun enqueue(code: Int, body: String) {
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))
    }

    private fun take(): RecordedRequest =
        server.takeRequest(2, TimeUnit.SECONDS) ?: error("no request recorded")

    // ---- URL normalization -------------------------------------------------

    @Test
    fun normalizeBaseUrlTrimsSlashAndRejectsInvalidInputs() {
        assertEquals("http://100.64.0.1:8787", TingyuServerClient.normalizeBaseUrl(" http://100.64.0.1:8787/ "))
        assertEquals("https://router.example", TingyuServerClient.normalizeBaseUrl("https://router.example/"))
        assertEquals("http://host:8787", TingyuServerClient.normalizeBaseUrl("http://host:8787?x=1#frag"))

        for (bad in listOf("", "   ", "not a url", "ftp://host/music")) {
            try {
                TingyuServerClient.normalizeBaseUrl(bad)
                fail("expected invalid base url: '$bad'")
            } catch (e: SourceOperationException) {
                assertEquals(SourceErrorKind.OTHER, e.kind)
            }
        }
    }

    // ---- System endpoints --------------------------------------------------

    @Test
    fun checkHealthSendsNoAuthorizationHeader() = runTest {
        enqueue(200, """{"status":"ok"}""")
        val health = client(token = "").checkHealth().getOrThrow()
        assertEquals("ok", health.status)
        val request = take()
        assertEquals("GET", request.method)
        assertEquals("/api/v1/health", request.path)
        assertNull(request.getHeader("Authorization"))
    }

    @Test
    fun getInfoSendsBearerTokenAndParsesCounts() = runTest {
        enqueue(
            200,
            """{"version":"0.3.0","counts":{"tracks":1234,"albums":56,"artists":42,"playlists":3,"sources":2},"active_jobs":1}""",
        )
        val info = client().getInfo().getOrThrow()
        assertEquals("0.3.0", info.version)
        assertEquals(1234, info.counts.tracks)
        assertEquals(56, info.counts.albums)
        assertEquals(2, info.counts.sources)
        assertEquals(1, info.activeJobs)
        val request = take()
        assertEquals("GET", request.method)
        assertEquals("/api/v1/info", request.path)
        assertEquals("Bearer secret-token", request.getHeader("Authorization"))
    }

    // ---- Tracks / pagination ----------------------------------------------

    @Test
    fun listTracksParsesTrackFieldsAndQuery() = runTest {
        enqueue(
            200,
            """{
                "items":[{
                  "id":"src-1::/mnt/music/a.flac",
                  "source_id":"src-1",
                  "title":"晴天",
                  "artist":"周杰伦",
                  "album":"叶惠美",
                  "duration_ms":269000,
                  "track_number":3,
                  "disc_number":1,
                  "year":2003,
                  "genre":"Pop",
                  "bitrate":1000,
                  "sample_rate":44100,
                  "file_format":"flac",
                  "file_path":"/mnt/music/a.flac",
                  "file_size":32123456,
                  "last_modified":"2024-05-01T12:00:00Z",
                  "cover_art_path":"abc.jpg",
                  "cover_art_url":"",
                  "lyrics":"",
                  "is_favorite":true,
                  "date_added":"2026-01-02T03:04:05Z",
                  "play_count":3,
                  "last_played_at":"2026-12-18T22:10:00Z",
                  "future_field":"ignored"
                }],
                "total":1,
                "limit":50,
                "offset":0
            }""",
        )
        val page = client().listTracks(
            limit = 50,
            offset = 0,
            sourceId = "src-1",
            favorite = true,
            query = "晴天",
            sort = "title",
            order = "asc",
        ).getOrThrow()
        assertEquals(1, page.total)
        val track = page.items.single()
        assertEquals("src-1::/mnt/music/a.flac", track.id)
        assertEquals("晴天", track.title)
        assertEquals("周杰伦", track.artist)
        assertEquals("叶惠美", track.album)
        assertEquals(269000L, track.durationMs)
        assertEquals(3, track.trackNumber)
        assertEquals(1, track.discNumber)
        assertEquals(2003, track.year)
        assertEquals("flac", track.fileFormat)
        assertEquals(32123456L, track.fileSize)
        assertEquals("abc.jpg", track.coverArtPath)
        assertTrue(track.isFavorite)
        assertEquals(3L, track.playCount)
        assertEquals("2026-12-18T22:10:00Z", track.lastPlayedAt)

        val request = take()
        val url = request.requestUrl!!
        assertEquals("50", url.queryParameter("limit"))
        assertEquals("0", url.queryParameter("offset"))
        assertEquals("src-1", url.queryParameter("source_id"))
        assertEquals("true", url.queryParameter("favorite"))
        assertEquals("晴天", url.queryParameter("q"))
        assertEquals("title", url.queryParameter("sort"))
        assertEquals("asc", url.queryParameter("order"))
    }

    @Test
    fun listAllTracksPaginatesUntilTotal() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                val url = request.requestUrl!!
                val offset = url.queryParameter("offset")!!.toInt()
                val limit = url.queryParameter("limit")!!.toInt()
                return when (offset) {
                    0 -> MockResponse().setResponseCode(200).setBody(
                        """{"items":[
                            {"id":"t-1","title":"一"},
                            {"id":"t-2","title":"二"}
                        ],"total":3,"limit":$limit,"offset":$offset}""",
                    )
                    2 -> MockResponse().setResponseCode(200).setBody(
                        """{"items":[{"id":"t-3","title":"三"}],"total":3,"limit":$limit,"offset":$offset}""",
                    )
                    else -> MockResponse().setResponseCode(500).setBody("unexpected offset")
                }
            }
        }
        val progress = mutableListOf<Pair<Int, Int>>()
        val tracks = client().listAllTracks(pageSize = 2) { fetched, total -> progress.add(fetched to total) }
            .getOrThrow()
        assertEquals(listOf("t-1", "t-2", "t-3"), tracks.map { it.id })
        assertEquals(listOf(2 to 3, 3 to 3), progress)
        assertEquals(2, requests.size)
        assertEquals("2", requests[0].requestUrl!!.queryParameter("limit"))
        assertEquals("0", requests[0].requestUrl!!.queryParameter("offset"))
        assertEquals("2", requests[1].requestUrl!!.queryParameter("offset"))
    }

    @Test
    fun listAllTracksRejectsTruncatedListing() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val offset = request.requestUrl!!.queryParameter("offset")!!.toInt()
                return if (offset == 0) {
                    MockResponse().setResponseCode(200).setBody(
                        """{"items":[{"id":"t-1","title":"一"}],"total":5,"limit":2,"offset":0}""",
                    )
                } else {
                    MockResponse().setResponseCode(200).setBody(
                        """{"items":[],"total":5,"limit":2,"offset":1}""",
                    )
                }
            }
        }
        val result = client().listAllTracks(pageSize = 2)
        assertTrue(result.isFailure)
        val error = result.exceptionOrNull() as SourceOperationException
        assertEquals(SourceErrorKind.PARSE, error.kind)
    }

    // ---- Path escaping / lyrics / played ----------------------------------

    @Test
    fun trackIdIsPercentEncodedAsSinglePathSegment() = runTest {
        val rawId = "src-1::/mnt/usb/a b#c?.flac"
        enqueue(200, """{"track_id":"$rawId","lyrics":"[00:00.00]测试"}""")
        val (trackId, lyrics) = client().getTrackLyrics(rawId).getOrThrow().let { it.trackId to it.lyrics }
        assertEquals("[00:00.00]测试", lyrics)
        // The server JSON fixture contains a raw id; just make sure we did not
        // corrupt it in the response parser.
        assertTrue(trackId.startsWith("src-1::/mnt/usb/a b#c?.flac"))

        val request = take()
        val encoded = "src-1%3A%3A%2Fmnt%2Fusb%2Fa%20b%23c%3F.flac"
        assertEquals("/api/v1/tracks/$encoded/lyrics", request.path)
        assertEquals("Bearer secret-token", request.getHeader("Authorization"))
    }

    @Test
    fun reportPlayedPostsDurationJson() = runTest {
        enqueue(
            200,
            """{"track_id":"src-1::/a.flac","play_count":4,"last_played_at":"2026-12-19T06:30:00Z","duration_backfilled":true}""",
        )
        val played = client().reportPlayed("src-1::/a.flac", 241000L).getOrThrow()
        assertEquals(4L, played.playCount)
        assertTrue(played.durationBackfilled)
        val request = take()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/tracks/src-1%3A%3A%2Fa.flac/played", request.path)
        assertEquals("Bearer secret-token", request.getHeader("Authorization"))
        assertEquals("""{"duration_ms":241000}""", request.body.readUtf8())
    }

    @Test
    fun reportPlayedOmitsZeroDuration() = runTest {
        enqueue(
            200,
            """{"track_id":"src-1::/a.flac","play_count":1,"duration_backfilled":false}""",
        )
        client().reportPlayed("src-1::/a.flac", 0L).getOrThrow()
        assertEquals("{}", take().body.readUtf8())
    }

    // ---- Jobs --------------------------------------------------------------

    @Test
    fun triggerScanAndGetJobFollowContract() = runTest {
        enqueue(
            202,
            """{"job":{"id":"job-1","type":"scan","status":"queued",
                "created_at":"2026-12-19T06:30:00Z","started_at":null,"finished_at":null,
                "progress":{"done":0,"total":0,"current":""},"result":null,"error":null}}""",
        )
        enqueue(
            200,
            """{"id":"job-1","type":"scan","status":"running",
                "created_at":"2026-12-19T06:30:00Z","started_at":"2026-12-19T06:30:01Z","finished_at":null,
                "progress":{"done":5,"total":10,"current":"a.mp3"},
                "result":null,"error":{"code":"scan_failed","message":"失败"}}""",
        )
        val scanJob = client().triggerScan().getOrThrow()
        assertEquals("job-1", scanJob.id)
        assertEquals("scan", scanJob.type)
        assertEquals("queued", scanJob.status)
        assertNull(scanJob.startedAt)
        assertNull(scanJob.result)
        assertNull(scanJob.error)

        val job = client().getJob("job-1").getOrThrow()
        assertEquals("running", job.status)
        assertEquals(5, job.progress.done)
        assertEquals(10, job.progress.total)
        assertEquals("a.mp3", job.progress.current)
        assertEquals("scan_failed", job.error?.code)

        val scanRequest = take()
        assertEquals("POST", scanRequest.method)
        assertEquals("/api/v1/scan", scanRequest.path)
        assertEquals("Bearer secret-token", scanRequest.getHeader("Authorization"))
        val jobRequest = take()
        assertEquals("GET", jobRequest.method)
        assertEquals("/api/v1/jobs/job-1", jobRequest.path)
    }

    @Test
    fun triggerSourceScanUsesSourcePath() = runTest {
        enqueue(
            202,
            """{"job":{"id":"job-2","type":"scan","status":"queued"}}""",
        )
        val job = client().triggerScan("src-1734567890").getOrThrow()
        assertEquals("job-2", job.id)
        val scanRequest = take()
        assertEquals("/api/v1/sources/src-1734567890/scan", scanRequest.path)
        assertEquals("POST", scanRequest.method)
    }

    // ---- Stream / cover URL building --------------------------------------

    @Test
    fun streamSpecAndCoverUrlAreBuiltOffline() {
        val configured = TingyuServerClient(
            http,
            "http://100.64.0.1:8787/",
            "tok en/+",
        )
        val id = "src-1::/mnt/a b.flac"
        val spec = configured.buildStreamSpec(id, "src-tingyu_server-1")
        assertEquals(
            "http://100.64.0.1:8787/api/v1/tracks/src-1%3A%3A%2Fmnt%2Fa%20b.flac/stream",
            spec.uri,
        )
        assertEquals("Bearer tok en/+", spec.headers["Authorization"])
        assertEquals("src-tingyu_server-1", spec.sourceId)

        val cover = configured.coverUrl(id, "abc123")
        assertEquals(
            "http://100.64.0.1:8787/api/v1/tracks/src-1%3A%3A%2Fmnt%2Fa%20b.flac/cover?v=abc123",
            cover,
        )
        assertTrue(!cover.contains("token="))
    }

    @Test
    fun streamSpecRequiresToken() {
        val noToken = TingyuServerClient(http, "http://100.64.0.1:8787", "")
        try {
            noToken.buildStreamSpec("t-1", "s-1")
            fail("expected auth failure")
        } catch (e: SourceOperationException) {
            assertEquals(SourceErrorKind.AUTH, e.kind)
        }
    }

    // ---- Error handling ----------------------------------------------------

    @Test
    fun unauthorizedResponseMapsToAuthErrorWithServerMessage() = runTest {
        enqueue(
            401,
            """{"error":{"code":"unauthorized","message":"未授权：缺少或无效的访问令牌"}}""",
        )
        val result = client("wrong").getInfo()
        assertTrue(result.isFailure)
        val error = result.exceptionOrNull() as SourceOperationException
        assertEquals(SourceErrorKind.AUTH, error.kind)
        assertEquals("未授权：缺少或无效的访问令牌", error.message)
    }

    @Test
    fun notFoundAndServerErrorsAreClassified() = runTest {
        enqueue(404, """{"error":{"code":"track_not_found","message":"曲目不存在"}}""")
        val notFound = client().getTrackLyrics("missing").exceptionOrNull() as SourceOperationException
        assertEquals(SourceErrorKind.NOT_FOUND, notFound.kind)
        assertEquals("曲目不存在", notFound.message)

        enqueue(429, """{"error":{"code":"source_rate_limited","message":"限流"}}""")
        val limited = client().getInfo().exceptionOrNull() as SourceOperationException
        assertEquals(SourceErrorKind.RATE_LIMITED, limited.kind)

        enqueue(500, """{"error":{"code":"internal_error","message":"服务端内部错误"}}""")
        val internal = client().getInfo().exceptionOrNull() as SourceOperationException
        assertEquals(SourceErrorKind.OTHER, internal.kind)
        assertEquals("服务端内部错误", internal.message)
    }

    @Test
    fun malformedJsonMapsToParseError() = runTest {
        enqueue(200, "not-json")
        val error = client().getInfo().exceptionOrNull() as SourceOperationException
        assertEquals(SourceErrorKind.PARSE, error.kind)
    }

    @Test
    fun networkFailureMapsToNetworkError() = runTest {
        val deadServer = MockWebServer()
        deadServer.start()
        val baseUrl = deadServer.url("/").toString()
        deadServer.shutdown()
        val result = TingyuServerClient(http, baseUrl, "secret").getInfo()
        assertTrue(result.isFailure)
        assertEquals(SourceErrorKind.NETWORK, (result.exceptionOrNull() as SourceOperationException).kind)
    }
}
