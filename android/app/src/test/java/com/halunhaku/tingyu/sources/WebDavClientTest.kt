package com.halunhaku.tingyu.sources

import java.net.URLDecoder
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * WebDavClient against MockWebServer: multistatus parsing with a real XML
 * parser, Basic auth header, Chinese URL decoding, root-path joining and the
 * Chinese failure copy.
 */
class WebDavClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: WebDavClient
    private val requests: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf<RecordedRequest>())

    private val rootBody = multistatus(
        entry(href = "/dav/", isDir = true, displayName = "dav"),
        entry(href = "/dav/%E5%91%A8%E6%9D%B0%E4%BC%A6/", isDir = true),
        entry(href = "/dav/readme.txt", isDir = false, length = 12),
        entry(
            href = "/dav/%E6%99%B4%E5%A4%A9.mp3",
            isDir = false,
            displayName = "晴天",
            length = 12345,
            etag = "abc123",
            lastMod = "Mon, 01 Jan 2024 00:00:00 GMT",
        ),
    )

    private val folderBody = multistatus(
        entry(href = "/dav/%E5%91%A8%E6%9D%B0%E4%BC%A6/", isDir = true),
        entry(
            href = "/dav/%E5%91%A8%E6%9D%B0%E4%BC%A6/%E5%91%A8%E6%9D%B0%E4%BC%A6%20-%20%E4%B8%83%E9%87%8C%E9%A6%99.flac",
            isDir = false,
            length = 999,
        ),
    )

    @Before
    fun setUp() {
        requests.clear()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                val rawPath = (request.path ?: "").substringBefore('?')
                val path = URLDecoder.decode(rawPath, "UTF-8")
                return when (path) {
                    "/dav/" -> MockResponse().setResponseCode(207).setBody(rootBody)
                    "/dav/周杰伦/" -> MockResponse().setResponseCode(207).setBody(folderBody)
                    else -> MockResponse().setResponseCode(404).setBody("not found")
                }
            }
        }
        server.start()
        client = WebDavClient(
            http = OkHttpClient.Builder()
                .connectTimeout(2, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build(),
            throttleMs = 0,
        )
    }

    @After
    fun tearDown() {
        try {
            server.shutdown()
        } catch (_: Exception) {
            // The network-failure test shuts the server down itself.
        }
    }

    @Test
    fun testConnectionSendsDepthZeroWithBasicAuthorization() = runTest {
        val result = client.testConnection(server.url("/dav/").toString(), "user", "pass", "")
        assertTrue(result.isSuccess)
        val request = requests.single()
        assertEquals("PROPFIND", request.method)
        assertEquals("0", request.getHeader("Depth"))
        assertEquals(Credentials.basic("user", "pass", Charsets.UTF_8), request.getHeader("Authorization"))
        assertEquals("application/xml; charset=utf-8", request.getHeader("Content-Type"))
        assertTrue(request.body.readUtf8().contains("<d:propfind"))
    }

    @Test
    fun listAudioFilesWalksSubfoldersAndParsesChineseNames() = runTest {
        val outcome = client.listAudioFiles(server.url("/dav/").toString(), "user", "pass", "").getOrThrow()
        assertEquals(2, outcome.tracks.size)
        assertTrue(outcome.authoritative)
        assertEquals(0, outcome.skipped)

        val rootTrack = outcome.tracks.first { it.filePathOrUrl.endsWith(".mp3") }
        assertEquals("晴天", rootTrack.title)
        assertEquals("未知艺术家", rootTrack.artist)
        assertEquals("WebDAV 曲库", rootTrack.album)
        assertEquals("mp3", rootTrack.fileFormat)
        assertEquals(12345L, rootTrack.fileSize)
        assertEquals("abc123", rootTrack.etag)
        assertEquals("Mon, 01 Jan 2024 00:00:00 GMT", rootTrack.lastModified)
        assertTrue(rootTrack.filePathOrUrl.startsWith(server.url("/dav/").toString()))
        assertTrue(rootTrack.filePathOrUrl.endsWith("%E6%99%B4%E5%A4%A9.mp3"))

        val folderTrack = outcome.tracks.first { it.filePathOrUrl.endsWith(".flac") }
        assertEquals("七里香", folderTrack.title)
        assertEquals("周杰伦", folderTrack.artist)
        assertEquals("WebDAV 曲库", folderTrack.album)
        assertEquals("flac", folderTrack.fileFormat)
        assertEquals(999L, folderTrack.fileSize)

        val expectedAuth = Credentials.basic("user", "pass", Charsets.UTF_8)
        assertTrue(requests.size >= 2)
        assertTrue(requests.any { URLDecoder.decode((it.path ?: "").substringBefore('?'), "UTF-8") == "/dav/周杰伦/" })
        for (request in requests) {
            assertEquals("PROPFIND", request.method)
            assertEquals("1", request.getHeader("Depth"))
            assertEquals(expectedAuth, request.getHeader("Authorization"))
            assertTrue(request.path!!.startsWith("/dav/"))
        }
    }

    @Test
    fun listAudioFilesAppendsRootPathToBaseUrl() = runTest {
        val outcome = client.listAudioFiles(server.url("/").toString(), "user", "pass", "/dav").getOrThrow()
        assertEquals(2, outcome.tracks.size)
        assertTrue(requests.all { it.path!!.startsWith("/dav/") })
    }

    @Test
    fun listAudioFilesReportsUnauthorizedInChinese() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(401)
        }
        val result = client.listAudioFiles(server.url("/dav/").toString(), "user", "wrong", "")
        assertTrue(result.isFailure)
        assertEquals("WebDAV 认证失败，请检查账号和应用专用密码", result.exceptionOrNull()?.message)
        assertTrue(result.exceptionOrNull()?.isAuthFailure() == true)
    }

    @Test
    fun listAudioFilesReportsNetworkFailureWhenServerIsDown() = runTest {
        val url = server.url("/dav/").toString()
        server.shutdown()
        val result = client.listAudioFiles(url, "user", "pass", "")
        assertTrue(result.isFailure)
        val message = result.exceptionOrNull()?.message.orEmpty()
        assertTrue("expected 网络连接失败, got $message", message.startsWith("网络连接失败"))
    }

    @Test
    fun testConnectionValidatesUrls() = runTest {
        val invalid = client.testConnection("not-a-url", "u", "p", "")
        assertTrue(invalid.isFailure)
        assertEquals("WebDAV 地址无效：需要 http(s):// 开头的完整地址", invalid.exceptionOrNull()?.message)

        val blank = client.testConnection("   ", "u", "p", "")
        assertTrue(blank.isFailure)
        assertEquals("请填写 WebDAV 地址", blank.exceptionOrNull()?.message)
    }

    @Test
    fun buildStreamSpecCarriesBasicAuthorizationHeader() {
        val spec = client.buildStreamSpec("https://dav.example.com/music/a%20b.mp3", "user", "pass", "src-webdav")
        assertEquals("https://dav.example.com/music/a%20b.mp3", spec.uri)
        assertEquals(Credentials.basic("user", "pass", Charsets.UTF_8), spec.headers["Authorization"])
        assertEquals("src-webdav", spec.sourceId)
    }

    @Test
    fun nonDavDocumentIsNotTreatedAsEmptyFolder() {
        val items = client.parseMultistatus(
            """<?xml version="1.0"?><D:multistatus xmlns:D="DAV:"><D:response><D:href>/a.mp3</D:href>""" +
                """<D:propstat><D:prop><D:resourcetype/><D:getcontentlength>5</D:getcontentlength>""" +
                """</D:prop></D:propstat></D:response></D:multistatus>""",
        )
        assertEquals(1, items.size)
        assertEquals("/a.mp3", items[0].href)
        assertFalse(items[0].isDir)
        assertEquals(5L, items[0].contentLen)

        try {
            client.parseMultistatus("<html><body>oops</body></html>")
            fail("expected a parse failure")
        } catch (e: SourceOperationException) {
            assertEquals(SourceErrorKind.PARSE, e.kind)
        }
    }

    private fun multistatus(vararg entries: String): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
        append("<D:multistatus xmlns:D=\"DAV:\">")
        for (item in entries) append(item)
        append("</D:multistatus>")
    }

    private fun entry(
        href: String,
        isDir: Boolean,
        displayName: String? = null,
        length: Long? = null,
        etag: String? = null,
        lastMod: String? = null,
    ): String = buildString {
        append("<D:response><D:href>").append(href).append("</D:href>")
        append("<D:propstat><D:prop>")
        if (displayName != null) append("<D:displayname>").append(displayName).append("</D:displayname>")
        if (isDir) append("<D:resourcetype><D:collection/></D:resourcetype>") else append("<D:resourcetype/>")
        if (length != null) append("<D:getcontentlength>").append(length).append("</D:getcontentlength>")
        if (etag != null) append("<D:getetag>\"").append(etag).append("\"</D:getetag>")
        if (lastMod != null) append("<D:getlastmodified>").append(lastMod).append("</D:getlastmodified>")
        append("</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>")
    }
}
