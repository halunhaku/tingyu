package com.halunhaku.tingyu.sources

import com.halunhaku.tingyu.domain.model.ServerErrorBody
import com.halunhaku.tingyu.domain.model.ServerHealth
import com.halunhaku.tingyu.domain.model.ServerInfo
import com.halunhaku.tingyu.domain.model.ServerJob
import com.halunhaku.tingyu.domain.model.ServerJobEnvelope
import com.halunhaku.tingyu.domain.model.ServerLyrics
import com.halunhaku.tingyu.domain.model.ServerPlayedResponse
import com.halunhaku.tingyu.domain.model.ServerTrack
import com.halunhaku.tingyu.domain.model.ServerTrackPage
import com.halunhaku.tingyu.domain.model.StreamSpec
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * HTTP client for a remote Tingyu Server (the headless router/Tailscale
 * deployment). Follows docs/server-api.md v1:
 *
 *  - base URL normalized without a trailing slash;
 *  - `Authorization: Bearer <token>` on every endpoint except `/health`;
 *  - track ids are percent-encoded as a single path segment (`/` -> `%2F`);
 *  - unified `{"error":{"code","message"}}` bodies become classified
 *    [SourceOperationException]s.
 *
 * Media streams are fetched by ExoPlayer directly with the Bearer header;
 * covers can be requested by Coil with `?token=` since both endpoints accept
 * the query parameter form.
 */
class TingyuServerClient(
    private val http: OkHttpClient,
    baseUrl: String = "",
    token: String = "",
) {
    private val normalizedBaseUrl: String =
        if (baseUrl.isBlank()) "" else normalizeBaseUrl(baseUrl)
    private val bearerToken: String = token.trim()

    /** Returns a client bound to another server/token, reusing the OkHttp pool. */
    fun configured(baseUrl: String, token: String): TingyuServerClient =
        TingyuServerClient(http, baseUrl, token)

    // ---- System -----------------------------------------------------------

    /** `GET /api/v1/health` — the only endpoint that needs no token. */
    suspend fun checkHealth(): Result<ServerHealth> = sourceResult {
        val response = execute(Request.Builder().url(url("/api/v1/health")).get().build())
        if (response.code !in 200..299) throw apiFailure(response.code, response.body)
        decode<ServerHealth>(response.body)
    }

    /** `GET /api/v1/info` — validates the token and returns version/counts. */
    suspend fun getInfo(): Result<ServerInfo> = sourceResult {
        val response = authenticatedGet("/api/v1/info")
        decode<ServerInfo>(response.body)
    }

    // ---- Tracks -----------------------------------------------------------

    /** One page of `GET /api/v1/tracks`. */
    suspend fun listTracks(
        limit: Int = 50,
        offset: Int = 0,
        sourceId: String? = null,
        favorite: Boolean? = null,
        query: String? = null,
        album: String? = null,
        artist: String? = null,
        sort: String? = null,
        order: String? = null,
    ): Result<ServerTrackPage> = sourceResult {
        val params = mutableListOf<Pair<String, String>>()
        params.add("limit" to limit.toString())
        params.add("offset" to offset.toString())
        sourceId?.takeIf { it.isNotBlank() }?.let { params.add("source_id" to it) }
        favorite?.let { params.add("favorite" to it.toString()) }
        query?.takeIf { it.isNotBlank() }?.let { params.add("q" to it) }
        album?.takeIf { it.isNotBlank() }?.let { params.add("album" to it) }
        artist?.takeIf { it.isNotBlank() }?.let { params.add("artist" to it) }
        sort?.takeIf { it.isNotBlank() }?.let { params.add("sort" to it) }
        order?.takeIf { it.isNotBlank() }?.let { params.add("order" to it) }
        val response = authenticatedGet("/api/v1/tracks", params)
        decode<ServerTrackPage>(response.body)
    }

    /**
     * Pages through the whole remote library with `limit`/`offset`. A short or
     * empty page before `total` is reported as a parse failure so a caller
     * never mistakes a truncated listing for an authoritative snapshot.
     */
    suspend fun listAllTracks(
        pageSize: Int = DEFAULT_PAGE_SIZE,
        onProgress: (fetched: Int, total: Int) -> Unit = { _, _ -> },
    ): Result<List<ServerTrack>> = sourceResult {
        val limit = pageSize.coerceIn(1, MAX_PAGE_SIZE)
        val tracks = mutableListOf<ServerTrack>()
        var offset = 0
        var total = 0
        while (true) {
            val page = listTracks(limit = limit, offset = offset).getOrThrow()
            if (offset == 0) total = page.total
            tracks.addAll(page.items)
            offset += page.items.size
            onProgress(tracks.size, maxOf(total, tracks.size))
            if (page.items.isEmpty() || offset >= total) break
        }
        if (offset < total) {
            throw SourceOperationException(
                SourceErrorKind.PARSE,
                "服务端返回的曲库分页不完整（已获取 $offset / $total）",
            )
        }
        tracks
    }

    /** `GET /api/v1/tracks/{id}` — full track row including lyrics. */
    suspend fun getTrack(trackId: String): Result<ServerTrack> = sourceResult {
        val response = authenticatedGet("/api/v1/tracks/${encodePathSegment(trackId)}")
        decode<ServerTrack>(response.body)
    }

    /** `GET /api/v1/tracks/{id}/lyrics`. */
    suspend fun getTrackLyrics(trackId: String): Result<ServerLyrics> = sourceResult {
        val response = authenticatedGet("/api/v1/tracks/${encodePathSegment(trackId)}/lyrics")
        decode<ServerLyrics>(response.body)
    }

    /** `POST /api/v1/tracks/{id}/played` — body omits duration when unknown. */
    suspend fun reportPlayed(trackId: String, durationMs: Long = 0L): Result<ServerPlayedResponse> = sourceResult {
        val body = if (durationMs > 0L) "{\"duration_ms\":$durationMs}" else "{}"
        val response = authenticatedPost(
            "/api/v1/tracks/${encodePathSegment(trackId)}/played",
            body,
        )
        decode<ServerPlayedResponse>(response.body)
    }

    // ---- Jobs -------------------------------------------------------------

    /**
     * `POST /api/v1/scan` (or `POST /api/v1/sources/{id}/scan` when [sourceId]
     * is given) — starts an asynchronous server-side scan job.
     */
    suspend fun triggerScan(sourceId: String? = null): Result<ServerJob> = sourceResult {
        val path = if (sourceId.isNullOrBlank()) {
            "/api/v1/scan"
        } else {
            "/api/v1/sources/${encodePathSegment(sourceId)}/scan"
        }
        val response = authenticatedPost(path, "{}")
        decode<ServerJobEnvelope>(response.body).job
    }

    /** `GET /api/v1/jobs/{id}`. */
    suspend fun getJob(jobId: String): Result<ServerJob> = sourceResult {
        val response = authenticatedGet("/api/v1/jobs/${encodePathSegment(jobId)}")
        decode<ServerJob>(response.body)
    }

    // ---- Media URLs / stream specs ---------------------------------------

    /** Direct audio stream URL; the Bearer header is still required. */
    fun streamUrl(remoteTrackId: String): String {
        requireToken()
        return url("/api/v1/tracks/${encodePathSegment(remoteTrackId)}/stream")
    }

    /**
     * Playable spec for Media3/ExoPlayer: the `/stream` URL plus its
     * `Authorization: Bearer` header. ExoPlayer's OkHttp data source sends
     * Range headers natively, which the server supports (206/416).
     */
    fun buildStreamSpec(remoteTrackId: String, sourceId: String): StreamSpec {
        val id = remoteTrackId.trim()
        if (id.isEmpty()) {
            throw SourceOperationException(SourceErrorKind.OTHER, "曲目缺少远程 ID")
        }
        return StreamSpec(
            uri = streamUrl(id),
            headers = mapOf("Authorization" to authorizationHeader()),
            sourceId = sourceId,
        )
    }

    /**
     * Cover URL for Coil/the system image loader: `/cover?token=<token>`.
     * The server accepts the URL-encoded query token for this endpoint.
     */
    fun coverUrl(remoteTrackId: String): String {
        requireToken()
        val id = remoteTrackId.trim()
        if (id.isEmpty()) {
            throw SourceOperationException(SourceErrorKind.OTHER, "曲目缺少远程 ID")
        }
        return url(
            "/api/v1/tracks/${encodePathSegment(id)}/cover",
            listOf("token" to bearerToken),
        )
    }

    // ---- Internals --------------------------------------------------------

    private data class HttpResponse(val code: Int, val body: String)

    @Serializable
    private data class ApiErrorEnvelope(val error: ServerErrorBody? = null)

    private suspend fun authenticatedGet(
        path: String,
        query: List<Pair<String, String>> = emptyList(),
    ): HttpResponse {
        val response = execute(
            Request.Builder()
                .url(url(path, query))
                .header("Authorization", authorizationHeader())
                .header("Accept", "application/json")
                .get()
                .build(),
        )
        if (response.code !in 200..299) throw apiFailure(response.code, response.body)
        return response
    }

    private suspend fun authenticatedPost(path: String, jsonBody: String): HttpResponse {
        val response = execute(
            Request.Builder()
                .url(url(path))
                .header("Authorization", authorizationHeader())
                .header("Accept", "application/json")
                .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
                .build(),
        )
        if (response.code !in 200..299) throw apiFailure(response.code, response.body)
        return response
    }

    private suspend fun execute(request: Request): HttpResponse = withContext(Dispatchers.IO) {
        try {
            http.newCall(request).execute().use { response ->
                HttpResponse(response.code, response.body?.string().orEmpty())
            }
        } catch (e: IOException) {
            throw SourceOperationException(
                SourceErrorKind.NETWORK,
                "无法连接听屿服务端：${e.message ?: "请求失败"}",
                e,
            )
        }
    }

    private fun requireBase(): String {
        if (normalizedBaseUrl.isEmpty()) {
            throw SourceOperationException(
                SourceErrorKind.OTHER,
                SourceErrorMessages.TINGYU_SERVER_BLANK_URL,
            )
        }
        return normalizedBaseUrl
    }

    private fun requireToken(): String {
        if (bearerToken.isEmpty()) {
            throw SourceOperationException(
                SourceErrorKind.AUTH,
                SourceErrorMessages.TINGYU_SERVER_UNAUTHORIZED,
            )
        }
        return bearerToken
    }

    private fun authorizationHeader(): String = "Bearer ${requireToken()}"

    private fun url(path: String, query: List<Pair<String, String>> = emptyList()): String {
        val base = requireBase()
        if (query.isEmpty()) return base + path
        val queryString = query.joinToString("&") { (key, value) ->
            "${encodeQueryValue(key)}=${encodeQueryValue(value)}"
        }
        return "$base$path?$queryString"
    }

    private inline fun <reified T> decode(body: String): T {
        if (body.isBlank()) {
            throw SourceOperationException(SourceErrorKind.PARSE, "服务端返回了空响应")
        }
        return try {
            API_JSON.decodeFromString<T>(body)
        } catch (e: Exception) {
            throw SourceOperationException(SourceErrorKind.PARSE, "服务端返回了无法解析的数据", e)
        }
    }

    private fun apiFailure(code: Int, body: String): SourceOperationException {
        val error = runCatching {
            API_JSON.decodeFromString<ApiErrorEnvelope>(body).error
        }.getOrNull()
        val serverMessage = error?.message?.trim().orEmpty()
        val message = serverMessage.ifBlank { defaultHttpMessage(code) }
        val kind = when (error?.code) {
            "unauthorized" -> SourceErrorKind.AUTH
            "not_found",
            "track_not_found",
            "playlist_not_found",
            "source_not_found",
            "cover_not_found",
            "job_not_found",
            "session_not_found",
            "track_file_missing",
            "playlist_track_not_found",
            -> SourceErrorKind.NOT_FOUND
            "source_rate_limited" -> SourceErrorKind.RATE_LIMITED
            else -> when (code) {
                401, 403 -> SourceErrorKind.AUTH
                404 -> SourceErrorKind.NOT_FOUND
                429 -> SourceErrorKind.RATE_LIMITED
                else -> SourceErrorKind.OTHER
            }
        }
        return SourceOperationException(kind, message)
    }

    private fun defaultHttpMessage(code: Int): String = when (code) {
        401, 403 -> SourceErrorMessages.TINGYU_SERVER_UNAUTHORIZED
        404 -> "服务端找不到请求的资源（HTTP 404）"
        409 -> "服务端正在处理同类任务（HTTP 409）"
        429 -> "服务端请求过于频繁（HTTP 429），请稍候再试"
        else -> "听屿服务端返回错误（HTTP $code）"
    }

    companion object {
        const val DEFAULT_PAGE_SIZE = 200
        const val MAX_PAGE_SIZE = 500
        const val MIN_PAGE_SIZE = 1

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        val API_JSON: Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
        }

        /**
         * Trims whitespace and any trailing slash. Accepts only http(s) URLs
         * with a host; query and fragment are dropped because the API base is
         * always `BASE/api/v1` (docs/server-api.md §1.1).
         */
        fun normalizeBaseUrl(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) {
                throw SourceOperationException(
                    SourceErrorKind.OTHER,
                    SourceErrorMessages.TINGYU_SERVER_BLANK_URL,
                )
            }
            val parsed = trimmed.toHttpUrlOrNull()
            if (parsed == null || (parsed.scheme != "http" && parsed.scheme != "https") || parsed.host.isBlank()) {
                throw SourceOperationException(
                    SourceErrorKind.OTHER,
                    SourceErrorMessages.TINGYU_SERVER_INVALID_URL,
                )
            }
            val builder = parsed.newBuilder()
            if (parsed.query != null) builder.query(null)
            if (parsed.fragment != null) builder.fragment(null)
            return builder.build().toString().trimEnd('/')
        }

        /** RFC 3986 unreserved-only percent encoding, used for path segments. */
        fun encodePathSegment(value: String): String = percentEncode(value)

        /** Query values use the same unreserved-only encoding (space -> %20). */
        fun encodeQueryValue(value: String): String = percentEncode(value)

        private fun percentEncode(value: String): String {
            val bytes = value.toByteArray(Charsets.UTF_8)
            val out = StringBuilder(bytes.size * 3)
            for (byte in bytes) {
                val c = byte.toInt() and 0xFF
                if (isUnreserved(c)) {
                    out.append(c.toChar())
                } else {
                    out.append('%')
                    out.append(HEX[(c shr 4) and 0x0F])
                    out.append(HEX[c and 0x0F])
                }
            }
            return out.toString()
        }

        private fun isUnreserved(c: Int): Boolean =
            (c in 'A'.code..'Z'.code) ||
                (c in 'a'.code..'z'.code) ||
                (c in '0'.code..'9'.code) ||
                c == '-'.code || c == '.'.code || c == '_'.code || c == '~'.code

        private const val HEX = "0123456789ABCDEF"
    }
}
