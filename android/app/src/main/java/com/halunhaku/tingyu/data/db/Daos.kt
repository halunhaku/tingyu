package com.halunhaku.tingyu.data.db

import androidx.compose.runtime.Immutable
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Aggregated album group for the Albums grid and detail header.
 * Mirrors library.AlbumSummary on the desktop client.
 */
@Immutable
data class AlbumSummary(
    val name: String,
    val artist: String,
    val year: Int?,
    val trackCount: Int,
    val durationSeconds: Double,
    val coverArtPath: String?,
    val coverArtUrl: String?,
)

/**
 * Aggregated artist group for the Artists grid.
 * Mirrors library.ArtistSummary on the desktop client.
 */
@Immutable
data class ArtistSummary(
    val name: String,
    val trackCount: Int,
    val albumCount: Int,
    val durationSeconds: Double,
    val coverArtPath: String?,
    val coverArtUrl: String?,
)

@Dao
interface TrackDao {

    // ---- All tracks, in the three orders the library page offers ----------

    @Query("SELECT * FROM tracks ORDER BY date_added DESC, id ASC")
    fun observeAllByDateAdded(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks ORDER BY date_added DESC, id ASC")
    suspend fun getAllByDateAdded(): List<TrackEntity>

    @Query(
        """
        SELECT * FROM tracks
        ORDER BY title COLLATE NOCASE, artist COLLATE NOCASE, album COLLATE NOCASE, id
        """,
    )
    fun observeAllByTitle(): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT * FROM tracks
        ORDER BY title COLLATE NOCASE, artist COLLATE NOCASE, album COLLATE NOCASE, id
        """,
    )
    suspend fun getAllByTitle(): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE last_played_at IS NOT NULL ORDER BY last_played_at DESC, id ASC")
    fun observeRecentlyPlayed(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE last_played_at IS NOT NULL ORDER BY last_played_at DESC, id ASC")
    suspend fun getRecentlyPlayed(): List<TrackEntity>

    @Query(
        """
        SELECT * FROM tracks
        ORDER BY artist COLLATE NOCASE, album COLLATE NOCASE,
                 disc_number, track_number, title COLLATE NOCASE, id
        """,
    )
    fun observeAllByArtistAlbum(): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT * FROM tracks
        ORDER BY artist COLLATE NOCASE, album COLLATE NOCASE,
                 disc_number, track_number, title COLLATE NOCASE, id
        """,
    )
    suspend fun getAllByArtistAlbum(): List<TrackEntity>

    // ---- Filters ----------------------------------------------------------

    @Query(
        """
        SELECT * FROM tracks WHERE source_id = :sourceId
        ORDER BY artist COLLATE NOCASE, album COLLATE NOCASE,
                 disc_number, track_number, title COLLATE NOCASE, id
        """,
    )
    fun observeBySource(sourceId: String): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT * FROM tracks WHERE album = :album
        ORDER BY artist COLLATE NOCASE, disc_number, track_number, title COLLATE NOCASE, id
        """,
    )
    fun observeByAlbum(album: String): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT * FROM tracks WHERE album = :album AND artist = :artist
        ORDER BY disc_number, track_number, title COLLATE NOCASE, id
        """,
    )
    fun observeByAlbumAndArtist(album: String, artist: String): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT * FROM tracks WHERE artist = :artist
        ORDER BY album COLLATE NOCASE, disc_number, track_number, title COLLATE NOCASE, id
        """,
    )
    fun observeByArtist(artist: String): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE is_favorite = 1 ORDER BY title COLLATE NOCASE, id")
    fun observeFavorites(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE is_favorite = 1 ORDER BY title COLLATE NOCASE, id")
    suspend fun getFavorites(): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun getById(id: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE id = :id")
    fun observeById(id: String): Flow<TrackEntity?>

    @Query("SELECT * FROM tracks WHERE source_id = :sourceId")
    suspend fun getBySource(sourceId: String): List<TrackEntity>

    @Query("SELECT COUNT(*) FROM tracks")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM tracks")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM tracks WHERE source_id = :sourceId")
    suspend fun countBySource(sourceId: String): Int

    @Query(
        """
        SELECT DISTINCT cover_art_path FROM tracks
        WHERE cover_art_path IS NOT NULL AND cover_art_path != ''
        """,
    )
    suspend fun referencedCoverPaths(): List<String>

    // ---- Search -----------------------------------------------------------

    @Query(
        """
        SELECT * FROM tracks
        WHERE title LIKE '%' || :query || '%'
           OR artist LIKE '%' || :query || '%'
           OR album LIKE '%' || :query || '%'
        ORDER BY title COLLATE NOCASE, artist COLLATE NOCASE, id
        """,
    )
    fun observeSearch(query: String): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT * FROM tracks
        WHERE title LIKE '%' || :query || '%'
           OR artist LIKE '%' || :query || '%'
           OR album LIKE '%' || :query || '%'
        ORDER BY title COLLATE NOCASE, artist COLLATE NOCASE, id
        """,
    )
    suspend fun search(query: String): List<TrackEntity>

    // ---- Aggregates -------------------------------------------------------

    @Query(
        """
        SELECT album AS name,
               artist AS artist,
               MAX(year) AS year,
               COUNT(*) AS trackCount,
               COALESCE(SUM(duration), 0.0) AS durationSeconds,
               MIN(NULLIF(cover_art_path, '')) AS coverArtPath,
               MIN(NULLIF(cover_art_url, '')) AS coverArtUrl
        FROM tracks
        GROUP BY artist, album
        ORDER BY album COLLATE NOCASE, artist COLLATE NOCASE
        """,
    )
    fun observeAlbums(): Flow<List<AlbumSummary>>

    @Query(
        """
        SELECT album AS name,
               artist AS artist,
               MAX(year) AS year,
               COUNT(*) AS trackCount,
               COALESCE(SUM(duration), 0.0) AS durationSeconds,
               MIN(NULLIF(cover_art_path, '')) AS coverArtPath,
               MIN(NULLIF(cover_art_url, '')) AS coverArtUrl
        FROM tracks
        GROUP BY artist, album
        ORDER BY album COLLATE NOCASE, artist COLLATE NOCASE
        """,
    )
    suspend fun getAlbums(): List<AlbumSummary>

    @Query(
        """
        SELECT artist AS name,
               COUNT(*) AS trackCount,
               COUNT(DISTINCT TRIM(album)) AS albumCount,
               COALESCE(SUM(duration), 0.0) AS durationSeconds,
               MIN(NULLIF(cover_art_path, '')) AS coverArtPath,
               MIN(NULLIF(cover_art_url, '')) AS coverArtUrl
        FROM tracks
        GROUP BY artist
        ORDER BY artist COLLATE NOCASE
        """,
    )
    fun observeArtists(): Flow<List<ArtistSummary>>

    @Query(
        """
        SELECT artist AS name,
               COUNT(*) AS trackCount,
               COUNT(DISTINCT TRIM(album)) AS albumCount,
               COALESCE(SUM(duration), 0.0) AS durationSeconds,
               MIN(NULLIF(cover_art_path, '')) AS coverArtPath,
               MIN(NULLIF(cover_art_url, '')) AS coverArtUrl
        FROM tracks
        GROUP BY artist
        ORDER BY artist COLLATE NOCASE
        """,
    )
    suspend fun getArtists(): List<ArtistSummary>

    // ---- Writes -----------------------------------------------------------

    @Upsert
    suspend fun upsert(track: TrackEntity)

    @Upsert
    suspend fun upsertAll(tracks: List<TrackEntity>)

    @Query("DELETE FROM tracks WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM tracks WHERE source_id = :sourceId")
    suspend fun deleteBySource(sourceId: String)

    @Query("UPDATE tracks SET is_favorite = :favorite WHERE id = :id")
    suspend fun updateFavorite(id: String, favorite: Boolean)

    @Query("UPDATE tracks SET lyrics = :lyrics WHERE id = :id")
    suspend fun updateLyrics(id: String, lyrics: String?)

    @Query(
        """
        UPDATE tracks
        SET title = :title, artist = :artist, album = :album,
            cover_art_url = :coverArtUrl, cover_art_path = :coverArtPath
        WHERE id = :id
        """,
    )
    suspend fun updateMetadata(
        id: String,
        title: String,
        artist: String,
        album: String,
        coverArtUrl: String?,
        coverArtPath: String?,
    )

    @Query(
        """
        UPDATE tracks
        SET play_count = play_count + 1, last_played_at = :playedAt
        WHERE id = :id
        """,
    )
    suspend fun recordPlay(id: String, playedAt: String)

}

@Dao
interface SourceDao {

    @Query("SELECT * FROM music_sources ORDER BY name COLLATE NOCASE, id")
    fun observeAll(): Flow<List<MusicSourceEntity>>

    @Query("SELECT * FROM music_sources ORDER BY name COLLATE NOCASE, id")
    suspend fun getAll(): List<MusicSourceEntity>

    @Query("SELECT * FROM music_sources WHERE id = :id")
    suspend fun getById(id: String): MusicSourceEntity?

    @Query("SELECT * FROM music_sources WHERE id = :id")
    fun observeById(id: String): Flow<MusicSourceEntity?>

    @Upsert
    suspend fun upsert(source: MusicSourceEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(source: MusicSourceEntity)

    @Query("UPDATE music_sources SET name = :name WHERE id = :id")
    suspend fun rename(id: String, name: String)

    @Query("DELETE FROM music_sources WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query(
        """
        UPDATE music_sources
        SET sync_status = :status, last_synced_at = :lastSyncedAt, track_count = :trackCount
        WHERE id = :id
        """,
    )
    suspend fun updateSyncStatus(id: String, status: String, lastSyncedAt: String?, trackCount: Int)

    @Query("UPDATE music_sources SET sync_status = :status WHERE id = :id")
    suspend fun updateSyncStatusOnly(id: String, status: String)
}

/** One playlist row plus its live track count, as the playlist list shows it. */
@Immutable
data class PlaylistWithCount(
    val id: String,
    val name: String,
    val createdAt: String,
    val trackCount: Int,
)

@Dao
interface PlaylistDao {

    @Query(
        """
        SELECT p.id AS id,
               p.name AS name,
               p.created_at AS createdAt,
               COUNT(pi.track_id) AS trackCount
        FROM playlists p
        LEFT JOIN playlist_items pi ON pi.playlist_id = p.id
        GROUP BY p.id
        ORDER BY p.name COLLATE NOCASE, p.id
        """,
    )
    fun observePlaylistsWithCount(): Flow<List<PlaylistWithCount>>

    @Query(
        """
        SELECT p.id AS id,
               p.name AS name,
               p.created_at AS createdAt,
               COUNT(pi.track_id) AS trackCount
        FROM playlists p
        LEFT JOIN playlist_items pi ON pi.playlist_id = p.id
        GROUP BY p.id
        ORDER BY p.name COLLATE NOCASE, p.id
        """,
    )
    suspend fun getPlaylistsWithCount(): List<PlaylistWithCount>

    @Query("SELECT * FROM playlists WHERE id = :id")
    suspend fun getById(id: String): PlaylistEntity?

    @Query("SELECT * FROM playlists WHERE id = :id")
    fun observeById(id: String): Flow<PlaylistEntity?>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(playlist: PlaylistEntity)

    @Query("UPDATE playlists SET name = :name WHERE id = :id")
    suspend fun rename(id: String, name: String)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM playlist_items WHERE playlist_id = :playlistId ORDER BY position ASC")
    suspend fun itemsFor(playlistId: String): List<PlaylistItemEntity>

    @Query(
        """
        SELECT t.* FROM tracks t
        INNER JOIN playlist_items pi ON pi.track_id = t.id
        WHERE pi.playlist_id = :playlistId
        ORDER BY pi.position ASC
        """,
    )
    suspend fun tracksFor(playlistId: String): List<TrackEntity>

    @Query(
        """
        SELECT t.* FROM tracks t
        INNER JOIN playlist_items pi ON pi.track_id = t.id
        WHERE pi.playlist_id = :playlistId
        ORDER BY pi.position ASC
        """,
    )
    fun observeTracksFor(playlistId: String): Flow<List<TrackEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertItems(items: List<PlaylistItemEntity>)

    @Query("DELETE FROM playlist_items WHERE playlist_id = :playlistId")
    suspend fun deleteItemsFor(playlistId: String)

    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_items WHERE playlist_id = :playlistId")
    suspend fun maxPosition(playlistId: String): Int

    @Query("SELECT COUNT(*) FROM playlist_items WHERE playlist_id = :playlistId")
    suspend fun itemCount(playlistId: String): Int

    @Query("SELECT COUNT(*) FROM playlist_items WHERE track_id = :trackId")
    suspend fun countByTrack(trackId: String): Int

    @Query("SELECT COUNT(*) FROM playlist_items WHERE playlist_id = :playlistId AND track_id = :trackId")
    suspend fun countItem(playlistId: String, trackId: String): Int
}
