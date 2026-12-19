package com.halunhaku.tingyu.sources

import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QuarkClient against MockWebServer: listing, pagination, cookie rotation,
 * direct-link caching/invalidation, CDN fallback and recursive audio walking.
 * No real Quark host is ever contacted.
 */
class QuarkClientTest {

    private fun newClient(
        server: MockWebServer,
        pcPath: String = "",
        cdnPath: String = "",
        pageSize: Int = 100,
    ): QuarkClient {
        val base = server.url("/").toString().trimEnd('/')
        return QuarkClient(
            http = OkHttpClient.Builder()
                .connectTimeout(2, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build(),
            pcBaseUrl = base + pcPath,
            cdnBaseUrl = base + cdnPath,
            uopBaseUrl = base + "/cas/ajax",
            scanPageUrl = base + "/scan",
            panBaseUrl = base + "/pan",
            driveBaseUrl = base + "/drive",
            folderDelayMs = 0,
            pageSize = pageSize,
        )
    }

    @Test
    fun listFolderParsesItemsAndSendsRequiredHeaders() = runTest {
        val requests = Collections.synchronizedList(mutableListOf<RecordedRequest>())
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                return MockResponse().setResponseCode(200).setBody(
                    """{"status":200,"code":0,"data":{"list":[""" +
                        """{"fid":"f1","file_name":"晴天.flac","file_type":1,"size":1234,"format_type":"flac","updated_at":1700000000000},""" +
                        """{"fid":"d1","file_name":"专辑","file_type":0,"size":0,"format_type":"dir"}""" +
                        """],"total":2}}""",
                )
            }
        }
        server.start()
        try {
            val client = newClient(server)
            val listing = client.listFolder("a=1; __puus=old", "0").getOrThrow()
            assertTrue(listing.complete)
            assertEquals(2, listing.items.size)
            assertEquals("f1", listing.items[0].fid)
            assertEquals("晴天.flac", listing.items[0].name)
            assertFalse(listing.items[0].isDir)
            assertEquals(1234L, listing.items[0].size)
            assertEquals("flac", listing.items[0].formatType)
            assertEquals(1700000000000L, listing.items[0].updatedAt)
            assertTrue(listing.items[1].isDir)
            assertEquals("dir", listing.items[1].formatType)

            val request = requests.single()
            assertEquals("GET", request.method)
            assertEquals("a=1; __puus=old", request.getHeader("Cookie"))
            assertEquals(QuarkClient.USER_AGENT, request.getHeader("User-Agent"))
            assertEquals("https://pan.quark.cn/", request.getHeader("Referer"))
            assertEquals("https://pan.quark.cn", request.getHeader("Origin"))
            assertEquals("application/json, text/plain, */*", request.getHeader("Accept"))
            val path = request.path.orEmpty()
            assertTrue(path.startsWith("/1/clouddrive/file/sort?"))
            assertTrue(path.contains("pr=ucpro"))
            assertTrue(path.contains("fr=pc"))
            assertTrue(path.contains("pdir_fid=0"))
            assertTrue(path.contains("_page=1"))
            assertTrue(path.contains("_size=100"))
            assertTrue(path.contains("_fetch_total=1"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun listFolderPaginatesAndReportsRotatedCookie() = runTest {
        val server = MockWebServer()
        val cookiesSeen = Collections.synchronizedList(mutableListOf<String>())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                cookiesSeen.add(request.getHeader("Cookie") ?: "")
                return if (path.contains("_page=1")) {
                    MockResponse().setResponseCode(200)
                        .addHeader("Set-Cookie", "__puus=rotated; Path=/; HttpOnly")
                        .setBody(
                            """{"status":200,"code":0,"data":{"list":[""" +
                                """{"fid":"f1","file_name":"a.mp3","file_type":1,"size":1},""" +
                                """{"fid":"f2","file_name":"b.mp3","file_type":1,"size":2}""" +
                                """],"total":3}}""",
                        )
                } else {
                    MockResponse().setResponseCode(200).setBody(
                        """{"status":200,"code":0,"data":{"list":[{"fid":"f3","file_name":"c.mp3","file_type":1,"size":3}],"total":3}}""",
                    )
                }
            }
        }
        server.start()
        try {
            val client = newClient(server, pageSize = 2)
            val rotated = Collections.synchronizedList(mutableListOf<String>())
            val listing = client.listFolder("a=1; __puus=old", "0") { updated ->
                rotated.add(updated)
            }.getOrThrow()
            assertTrue(listing.complete)
            assertEquals(listOf("f1", "f2", "f3"), listing.items.map { it.fid })
            assertEquals(listOf("a=1; __puus=rotated"), rotated.toList())
            assertEquals(2, cookiesSeen.size)
            assertEquals("a=1; __puus=old", cookiesSeen[0])
            assertTrue(cookiesSeen[1].contains("__puus=rotated"))
            assertTrue(cookiesSeen[1].contains("a=1"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun getDownloadUrlCachesAndInvalidates() = runTest {
        val server = MockWebServer()
        val downloadRequests = Collections.synchronizedList(mutableListOf<RecordedRequest>())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                downloadRequests.add(request)
                return MockResponse().setResponseCode(200).setBody(
                    """{"status":200,"code":0,"data":{"download_url":"https://cdn.example.com/abc?sign=1"}}""",
                )
            }
        }
        server.start()
        try {
            val client = newClient(server)
            val spec = client.getDownloadUrl("src-quark", "a=1; __puus=ok", "f1").getOrThrow()
            assertEquals("https://cdn.example.com/abc?sign=1", spec.uri)
            assertEquals("f1", spec.quarkFid)
            assertEquals("src-quark", spec.sourceId)
            assertEquals("a=1; __puus=ok", spec.headers["Cookie"])
            assertEquals("https://pan.quark.cn/", spec.headers["Referer"])
            assertEquals(QuarkClient.USER_AGENT, spec.headers["User-Agent"])
            assertEquals("https://pan.quark.cn", spec.headers["Origin"])
            assertEquals("*/*", spec.headers["Accept"])

            val request = downloadRequests.single()
            assertEquals("POST", request.method)
            assertEquals("/1/clouddrive/file/download?pr=ucpro&fr=pc", request.path)
            assertEquals("a=1; __puus=ok", request.getHeader("Cookie"))
            assertEquals("application/json;charset=UTF-8", request.getHeader("Content-Type"))
            val body = request.body.readUtf8()
            assertTrue(body.contains("\"fids\""))
            assertTrue(body.contains("\"f1\""))

            // The second resolve hits the in-memory TTL cache: no new request.
            val cached = client.getDownloadUrl("src-quark", "a=1; __puus=ok", "f1").getOrThrow()
            assertEquals(spec.uri, cached.uri)
            assertEquals(1, downloadRequests.size)

            client.invalidate("src-quark", "f1")
            client.getDownloadUrl("src-quark", "a=1; __puus=ok", "f1").getOrThrow()
            assertEquals(2, downloadRequests.size)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun getDownloadUrlFallsBackToCdnHostOnServerError() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/pc/") -> MockResponse().setResponseCode(500).setBody("boom")
                    path.startsWith("/cdn/") -> MockResponse().setResponseCode(200).setBody(
                        """{"status":200,"code":0,"data":{"download_url":"https://cdn.example.com/from-cdn"}}""",
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val client = newClient(server, pcPath = "/pc", cdnPath = "/cdn")
            val spec = client.getDownloadUrl("src-quark", "a=1", "f1").getOrThrow()
            assertEquals("https://cdn.example.com/from-cdn", spec.uri)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun getDownloadUrlReportsRotatedCookie() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(200)
                .addHeader("Set-Cookie", "__puus=new-token; Path=/; HttpOnly")
                .setBody("""{"status":200,"code":0,"data":{"download_url":"https://cdn.example.com/x"}}""")
        }
        server.start()
        try {
            val client = newClient(server)
            val updates = Collections.synchronizedList(mutableListOf<String>())
            val spec = client.getDownloadUrl("src-quark", "__puus=old; a=1", "f1") { updated ->
                updates.add(updated)
            }.getOrThrow()
            assertEquals(listOf("__puus=new-token; a=1"), updates.toList())
            assertTrue(spec.headers["Cookie"]!!.contains("__puus=new-token"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun validateCookieReturnsNicknameAndRejectsExpiredOrBlank() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val cookie = request.getHeader("Cookie") ?: ""
                return if (cookie.contains("expired")) {
                    MockResponse().setResponseCode(401)
                } else {
                    MockResponse().setResponseCode(200).setBody("""{"status":200,"code":0,"data":{}}""")
                }
            }
        }
        server.start()
        try {
            val client = newClient(server)
            assertEquals("夸克用户", client.validateCookie("a=1; __puus=ok").getOrThrow())

            val expired = client.validateCookie("expired=1")
            assertTrue(expired.isFailure)
            assertEquals("Cookie 已失效或过期，请重新选择登录方式", expired.exceptionOrNull()?.message)

            val blank = client.validateCookie("   ")
            assertTrue(blank.isFailure)
            assertEquals("Cookie 为空或格式不正确，请粘贴完整的 Cookie 请求头", blank.exceptionOrNull()?.message)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun listAudioRecursiveWalksFoldersAndFiltersAudio() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val body = if (path.contains("pdir_fid=d1")) {
                    """{"status":200,"code":0,"data":{"list":[""" +
                        """{"fid":"f2","file_name":"晴天.flac","file_type":1,"size":999,"format_type":"flac"}""" +
                        """],"total":1}}"""
                } else {
                    """{"status":200,"code":0,"data":{"list":[""" +
                        """{"fid":"d1","file_name":"专辑","file_type":0,"size":0},""" +
                        """{"fid":"f1","file_name":"周杰伦 - 七里香.mp3","file_type":1,"size":555,"format_type":"mp3","updated_at":1700000000000},""" +
                        """{"fid":"f3","file_name":"readme.txt","file_type":1,"size":10}""" +
                        """],"total":3}}"""
                }
                return MockResponse().setResponseCode(200).setBody(body)
            }
        }
        server.start()
        try {
            val client = newClient(server)
            val outcome = client.listAudioRecursive("a=1", "root").getOrThrow()
            assertTrue(outcome.authoritative)
            assertEquals(2, outcome.tracks.size)

            val first = outcome.tracks.first { it.filePathOrUrl == "quark://f1" }
            assertEquals("七里香", first.title)
            assertEquals("周杰伦", first.artist)
            assertEquals("夸克曲库", first.album)
            assertEquals("mp3", first.fileFormat)
            assertEquals(555L, first.fileSize)
            assertNotNull(first.lastModified)

            val second = outcome.tracks.first { it.filePathOrUrl == "quark://f2" }
            assertEquals("晴天", second.title)
            assertEquals("未知艺术家", second.artist)
            assertEquals("夸克曲库", second.album)
            assertEquals("flac", second.fileFormat)
            assertEquals(999L, second.fileSize)
        } finally {
            server.shutdown()
        }
    }
}
