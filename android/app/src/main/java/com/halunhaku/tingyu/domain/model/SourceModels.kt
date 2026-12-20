package com.halunhaku.tingyu.domain.model

import com.halunhaku.tingyu.data.db.MusicSourceEntity
import com.halunhaku.tingyu.data.db.TrackEntity
import kotlinx.coroutines.flow.StateFlow

/** The source families the Android client supports. */
enum class SourceKind(val wireValue: String) {
    LOCAL("local"),
    WEBDAV("webdav"),
    QUARK("quark"),
    TINGYU_SERVER("tingyu_server");

    companion object {
        fun fromWire(value: String): SourceKind? =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) }
    }
}

/** Live progress of one source sync, published by SourceCoordinator.syncProgress. */
data class SyncProgress(
    val sourceId: String,
    val running: Boolean,
    val scanned: Int = 0,
    val total: Int = 0,
    val message: String = "",
)

/** One folder entry returned by Quark's folder listing. */
data class QuarkFolderEntry(
    val fid: String,
    val name: String,
    val isDir: Boolean,
)

/** QR login session: the opaque token we poll with and the content to encode. */
data class QuarkQrSession(
    val token: String,
    val qrContent: String,
)

/** Result of one poll against a Quark QR login session. */
sealed interface QuarkQrPollResult {
    data object Waiting : QuarkQrPollResult
    data object Scanned : QuarkQrPollResult
    data class Confirmed(val cookie: String, val accountName: String?) : QuarkQrPollResult
    data object Expired : QuarkQrPollResult
    data class Error(val message: String) : QuarkQrPollResult
}

/**
 * Source management + stream resolution. Stage 4's source layer implements
 * this interface on top of SAF, WebDAV and the Quark client.
 */
interface SourceCoordinator : StreamResolver {
    val syncProgress: StateFlow<Map<String, SyncProgress>>

    suspend fun addLocalSource(name: String, treeUri: String): Result<MusicSourceEntity>

    suspend fun testWebDav(
        url: String,
        username: String,
        password: String,
        rootPath: String,
    ): Result<Unit>

    suspend fun addWebDavSource(
        name: String,
        url: String,
        username: String,
        password: String,
        rootPath: String,
    ): Result<MusicSourceEntity>

    suspend fun startQuarkQrLogin(): Result<QuarkQrSession>

    suspend fun pollQuarkQrLogin(token: String): QuarkQrPollResult

    /** Validates a scanned Cookie and returns the account display name. */
    suspend fun validateQuarkCookie(cookie: String): Result<String>

    suspend fun listQuarkFolders(
        cookie: String,
        parentFid: String = "0",
    ): Result<List<QuarkFolderEntry>>

    suspend fun addQuarkSource(
        name: String,
        cookie: String,
        accountName: String?,
        folderFid: String,
        folderPath: String,
    ): Result<MusicSourceEntity>

    /** Probes `GET /api/v1/info` on a remote Tingyu Server (verifies the token). */
    suspend fun testTingyuServer(baseUrl: String, token: String): Result<ServerInfo>

    /** Adds a `tingyu_server` source; the token is stored encrypted in CredentialStore. */
    suspend fun addTingyuServerSource(
        name: String,
        baseUrl: String,
        token: String,
    ): Result<MusicSourceEntity>

    /**
     * Edits an existing `tingyu_server` source in place: updates its base URL
     * and (when non-blank) its encrypted bearer token, without deleting the
     * source or losing its local library rows. A blank [token] keeps the
     * current token.
     */
    suspend fun updateTingyuServerSource(
        sourceId: String,
        baseUrl: String,
        token: String? = null,
    ): Result<MusicSourceEntity>

    /** `POST /tracks/{id}/enrich` then updates the local Room row. */
    suspend fun enrichRemoteTrack(
        track: TrackEntity,
        title: String? = null,
        artist: String? = null,
        album: String? = null,
    ): Result<TrackEntity>

    /** `POST /tracks/{id}/enrich/ai` then refreshes the local Room row. */
    suspend fun enrichRemoteTrackAi(track: TrackEntity): Result<TrackEntity>

    /**
     * `POST /tracks/{id}/enrich/ai` with `{"apply":false}`: returns the AI's
     * title/artist/album suggestion without writing the server library.
     */
    suspend fun previewRemoteAiSuggestion(track: TrackEntity): Result<ServerAiEnrichSuggestion>

    /** `PATCH /tracks/{id}` manual metadata edit, then updates the local row. */
    suspend fun updateRemoteTrack(
        track: TrackEntity,
        title: String? = null,
        artist: String? = null,
        album: String? = null,
        coverArtUrl: String? = null,
    ): Result<TrackEntity>

    /**
     * `GET /lyrics/search` multi-source lyric candidates from the server.
     * [title]/[artist]/[album]/[durationMs] default to the track's fields but
     * can be overridden with the user-edited search keywords.
     */
    suspend fun searchRemoteLyrics(
        track: TrackEntity,
        includeText: Boolean = false,
        title: String = track.title,
        artist: String = track.artist,
        album: String? = track.album,
        durationMs: Long = track.durationMs,
    ): Result<List<LyricsCandidate>>

    /**
     * Writes a manual track/lyrics match back to the authoritative store:
     * remote `tingyu_server` rows use PATCH + PUT lyrics and refresh Room from
     * the returned Track; local/WebDAV/Quark rows update Room directly.
     */
    suspend fun applyTrackMatch(
        track: TrackEntity,
        title: String? = null,
        artist: String? = null,
        album: String? = null,
        coverUrl: String? = null,
        lyrics: String? = null,
        applyLyrics: Boolean = false,
    ): Result<TrackEntity>

    /**
     * Pulls lyrics from the remote Tingyu Server for a track whose local
     * lyrics are empty. Non-remote tracks resolve to `null`.
     */
    suspend fun fetchRemoteLyrics(track: TrackEntity): Result<String?>

    /** Triggers `POST /api/v1/scan` on a `tingyu_server` source. */
    suspend fun triggerRemoteScan(sourceId: String): Result<ServerJob>

    /**
     * Asks the server to run multi-source lyric matching for a remote track
     * (`POST /api/v1/tracks/{id}/lyrics/match`) and stores any new lyrics
     * locally. Returns the resulting lyrics when changed/present.
     */
    suspend fun matchRemoteLyrics(track: TrackEntity): Result<String?>

    /** Runs one sync and returns the number of tracks stored. */
    suspend fun syncSource(sourceId: String): Result<Int>

    suspend fun deleteSource(sourceId: String)
}
