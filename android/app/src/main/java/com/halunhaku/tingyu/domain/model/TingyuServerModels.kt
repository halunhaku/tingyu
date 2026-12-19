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
