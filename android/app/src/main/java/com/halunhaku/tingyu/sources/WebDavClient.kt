package com.halunhaku.tingyu.sources

import com.halunhaku.tingyu.data.db.UNKNOWN_ALBUM
import com.halunhaku.tingyu.domain.model.StreamSpec
import java.io.IOException
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import org.xml.sax.InputSource

/**
 * WebDAV: PROPFIND directory enumeration and Basic auth for playback, ported
 * from the desktop client's internal/sources/webdav*.go.
 *
 * Basic credentials travel in the Authorization header only — never in the URL
 * — so they cannot leak into logs or cache keys. The multistatus body is parsed
 * with javax.xml.parsers (namespace aware), which runs unchanged on the JVM so
 * the parser is unit-testable without Robolectric.
 */
class WebDavClient(
    private val http: OkHttpClient,
    private val maxDepth: Int = DEFAULT_MAX_DEPTH,
    private val maxFiles: Int = DEFAULT_MAX_FILES,
    private val throttleMs: Long = DEFAULT_THROTTLE_MS,
) {

    /**
     * Probes the root with Depth: 0. 2xx (200/207) is success; the same status
     * mapping as a scan applies so the form can say what is wrong.
     */
    suspend fun testConnection(
        baseUrl: String,
        username: String,
        password: String,
        rootPath: String,
    ): Result<Unit> = sourceResult {
        val root = parseRoot(baseUrl, rootPath)
        val authorization = authorizationHeader(username, password)
        val result = propfind(root, "0", authorization)
        statusFailure(result.status, result.body, depth = 0)?.let { throw it }
    }

    /**
     * Walks the tree breadth-first, one PROPFIND Depth: 1 per directory. A
     * folder that cannot be listed is counted as skipped, which keeps the
     * snapshot non-authoritative: a transient error must not look like a
     * deletion. Only audio extensions become tracks.
     */
    suspend fun listAudioFiles(
        baseUrl: String,
        username: String,
        password: String,
        rootPath: String,
        onProgress: (scanned: Int, total: Int, name: String) -> Unit = { _, _, _ -> },
    ): Result<ScanOutcome> = sourceResult {
        val root = parseRoot(baseUrl, rootPath)
        val authorization = authorizationHeader(username, password)
        val normalizedRoot = normalizedPath(root)
        val tracks = mutableListOf<ScannedTrack>()
        var skipped = 0
        var truncated = false
        var reason = ""

        val visited = mutableSetOf(normalizedRoot)
        val queue = ArrayDeque<DirJob>()
        queue.add(DirJob(root, 0))

        while (queue.isNotEmpty() && tracks.size < maxFiles) {
            currentCoroutineContext().ensureActive()
            val job = queue.removeFirst()
            if (job.depth > maxDepth) continue

            val response = try {
                propfind(job.url, "1", authorization)
            } catch (e: SourceOperationException) {
                // The root failing fails the sync; a deeper directory is just
                // skipped (a share with one unreadable subfolder still syncs).
                if (job.depth == 0) throw e
                skipped++
                continue
            }
            val failure = statusFailure(response.status, response.body, job.depth)
            if (failure != null) {
                // 429/503 is global: retrying deeper folders would only make it
                // worse, so it is reported instead of skipped.
                if (job.depth == 0 || failure.kind == SourceErrorKind.RATE_LIMITED) throw failure
            }
            if (response.status !in 200..299) {
                skipped++
                continue
            }

            if (throttleMs > 0) delay(throttleMs)

            val items = try {
                parseMultistatus(response.body)
            } catch (_: SourceOperationException) {
                skipped++
                continue
            }

            val currentPath = normalizedPath(job.url)
            for (item in items) {
                currentCoroutineContext().ensureActive()
                val itemUrl = resolveHref(job.url, item.href)
                if (itemUrl == null) {
                    skipped++
                    continue
                }
                val itemPath = normalizedPath(itemUrl)
                if (itemPath == currentPath) continue
                // Strict boundary: an entry outside the root must not be
                // silently dropped, or a "successful" sync would delete it all.
                if (!itemPath.startsWith(normalizedRoot)) {
                    skipped++
                    continue
                }
                val segment = lastPathSegment(itemUrl)
                if (segment.isEmpty() || segment.startsWith(".") || segment.startsWith("@") || segment.startsWith("#")) {
                    continue
                }

                if (item.isDir) {
                    if (visited.contains(itemPath)) continue
                    if (job.depth + 1 > maxDepth) {
                        truncated = true
                        if (reason.isEmpty()) reason = "目录层级超过 $maxDepth 层"
                        continue
                    }
                    visited.add(itemPath)
                    queue.add(DirJob(directoryUrl(itemUrl), job.depth + 1))
                    continue
                }

                if (!TitleParser.isSupportedAudioFile(segment)) continue

                val name = item.displayName?.takeIf { it.isNotBlank() } ?: TitleParser.fileNameStem(segment)
                val parsed = TitleParser.parseFilename(name)
                val album = if (parsed.album == UNKNOWN_ALBUM) WEBDAV_ALBUM else parsed.album
                tracks.add(
                    ScannedTrack(
                        filePathOrUrl = itemUrl.toString(),
                        title = parsed.title,
                        artist = parsed.artist,
                        album = album,
                        fileFormat = TitleParser.fileExtension(segment).ifEmpty { "mp3" },
                        fileSize = item.contentLen,
                        etag = item.etag,
                        lastModified = item.lastMod,
                    ),
                )
                onProgress(tracks.size, 0, parsed.title)
                if (tracks.size >= maxFiles) {
                    truncated = true
                    if (reason.isEmpty()) reason = "达到 $maxFiles 首上限"
                    break
                }
            }
        }

        ScanOutcome(
            tracks = tracks,
            authoritative = !truncated && skipped == 0,
            skipped = skipped,
            truncated = truncated,
            reason = reason,
        )
    }

    /** The Basic Authorization header value for [username]/[password]. */
    fun authorizationHeader(username: String, password: String): String =
        Credentials.basic(username, password, Charsets.UTF_8)

    /**
     * Builds the playable form of one WebDAV URL: the file's own URL plus the
     * Basic Authorization header (the player fetches the bytes directly).
     */
    fun buildStreamSpec(
        url: String,
        username: String,
        password: String,
        sourceId: String,
    ): StreamSpec {
        val clean = url.trim()
        if (clean.isEmpty()) {
            throw SourceOperationException(SourceErrorKind.OTHER, "曲目没有 WebDAV 地址")
        }
        val parsed = clean.toHttpUrlOrNull()
        if (parsed == null || (parsed.scheme != "http" && parsed.scheme != "https")) {
            throw SourceOperationException(SourceErrorKind.OTHER, "曲目的 WebDAV 地址无效")
        }
        return StreamSpec(
            uri = clean,
            headers = mapOf("Authorization" to authorizationHeader(username, password)),
            sourceId = sourceId,
        )
    }

    // ---- Internals --------------------------------------------------------

    private data class DirJob(val url: HttpUrl, val depth: Int)

    private data class PropfindResponse(val status: Int, val body: String)

    private suspend fun propfind(
        dirUrl: HttpUrl,
        depth: String,
        authorization: String,
    ): PropfindResponse = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(dirUrl)
            .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML_MEDIA_TYPE))
            .header("Depth", depth)
            .header("Authorization", authorization)
            .build()
        try {
            http.newCall(request).execute().use { response ->
                PropfindResponse(response.code, response.body?.string().orEmpty())
            }
        } catch (e: IOException) {
            throw SourceOperationException(SourceErrorKind.NETWORK, "网络连接失败: ${e.message ?: "请求失败"}", e)
        }
    }

    /**
     * Resolves [baseUrl] (plus optional [rootPath]) to the directory URL to
     * probe. A [rootPath] that is itself an absolute URL wins; otherwise its
     * segments are appended to the base URL's path. The result always ends in
     * "/" so relative hrefs resolve inside it.
     */
    private fun parseRoot(baseUrl: String, rootPath: String): HttpUrl {
        val rawRoot = rootPath.trim()
        if (rawRoot.startsWith("http://", ignoreCase = true) || rawRoot.startsWith("https://", ignoreCase = true)) {
            val parsed = rawRoot.toHttpUrlOrNull()
                ?: throw SourceOperationException(SourceErrorKind.OTHER, SourceErrorMessages.WEBDAV_INVALID_URL)
            return ensureTrailingSlash(parsed)
        }
        val text = baseUrl.trim()
        if (text.isEmpty()) {
            throw SourceOperationException(SourceErrorKind.OTHER, SourceErrorMessages.WEBDAV_BLANK_URL)
        }
        val parsed = text.toHttpUrlOrNull()
            ?: throw SourceOperationException(SourceErrorKind.OTHER, SourceErrorMessages.WEBDAV_INVALID_URL)
        if (parsed.scheme != "http" && parsed.scheme != "https") {
            throw SourceOperationException(SourceErrorKind.OTHER, SourceErrorMessages.WEBDAV_INVALID_URL)
        }
        val builder = parsed.newBuilder()
        if (parsed.query != null) builder.query(null)
        if (parsed.fragment != null) builder.fragment(null)
        for (segment in rawRoot.split('/')) {
            if (segment.isNotBlank()) builder.addPathSegment(segment)
        }
        return ensureTrailingSlash(builder.build())
    }

    private fun ensureTrailingSlash(url: HttpUrl): HttpUrl =
        if (url.encodedPath.endsWith("/")) url else url.newBuilder().addPathSegment("").build()

    private fun directoryUrl(url: HttpUrl): HttpUrl = ensureTrailingSlash(url)

    /** Percent-decoded path wrapped in slashes so prefix comparisons see `/a/b/`. */
    private fun normalizedPath(url: HttpUrl): String {
        val segments = url.pathSegments.filter { it.isNotEmpty() }
        return if (segments.isEmpty()) "/" else "/" + segments.joinToString("/") + "/"
    }

    /** The final non-empty segment, percent-decoded. */
    private fun lastPathSegment(url: HttpUrl): String =
        url.pathSegments.lastOrNull { it.isNotEmpty() } ?: ""

    private fun resolveHref(current: HttpUrl, href: String): HttpUrl? {
        val clean = href.trim()
        if (clean.isEmpty()) return null
        return try {
            current.resolve(clean)
        } catch (_: Exception) {
            null
        }
    }

    private fun statusFailure(status: Int, body: String, depth: Int): SourceOperationException? = when {
        status == 401 -> SourceOperationException(SourceErrorKind.AUTH, SourceErrorMessages.WEBDAV_UNAUTHORIZED)
        status == 403 -> if (depth == 0) {
            SourceOperationException(SourceErrorKind.AUTH, SourceErrorMessages.WEBDAV_FORBIDDEN)
        } else {
            null // a deeper directory is skipped by the caller
        }
        status == 429 || status == 503 -> SourceOperationException(
            SourceErrorKind.RATE_LIMITED,
            if (body.contains("BlockedTemporarily")) SourceErrorMessages.WEBDAV_BLOCKED else SourceErrorMessages.WEBDAV_FLOW_CONTROL,
        )
        status < 200 || status > 299 ->
            SourceOperationException(SourceErrorKind.OTHER, "WebDAV 服务器返回错误 ($status): HTTP $status")
        else -> null
    }

    // ---- multistatus XML --------------------------------------------------

    internal data class DavItem(
        val href: String,
        val displayName: String?,
        val isDir: Boolean,
        val contentLen: Long,
        val etag: String?,
        val lastMod: String?,
    )

    /**
     * Parses a PROPFIND multistatus body. A document that is not a multistatus
     * is an error, which the scan counts as skipped rather than treating as
     * "the folder is empty" (an empty authoritative snapshot deletes tracks).
     */
    internal fun parseMultistatus(body: String): List<DavItem> {
        val document = try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            try {
                factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            } catch (_: Exception) {
                // Not every parser supports the feature; the remaining hardening still applies.
            }
            try {
                factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
            } catch (_: Exception) {
                // Ignore: see above.
            }
            try {
                factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            } catch (_: Exception) {
                // Ignore: see above.
            }
            factory.isExpandEntityReferences = false
            factory.newDocumentBuilder().parse(InputSource(StringReader(body)))
        } catch (e: Exception) {
            throw SourceOperationException(SourceErrorKind.PARSE, "WebDAV 返回了无法解析的目录内容", e)
        }

        val root = document.documentElement
            ?: throw SourceOperationException(SourceErrorKind.PARSE, "WebDAV 返回了无法解析的目录内容")
        val rootName = root.localName ?: root.nodeName
        if (rootName != "multistatus") {
            throw SourceOperationException(SourceErrorKind.PARSE, "WebDAV 返回了无法解析的目录内容")
        }

        val responses = document.getElementsByTagNameNS("*", "response")
        val items = mutableListOf<DavItem>()
        for (i in 0 until responses.length) {
            val response = responses.item(i) as? Element ?: continue
            val hrefElement = response.getElementsByTagNameNS("*", "href").item(0) as? Element
            val href = hrefElement?.textContent?.trim().orEmpty()
            if (href.isEmpty()) continue

            var displayName: String? = null
            var isDir = false
            var contentLen = 0L
            var etag: String? = null
            var lastMod: String? = null

            val props = response.getElementsByTagNameNS("*", "prop")
            for (p in 0 until props.length) {
                val prop = props.item(p) as? Element ?: continue
                val children = prop.childNodes
                for (c in 0 until children.length) {
                    val child = children.item(c) as? Element ?: continue
                    val text = child.textContent?.trim().orEmpty()
                    when (child.localName ?: child.nodeName) {
                        "displayname" -> if (text.isNotEmpty()) displayName = text
                        "getcontentlength" -> text.toLongOrNull()?.let { if (it > 0) contentLen = it }
                        "getetag" -> text.trim('"').takeIf { it.isNotEmpty() }?.let { etag = it }
                        "getlastmodified" -> if (text.isNotEmpty()) lastMod = text
                        "resourcetype" -> {
                            if (child.getElementsByTagNameNS("*", "collection").length > 0) isDir = true
                        }
                    }
                }
            }

            items.add(
                DavItem(
                    href = href,
                    displayName = displayName,
                    isDir = isDir,
                    contentLen = contentLen,
                    etag = etag,
                    lastMod = lastMod,
                ),
            )
        }
        return items
    }

    companion object {
        const val DEFAULT_MAX_DEPTH = 8
        const val DEFAULT_MAX_FILES = 5000
        const val DEFAULT_THROTTLE_MS = 120L

        private val XML_MEDIA_TYPE = "application/xml; charset=utf-8".toMediaType()

        /** The desktop client's PROPFIND request body, verbatim. */
        val PROPFIND_BODY = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:propfind xmlns:d="DAV:">
              <d:prop>
                <d:displayname />
                <d:resourcetype />
                <d:getcontentlength />
                <d:getcontenttype />
                <d:getlastmodified />
                <d:getetag />
              </d:prop>
            </d:propfind>
        """.trimIndent()
    }
}
