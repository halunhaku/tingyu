package com.halunhaku.tingyu.sources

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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Wave B contract coverage: the four newly wired server endpoints
 * (`enrichTrack`, `startEnrichBatch`, `patchTrack`, `searchLyrics`), removal
 * of the bogus `track_ids` batch field, refined read-only/upstream-auth
 * classification and in-place source URL/token editing.
 */
class WaveBAndroidTest {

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

    private fun client(token: String = "secret-token"): TingyuServerClient =
        TingyuServerClient(http, server.url("/").toString(), token)

    private fun enqueue(code: Int, body: String) {
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))
    }

    private fun take(): RecordedRequest =
        server.takeRequest(2, TimeUnit.SECONDS) ?: error("no request recorded")

    private fun RecordedRequest.jsonBody() =
        Json.parseToJsonElement(body.readUtf8()).jsonObject

    @Test
    fun fourNewEndpointContractsAndPatchBody() = runTest {
        val trackJson = """{
            "id":"src-1::/mnt/a b.flac","source_id":"src-1","title":"晴天","artist":"周杰伦",
            "album":"叶惠美","duration_ms":269000,"is_favorite":false,"play_count":2
        }"""
        enqueue(200, """{"track":$trackJson,"result":{"track_id":"src-1::/mnt/a b.flac","title":"晴天","changed":true,"fields":{"cover_art_path":"abc.jpg"}}}""")
        enqueue(202, """{"job":{"id":"job-enrich","type":"enrich_batch","status":"queued"}}""")
        enqueue(200, trackJson)
        enqueue(200, """{"query":{"title":"园游会"},"items":[{"provider":"qqmusic","title":"园游会","artist":"周杰伦","album":"七里香","duration_ms":250000,"score":220,"note":"请预览","text":"[00:00.00]歌词"}],"failed_sources":["kugou"],"total":1}""")
        enqueue(202, """{"job":{"id":"job-ai","type":"ai_enrich_batch","status":"queued"}}""")

        val api = client()
        val enrich = api.enrichTrack(
            trackId = "src-1::/mnt/a b.flac",
            title = "晴天",
            artist = "周杰伦",
            album = "叶惠美",
        ).getOrThrow()
        assertEquals("晴天", enrich.track.title)
        assertTrue(enrich.result.changed)

        val batchJob = api.startEnrichBatch(limit = 20, sourceId = "src-remote").getOrThrow()
        assertEquals("job-enrich", batchJob.id)

        val patched = api.patchTrack(
            trackId = "src-1::/mnt/a b.flac",
            title = " 晴天 ",
            artist = "",
            album = null,
            coverArtUrl = "https://img.example/c.jpg",
        ).getOrThrow()
        assertEquals("晴天", patched.title)

        val search = api.searchLyrics(
            title = "园游会",
            artist = "周杰伦",
            album = "七里香",
            durationMs = 250_000L,
            includeText = true,
        ).getOrThrow()
        assertEquals(1, search.total)
        assertEquals("qqmusic", search.items.single().provider)
        assertEquals("[00:00.00]歌词", search.items.single().text)
        assertEquals(listOf("kugou"), search.failedSources)

        val aiBatch = api.startBatchAiEnrich(tagsOnly = true, limit = 5).getOrThrow()
        assertEquals("job-ai", aiBatch.id)

        val enrichReq = take()
        assertEquals("POST", enrichReq.method)
        assertEquals("/api/v1/tracks/src-1%3A%3A%2Fmnt%2Fa%20b.flac/enrich", enrichReq.path)
        assertEquals("Bearer secret-token", enrichReq.getHeader("Authorization"))
        val enrichBody = enrichReq.jsonBody()
        assertEquals("晴天", enrichBody["title"]?.jsonPrimitive?.content)
        assertEquals("周杰伦", enrichBody["artist"]?.jsonPrimitive?.content)
        assertEquals("叶惠美", enrichBody["album"]?.jsonPrimitive?.content)

        val batchReq = take()
        assertEquals("POST", batchReq.method)
        assertEquals("/api/v1/enrich/batch", batchReq.path)
        val batchBody = batchReq.jsonBody()
        assertEquals("20", batchBody["limit"]?.jsonPrimitive?.content)
        assertEquals("src-remote", batchBody["source_id"]?.jsonPrimitive?.content)

        val patchReq = take()
        assertEquals("PATCH", patchReq.method)
        assertEquals("/api/v1/tracks/src-1%3A%3A%2Fmnt%2Fa%20b.flac", patchReq.path)
        val patchBody = patchReq.jsonBody()
        assertEquals("晴天", patchBody["title"]?.jsonPrimitive?.content)
        assertEquals("", patchBody["artist"]?.jsonPrimitive?.content)
        assertFalse(patchBody.containsKey("album"))
        assertEquals("https://img.example/c.jpg", patchBody["cover_art_url"]?.jsonPrimitive?.content)

        val searchReq = take()
        assertEquals("GET", searchReq.method)
        val url = searchReq.requestUrl!!
        assertEquals("/api/v1/lyrics/search", url.encodedPath)
        assertEquals("园游会", url.queryParameter("title"))
        assertEquals("周杰伦", url.queryParameter("artist"))
        assertEquals("七里香", url.queryParameter("album"))
        assertEquals("250000", url.queryParameter("duration_ms"))
        assertEquals("true", url.queryParameter("include_text"))

        val aiReq = take()
        assertEquals("POST", aiReq.method)
        assertEquals("/api/v1/enrich/ai/batch", aiReq.path)
        val aiBody = aiReq.jsonBody()
        assertEquals("true", aiBody["tags_only"]?.jsonPrimitive?.content)
        assertEquals("5", aiBody["limit"]?.jsonPrimitive?.content)
        assertFalse("contract has no track_ids field", aiBody.containsKey("track_ids"))
    }

    @Test
    fun readOnlyAndUpstreamAuthAreClassifiedSeparatelyFromLocalTokenAuth() = runTest {
        enqueue(403, """{"error":{"code":"read_only","message":"曲库为只读模式"}}""")
        val readOnly = client().setFavorite("src-1::/a.flac", true)
            .exceptionOrNull() as SourceOperationException
        assertEquals(SourceErrorKind.READ_ONLY, readOnly.kind)
        assertEquals("read_only", readOnly.code)

        enqueue(422, """{"error":{"code":"source_auth_failed","message":"上游来源认证失败"}}""")
        val upstream = client().listSources()
            .exceptionOrNull() as SourceOperationException
        assertEquals(SourceErrorKind.UPSTREAM_AUTH, upstream.kind)
        assertEquals("source_auth_failed", upstream.code)

        enqueue(401, """{"error":{"code":"unauthorized","message":"令牌无效"}}""")
        val tokenAuth = client().getInfo()
            .exceptionOrNull() as SourceOperationException
        assertEquals(SourceErrorKind.AUTH, tokenAuth.kind)
    }

    @Test
    fun sourceEditorPlanKeepsOrRotatesTokenAndNormalizesUrl() {
        val keep = TingyuServerSourceEditor.plan(
            baseUrl = " http://100.64.0.1:8787/ ",
            newToken = "   ",
            existingToken = "old-token",
        )
        assertEquals("http://100.64.0.1:8787", keep.normalizedUrl)
        assertEquals("old-token", keep.token)
        assertFalse(keep.tokenRotated)

        val rotate = TingyuServerSourceEditor.plan(
            baseUrl = "http://100.64.0.1:8787",
            newToken = " new-token ",
            existingToken = "old-token",
        )
        assertEquals("new-token", rotate.token)
        assertTrue(rotate.tokenRotated)

        try {
            TingyuServerSourceEditor.plan(
                baseUrl = "http://100.64.0.1:8787",
                newToken = "",
                existingToken = null,
            )
            error("expected AUTH failure when no token exists")
        } catch (e: SourceOperationException) {
            assertEquals(SourceErrorKind.AUTH, e.kind)
            assertEquals(SourceErrorMessages.TINGYU_SERVER_UNAUTHORIZED, e.message)
        }
    }
}
