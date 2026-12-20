package com.halunhaku.tingyu.sources

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Extended contract coverage for docs/server-api.md v1 plus the parallel
 * `POST /sources/quark/cookie` contract: source CRUD, jobs, Quark push/folders,
 * favorites, playlists, lyrics write-back and AI settings/batch enrichment.
 */
class TingyuServerClientExtendedTest {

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

    // ---- Sources + jobs ----------------------------------------------------

    @Test
    fun sourceCrudAndScanFollowContract() = runTest {
        val sourceJson = """{
            "id":"src-1734567890123456","name":"本地音乐","kind":"local",
            "local_folder_path":"/mnt/sda1/music","webdav_url":"","webdav_username":"",
            "webdav_root_path":"","quark_folder_fid":"","quark_folder_path":"",
            "quark_account_name":"","sync_status":"已同步（新增 1 / 更新 0 / 移除 0）",
            "last_synced_at":"2026-12-19T00:00:00Z","track_count":12
        }"""
        enqueue(200, """{"items":[$sourceJson],"total":1}""")
        enqueue(201, sourceJson)
        enqueue(
            201,
            """{"id":"src-2","name":"坚果云","kind":"webdav","webdav_url":"https://dav.example/dav/",
               "webdav_username":"u","webdav_root_path":"/music","sync_status":"未同步","track_count":0}""",
        )
        enqueue(
            200,
            """{"source_id":"src-1","name":"本地音乐","tracks":12,"playlist_items":2,"covers_removed":1}""",
        )
        enqueue(
            202,
            """{"job":{"id":"job-9","type":"scan","status":"queued","progress":{"done":0,"total":0,"current":""}}}""",
        )

        val api = client()
        val sources = api.listSources().getOrThrow()
        assertEquals(1, sources.size)
        assertEquals("src-1734567890123456", sources.single().id)
        assertEquals("/mnt/sda1/music", sources.single().localFolderPath)
        assertEquals(12L, sources.single().trackCount)

        val local = api.addLocalSource("/mnt/sda1/music", "本地音乐").getOrThrow()
        assertEquals("本地音乐", local.name)

        val webdav = api.addWebDavSource(
            url = "https://dav.example/dav/",
            username = "u",
            password = "app-pass",
            rootPath = "/music",
            name = "坚果云",
        ).getOrThrow()
        assertEquals("webdav", webdav.kind)

        val deleted = api.deleteSource("src-1").getOrThrow()
        assertEquals("src-1", deleted.sourceId)
        assertEquals(12, deleted.tracks)
        assertEquals(1, deleted.coversRemoved)

        val scanJob = api.triggerSourceScan("src-1").getOrThrow()
        assertEquals("job-9", scanJob.id)

        val listReq = take()
        assertEquals("GET", listReq.method)
        assertEquals("/api/v1/sources", listReq.path)
        assertEquals("Bearer secret-token", listReq.getHeader("Authorization"))

        val localReq = take()
        assertEquals("POST", localReq.method)
        assertEquals("/api/v1/sources/local", localReq.path)
        val localBody = localReq.jsonBody()
        assertEquals("/mnt/sda1/music", localBody["path"]?.jsonPrimitive?.content)
        assertEquals("本地音乐", localBody["name"]?.jsonPrimitive?.content)

        val webdavReq = take()
        assertEquals("POST", webdavReq.method)
        assertEquals("/api/v1/sources/webdav", webdavReq.path)
        val webdavBody = webdavReq.jsonBody()
        assertEquals("https://dav.example/dav/", webdavBody["url"]?.jsonPrimitive?.content)
        assertEquals("u", webdavBody["username"]?.jsonPrimitive?.content)
        assertEquals("app-pass", webdavBody["password"]?.jsonPrimitive?.content)
        assertEquals("/music", webdavBody["root_path"]?.jsonPrimitive?.content)
        assertEquals("坚果云", webdavBody["name"]?.jsonPrimitive?.content)

        val deleteReq = take()
        assertEquals("DELETE", deleteReq.method)
        assertEquals("/api/v1/sources/src-1", deleteReq.path)

        val scanReq = take()
        assertEquals("POST", scanReq.method)
        assertEquals("/api/v1/sources/src-1/scan", scanReq.path)
    }

    @Test
    fun listJobsFiltersAndCancelFollowContract() = runTest {
        enqueue(
            200,
            """{"items":[
                {"id":"job-2","type":"ai_enrich_batch","status":"running","created_at":"2026-12-19T06:30:00Z",
                 "progress":{"done":2,"total":10,"current":"a.flac"}}
            ],"total":1}""",
        )
        enqueue(202, """{"job":{"id":"job-2","type":"ai_enrich_batch","status":"running"}}""")

        val api = client()
        val jobs = api.listJobs(status = "running", type = "ai_enrich_batch", limit = 10, offset = 0)
            .getOrThrow()
        assertEquals(1, jobs.size)
        assertEquals("job-2", jobs.single().id)
        assertEquals(2, jobs.single().progress.done)
        assertEquals(10, jobs.single().progress.total)

        val cancelled = api.cancelJob("job-2").getOrThrow()
        assertEquals("running", cancelled.status)

        val listReq = take()
        assertEquals("GET", listReq.method)
        assertEquals("/api/v1/jobs", listReq.requestUrl!!.encodedPath)
        assertEquals("running", listReq.requestUrl!!.queryParameter("status"))
        assertEquals("ai_enrich_batch", listReq.requestUrl!!.queryParameter("type"))
        assertEquals("10", listReq.requestUrl!!.queryParameter("limit"))
        assertEquals("0", listReq.requestUrl!!.queryParameter("offset"))

        val cancelReq = take()
        assertEquals("POST", cancelReq.method)
        assertEquals("/api/v1/jobs/job-2/cancel", cancelReq.path)
    }

    // ---- Quark remote login / folders -------------------------------------

    @Test
    fun pushQuarkCookieNewAndReloginFollowContract() = runTest {
        enqueue(
            200,
            """{"session_id":"qr-1","source_id":"src-q1","account_name":"夸克用户","status":"confirmed"}""",
        )
        enqueue(
            200,
            """{"source_id":"src-q1","account_name":"夸克用户","status":"updated"}""",
        )
        val api = client()

        val created = api.pushQuarkCookie("__pus=a; __puus=b").getOrThrow()
        assertEquals("qr-1", created.sessionId)
        assertEquals("src-q1", created.sourceId)
        assertEquals("confirmed", created.status)

        val updated = api.pushQuarkCookie("__pus=c; __puus=d", sourceId = "src-q1").getOrThrow()
        assertEquals("src-q1", updated.sourceId)
        assertEquals("updated", updated.status)
        assertNull(updated.sessionId)

        val newReq = take()
        assertEquals("POST", newReq.method)
        assertEquals("/api/v1/sources/quark/cookie", newReq.path)
        assertEquals("Bearer secret-token", newReq.getHeader("Authorization"))
        val newBody = newReq.jsonBody()
        assertEquals("__pus=a; __puus=b", newBody["cookie"]?.jsonPrimitive?.content)
        assertFalse(newBody.containsKey("source_id"))

        val reloginReq = take()
        val reloginBody = reloginReq.jsonBody()
        assertEquals("__pus=c; __puus=d", reloginBody["cookie"]?.jsonPrimitive?.content)
        assertEquals("src-q1", reloginBody["source_id"]?.jsonPrimitive?.content)
    }

    @Test
    fun quarkQrFoldersAndSaveFolderFollowContract() = runTest {
        enqueue(200, """{"session_id":"qr-2","qr_content":"https://su.quark.cn/4_x?token=t","expires_in_seconds":180}""")
        enqueue(200, """{"session_id":"qr-2","phase":"scanned","message":"已扫码","source_id":"src-q2"}""")
        enqueue(
            200,
            """{"parent_fid":"0","folders":[{"fid":"f-1","name":"华语"},{"fid":"f-2","name":"欧美"}]}""",
        )
        enqueue(
            201,
            """{"id":"src-q2","name":"夸克曲库","kind":"quark","quark_folder_fid":"f-1",
               "quark_folder_path":"/华语","quark_account_name":"夸克用户","sync_status":"未同步","track_count":0}""",
        )
        val api = client()

        val qr = api.startQuarkQr().getOrThrow()
        assertEquals("qr-2", qr.sessionId)
        assertEquals(180, qr.expiresInSeconds)

        val poll = api.pollQuarkQr("qr-2").getOrThrow()
        assertEquals("scanned", poll.phase)
        assertEquals("src-q2", poll.sourceId)

        val folders = api.listQuarkFolders("src-q2", parentFid = "0").getOrThrow()
        assertEquals(listOf("f-1", "f-2"), folders.map { it.fid })

        val saved = api.saveQuarkFolder("src-q2", "f-1", "/华语", "夸克曲库").getOrThrow()
        assertEquals("f-1", saved.quarkFolderFid)
        assertEquals("夸克曲库", saved.name)

        val startReq = take()
        assertEquals("POST", startReq.method)
        assertEquals("/api/v1/sources/quark/qr/start", startReq.path)
        assertEquals("{}", startReq.body.readUtf8())

        val pollReq = take()
        assertEquals("GET", pollReq.method)
        assertEquals("/api/v1/sources/quark/qr/qr-2", pollReq.path)

        val folderReq = take()
        assertEquals("GET", folderReq.method)
        assertEquals("/api/v1/sources/src-q2/quark/folders", folderReq.requestUrl!!.encodedPath)
        assertEquals("0", folderReq.requestUrl!!.queryParameter("parent_fid"))

        val saveReq = take()
        assertEquals("PUT", saveReq.method)
        assertEquals("/api/v1/sources/src-q2/quark/folders", saveReq.path)
        val saveBody = saveReq.jsonBody()
        assertEquals("f-1", saveBody["folder_fid"]?.jsonPrimitive?.content)
        assertEquals("/华语", saveBody["folder_path"]?.jsonPrimitive?.content)
        assertEquals("夸克曲库", saveBody["name"]?.jsonPrimitive?.content)
    }

    // ---- Favorites ---------------------------------------------------------

    @Test
    fun setFavoriteUsesPostAndDeleteWithEncodedTrackId() = runTest {
        val rawId = "src-1::/mnt/music/a b.flac"
        enqueue(200, """{"track_id":"$rawId","is_favorite":true}""")
        enqueue(200, """{"track_id":"$rawId","is_favorite":false}""")
        val api = client()

        assertTrue(api.setFavorite(rawId, true).getOrThrow().isFavorite)
        assertFalse(api.setFavorite(rawId, false).getOrThrow().isFavorite)

        val post = take()
        assertEquals("POST", post.method)
        assertEquals("/api/v1/favorites/src-1%3A%3A%2Fmnt%2Fmusic%2Fa%20b.flac", post.path)
        assertEquals("Bearer secret-token", post.getHeader("Authorization"))

        val delete = take()
        assertEquals("DELETE", delete.method)
        assertEquals("/api/v1/favorites/src-1%3A%3A%2Fmnt%2Fmusic%2Fa%20b.flac", delete.path)
    }

    // ---- Playlists ---------------------------------------------------------

    @Test
    fun playlistCrudAndTrackOperationsFollowContract() = runTest {
        enqueue(
            200,
            """{"items":[{"id":"pl-1","name":"通勤","created_at":"2026-01-02T03:04:05Z","track_count":2}],"total":1}""",
        )
        enqueue(
            200,
            """{"id":"pl-1","name":"通勤","created_at":"2026-01-02T03:04:05Z","track_count":2,
                "tracks":[{"id":"src-1::/a.flac","title":"A"},{"id":"src-1::/b.flac","title":"B"}]}""",
        )
        enqueue(201, """{"id":"pl-2","name":"新歌单","created_at":"2026-01-03T00:00:00Z","track_count":0}""")
        enqueue(200, """{"id":"pl-1","name":"新名字","created_at":"2026-01-02T03:04:05Z","track_count":2}""")
        enqueue(200, """{"id":"pl-1","name":"新名字","items":2}""")
        enqueue(200, """{"playlist_id":"pl-1","added":2,"track_count":4}""")
        enqueue(200, """{"playlist_id":"pl-1","track_id":"src-1::/a.flac","removed_index":2,"track_count":3}""")
        enqueue(200, """{"id":"pl-1","name":"新名字","created_at":"2026-01-02T03:04:05Z","track_count":3}""")

        val api = client()
        assertEquals(listOf("pl-1"), api.listPlaylists().getOrThrow().map { it.id })
        val detail = api.getPlaylist("pl-1").getOrThrow()
        assertEquals(2, detail.tracks.size)
        assertEquals("src-1::/a.flac", detail.tracks.first().id)

        assertEquals("pl-2", api.createPlaylist("新歌单").getOrThrow().id)
        assertEquals("新名字", api.renamePlaylist("pl-1", "新名字").getOrThrow().name)
        assertEquals(2, api.deletePlaylist("pl-1").getOrThrow().items)

        val added = api.addTracksToPlaylist("pl-1", listOf("src-1::/a.flac", "src-1::/b.flac")).getOrThrow()
        assertEquals(2, added.added)
        assertEquals(4, added.trackCount)

        val removed = api.removeTrackFromPlaylist("pl-1", "src-1::/a.flac", position = 2).getOrThrow()
        assertEquals(2, removed.removedIndex)

        api.reorderPlaylist("pl-1", listOf("src-1::/b.flac", "src-1::/a.flac")).getOrThrow()

        val listReq = take()
        assertEquals("GET", listReq.method)
        assertEquals("/api/v1/playlists", listReq.path)

        val getReq = take()
        assertEquals("GET", getReq.method)
        assertEquals("/api/v1/playlists/pl-1", getReq.path)

        val createReq = take()
        assertEquals("POST", createReq.method)
        assertEquals("/api/v1/playlists", createReq.path)
        assertEquals("新歌单", createReq.jsonBody()["name"]?.jsonPrimitive?.content)

        val renameReq = take()
        assertEquals("PATCH", renameReq.method)
        assertEquals("/api/v1/playlists/pl-1", renameReq.path)
        assertEquals("新名字", renameReq.jsonBody()["name"]?.jsonPrimitive?.content)

        val deleteReq = take()
        assertEquals("DELETE", deleteReq.method)
        assertEquals("/api/v1/playlists/pl-1", deleteReq.path)

        val addReq = take()
        assertEquals("POST", addReq.method)
        assertEquals("/api/v1/playlists/pl-1/tracks", addReq.path)
        val ids = addReq.jsonBody()["track_ids"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("src-1::/a.flac", "src-1::/b.flac"), ids)

        val removeReq = take()
        assertEquals("DELETE", removeReq.method)
        assertEquals(
            "/api/v1/playlists/pl-1/tracks/src-1%3A%3A%2Fa.flac",
            removeReq.requestUrl!!.encodedPath,
        )
        assertEquals("2", removeReq.requestUrl!!.queryParameter("position"))

        val orderReq = take()
        assertEquals("PUT", orderReq.method)
        assertEquals("/api/v1/playlists/pl-1/order", orderReq.path)
        val orderIds = orderReq.jsonBody()["track_ids"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("src-1::/b.flac", "src-1::/a.flac"), orderIds)
    }

    // ---- Lyrics ------------------------------------------------------------

    @Test
    fun lyricsWriteBackAndMatchFollowContract() = runTest {
        enqueue(200, """{"track_id":"src-1::/a.flac","changed":true}""")
        enqueue(200, """{"track_id":"src-1::/a.flac","changed":true}""")
        enqueue(
            200,
            """{"track_id":"src-1::/a.flac","changed":true,"provider":"qqmusic",
                "lyrics":"[00:00.00]新的歌词","message":""}""",
        )
        val api = client()

        assertTrue(api.saveTrackLyrics("src-1::/a.flac", "[00:00.00]新的歌词", previousLyrics = "[00:00.00]旧").getOrThrow().changed)
        api.saveTrackLyrics("src-1::/a.flac", "[00:00.00]新的歌词").getOrThrow()
        val matched = api.matchTrackLyrics("src-1::/a.flac").getOrThrow()
        assertTrue(matched.changed)
        assertEquals("qqmusic", matched.provider)
        assertEquals("[00:00.00]新的歌词", matched.lyrics)

        val put = take()
        assertEquals("PUT", put.method)
        assertEquals("/api/v1/tracks/src-1%3A%3A%2Fa.flac/lyrics", put.path)
        val putBody = put.jsonBody()
        assertEquals("[00:00.00]新的歌词", putBody["lyrics"]?.jsonPrimitive?.content)
        assertEquals("[00:00.00]旧", putBody["previous_lyrics"]?.jsonPrimitive?.content)

        val putNoPrev = take()
        assertFalse(putNoPrev.jsonBody().containsKey("previous_lyrics"))

        val match = take()
        assertEquals("POST", match.method)
        assertEquals("/api/v1/tracks/src-1%3A%3A%2Fa.flac/lyrics/match", match.path)
        assertEquals("{}", match.body.readUtf8())
    }

    // ---- AI settings / enrichment -----------------------------------------

    @Test
    fun aiSettingsAndEnrichmentFollowContract() = runTest {
        val aiSettings = """{"enabled":true,"preset":"deepseek","base_url":"https://api.deepseek.com/v1",
            "model":"deepseek-chat","has_api_key":true}"""
        enqueue(200, aiSettings)
        enqueue(200, aiSettings)
        enqueue(200, aiSettings)
        enqueue(200, aiSettings)
        enqueue(
            200,
            """{"track_id":"src-1::/a.flac","suggestion":{"title":"园游会","artist":"周杰伦","album":"七里香"},
                "applied":true,"result":{"track_id":"src-1::/a.flac","title":"园游会","changed":true,
                "offline":false,"skipped":false,"sources":["qqmusic","lrclib"],
                "fields":{"title":"园游会","artist":"周杰伦","album":"七里香","lyrics":"[00:00.00]x",
                  "cover_art_path":"c.jpg","cover_art_url":"https://img/c.jpg","duration_ms":0},
                "message":""}}""",
        )
        enqueue(
            202,
            """{"job":{"id":"job-ai","type":"ai_enrich_batch","status":"queued",
                "progress":{"done":0,"total":0,"current":""}}}""",
        )
        val api = client()

        val settings = api.getAiSettings().getOrThrow()
        assertTrue(settings.enabled)
        assertTrue(settings.hasApiKey)
        assertEquals("deepseek-chat", settings.model)

        // apiKey = null => field omitted (keep existing server key)
        api.updateAiSettings(true, "deepseek", "https://api.deepseek.com/v1", "deepseek-chat", apiKey = null).getOrThrow()
        // apiKey = "" => field present, clears saved key
        api.updateAiSettings(true, "deepseek", "https://api.deepseek.com/v1", "deepseek-chat", apiKey = "").getOrThrow()
        // non-empty replaces the key
        api.updateAiSettings(false, "kimi", "https://api.moonshot.cn/v1", "kimi-k2", apiKey = "sk-new").getOrThrow()

        val enriched = api.enrichTrackAi("src-1::/a.flac").getOrThrow()
        assertTrue(enriched.applied)
        assertEquals("园游会", enriched.suggestion?.title)
        assertTrue(enriched.result?.changed == true)
        assertEquals(listOf("qqmusic", "lrclib"), enriched.result?.sources)

        val batchJob = api.startBatchAiEnrich(tagsOnly = true, limit = 20).getOrThrow()
        assertEquals("job-ai", batchJob.id)

        val getReq = take()
        assertEquals("GET", getReq.method)
        assertEquals("/api/v1/settings/ai", getReq.path)

        val keepReq = take()
        assertEquals("PUT", keepReq.method)
        assertFalse(keepReq.jsonBody().containsKey("api_key"))

        val clearReq = take()
        val clearBody = clearReq.jsonBody()
        assertTrue(clearBody.containsKey("api_key"))
        assertEquals("", clearBody["api_key"]?.jsonPrimitive?.content)

        val replaceReq = take()
        val replaceBody = replaceReq.jsonBody()
        assertEquals("sk-new", replaceBody["api_key"]?.jsonPrimitive?.content)
        assertEquals("kimi", replaceBody["preset"]?.jsonPrimitive?.content)
        assertEquals("false", replaceBody["enabled"]?.jsonPrimitive?.content)

        val enrichReq = take()
        assertEquals("POST", enrichReq.method)
        assertEquals("/api/v1/tracks/src-1%3A%3A%2Fa.flac/enrich/ai", enrichReq.path)
        assertEquals("true", enrichReq.jsonBody()["apply"]?.jsonPrimitive?.content)

        val batchReq = take()
        assertEquals("POST", batchReq.method)
        assertEquals("/api/v1/enrich/ai/batch", batchReq.path)
        val batchBody = batchReq.jsonBody()
        assertEquals("true", batchBody["tags_only"]?.jsonPrimitive?.content)
        assertEquals("20", batchBody["limit"]?.jsonPrimitive?.content)
    }

    @Test
    fun sourceAuthFailedAndConflictCodesAreClassified() = runTest {
        enqueue(422, """{"error":{"code":"source_auth_failed","message":"来源认证失败"}}""")
        val authError = client().listSources().exceptionOrNull() as SourceOperationException
        assertEquals(SourceErrorKind.UPSTREAM_AUTH, authError.kind)
        assertEquals("来源认证失败", authError.message)

        enqueue(409, """{"error":{"code":"scan_in_progress","message":"已有扫描任务在进行"}}""")
        val conflict = client().triggerSourceScan("src-1").exceptionOrNull() as SourceOperationException
        assertEquals(SourceErrorKind.OTHER, conflict.kind)
        assertEquals("已有扫描任务在进行", conflict.message)
    }
}
