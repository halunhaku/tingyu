package com.halunhaku.tingyu.sources

import com.halunhaku.tingyu.data.db.UNKNOWN_ALBUM
import com.halunhaku.tingyu.data.repository.Timestamps
import com.halunhaku.tingyu.domain.model.QuarkQrPollResult
import com.halunhaku.tingyu.domain.model.QuarkQrSession
import com.halunhaku.tingyu.domain.model.StreamSpec
import java.io.IOException
import java.net.URLEncoder
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** One file or folder returned by Quark's folder listing. */
data class QuarkItem(
    val fid: String,
    val name: String,
    val isDir: Boolean,
    val size: Long = 0L,
    val formatType: String = "",
    /** Server `updated_at`, milliseconds since the epoch when known. */
    val updatedAt: Long? = null,
)

/**
 * One directory listing. [complete] is false when pages are missing or the
 * response could not be parsed — the caller must then treat the result as a
 * truncated snapshot, because a bad response must never look like "every track
 * in this folder was deleted".
 */
data class QuarkFolderListing(
    val items: List<QuarkItem> = emptyList(),
    val complete: Boolean = true,
    val incompleteReason: String = "",
)

/**
 * Quark Drive API client, ported from the desktop client's
 * internal/sources/quark_client.go, quark_qr.go and quark_adapter.go.
 *
 * The API is not officially documented for third parties. Everything here
 * follows what the desktop and Flutter clients do — endpoint paths, query
 * parameters, headers, the accepted shapes of the download response, the
 * pagination completeness rules and the status codes that mean "logged out".
 * Every host is overridable so tests point at MockWebServer and never reach
 * the real service.
 */
class QuarkClient(
    private val http: OkHttpClient,
    pcBaseUrl: String = DEFAULT_PC_BASE,
    cdnBaseUrl: String = DEFAULT_CDN_BASE,
    uopBaseUrl: String = DEFAULT_UOP_BASE,
    scanPageUrl: String = DEFAULT_SCAN_PAGE,
    panBaseUrl: String = DEFAULT_PAN_BASE,
    driveBaseUrl: String = DEFAULT_DRIVE_BASE,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val folderDelayMs: Long = DEFAULT_FOLDER_DELAY_MS,
    private val downloadTtlMs: Long = DEFAULT_DOWNLOAD_TTL_MS,
    private val pageSize: Int = DEFAULT_PAGE_SIZE,
    private val maxPages: Int = DEFAULT_MAX_PAGES,
    private val maxDepth: Int = DEFAULT_MAX_DEPTH,
    private val maxFiles: Int = DEFAULT_MAX_FILES,
) {
    private val pcBase: String = normalizeBaseUrl(pcBaseUrl, DEFAULT_PC_BASE)
    private val cdnBase: String = normalizeBaseUrl(cdnBaseUrl, DEFAULT_CDN_BASE)
    private val uopBase: String = normalizeBaseUrl(uopBaseUrl, DEFAULT_UOP_BASE)
    private val panBase: String = normalizeBaseUrl(panBaseUrl, DEFAULT_PAN_BASE)
    private val driveBase: String = normalizeBaseUrl(driveBaseUrl, DEFAULT_DRIVE_BASE)
    private val scanPage: String = scanPageUrl.trim().ifEmpty { DEFAULT_SCAN_PAGE }.trimEnd('/')

    private val downloadCache = ConcurrentHashMap<String, CachedLink>()
    private val qrSessions = ConcurrentHashMap<String, QuarkCookieJar>()

    // ---- Session ----------------------------------------------------------

    /**
     * Checks a Cookie with the cheapest listing request and returns the
     * account display name (the real API never returns one; the desktop client
     * also falls back to 夸克用户).
     */
    suspend fun validateCookie(cookie: String): Result<String> = sourceResult {
        val manager = QuarkCookieManager(cookie)
        if (manager.isEmpty()) {
            throw SourceOperationException(SourceErrorKind.AUTH, SourceErrorMessages.QUARK_COOKIE_FORMAT)
        }
        val endpoint = buildUrl(
            pcBase,
            "1/clouddrive/file/sort",
            listOf(
                "pr" to "ucpro",
                "fr" to "pc",
                "uc_param_str" to "",
                "pdir_fid" to "0",
                "_page" to "1",
                "_size" to "1",
            ),
        )
        val response = send(endpoint, manager, "GET")
        if (response.status == 401 || response.status == 403) {
            throw SourceOperationException(SourceErrorKind.AUTH, SourceErrorMessages.QUARK_SESSION_EXPIRED)
        }
        if (response.status !in 200..299) {
            throw SourceOperationException(
                SourceErrorKind.NETWORK,
                "${SourceErrorMessages.QUARK_AUTH_UNAVAILABLE}（HTTP ${response.status}）",
            )
        }
        val body = response.json()
            ?: throw SourceOperationException(SourceErrorKind.NETWORK, SourceErrorMessages.QUARK_AUTH_UNAVAILABLE)
        val status = body.int("status")
        return@sourceResult when (status) {
            200 -> DEFAULT_NICKNAME
            400, 401, 403, 31001 -> throw SourceOperationException(
                SourceErrorKind.AUTH,
                SourceErrorMessages.QUARK_SESSION_EXPIRED,
            )
            else -> {
                val message = body.string("message").ifBlank {
                    "${SourceErrorMessages.QUARK_AUTH_UNAVAILABLE}（接口 status $status）"
                }
                throw SourceOperationException(SourceErrorKind.NETWORK, message)
            }
        }
    }

    // ---- Folder listing ---------------------------------------------------

    /**
     * Returns a whole directory, paging until a short page. A folder whose
     * pages cannot all be fetched is marked incomplete (never "empty").
     */
    suspend fun listFolder(
        cookie: String,
        parentFid: String = "0",
        onCookieRotated: (suspend (String) -> Unit)? = null,
    ): Result<QuarkFolderListing> = sourceResult {
        val manager = QuarkCookieManager(cookie)
        if (manager.isEmpty()) {
            throw SourceOperationException(SourceErrorKind.AUTH, SourceErrorMessages.QUARK_UNAUTHENTICATED)
        }
        listFolderWithManager(manager, parentFid.ifBlank { "0" }, onCookieRotated)
    }

    /**
     * Walks the drive breadth-first and extracts every supported audio file.
     * A folder that could not be listed completely marks the result truncated,
     * never "empty". Returned paths are `quark://<fid>`.
     */
    suspend fun listAudioRecursive(
        cookie: String,
        rootFid: String = "0",
        onCookieRotated: (suspend (String) -> Unit)? = null,
        onProgress: (scanned: Int, total: Int, name: String) -> Unit = { _, _, _ -> },
    ): Result<ScanOutcome> = sourceResult {
        val manager = QuarkCookieManager(cookie)
        if (manager.isEmpty()) {
            throw SourceOperationException(SourceErrorKind.AUTH, SourceErrorMessages.QUARK_UNAUTHENTICATED)
        }
        val tracks = mutableListOf<ScannedTrack>()
        var truncated = false
        var reason = ""
        val visited = mutableSetOf<String>()
        val queue = ArrayDeque<Pair<String, Int>>()
        queue.add(rootFid.ifBlank { "0" } to 0)

        while (queue.isNotEmpty() && tracks.size < maxFiles) {
            currentCoroutineContext().ensureActive()
            val (fid, depth) = queue.removeFirst()
            if (!visited.add(fid)) continue

            val listing = listFolderWithManager(manager, fid, onCookieRotated)
            if (!listing.complete) {
                truncated = true
                if (reason.isEmpty()) reason = listing.incompleteReason
            }
            for (item in listing.items) {
                currentCoroutineContext().ensureActive()
                if (item.isDir) {
                    if (depth + 1 > maxDepth) {
                        truncated = true
                        if (reason.isEmpty()) reason = "目录层级超过 $maxDepth 层"
                        continue
                    }
                    if (!visited.contains(item.fid)) {
                        queue.add(item.fid to (depth + 1))
                    }
                    continue
                }
                val dot = item.name.lastIndexOf('.')
                if (dot <= 0) continue // no extension (including dot-files) is never audio
                if (!TitleParser.isSupportedAudioFile(item.name)) continue
                val parsed = TitleParser.parseFilename(item.name)
                val album = if (parsed.album == UNKNOWN_ALBUM) QUARK_ALBUM else parsed.album
                tracks.add(
                    ScannedTrack(
                        filePathOrUrl = QUARK_URI_SCHEME + item.fid,
                        title = parsed.title,
                        artist = parsed.artist,
                        album = album,
                        fileFormat = TitleParser.fileExtension(item.name).ifEmpty { "mp3" },
                        fileSize = item.size,
                        lastModified = item.updatedAt?.let(::formatTimestamp),
                    ),
                )
                onProgress(tracks.size, 0, parsed.title)
                if (tracks.size >= maxFiles) {
                    truncated = true
                    if (reason.isEmpty()) reason = "达到 $maxFiles 首上限"
                    break
                }
            }
            if (folderDelayMs > 0) delay(folderDelayMs)
        }

        ScanOutcome(
            tracks = tracks,
            authoritative = !truncated,
            skipped = 0,
            truncated = truncated,
            reason = reason,
        )
    }

    private suspend fun listFolderWithManager(
        manager: QuarkCookieManager,
        parentFid: String,
        onCookieRotated: (suspend (String) -> Unit)?,
    ): QuarkFolderListing {
        val items = mutableListOf<QuarkItem>()
        var total = 0L
        var hasTotal = false
        var complete = true
        var reason = ""
        for (page in 1..maxPages) {
            currentCoroutineContext().ensureActive()
            val result = listFolderPage(manager, parentFid, page, onCookieRotated)
            if (result.malformed) {
                complete = false
                if (reason.isEmpty()) reason = "服务端返回了无法解析的目录内容"
                break
            }
            if (!hasTotal && result.hasTotal) {
                total = result.total
                hasTotal = true
            }
            items.addAll(result.items)
            if (result.items.size < pageSize) {
                if (hasTotal && items.size.toLong() < total) {
                    complete = false
                    reason = "目录未取全（${items.size}/$total 项）"
                }
                break
            }
            if (page == maxPages) {
                complete = false
                reason = "目录超过 $maxPages 页未取完"
            }
        }
        return QuarkFolderListing(items = items, complete = complete, incompleteReason = reason)
    }

    private suspend fun listFolderPage(
        manager: QuarkCookieManager,
        fid: String,
        page: Int,
        onCookieRotated: (suspend (String) -> Unit)?,
    ): QuarkFolderPage {
        val endpoint = buildUrl(
            pcBase,
            "1/clouddrive/file/sort",
            listOf(
                "pr" to "ucpro",
                "fr" to "pc",
                "uc_param_str" to "",
                "pdir_fid" to fid,
                "_page" to page.toString(),
                "_size" to pageSize.toString(),
                "_fetch_total" to "1",
                "_sort" to "file_type:asc,file_name:asc",
            ),
        )
        val response = send(endpoint, manager, "GET", onCookieRotated = onCookieRotated)
        if (response.status == 401 || response.status == 403) {
            throw SourceOperationException(SourceErrorKind.AUTH, SourceErrorMessages.QUARK_UNAUTHENTICATED)
        }
        if (response.status == 429) {
            throw SourceOperationException(SourceErrorKind.RATE_LIMITED, SourceErrorMessages.QUARK_RATE_LIMITED)
        }
        if (response.status !in 200..299) {
            throw SourceOperationException(
                SourceErrorKind.NETWORK,
                "夸克网络连接异常: 读取夸克文件列表失败 (HTTP ${response.status})",
            )
        }
        val body = response.json()
        val apiStatus = body?.int("status") ?: 0
        val apiCode = body?.int("code") ?: 0
        if (apiStatus == 400 || apiStatus == 401 || apiStatus == 403 || apiCode == 31001) {
            throw SourceOperationException(SourceErrorKind.AUTH, SourceErrorMessages.QUARK_UNAUTHENTICATED)
        }
        if (apiStatus == 429) {
            throw SourceOperationException(SourceErrorKind.RATE_LIMITED, SourceErrorMessages.QUARK_RATE_LIMITED)
        }
        if (body != null && apiStatus != 200) {
            val message = body.string("message").ifBlank { "接口 status $apiStatus" }
            throw SourceOperationException(SourceErrorKind.NETWORK, "夸克网络连接异常: $message")
        }
        val data = body?.obj("data") ?: return QuarkFolderPage(malformed = true)
        val list = data.arr("list") ?: return QuarkFolderPage(malformed = true)

        val items = mutableListOf<QuarkItem>()
        for (element in list) {
            val item = element as? JsonObject ?: continue
            val fidValue = item.string("fid")
            val name = item.string("file_name")
            if (fidValue.isEmpty() || name.isEmpty()) continue
            val fileType = item.int("file_type") // 0 = folder, 1 = file
            val isDir = fileType == 0
            val formatType = item.string("format_type").ifBlank { if (isDir) "dir" else "file" }
            val updatedAt = item.long("updated_at").takeIf { it > 0 }
                ?: item.long("last_update_at").takeIf { it > 0 }
            items.add(
                QuarkItem(
                    fid = fidValue,
                    name = name,
                    isDir = isDir,
                    size = item.long("size"),
                    formatType = formatType,
                    updatedAt = updatedAt,
                ),
            )
        }
        val hasTotal = data.containsKey("total")
        return QuarkFolderPage(
            items = items,
            total = if (hasTotal) data.long("total") else 0L,
            hasTotal = hasTotal,
        )
    }

    // ---- Direct links -----------------------------------------------------

    /**
     * Resolves `quark://<fid>` to a direct link plus the headers the CDN needs,
     * from the in-memory TTL cache while it is fresh. The cache is keyed by
     * `sourceId:fid` so two sources never share a link by accident.
     */
    suspend fun getDownloadUrl(
        sourceId: String,
        cookie: String,
        fid: String,
        onCookieRotated: (suspend (String) -> Unit)? = null,
    ): Result<StreamSpec> = sourceResult {
        val manager = QuarkCookieManager(cookie)
        if (manager.isEmpty()) {
            throw SourceOperationException(SourceErrorKind.AUTH, SourceErrorMessages.QUARK_UNAUTHENTICATED)
        }
        val link = downloadLink(sourceId, fid, manager, onCookieRotated)
        StreamSpec(
            uri = link,
            headers = playbackHeaders(manager.header()),
            quarkFid = fid,
            sourceId = sourceId,
        )
    }

    private suspend fun downloadLink(
        sourceId: String,
        fid: String,
        manager: QuarkCookieManager,
        onCookieRotated: (suspend (String) -> Unit)?,
    ): String {
        val cacheKey = "$sourceId:$fid"
        val now = clock()
        val cached = downloadCache[cacheKey]
        if (cached != null && cached.expiresAtMillis > now) return cached.url

        // drive-pc is tried first, then the CDN host, as the desktop client does.
        val endpoints = listOf(
            buildUrl(pcBase, "1/clouddrive/file/download", listOf("pr" to "ucpro", "fr" to "pc")),
            buildUrl(cdnBase, "1/clouddrive/file/download", listOf("pr" to "ucpro", "fr" to "pc")),
        )
        var lastError: SourceOperationException? = null
        for (endpoint in endpoints) {
            currentCoroutineContext().ensureActive()
            try {
                val link = requestDownloadUrl(endpoint, fid, manager, onCookieRotated)
                downloadCache[cacheKey] = CachedLink(link, now + downloadTtlMs)
                return link
            } catch (e: SourceOperationException) {
                lastError = e
                if (e.kind == SourceErrorKind.AUTH) throw e
            }
        }
        throw lastError ?: SourceOperationException(SourceErrorKind.PARSE, "夸克数据解析失败: 响应中没有 download_url")
    }

    private suspend fun requestDownloadUrl(
        endpoint: String,
        fid: String,
        manager: QuarkCookieManager,
        onCookieRotated: (suspend (String) -> Unit)?,
    ): String {
        val payload = buildJsonObject {
            putJsonArray("fids") { add(fid) }
        }.toString()
        val response = send(endpoint, manager, "POST", body = payload, onCookieRotated = onCookieRotated)
        val body = response.json()
        val apiStatus = body?.int("status") ?: 0
        val apiCode = body?.int("code") ?: 0
        val message = body?.string("message").orEmpty()
        if (response.status == 401 || apiStatus == 401 || apiCode == 31001 ||
            message.lowercase().contains("login")
        ) {
            throw SourceOperationException(SourceErrorKind.AUTH, SourceErrorMessages.QUARK_UNAUTHENTICATED)
        }
        if (response.status == 429 || apiStatus == 429) {
            throw SourceOperationException(SourceErrorKind.RATE_LIMITED, SourceErrorMessages.QUARK_RATE_LIMITED)
        }
        if (response.status !in 200..299) {
            val detail = if (message.isEmpty()) "HTTP ${response.status}" else "HTTP ${response.status} $message"
            throw SourceOperationException(SourceErrorKind.NETWORK, "夸克网络连接异常: 直链失败 $detail")
        }
        if (body != null && apiStatus != 200) {
            val detail = message.ifBlank { "接口 status $apiStatus" }
            throw SourceOperationException(SourceErrorKind.NETWORK, "夸克网络连接异常: $detail")
        }
        val link = extractDownloadUrl(body)
        if (link.isNotEmpty()) return link
        val preview = response.body.take(180)
        throw SourceOperationException(SourceErrorKind.PARSE, "夸克数据解析失败: 响应中没有 download_url $preview")
    }

    /** Drops one cached direct link, so the next resolve mints a fresh one. */
    fun invalidate(sourceId: String, fid: String) {
        downloadCache.remove("$sourceId:$fid")
    }

    /** Drops every cached direct link of one source (used when it is deleted). */
    fun invalidateSource(sourceId: String) {
        val prefix = "$sourceId:"
        downloadCache.keys.removeAll { key -> key.startsWith(prefix) }
    }

    /** Headers the CDN needs: Cookie, desktop UA, pan Referer/Origin, Accept. */
    private fun playbackHeaders(cookieHeader: String): Map<String, String> = mapOf(
        "Cookie" to cookieHeader,
        "User-Agent" to USER_AGENT,
        "Referer" to REFERER,
        "Origin" to ORIGIN,
        "Accept" to "*/*",
    )

    private fun extractDownloadUrl(body: JsonObject?): String {
        if (body == null) return ""
        val data = body["data"] ?: return ""
        if (data is JsonArray) return firstDownloadUrl(data)
        if (data is JsonObject) {
            val direct = firstDownloadUrlFromEntry(data)
            if (direct.isNotEmpty()) return direct
            val list = data["list"] as? JsonArray ?: return ""
            return firstDownloadUrl(list)
        }
        return ""
    }

    private fun firstDownloadUrl(list: JsonArray): String {
        for (element in list) {
            val entry = element as? JsonObject ?: continue
            val link = firstDownloadUrlFromEntry(entry)
            if (link.isNotEmpty()) return link
        }
        return ""
    }

    private fun firstDownloadUrlFromEntry(entry: JsonObject): String {
        for (key in DOWNLOAD_URL_KEYS) {
            val value = entry.string(key)
            if (value.isEmpty()) continue
            if (value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)) {
                return value
            }
        }
        return ""
    }

    // ---- QR login ---------------------------------------------------------

    /** Asks for a token and builds the QR content to render. */
    suspend fun startQrLogin(): Result<QuarkQrSession> = sourceResult {
        val endpoint = buildUrl(
            uopBase,
            "getTokenForQrcodeLogin",
            listOf(
                "client_id" to QR_CLIENT_ID,
                "v" to QR_CLIENT_VERSION,
                "request_id" to randomRequestId(),
                "uc_param_str" to "",
            ),
        )
        val jar = QuarkCookieJar()
        val response = doFollow(endpoint, jar, null)
        val body = response.json()
        val token = body?.obj("data")?.obj("members")?.string("token").orEmpty()
        val status = body?.int("status") ?: 0
        if (response.status != 200 || status != 2000000 || token.isEmpty()) {
            val message = body?.string("message").orEmpty()
            throw SourceOperationException(
                SourceErrorKind.OTHER,
                "申请二维码失败（HTTP ${response.status}，status=$status $message）",
            )
        }
        qrSessions[token] = jar
        // The empty `uc_param_str=` must keep its equals sign: a bare
        // `uc_param_str` makes the short link drop the token parameters on
        // redirect, and the phone then says the login expired.
        val qrContent = "$scanPage?token=${encodeQueryComponent(token)}&client_id=$QR_CLIENT_ID" +
            "&ssb=weblogin&uc_param_str=&uc_biz_str=${encodeQueryComponent(QR_BUSINESS_PARAMS)}"
        QuarkQrSession(token = token, qrContent = qrContent)
    }

    /** Asks once whether the phone confirmed; on confirmation exchanges the ticket. */
    suspend fun pollQrLogin(token: String): QuarkQrPollResult {
        if (token.isBlank()) {
            return QuarkQrPollResult.Error("登录会话已丢失，请刷新二维码")
        }
        val jar = qrSessions[token] ?: QuarkCookieJar()
        val endpoint = try {
            buildUrl(
                uopBase,
                "getServiceTicketByQrcodeToken",
                listOf(
                    "client_id" to QR_CLIENT_ID,
                    "v" to QR_CLIENT_VERSION,
                    "token" to token,
                    "request_id" to randomRequestId(),
                    "uc_param_str" to "",
                ),
            )
        } catch (e: Exception) {
            return QuarkQrPollResult.Error(e.message ?: "申请二维码失败")
        }
        val response = try {
            doFollow(endpoint, jar, null)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return QuarkQrPollResult.Error("查询扫码状态失败：${e.message ?: "网络请求失败"}")
        }
        val body = response.json()
        val status = body?.int("status") ?: 0
        val ticket = body?.obj("data")?.obj("members")?.string("service_ticket").orEmpty()
        return when (status) {
            QR_STATUS_CONFIRMED -> {
                if (ticket.isEmpty()) {
                    return QuarkQrPollResult.Error("已扫码但未拿到登录票据，请重试")
                }
                val cookie = try {
                    exchangeTicket(ticket, jar)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return QuarkQrPollResult.Error(e.message ?: "换取登录凭证失败，请重试")
                }
                if (cookie.isEmpty()) {
                    QuarkQrPollResult.Error("换取登录凭证失败，请重试")
                } else {
                    qrSessions.remove(token)
                    QuarkQrPollResult.Confirmed(cookie = cookie, accountName = null)
                }
            }
            QR_STATUS_WAITING -> QuarkQrPollResult.Waiting
            QR_STATUS_EXPIRED -> QuarkQrPollResult.Expired
            QR_STATUS_FAILED -> QuarkQrPollResult.Error(
                body?.string("message").orEmpty().ifBlank { "扫码登录失败，请重试" },
            )
            QR_STATUS_CANCELLED -> QuarkQrPollResult.Error("已在夸克 App 中取消登录")
            else -> QuarkQrPollResult.Waiting
        }
    }

    /**
     * Trades the service ticket for the pan cookies and bootstraps the
     * drive-pc domain cookies. Only a session that received `__pus` counts as
     * logged in, which is the check the desktop client learned to make.
     */
    private suspend fun exchangeTicket(ticket: String, jar: QuarkCookieJar): String {
        val infoUrl = buildUrl(
            panBase,
            "account/info",
            listOf(
                "st" to ticket,
                "lw" to "scan",
                "fr" to "pc",
                "platform" to "pc",
            ),
        )
        val response = try {
            doFollow(infoUrl, jar, null)
        } catch (e: SourceOperationException) {
            throw SourceOperationException(e.kind, "换取登录凭证失败：${e.message ?: "网络请求失败"}", e)
        }
        val exchangeStatus = response.status

        // Visiting the home page and the cheap listing endpoint fills in the
        // drive-pc/.quark.cn domain cookies. A failure here does not abort: the
        // ticket itself may already have delivered `__pus`.
        try {
            doFollow(
                "$panBase/",
                jar,
                mapOf(
                    "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                    "Upgrade-Insecure-Requests" to "1",
                ),
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // Bootstrap is best-effort.
        }
        try {
            val driveUrl = buildUrl(
                driveBase,
                "1/clouddrive/file/sort",
                listOf(
                    "pr" to "ucpro",
                    "fr" to "pc",
                    "pdir_fid" to "0",
                    "_page" to "1",
                    "_size" to "1",
                    "_fetch_total" to "1",
                ),
            )
            doFollow(driveUrl, jar, mapOf("Origin" to panBase, "Referer" to "$panBase/"))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // Bootstrap is best-effort.
        }

        if (!jar.has("__pus")) {
            val cookieNames = jar.names().joinToString(",").ifEmpty { "none" }
            throw SourceOperationException(
                SourceErrorKind.AUTH,
                "换取登录凭证失败：未收到 __pus（HTTP $exchangeStatus；cookies=$cookieNames）",
            )
        }
        return jar.headerExcept("push_vurl", "logout_id")
    }

    /**
     * Follows up to six redirects by hand, merging Set-Cookie at every hop —
     * a normal redirect-following client drops intermediate cookies, which
     * made the ticket exchange fail before the desktop client did this.
     */
    private suspend fun doFollow(
        initialUrl: String,
        jar: QuarkCookieJar,
        extraHeaders: Map<String, String>?,
    ): QuarkResponse = withContext(Dispatchers.IO) {
        var current = initialUrl
        val noRedirectClient = http.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        for (hop in 0 until MAX_REDIRECT_HOPS) {
            val builder = Request.Builder()
                .url(current)
                .header("User-Agent", QR_USER_AGENT)
                .header("Accept", "application/json, text/plain, */*")
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .header("Referer", "$panBase/")
            val cookieHeader = jar.header()
            if (cookieHeader.isNotEmpty()) builder.header("Cookie", cookieHeader)
            extraHeaders?.forEach { (name, value) -> builder.header(name, value) }
            val response = try {
                noRedirectClient.newCall(builder.build()).execute()
            } catch (e: IOException) {
                throw SourceOperationException(
                    SourceErrorKind.NETWORK,
                    "登录网络请求失败: ${e.message ?: "网络请求失败"}",
                    e,
                )
            }
            var nextUrl: String? = null
            val outcome: QuarkResponse? = response.use { resp ->
                jar.mergeSetCookie(resp.headers.values("Set-Cookie"))
                val data = resp.body?.string().orEmpty()
                val location = resp.header("Location")
                if (resp.code in 300..399 && !location.isNullOrBlank()) {
                    val resolved = current.toHttpUrlOrNull()?.resolve(location)?.toString()
                        ?: throw SourceOperationException(SourceErrorKind.OTHER, "登录跳转地址无效")
                    nextUrl = resolved
                    null
                } else {
                    QuarkResponse(resp.code, data)
                }
            }
            if (outcome == null) {
                current = nextUrl ?: throw SourceOperationException(SourceErrorKind.OTHER, "登录跳转地址无效")
                continue
            }
            return@withContext outcome
        }
        throw SourceOperationException(SourceErrorKind.OTHER, "登录跳转次数过多，请重试")
    }

    // ---- Transport --------------------------------------------------------

    /**
     * Performs one API request, merging every Set-Cookie response into the
     * manager. A rotated cookie is reported through [onCookieRotated]
     * immediately so a `__puus` rotation does not log the user out mid-scan.
     */
    private suspend fun send(
        endpoint: String,
        cookieManager: QuarkCookieManager,
        method: String,
        body: String? = null,
        onCookieRotated: (suspend (String) -> Unit)? = null,
    ): QuarkResponse = withContext(Dispatchers.IO) {
        var lastError: IOException? = null
        for (attempt in 0 until 2) {
            val builder = Request.Builder()
                .url(endpoint)
                .header("Cookie", cookieManager.header())
                .header("User-Agent", USER_AGENT)
                .header("Referer", REFERER)
                .header("Origin", ORIGIN)
                .header("Accept", ACCEPT)
            if (method == "POST") {
                builder.post((body ?: "").toRequestBody(JSON_MEDIA_TYPE))
            } else {
                builder.get()
            }
            try {
                http.newCall(builder.build()).execute().use { response ->
                    if (cookieManager.mergeSetCookie(response.headers.values("Set-Cookie"))) {
                        onCookieRotated?.invoke(cookieManager.header())
                    }
                    val data = response.body?.string().orEmpty()
                    return@withContext QuarkResponse(response.code, data)
                }
            } catch (e: IOException) {
                lastError = e
                if (attempt == 1) {
                    throw SourceOperationException(
                        SourceErrorKind.NETWORK,
                        "夸克网络连接异常: ${e.message ?: "网络请求失败"}",
                        e,
                    )
                }
            }
        }
        throw SourceOperationException(
            SourceErrorKind.NETWORK,
            "夸克网络连接异常: ${lastError?.message ?: "网络请求失败"}",
            lastError,
        )
    }

    private fun buildUrl(base: String, relative: String, params: List<Pair<String, String>> = emptyList()): String {
        val urlText = base.trimEnd('/') + "/" + relative.trimStart('/')
        val builder = urlText.toHttpUrlOrNull()?.newBuilder()
            ?: throw SourceOperationException(SourceErrorKind.OTHER, "夸克接口地址无效")
        for ((name, value) in params) {
            builder.addQueryParameter(name, value)
        }
        return builder.build().toString()
    }

    private fun normalizeBaseUrl(value: String, fallback: String): String {
        val text = value.trim().ifEmpty { fallback }.trimEnd('/')
        val parsed = text.toHttpUrlOrNull()
            ?: throw SourceOperationException(SourceErrorKind.OTHER, "夸克接口地址无效")
        if (parsed.scheme != "http" && parsed.scheme != "https") {
            throw SourceOperationException(SourceErrorKind.OTHER, "夸克接口地址无效")
        }
        if (parsed.query != null || parsed.fragment != null) {
            throw SourceOperationException(SourceErrorKind.OTHER, "夸克接口地址不能带查询参数")
        }
        return text
    }

    private fun formatTimestamp(value: Long): String {
        val millis = if (value < 10_000_000_000L) value * 1000L else value
        return Timestamps.formatUtc(Instant.ofEpochMilli(millis))
    }

    private data class QuarkResponse(val status: Int, val body: String) {
        fun json(): JsonObject? = parseJsonObject(body)
    }

    private data class QuarkFolderPage(
        val items: List<QuarkItem> = emptyList(),
        val total: Long = 0L,
        val hasTotal: Boolean = false,
        val malformed: Boolean = false,
    )

    private data class CachedLink(val url: String, val expiresAtMillis: Long)

    companion object {
        const val DEFAULT_PC_BASE = "https://drive-pc.quark.cn"
        const val DEFAULT_CDN_BASE = "https://drive.quark.cn"
        const val DEFAULT_UOP_BASE = "https://uop.quark.cn/cas/ajax"
        const val DEFAULT_SCAN_PAGE = "https://su.quark.cn/4_eMHBJ"
        const val DEFAULT_PAN_BASE = "https://pan.quark.cn"
        const val DEFAULT_DRIVE_BASE = "https://drive-pc.quark.cn"

        /**
         * The Electron desktop client's UA, byte-identical to the desktop Go
         * constant: the web UA is treated differently by the API.
         */
        const val USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "quark-cloud-drive/3.23.0 Chrome/112.0.5615.165 Electron/23.3.13 Safari/537.36 Channel/pckk_other_ch"

        /** The QR web-login UA, byte-identical to the desktop Go constant. */
        const val QR_USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/139.0.0.0 Safari/537.36"

        const val REFERER = "https://pan.quark.cn/"
        const val ORIGIN = "https://pan.quark.cn"
        const val ACCEPT = "application/json, text/plain, */*"

        const val QUARK_URI_SCHEME = "quark://"
        const val DEFAULT_NICKNAME = "夸克用户"

        const val DEFAULT_PAGE_SIZE = 100
        const val DEFAULT_MAX_PAGES = 100
        const val DEFAULT_FOLDER_DELAY_MS = 80L
        const val DEFAULT_DOWNLOAD_TTL_MS = 5400_000L
        const val DEFAULT_MAX_DEPTH = 5
        const val DEFAULT_MAX_FILES = 5000

        private const val QR_CLIENT_ID = "532"
        private const val QR_CLIENT_VERSION = "1.2"
        private const val QR_BUSINESS_PARAMS = "S:custom|OPT:SAREA@0|OPT:IMMERSIVE@1|OPT:BACK_BTN_STYLE@0"
        private const val MAX_REDIRECT_HOPS = 6

        private const val QR_STATUS_CONFIRMED = 2000000
        private const val QR_STATUS_WAITING = 50004001
        private const val QR_STATUS_EXPIRED = 50004002
        private const val QR_STATUS_FAILED = 50004003
        private const val QR_STATUS_CANCELLED = 50004004

        private val DOWNLOAD_URL_KEYS = listOf("download_url", "download_url_https", "downloadUrl", "url")
        private val JSON_MEDIA_TYPE = "application/json;charset=UTF-8".toMediaType()
        private const val HEX_CHARS = "0123456789abcdef"

        private fun randomRequestId(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            val out = StringBuilder(32)
            for (byte in bytes) {
                val value = byte.toInt() and 0xFF
                out.append(HEX_CHARS[value shr 4])
                out.append(HEX_CHARS[value and 0x0F])
            }
            return out.toString()
        }

        private fun encodeQueryComponent(value: String): String = try {
            URLEncoder.encode(value, Charsets.UTF_8.name())
        } catch (_: Exception) {
            value
        }
    }
}
