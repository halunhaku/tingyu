package com.halunhaku.tingyu.sources

import com.halunhaku.tingyu.domain.model.ServerAiEnrichResponse
import com.halunhaku.tingyu.domain.model.ServerAiSettings
import com.halunhaku.tingyu.domain.model.ServerDeletePlaylistResponse
import com.halunhaku.tingyu.domain.model.ServerDeleteSourceResponse
import com.halunhaku.tingyu.domain.model.ServerEnrichResponse
import com.halunhaku.tingyu.domain.model.ServerErrorBody
import com.halunhaku.tingyu.domain.model.ServerFavoriteResponse
import com.halunhaku.tingyu.domain.model.ServerHealth
import com.halunhaku.tingyu.domain.model.ServerInfo
import com.halunhaku.tingyu.domain.model.ServerJob
import com.halunhaku.tingyu.domain.model.ServerJobEnvelope
import com.halunhaku.tingyu.domain.model.ServerJobList
import com.halunhaku.tingyu.domain.model.ServerLyrics
import com.halunhaku.tingyu.domain.model.ServerLyricsMatchResponse
import com.halunhaku.tingyu.domain.model.ServerLyricsSaveResponse
import com.halunhaku.tingyu.domain.model.ServerLyricsSearchResponse
import com.halunhaku.tingyu.domain.model.ServerPlayedResponse
import com.halunhaku.tingyu.domain.model.ServerPlaylist
import com.halunhaku.tingyu.domain.model.ServerPlaylistDetail
import com.halunhaku.tingyu.domain.model.ServerPlaylistList
import com.halunhaku.tingyu.domain.model.ServerPlaylistTrackRemovedResponse
import com.halunhaku.tingyu.domain.model.ServerPlaylistTracksResponse
import com.halunhaku.tingyu.domain.model.ServerQuarkCookieResponse
import com.halunhaku.tingyu.domain.model.ServerQuarkFolder
import com.halunhaku.tingyu.domain.model.ServerQuarkFoldersResponse
import com.halunhaku.tingyu.domain.model.ServerQuarkQrPollResponse
import com.halunhaku.tingyu.domain.model.ServerQuarkQrStartResponse
import com.halunhaku.tingyu.domain.model.ServerSource
import com.halunhaku.tingyu.domain.model.ServerSourceList
import com.halunhaku.tingyu.domain.model.ServerTrack
import com.halunhaku.tingyu.domain.model.ServerTrackPage
import com.halunhaku.tingyu.domain.model.StreamSpec
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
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
    private val longHttp: OkHttpClient = http,
) {
    private val normalizedBaseUrl: String =
        if (baseUrl.isBlank()) "" else normalizeBaseUrl(baseUrl)
    private val bearerToken: String = token.trim()

    /** Returns a client bound to another server/token, reusing the OkHttp pool. */
    fun configured(baseUrl: String, token: String): TingyuServerClient =
        TingyuServerClient(http, baseUrl, token, longHttp)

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

    /** `GET /api/v1/jobs` with optional status/type filters. */
    suspend fun listJobs(
        status: String? = null,
        type: String? = null,
        limit: Int? = null,
        offset: Int? = null,
    ): Result<List<ServerJob>> = sourceResult {
        val params = mutableListOf<Pair<String, String>>()
        status?.takeIf { it.isNotBlank() }?.let { params.add("status" to it) }
        type?.takeIf { it.isNotBlank() }?.let { params.add("type" to it) }
        limit?.let { params.add("limit" to it.toString()) }
        offset?.let { params.add("offset" to it.toString()) }
        val response = authenticatedGet("/api/v1/jobs", params)
        decode<ServerJobList>(response.body).items
    }

    /** `POST /api/v1/jobs/{id}/cancel` — returns the job's current state. */
    suspend fun cancelJob(jobId: String): Result<ServerJob> = sourceResult {
        val response = authenticatedPost("/api/v1/jobs/${encodePathSegment(jobId)}/cancel", "{}")
        decode<ServerJobEnvelope>(response.body).job
    }

    // ---- Sources ----------------------------------------------------------

    /** `GET /api/v1/sources`. */
    suspend fun listSources(): Result<List<ServerSource>> = sourceResult {
        val response = authenticatedGet("/api/v1/sources")
        decode<ServerSourceList>(response.body).items
    }

    /** `POST /api/v1/sources/local` — path must be an absolute directory on the server. */
    suspend fun addLocalSource(path: String, name: String = ""): Result<ServerSource> = sourceResult {
        val body = buildJsonObject {
            put("path", path.trim())
            if (name.isNotBlank()) put("name", name.trim())
        }.toString()
        val response = authenticatedPost("/api/v1/sources/local", body)
        decode<ServerSource>(response.body)
    }

    /** `POST /api/v1/sources/webdav` — credentials are verified and stored server-side. */
    suspend fun addWebDavSource(
        url: String,
        username: String,
        password: String,
        rootPath: String = "",
        name: String = "",
    ): Result<ServerSource> = sourceResult {
        val body = buildJsonObject {
            put("url", url.trim())
            put("username", username.trim())
            put("password", password)
            put("root_path", rootPath.trim())
            if (name.isNotBlank()) put("name", name.trim())
        }.toString()
        val response = authenticatedPost("/api/v1/sources/webdav", body)
        decode<ServerSource>(response.body)
    }

    /** `DELETE /api/v1/sources/{id}`. */
    suspend fun deleteSource(id: String): Result<ServerDeleteSourceResponse> = sourceResult {
        val response = authenticatedDelete("/api/v1/sources/${encodePathSegment(id)}")
        decode<ServerDeleteSourceResponse>(response.body)
    }

    /** `POST /api/v1/sources/{id}/scan` — alias matching the contract wording. */
    suspend fun triggerSourceScan(id: String): Result<ServerJob> = triggerScan(id)

    // ---- Quark remote login / folders -------------------------------------

    /**
     * `POST /api/v1/sources/quark/cookie` — push a cookie obtained on this
     * phone (Quark app login, in-app WebView or pasted cookie) to the server.
     * Omit [sourceId] to create a new server-side Quark source; pass it to
     * re-login an existing one.
     */
    suspend fun pushQuarkCookie(
        cookie: String,
        sourceId: String? = null,
    ): Result<ServerQuarkCookieResponse> = sourceResult {
        val body = buildJsonObject {
            put("cookie", cookie.trim())
            sourceId?.takeIf { it.isNotBlank() }?.let { put("source_id", it) }
        }.toString()
        val response = authenticatedPost("/api/v1/sources/quark/cookie", body)
        decode<ServerQuarkCookieResponse>(response.body)
    }

    /** `POST /api/v1/sources/quark/qr/start`. */
    suspend fun startQuarkQr(sourceId: String? = null): Result<ServerQuarkQrStartResponse> = sourceResult {
        val body = buildJsonObject {
            sourceId?.takeIf { it.isNotBlank() }?.let { put("source_id", it) }
        }.toString()
        val response = authenticatedPost("/api/v1/sources/quark/qr/start", body)
        decode<ServerQuarkQrStartResponse>(response.body)
    }

    /** `GET /api/v1/sources/quark/qr/{sessionId}`. */
    suspend fun pollQuarkQr(sessionId: String): Result<ServerQuarkQrPollResponse> = sourceResult {
        val response = authenticatedGet("/api/v1/sources/quark/qr/${encodePathSegment(sessionId)}")
        decode<ServerQuarkQrPollResponse>(response.body)
    }

    /** `GET /api/v1/sources/{id}/quark/folders?parent_fid=...`. */
    suspend fun listQuarkFolders(
        sourceId: String,
        parentFid: String = "0",
    ): Result<List<ServerQuarkFolder>> = sourceResult {
        val response = authenticatedGet(
            "/api/v1/sources/${encodePathSegment(sourceId)}/quark/folders",
            listOf("parent_fid" to parentFid.trim().ifEmpty { "0" }),
        )
        decode<ServerQuarkFoldersResponse>(response.body).folders
    }

    /** `PUT /api/v1/sources/{id}/quark/folders` — choose the music folder. */
    suspend fun saveQuarkFolder(
        sourceId: String,
        folderFid: String,
        folderPath: String = "",
        name: String = "",
    ): Result<ServerSource> = sourceResult {
        val body = buildJsonObject {
            put("folder_fid", folderFid.trim())
            if (folderPath.isNotBlank()) put("folder_path", folderPath.trim())
            if (name.isNotBlank()) put("name", name.trim())
        }.toString()
        val response = authenticatedPut(
            "/api/v1/sources/${encodePathSegment(sourceId)}/quark/folders",
            body,
        )
        decode<ServerSource>(response.body)
    }

    // ---- Favorites --------------------------------------------------------

    /** `POST` / `DELETE /api/v1/favorites/{id}`. */
    suspend fun setFavorite(trackId: String, favorite: Boolean): Result<ServerFavoriteResponse> = sourceResult {
        val path = "/api/v1/favorites/${encodePathSegment(trackId)}"
        val response = if (favorite) authenticatedPost(path, "{}") else authenticatedDelete(path)
        decode<ServerFavoriteResponse>(response.body)
    }

    // ---- Playlists --------------------------------------------------------

    /** `GET /api/v1/playlists`. */
    suspend fun listPlaylists(): Result<List<ServerPlaylist>> = sourceResult {
        val response = authenticatedGet("/api/v1/playlists")
        decode<ServerPlaylistList>(response.body).items
    }

    /** `GET /api/v1/playlists/{id}` — includes the ordered tracks. */
    suspend fun getPlaylist(id: String): Result<ServerPlaylistDetail> = sourceResult {
        val response = authenticatedGet("/api/v1/playlists/${encodePathSegment(id)}")
        decode<ServerPlaylistDetail>(response.body)
    }

    /** `POST /api/v1/playlists`. */
    suspend fun createPlaylist(name: String): Result<ServerPlaylist> = sourceResult {
        val body = buildJsonObject { put("name", name.trim()) }.toString()
        val response = authenticatedPost("/api/v1/playlists", body)
        decode<ServerPlaylist>(response.body)
    }

    /** `PATCH /api/v1/playlists/{id}`. */
    suspend fun renamePlaylist(id: String, name: String): Result<ServerPlaylist> = sourceResult {
        val body = buildJsonObject { put("name", name.trim()) }.toString()
        val response = authenticatedPatch("/api/v1/playlists/${encodePathSegment(id)}", body)
        decode<ServerPlaylist>(response.body)
    }

    /** `DELETE /api/v1/playlists/{id}`. */
    suspend fun deletePlaylist(id: String): Result<ServerDeletePlaylistResponse> = sourceResult {
        val response = authenticatedDelete("/api/v1/playlists/${encodePathSegment(id)}")
        decode<ServerDeletePlaylistResponse>(response.body)
    }

    /** `POST /api/v1/playlists/{id}/tracks`. */
    suspend fun addTracksToPlaylist(
        id: String,
        trackIds: List<String>,
    ): Result<ServerPlaylistTracksResponse> = sourceResult {
        val body = buildJsonObject {
            putJsonArray("track_ids") {
                for (trackId in trackIds) add(trackId)
            }
        }.toString()
        val response = authenticatedPost("/api/v1/playlists/${encodePathSegment(id)}/tracks", body)
        decode<ServerPlaylistTracksResponse>(response.body)
    }

    /** `DELETE /api/v1/playlists/{id}/tracks/{trackId}` (optional `position`). */
    suspend fun removeTrackFromPlaylist(
        id: String,
        trackId: String,
        position: Int? = null,
    ): Result<ServerPlaylistTrackRemovedResponse> = sourceResult {
        val query = position?.let { listOf("position" to it.toString()) } ?: emptyList()
        val response = authenticatedDelete(
            "/api/v1/playlists/${encodePathSegment(id)}/tracks/${encodePathSegment(trackId)}",
            query,
        )
        decode<ServerPlaylistTrackRemovedResponse>(response.body)
    }

    /** `PUT /api/v1/playlists/{id}/order`. */
    suspend fun reorderPlaylist(
        id: String,
        trackIds: List<String>,
    ): Result<ServerPlaylist> = sourceResult {
        val body = buildJsonObject {
            putJsonArray("track_ids") {
                for (trackId in trackIds) add(trackId)
            }
        }.toString()
        val response = authenticatedPut("/api/v1/playlists/${encodePathSegment(id)}/order", body)
        decode<ServerPlaylist>(response.body)
    }

    // ---- Lyrics write-back / match ----------------------------------------

    /** `PUT /api/v1/tracks/{id}/lyrics` (optional optimistic `previous_lyrics`). */
    suspend fun saveTrackLyrics(
        trackId: String,
        lyrics: String,
        previousLyrics: String? = null,
    ): Result<ServerLyricsSaveResponse> = sourceResult {
        val body = buildJsonObject {
            put("lyrics", lyrics)
            previousLyrics?.let { put("previous_lyrics", it) }
        }.toString()
        val response = authenticatedPut("/api/v1/tracks/${encodePathSegment(trackId)}/lyrics", body)
        decode<ServerLyricsSaveResponse>(response.body)
    }

    /** `POST /api/v1/tracks/{id}/lyrics/match` — server-side multi-source match. */
    suspend fun matchTrackLyrics(trackId: String): Result<ServerLyricsMatchResponse> = sourceResult {
        val response = authenticatedPost(
            "/api/v1/tracks/${encodePathSegment(trackId)}/lyrics/match",
            "{}",
            client = longHttp,
        )
        decode<ServerLyricsMatchResponse>(response.body)
    }

    // ---- AI settings / enrichment -----------------------------------------

    /** `GET /api/v1/settings/ai` (API key is never returned, only `has_api_key`). */
    suspend fun getAiSettings(): Result<ServerAiSettings> = sourceResult {
        val response = authenticatedGet("/api/v1/settings/ai")
        decode<ServerAiSettings>(response.body)
    }

    /**
     * `PUT /api/v1/settings/ai`.
     *
     * [apiKey] `null` omits the field (keep the server's saved key); any
     * non-null value is sent verbatim, so `""` clears the saved key.
     */
    suspend fun updateAiSettings(
        enabled: Boolean,
        preset: String,
        baseUrl: String,
        model: String,
        apiKey: String? = null,
    ): Result<ServerAiSettings> = sourceResult {
        val body = buildJsonObject {
            put("enabled", enabled)
            put("preset", preset.trim())
            put("base_url", baseUrl.trim())
            put("model", model.trim())
            if (apiKey != null) put("api_key", apiKey)
        }.toString()
        val response = authenticatedPut("/api/v1/settings/ai", body)
        decode<ServerAiSettings>(response.body)
    }

    /** `POST /api/v1/tracks/{id}/enrich/ai` (synchronous; uses the long-timeout client). */
    suspend fun enrichTrackAi(trackId: String, apply: Boolean = true): Result<ServerAiEnrichResponse> = sourceResult {
        val body = buildJsonObject { put("apply", apply) }.toString()
        val response = authenticatedPost(
            "/api/v1/tracks/${encodePathSegment(trackId)}/enrich/ai",
            body,
            client = longHttp,
        )
        decode<ServerAiEnrichResponse>(response.body)
    }

    /**
     * `POST /api/v1/tracks/{id}/enrich` — synchronous no-AI multi-source
     * metadata/cover/lyrics match, writing the updated track server-side.
     */
    suspend fun enrichTrack(
        trackId: String,
        title: String? = null,
        artist: String? = null,
        album: String? = null,
    ): Result<ServerEnrichResponse> = sourceResult {
        val body = buildJsonObject {
            title?.let { put("title", it.trim()) }
            artist?.let { put("artist", it.trim()) }
            album?.let { put("album", it.trim()) }
        }.toString()
        val response = authenticatedPost(
            "/api/v1/tracks/${encodePathSegment(trackId)}/enrich",
            body,
            client = longHttp,
        )
        decode<ServerEnrichResponse>(response.body)
    }

    /**
     * `POST /api/v1/enrich/batch` — starts the async no-AI multi-source
     * batch enrichment job (optionally limited to one remote source).
     */
    suspend fun startEnrichBatch(
        limit: Int = 0,
        sourceId: String? = null,
    ): Result<ServerJob> = sourceResult {
        val body = buildJsonObject {
            put("limit", limit.coerceAtLeast(0))
            sourceId?.takeIf { it.isNotBlank() }?.let { put("source_id", it.trim()) }
        }.toString()
        val response = authenticatedPost("/api/v1/enrich/batch", body, client = longHttp)
        decode<ServerJobEnvelope>(response.body).job
    }

    /** `POST /api/v1/enrich/ai/batch` — starts an async AI enrichment job. */
    suspend fun startBatchAiEnrich(
        tagsOnly: Boolean = false,
        limit: Int = 0,
    ): Result<ServerJob> = sourceResult {
        val body = buildJsonObject {
            put("tags_only", tagsOnly)
            put("limit", limit.coerceAtLeast(0))
        }.toString()
        val response = authenticatedPost("/api/v1/enrich/ai/batch", body, client = longHttp)
        decode<ServerJobEnvelope>(response.body).job
    }

    /**
     * `PATCH /api/v1/tracks/{id}` — manual metadata edit that may overwrite
     * existing non-empty fields; only non-null arguments are sent.
     */
    suspend fun patchTrack(
        trackId: String,
        title: String? = null,
        artist: String? = null,
        album: String? = null,
        coverArtUrl: String? = null,
    ): Result<ServerTrack> = sourceResult {
        val body = buildJsonObject {
            title?.let { put("title", it.trim()) }
            artist?.let { put("artist", it.trim()) }
            album?.let { put("album", it.trim()) }
            coverArtUrl?.let { put("cover_art_url", it.trim()) }
        }.toString()
        val response = authenticatedPatch("/api/v1/tracks/${encodePathSegment(trackId)}", body)
        decode<ServerTrack>(response.body)
    }

    /**
     * `GET /api/v1/lyrics/search` — multi-source lyric candidates from the
     * server (long-timeout client because upstream previews can be slow).
     */
    suspend fun searchLyrics(
        title: String,
        artist: String = "",
        album: String = "",
        durationMs: Long = 0L,
        includeText: Boolean = false,
    ): Result<ServerLyricsSearchResponse> = sourceResult {
        val query = mutableListOf<Pair<String, String>>()
        query.add("title" to title.trim())
        artist.takeIf { it.isNotBlank() }?.let { query.add("artist" to it.trim()) }
        album.takeIf { it.isNotBlank() }?.let { query.add("album" to it.trim()) }
        if (durationMs > 0L) query.add("duration_ms" to durationMs.toString())
        if (includeText) query.add("include_text" to "true")
        val response = authenticatedGet("/api/v1/lyrics/search", query, client = longHttp)
        decode<ServerLyricsSearchResponse>(response.body)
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
     * Versioned cover URL for Coil/the system image loader:
     * `/api/v1/tracks/{id}/cover?v=<version>`.
     *
     * The token is intentionally NOT embedded in the URL: it stays out of
     * Room/backups and is attached as an `Authorization: Bearer` header by the
     * shared Coil OkHttp interceptor.
     */
    fun coverUrl(remoteTrackId: String, version: String? = null): String {
        val id = remoteTrackId.trim()
        if (id.isEmpty()) {
            throw SourceOperationException(SourceErrorKind.OTHER, "曲目缺少远程 ID")
        }
        val query = version?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { listOf("v" to it) }
            ?: emptyList()
        return url("/api/v1/tracks/${encodePathSegment(id)}/cover", query)
    }

    // ---- Internals --------------------------------------------------------

    private data class HttpResponse(val code: Int, val body: String)

    @Serializable
    private data class ApiErrorEnvelope(val error: ServerErrorBody? = null)

    private suspend fun authenticatedGet(
        path: String,
        query: List<Pair<String, String>> = emptyList(),
        client: OkHttpClient = http,
    ): HttpResponse {
        val response = execute(
            Request.Builder()
                .url(url(path, query))
                .header("Authorization", authorizationHeader())
                .header("Accept", "application/json")
                .get()
                .build(),
            client,
        )
        if (response.code !in 200..299) throw apiFailure(response.code, response.body)
        return response
    }

    private suspend fun authenticatedPost(
        path: String,
        jsonBody: String,
        client: OkHttpClient = http,
    ): HttpResponse =
        authenticatedSend("POST", path, jsonBody = jsonBody, client = client)

    private suspend fun authenticatedPut(path: String, jsonBody: String): HttpResponse =
        authenticatedSend("PUT", path, jsonBody = jsonBody)

    private suspend fun authenticatedPatch(path: String, jsonBody: String): HttpResponse =
        authenticatedSend("PATCH", path, jsonBody = jsonBody)

    private suspend fun authenticatedDelete(
        path: String,
        query: List<Pair<String, String>> = emptyList(),
    ): HttpResponse = authenticatedSend("DELETE", path, query = query)

    private suspend fun authenticatedSend(
        method: String,
        path: String,
        query: List<Pair<String, String>> = emptyList(),
        jsonBody: String? = null,
        client: OkHttpClient = http,
    ): HttpResponse {
        val builder = Request.Builder()
            .url(url(path, query))
            .header("Authorization", authorizationHeader())
            .header("Accept", "application/json")
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete()
            "POST" -> builder.post((jsonBody ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
            "PUT" -> builder.put((jsonBody ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
            "PATCH" -> builder.patch((jsonBody ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
            else -> throw IllegalArgumentException("unsupported method: $method")
        }
        val response = execute(builder.build(), client)
        if (response.code !in 200..299) throw apiFailure(response.code, response.body)
        return response
    }

    private suspend fun execute(request: Request, client: OkHttpClient = http): HttpResponse =
        withContext(Dispatchers.IO) {
            // Defence in depth: even if a caller built a URL manually, never
            // send cleartext HTTP to a public host.
            ensureAllowedRequestUrl(request.url)
            try {
                client.newCall(request).execute().use { response ->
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

    private fun ensureAllowedRequestUrl(url: okhttp3.HttpUrl) {
        if (url.scheme == "http" && !isAllowedCleartextHost(url.host)) {
            throw SourceOperationException(
                SourceErrorKind.OTHER,
                SourceErrorMessages.TINGYU_SERVER_HTTPS_REQUIRED,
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
            "read_only", "forbidden" -> SourceErrorKind.READ_ONLY
            "source_auth_failed" -> SourceErrorKind.UPSTREAM_AUTH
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
                401 -> SourceErrorKind.AUTH
                403 -> SourceErrorKind.READ_ONLY
                404 -> SourceErrorKind.NOT_FOUND
                422 -> SourceErrorKind.UPSTREAM_AUTH
                429 -> SourceErrorKind.RATE_LIMITED
                else -> SourceErrorKind.OTHER
            }
        }
        return SourceOperationException(kind, message, code = error?.code?.takeIf { it.isNotBlank() })
    }

    private fun defaultHttpMessage(code: Int): String = when (code) {
        401 -> SourceErrorMessages.TINGYU_SERVER_UNAUTHORIZED
        403 -> SourceErrorMessages.TINGYU_SERVER_READ_ONLY
        404 -> "服务端找不到请求的资源（HTTP 404）"
        409 -> "服务端正在处理同类任务（HTTP 409）"
        422 -> SourceErrorMessages.TINGYU_SERVER_UPSTREAM_AUTH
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
         * whose base is the server root (no non-empty path, e.g. `/api/v1` is
         * rejected). Cleartext `http://` is allowed only for private LAN /
         * Tailscale / loopback hosts; public hosts must use `https://`.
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
            if (parsed.encodedPath.isNotEmpty() && parsed.encodedPath != "/") {
                throw SourceOperationException(
                    SourceErrorKind.OTHER,
                    SourceErrorMessages.TINGYU_SERVER_BASE_PATH_NOT_ALLOWED,
                )
            }
            if (parsed.scheme == "http" && !isAllowedCleartextHost(parsed.host)) {
                throw SourceOperationException(
                    SourceErrorKind.OTHER,
                    SourceErrorMessages.TINGYU_SERVER_HTTPS_REQUIRED,
                )
            }
            val builder = parsed.newBuilder()
            if (parsed.query != null) builder.query(null)
            if (parsed.fragment != null) builder.fragment(null)
            if (parsed.encodedPath != "/") builder.encodedPath("/")
            return builder.build().toString().trimEnd('/')
        }

        /**
         * Cleartext HTTP is only allowed on LAN / Tailscale / loopback:
         *  - RFC1918 IPv4: 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16
         *  - Tailscale CGNAT: 100.64.0.0/10
         *  - loopback: 127.0.0.0/8, localhost, ::1
         *  - LAN/Tailscale hostnames: single-label names (`istoreos`),
         *    `.local`, `.lan`, `.ts.net`.
         */
        fun isAllowedCleartextHost(rawHost: String): Boolean {
            val host = rawHost.trim().trimEnd('.').lowercase()
            if (host.isEmpty()) return false
            if (host == "localhost" || host == "::1" || host == "[::1]") return true
            parseIpv4(host)?.let { ip ->
                return isPrivateIpv4(ip[0], ip[1]) || isTailscaleIpv4(ip[0], ip[1]) ||
                    ip[0] == 127
            }
            if (host == "ts.net" || host.endsWith(".ts.net")) return true
            if (host.endsWith(".local") || host.endsWith(".lan")) return true
            // Single-label host names (no dot) are LAN/mDNS/router names.
            if (!host.contains('.') && !host.contains(':')) return true
            return false
        }

        private fun parseIpv4(host: String): IntArray? {
            val parts = host.split('.')
            if (parts.size != 4) return null
            val out = IntArray(4)
            for (i in parts.indices) {
                val part = parts[i]
                if (part.isEmpty() || part.length > 3 || part.any { !it.isDigit() }) return null
                val value = part.toIntOrNull() ?: return null
                if (value !in 0..255) return null
                out[i] = value
            }
            return out
        }

        private fun isPrivateIpv4(a: Int, b: Int): Boolean = when {
            a == 10 -> true
            a == 172 && b in 16..31 -> true
            a == 192 && b == 168 -> true
            else -> false
        }

        private fun isTailscaleIpv4(a: Int, b: Int): Boolean =
            a == 100 && b in 64..127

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
