package com.halunhaku.tingyu.data.db

import androidx.compose.runtime.Immutable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Room entities mirroring the desktop client's shared library schema
 * (client/internal/library/schema.go): same 4 tables, same column names, same
 * 13 business indexes. Keep this file in lockstep with the Go schema so the
 * two clients keep sharing one library.sqlite during the dual-track period.
 *
 * Differences that Room cannot express are documented where they occur; the
 * only one is COLLATE NOCASE inside the desktop sort indexes (Room's @Index
 * has no collation option). The index names, columns and order match.
 */

const val UNKNOWN_ARTIST = "未知艺术家"
const val UNKNOWN_ALBUM = "未知专辑"
const val SYNC_STATUS_NOT_SYNCED = "未同步"

@Entity(
    tableName = "tracks",
    indices = [
        Index(value = ["source_id"], name = "idx_tracks_source"),
        Index(value = ["artist"], name = "idx_tracks_artist"),
        Index(value = ["album"], name = "idx_tracks_album"),
        Index(value = ["artist", "album"], name = "idx_tracks_artist_album"),
        Index(value = ["date_added"], name = "idx_tracks_date_added"),
        Index(value = ["is_favorite"], name = "idx_tracks_favorite"),
        Index(value = ["title", "artist", "id"], name = "idx_tracks_sort_title"),
        Index(
            value = ["artist", "album", "disc_number", "track_number", "title", "id"],
            name = "idx_tracks_sort_artist",
        ),
        Index(
            value = ["album", "artist", "disc_number", "track_number", "title", "id"],
            name = "idx_tracks_sort_album",
        ),
        Index(value = ["duration", "id"], name = "idx_tracks_sort_duration"),
        Index(value = ["date_added", "id"], name = "idx_tracks_sort_added"),
    ],
)
@Immutable
data class TrackEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "source_id")
    val sourceId: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "artist")
    val artist: String = UNKNOWN_ARTIST,
    @ColumnInfo(name = "album")
    val album: String = UNKNOWN_ALBUM,
    /** Seconds, matching the REAL `duration` column of the desktop schema. */
    @ColumnInfo(name = "duration")
    val duration: Double = 0.0,
    @ColumnInfo(name = "track_number")
    val trackNumber: Int? = null,
    @ColumnInfo(name = "disc_number")
    val discNumber: Int? = null,
    @ColumnInfo(name = "year")
    val year: Int? = null,
    @ColumnInfo(name = "genre")
    val genre: String? = null,
    @ColumnInfo(name = "bitrate")
    val bitrate: Int? = null,
    @ColumnInfo(name = "sample_rate")
    val sampleRate: Int? = null,
    @ColumnInfo(name = "file_format")
    val fileFormat: String = "mp3",
    @ColumnInfo(name = "file_path_or_url")
    val filePathOrUrl: String,
    @ColumnInfo(name = "file_size")
    val fileSize: Long = 0L,
    @ColumnInfo(name = "etag")
    val etag: String? = null,
    @ColumnInfo(name = "last_modified")
    val lastModified: String? = null,
    @ColumnInfo(name = "cover_art_path")
    val coverArtPath: String? = null,
    @ColumnInfo(name = "cover_art_url")
    val coverArtUrl: String? = null,
    @ColumnInfo(name = "lyrics")
    val lyrics: String? = null,
    @ColumnInfo(name = "is_favorite", defaultValue = "0")
    val isFavorite: Boolean = false,
    /** UTC ISO-8601 with microseconds and trailing Z: yyyy-MM-ddTHH:mm:ss.SSSSSSZ. */
    @ColumnInfo(name = "date_added")
    val dateAdded: String,
    @ColumnInfo(name = "play_count", defaultValue = "0")
    val playCount: Long = 0L,
    @ColumnInfo(name = "last_played_at")
    val lastPlayedAt: String? = null,
) {
    /** Duration in milliseconds, the unit the playback layer speaks. */
    val durationMs: Long get() = (duration * 1000.0).toLong()
}

@Entity(
    tableName = "music_sources",
    indices = [
        Index(value = ["kind"], name = "idx_sources_kind"),
    ],
)
@Immutable
data class MusicSourceEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "name")
    val name: String,
    /** "local" | "webdav" | "quark" | "tingyu_server" (SourceKind.wireValue). */
    @ColumnInfo(name = "kind")
    val kind: String,
    @ColumnInfo(name = "local_folder_path")
    val localFolderPath: String? = null,
    @ColumnInfo(name = "local_bookmark")
    val localBookmark: String? = null,
    @ColumnInfo(name = "webdav_url")
    val webdavUrl: String? = null,
    @ColumnInfo(name = "webdav_username")
    val webdavUsername: String? = null,
    @ColumnInfo(name = "webdav_root_path")
    val webdavRootPath: String? = null,
    @ColumnInfo(name = "quark_folder_fid")
    val quarkFolderFid: String? = null,
    @ColumnInfo(name = "quark_folder_path")
    val quarkFolderPath: String? = null,
    @ColumnInfo(name = "quark_account_name")
    val quarkAccountName: String? = null,
    @ColumnInfo(name = "sync_status", defaultValue = "'未同步'")
    val syncStatus: String = SYNC_STATUS_NOT_SYNCED,
    @ColumnInfo(name = "last_synced_at")
    val lastSyncedAt: String? = null,
    @ColumnInfo(name = "track_count", defaultValue = "0")
    val trackCount: Int = 0,
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "created_at")
    val createdAt: String,
)

@Entity(
    tableName = "playlist_items",
    primaryKeys = ["playlist_id", "position"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlist_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["track_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["track_id"], name = "idx_playlist_items_track"),
    ],
)
data class PlaylistItemEntity(
    @ColumnInfo(name = "playlist_id")
    val playlistId: String,
    @ColumnInfo(name = "track_id")
    val trackId: String,
    @ColumnInfo(name = "position")
    val position: Int,
)
