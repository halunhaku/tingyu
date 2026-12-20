package com.halunhaku.tingyu.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * Wire models for the remote Tingyu Server HTTP API (docs/server-api.md v1).
 * Field names follow the contract's snake_case JSON exactly; unknown fields are
 * ignored by the client's Json configuration.
 */

@Serializable
data class ServerHealth(
    val status: String = "",
)

@Serializable
data class ServerCounts(
    val tracks: Int = 0,
    val albums: Int = 0,
    val artists: Int = 0,
    val playlists: Int = 0,
    val sources: Int = 0,
)

@Serializable
data class ServerInfo(
    val version: String = "",
    val counts: ServerCounts = ServerCounts(),
    @SerialName("active_jobs")
    val activeJobs: Int = 0,
)

@Serializable
data class ServerTrack(
    val id: String,
    @SerialName("source_id")
    val sourceId: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    @SerialName("duration_ms")
    val durationMs: Long = 0,
    @SerialName("track_number")
    val trackNumber: Int = 0,
    @SerialName("disc_number")
    val discNumber: Int = 0,
    val year: Int = 0,
    val genre: String = "",
    val bitrate: Int = 0,
    @SerialName("sample_rate")
    val sampleRate: Int = 0,
    @SerialName("file_format")
    val fileFormat: String = "",
    @SerialName("file_path")
    val filePath: String = "",
    @SerialName("file_size")
    val fileSize: Long = 0,
    @SerialName("last_modified")
    val lastModified: String? = null,
    @SerialName("cover_art_path")
    val coverArtPath: String? = null,
    @SerialName("cover_art_url")
    val coverArtUrl: String? = null,
    val lyrics: String = "",
    @SerialName("is_favorite")
    val isFavorite: Boolean = false,
    @SerialName("date_added")
    val dateAdded: String = "",
    @SerialName("play_count")
    val playCount: Long = 0,
    @SerialName("last_played_at")
    val lastPlayedAt: String? = null,
)

@Serializable
data class ServerTrackPage(
    val items: List<ServerTrack> = emptyList(),
    val total: Int = 0,
    val limit: Int = 50,
    val offset: Int = 0,
)

@Serializable
data class ServerLyrics(
    @SerialName("track_id")
    val trackId: String = "",
    val lyrics: String = "",
)

@Serializable
data class ServerPlayedResponse(
    @SerialName("track_id")
    val trackId: String = "",
    @SerialName("play_count")
    val playCount: Long = 0,
    @SerialName("last_played_at")
    val lastPlayedAt: String? = null,
    @SerialName("duration_backfilled")
    val durationBackfilled: Boolean = false,
)

@Serializable
data class ServerJobProgress(
    val done: Int = 0,
    val total: Int = 0,
    val current: String = "",
)

@Serializable
data class ServerErrorBody(
    val code: String = "",
    val message: String = "",
)

@Serializable
data class ServerJob(
    val id: String = "",
    val type: String = "",
    val status: String = "",
    @SerialName("created_at")
    val createdAt: String? = null,
    @SerialName("started_at")
    val startedAt: String? = null,
    @SerialName("finished_at")
    val finishedAt: String? = null,
    val progress: ServerJobProgress = ServerJobProgress(),
    val result: JsonElement? = null,
    val error: ServerErrorBody? = null,
)

@Serializable
data class ServerJobEnvelope(
    val job: ServerJob = ServerJob(),
)

@Serializable
data class ServerJobList(
    val items: List<ServerJob> = emptyList(),
    val total: Int = 0,
)

// ---- Sources --------------------------------------------------------------

@Serializable
data class ServerSource(
    val id: String = "",
    val name: String = "",
    val kind: String = "",
    @SerialName("local_folder_path")
    val localFolderPath: String = "",
    @SerialName("webdav_url")
    val webdavUrl: String = "",
    @SerialName("webdav_username")
    val webdavUsername: String = "",
    @SerialName("webdav_root_path")
    val webdavRootPath: String = "",
    @SerialName("quark_folder_fid")
    val quarkFolderFid: String = "",
    @SerialName("quark_folder_path")
    val quarkFolderPath: String = "",
    @SerialName("quark_account_name")
    val quarkAccountName: String = "",
    @SerialName("sync_status")
    val syncStatus: String = "",
    @SerialName("last_synced_at")
    val lastSyncedAt: String? = null,
    @SerialName("track_count")
    val trackCount: Long = 0,
)

@Serializable
data class ServerSourceList(
    val items: List<ServerSource> = emptyList(),
    val total: Int = 0,
)

@Serializable
data class ServerDeleteSourceResponse(
    @SerialName("source_id")
    val sourceId: String = "",
    val name: String = "",
    val tracks: Int = 0,
    @SerialName("playlist_items")
    val playlistItems: Int = 0,
    @SerialName("covers_removed")
    val coversRemoved: Int = 0,
)

// ---- Quark remote login / folders ----------------------------------------

@Serializable
data class ServerQuarkCookieResponse(
    @SerialName("session_id")
    val sessionId: String? = null,
    @SerialName("source_id")
    val sourceId: String = "",
    @SerialName("account_name")
    val accountName: String = "",
    val status: String = "",
)

@Serializable
data class ServerQuarkQrStartResponse(
    @SerialName("session_id")
    val sessionId: String = "",
    @SerialName("qr_content")
    val qrContent: String = "",
    @SerialName("expires_in_seconds")
    val expiresInSeconds: Int = 0,
)

@Serializable
data class ServerQuarkQrPollResponse(
    @SerialName("session_id")
    val sessionId: String = "",
    val phase: String = "",
    val message: String = "",
    @SerialName("source_id")
    val sourceId: String = "",
)

@Serializable
data class ServerQuarkFolder(
    val fid: String = "",
    val name: String = "",
)

@Serializable
data class ServerQuarkFoldersResponse(
    @SerialName("parent_fid")
    val parentFid: String = "0",
    val folders: List<ServerQuarkFolder> = emptyList(),
)

// ---- Favorites ------------------------------------------------------------

@Serializable
data class ServerFavoriteResponse(
    @SerialName("track_id")
    val trackId: String = "",
    @SerialName("is_favorite")
    val isFavorite: Boolean = false,
)

// ---- Playlists ------------------------------------------------------------

@Serializable
data class ServerPlaylist(
    val id: String = "",
    val name: String = "",
    @SerialName("created_at")
    val createdAt: String = "",
    @SerialName("track_count")
    val trackCount: Int = 0,
)

@Serializable
data class ServerPlaylistList(
    val items: List<ServerPlaylist> = emptyList(),
    val total: Int = 0,
)

@Serializable
data class ServerPlaylistDetail(
    val id: String = "",
    val name: String = "",
    @SerialName("created_at")
    val createdAt: String = "",
    @SerialName("track_count")
    val trackCount: Int = 0,
    val tracks: List<ServerTrack> = emptyList(),
)

@Serializable
data class ServerDeletePlaylistResponse(
    val id: String = "",
    val name: String = "",
    val items: Int = 0,
)

@Serializable
data class ServerPlaylistTracksResponse(
    @SerialName("playlist_id")
    val playlistId: String = "",
    val added: Int = 0,
    @SerialName("track_count")
    val trackCount: Int = 0,
)

@Serializable
data class ServerPlaylistTrackRemovedResponse(
    @SerialName("playlist_id")
    val playlistId: String = "",
    @SerialName("track_id")
    val trackId: String = "",
    @SerialName("removed_index")
    val removedIndex: Int = 0,
    @SerialName("track_count")
    val trackCount: Int = 0,
)

// ---- Lyrics write-back / match -------------------------------------------

@Serializable
data class ServerLyricsSaveResponse(
    @SerialName("track_id")
    val trackId: String = "",
    val changed: Boolean = false,
)

@Serializable
data class ServerLyricsMatchResponse(
    @SerialName("track_id")
    val trackId: String = "",
    val changed: Boolean = false,
    val provider: String? = null,
    val lyrics: String = "",
    val message: String = "",
)

// ---- AI settings and enrichment ------------------------------------------

@Serializable
data class ServerAiSettings(
    val enabled: Boolean = false,
    val preset: String = "deepseek",
    @SerialName("base_url")
    val baseUrl: String = "",
    val model: String = "",
    @SerialName("has_api_key")
    val hasApiKey: Boolean = false,
)

@Serializable
data class ServerAiEnrichSuggestion(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
)

@Serializable
data class ServerAiEnrichFields(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val lyrics: String = "",
    @SerialName("cover_art_path")
    val coverArtPath: String = "",
    @SerialName("cover_art_url")
    val coverArtUrl: String = "",
    @SerialName("duration_ms")
    val durationMs: Long = 0,
)

@Serializable
data class ServerAiEnrichResult(
    @SerialName("track_id")
    val trackId: String = "",
    val title: String = "",
    val changed: Boolean = false,
    val offline: Boolean = false,
    val skipped: Boolean = false,
    val sources: List<String> = emptyList(),
    val fields: ServerAiEnrichFields = ServerAiEnrichFields(),
    val message: String = "",
)

@Serializable
data class ServerAiEnrichResponse(
    @SerialName("track_id")
    val trackId: String = "",
    val suggestion: ServerAiEnrichSuggestion? = null,
    val applied: Boolean = false,
    val result: ServerAiEnrichResult? = null,
)

// ---- Manual metadata edit / no-AI enrichment -----------------------------

@Serializable
data class ServerEnrichResponse(
    val track: ServerTrack,
    val result: ServerAiEnrichResult = ServerAiEnrichResult(),
)

@Serializable
data class ServerEnrichBatchResult(
    val total: Int = 0,
    val attempted: Int = 0,
    val changed: Int = 0,
    val covers: Int = 0,
    val lyrics: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val offline: Int = 0,
    val message: String = "",
)

// ---- Multi-source lyrics search ------------------------------------------

@Serializable
data class ServerLyricsSearchQuery(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    @SerialName("duration_ms")
    val durationMs: Long = 0,
)

@Serializable
data class ServerLyricsCandidate(
    val provider: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    @SerialName("cover_url")
    val coverUrl: String = "",
    @SerialName("source_id")
    val sourceId: String = "",
    @SerialName("duration_ms")
    val durationMs: Long = 0,
    val score: Int = 0,
    val note: String = "",
    val text: String = "",
)

@Serializable
data class ServerLyricsSearchResponse(
    val query: ServerLyricsSearchQuery = ServerLyricsSearchQuery(),
    val items: List<ServerLyricsCandidate> = emptyList(),
    @SerialName("failed_sources")
    val failedSources: List<String> = emptyList(),
    val total: Int = 0,
)
