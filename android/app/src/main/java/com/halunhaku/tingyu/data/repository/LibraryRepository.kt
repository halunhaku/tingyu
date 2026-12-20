package com.halunhaku.tingyu.data.repository

import androidx.room.withTransaction
import com.halunhaku.tingyu.data.db.AlbumSummary
import com.halunhaku.tingyu.data.db.ArtistSummary
import com.halunhaku.tingyu.data.db.MusicSourceEntity
import com.halunhaku.tingyu.data.db.PlaylistEntity
import com.halunhaku.tingyu.data.db.PlaylistItemEntity
import com.halunhaku.tingyu.data.db.PlaylistWithCount
import com.halunhaku.tingyu.data.db.SYNC_STATUS_NOT_SYNCED
import com.halunhaku.tingyu.data.db.TingyuDatabase
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.domain.model.SourceKind
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.Flow

/**
 * Deterministic track id, identical to the desktop client's TrackID:
 * `"$sourceId::$filePathOrUrl"` (library.TrackID in merge.go).
 */
object TrackIds {
    fun make(sourceId: String, pathOrUrl: String): String = "$sourceId::$pathOrUrl"
}

/**
 * Playlist ids are `pl-<epochMicro>` like the desktop client's NewPlaylistID.
 */
object PlaylistIds {
    fun make(epochMicros: Long): String = "pl-$epochMicros"
}

/**
 * Timestamp helpers for the shared UTC ISO-8601 microsecond layout:
 * `yyyy-MM-dd'T'HH:mm:ss.SSSSSS'Z'` (library.TimeLayout on desktop).
 * Every timestamp the repository writes uses this single shape so both
 * clients can read each other's rows.
 */
object Timestamps {
    private val FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSS'Z'")
            .withZone(ZoneOffset.UTC)

    fun formatUtc(instant: Instant): String = FORMATTER.format(instant)

    fun formatUtc(epochMicros: Long): String {
        val seconds = Math.floorDiv(epochMicros, 1_000_000L)
        val micros = Math.floorMod(epochMicros, 1_000_000L)
        return FORMATTER.format(Instant.ofEpochSecond(seconds, micros * 1_000L))
    }

    fun nowUtc(clock: Clock = Clock.systemUTC()): String = formatUtc(clock.instant())

    fun nowUtcMicros(clock: Clock = Clock.systemUTC()): String {
        val instant = clock.instant()
        val micros = instant.epochSecond * 1_000_000L + instant.nano / 1_000L
        return formatUtc(micros)
    }

    fun parseUtc(value: String?): Instant? {
        if (value.isNullOrBlank()) return null
        return try {
            Instant.parse(value)
        } catch (_: Exception) {
            null
        }
    }
}

/** Current epoch microseconds from a [Clock]; the injectable half of PlaylistIds. */
fun Clock.epochMicros(): Long {
    val instant = instant()
    return instant.epochSecond * 1_000_000L + instant.nano / 1_000L
}

/**
 * Guard rails for playlist membership mirrored to a `tingyu_server` source.
 * A server-owned playlist may only contain tracks from that same server
 * source; otherwise the server silently skips them on write-back and the next
 * pull would delete those local entries.
 */
object PlaylistGuards {
    const val CROSS_SOURCE_MESSAGE = "该歌单归属软路由服务端，仅支持添加同一服务端的曲目"

    fun validateAddTracks(ownerServerSourceId: String?, tracks: List<TrackEntity>): String? {
        if (ownerServerSourceId.isNullOrBlank()) return null
        if (tracks.any { it.sourceId != ownerServerSourceId }) return CROSS_SOURCE_MESSAGE
        return null
    }
}

/**
 * Business-level access to the shared library database. Stage 4 UI and
 * coordinators talk to this instead of the DAOs, so invariants (compacted
 * playlist positions, transactional source deletion, timestamp format) live
 * in one place.
 */
class LibraryRepository(
    private val database: TingyuDatabase,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val trackDao = database.trackDao()
    private val sourceDao = database.sourceDao()
    private val playlistDao = database.playlistDao()

    /**
     * Optional bridge mirroring mapped changes to a remote Tingyu Server.
     * Attached once at startup by the DI container; all hooks run detached.
     */
    var remoteSync: RemoteSyncBridge? = null

    // ---- Tracks -----------------------------------------------------------

    fun observeTracksByDateAdded(): Flow<List<TrackEntity>> = trackDao.observeAllByDateAdded()

    fun observeTracksByTitle(): Flow<List<TrackEntity>> = trackDao.observeAllByTitle()

    fun observeTracksByArtistAlbum(): Flow<List<TrackEntity>> = trackDao.observeAllByArtistAlbum()

    fun observeRecentlyPlayed(): Flow<List<TrackEntity>> = trackDao.observeRecentlyPlayed()

    fun observeBySource(sourceId: String): Flow<List<TrackEntity>> = trackDao.observeBySource(sourceId)

    fun observeByAlbum(album: String, artist: String? = null): Flow<List<TrackEntity>> =
        if (artist == null) trackDao.observeByAlbum(album) else trackDao.observeByAlbumAndArtist(album, artist)

    fun observeByArtist(artist: String): Flow<List<TrackEntity>> = trackDao.observeByArtist(artist)

    fun observeFavorites(): Flow<List<TrackEntity>> = trackDao.observeFavorites()

    fun observeTrack(id: String): Flow<TrackEntity?> = trackDao.observeById(id)

    fun observeTrackCount(): Flow<Int> = trackDao.observeCount()

    fun observeSearch(query: String): Flow<List<TrackEntity>> = trackDao.observeSearch(query)

    fun observeAlbums(): Flow<List<AlbumSummary>> = trackDao.observeAlbums()

    fun observeArtists(): Flow<List<ArtistSummary>> = trackDao.observeArtists()

    suspend fun getTrack(id: String): TrackEntity? = trackDao.getById(id)

    suspend fun getTracksBySource(sourceId: String): List<TrackEntity> = trackDao.getBySource(sourceId)

    suspend fun searchTracks(query: String): List<TrackEntity> = trackDao.search(query)

    suspend fun upsertTrack(track: TrackEntity) {
        val previousLyrics = trackDao.getById(track.id)?.lyrics
        trackDao.upsert(track)
        if (!track.lyrics.isNullOrBlank() && track.lyrics != previousLyrics) {
            remoteSync?.onLyricsSaved(track.id, track.lyrics, previousLyrics)
        }
    }

    suspend fun upsertTracks(tracks: List<TrackEntity>) = trackDao.upsertAll(tracks)

    suspend fun deleteTrack(id: String) = trackDao.deleteById(id)

    /** Cover file names still referenced by any local row (for orphan GC). */
    suspend fun referencedCoverArtPaths(): Set<String> = trackDao.referencedCoverPaths().toSet()

    suspend fun setFavorite(id: String, favorite: Boolean) {
        trackDao.updateFavorite(id, favorite)
        val track = trackDao.getById(id) ?: return
        remoteSync?.onFavoriteChanged(track.copy(isFavorite = favorite), favorite)
    }

    suspend fun toggleFavorite(id: String): Boolean? {
        val track = trackDao.getById(id) ?: return null
        val next = !track.isFavorite
        trackDao.updateFavorite(id, next)
        remoteSync?.onFavoriteChanged(track.copy(isFavorite = next), next)
        return next
    }

    /**
     * Saves lyrics locally. Remote write-back is skipped when [syncRemote] is
     * false (e.g. pulling lyrics down from the server itself).
     */
    suspend fun updateLyrics(id: String, lyrics: String?, syncRemote: Boolean = true) {
        val previousLyrics = trackDao.getById(id)?.lyrics
        trackDao.updateLyrics(id, lyrics)
        if (syncRemote) remoteSync?.onLyricsSaved(id, lyrics, previousLyrics)
    }

    suspend fun updateMetadata(
        id: String,
        title: String,
        artist: String,
        album: String,
        coverArtUrl: String? = null,
        coverArtPath: String? = null,
    ) = trackDao.updateMetadata(id, title, artist, album, coverArtUrl, coverArtPath)

    /**
     * Atomically applies a manual track/lyrics match to a local/WebDAV/Quark
     * row: one `@Upsert` of the updated row, without echoing to remoteSync
     * (the caller already wrote to the authoritative store).
     */
    suspend fun applyLocalTrackMatch(
        id: String,
        title: String? = null,
        artist: String? = null,
        album: String? = null,
        coverArtUrl: String? = null,
        lyrics: String? = null,
        applyLyrics: Boolean = false,
    ): TrackEntity? {
        val existing = trackDao.getById(id) ?: return null
        val newTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: existing.title
        val newArtist = artist?.trim()?.takeIf { it.isNotEmpty() } ?: existing.artist
        val newAlbum = album?.trim()?.takeIf { it.isNotEmpty() } ?: existing.album
        val newCover = coverArtUrl?.trim()?.takeIf { it.isNotEmpty() }
        val newLyrics = lyrics?.removePrefix("﻿")?.trim()?.takeIf { it.isNotEmpty() }
        val updated = existing.copy(
            title = newTitle,
            artist = newArtist,
            album = newAlbum,
            coverArtUrl = newCover ?: existing.coverArtUrl,
            // A chosen match cover replaces any stale local cover file so
            // TingyuCoverArt (path ?: url) shows the newly selected artwork.
            coverArtPath = if (newCover != null) null else existing.coverArtPath,
            lyrics = if (applyLyrics && newLyrics != null) newLyrics else existing.lyrics,
        )
        trackDao.upsert(updated)
        return updated
    }

    suspend fun recordPlay(id: String, playedAt: String = Timestamps.nowUtcMicros(clock)) =
        trackDao.recordPlay(id, playedAt)

    // ---- Sources ----------------------------------------------------------

    fun observeSources(): Flow<List<MusicSourceEntity>> = sourceDao.observeAll()

    suspend fun getSources(): List<MusicSourceEntity> = sourceDao.getAll()

    suspend fun getSource(id: String): MusicSourceEntity? = sourceDao.getById(id)

    suspend fun addSource(source: MusicSourceEntity): MusicSourceEntity {
        val normalised = source.copy(
            syncStatus = source.syncStatus.ifBlank { SYNC_STATUS_NOT_SYNCED },
        )
        sourceDao.upsert(normalised)
        return normalised
    }

    suspend fun renameSource(id: String, name: String) = sourceDao.rename(id, name)

    suspend fun updateSourceSync(
        id: String,
        status: String,
        lastSyncedAt: String? = Timestamps.nowUtcMicros(clock),
        trackCount: Int? = null,
    ) {
        val existing = sourceDao.getById(id) ?: return
        sourceDao.updateSyncStatus(
            id = id,
            status = status,
            lastSyncedAt = lastSyncedAt,
            trackCount = trackCount ?: existing.trackCount,
        )
    }

    /**
     * Deletes a source and its tracks in one transaction. Playlist items go
     * with the tracks through ON DELETE CASCADE (foreign keys are enabled by
     * Room). Credentials are the caller's job (CredentialStore.clearForSource).
     */
    suspend fun deleteSource(sourceId: String) {
        database.withTransaction {
            trackDao.deleteBySource(sourceId)
            sourceDao.deleteById(sourceId)
        }
    }

    /** Deletes a remote-mirrored playlist locally without echoing back to the server. */
    suspend fun deleteRemoteMirrorPlaylist(playlistId: String) {
        playlistDao.delete(playlistId)
    }

    // ---- Playlists --------------------------------------------------------

    fun observePlaylists(): Flow<List<PlaylistWithCount>> = playlistDao.observePlaylistsWithCount()

    suspend fun getPlaylists(): List<PlaylistWithCount> = playlistDao.getPlaylistsWithCount()

    suspend fun getPlaylist(id: String): PlaylistEntity? = playlistDao.getById(id)

    fun observePlaylistTracks(playlistId: String): Flow<List<TrackEntity>> =
        playlistDao.observeTracksFor(playlistId)

    suspend fun getPlaylistTracks(playlistId: String): List<TrackEntity> = playlistDao.tracksFor(playlistId)

    suspend fun createPlaylist(
        name: String,
        ownerServerSourceId: String? = null,
    ): Result<PlaylistEntity> {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("歌单名称不能为空"))
        val owner = ownerServerSourceId?.takeIf { it.isNotBlank() }
        if (owner != null) {
            val ownerSource = sourceDao.getById(owner)
            if (ownerSource == null || SourceKind.fromWire(ownerSource.kind) != SourceKind.TINGYU_SERVER) {
                return Result.failure(IllegalArgumentException("所属来源不是听屿服务端：$owner"))
            }
        }
        val playlist = if (owner != null) {
            val bridge = remoteSync
            if (bridge == null) {
                return Result.failure(IllegalStateException("尚未接入听屿服务端同步，无法归属服务端歌单"))
            }
            val remoteId = bridge.createServerPlaylist(owner, trimmed)
                ?.getOrElse { return Result.failure(it) }
                ?: return Result.failure(IllegalStateException("当前同步实现不支持服务端歌单"))
            PlaylistEntity(
                id = remoteId,
                name = trimmed,
                createdAt = Timestamps.nowUtcMicros(clock),
            )
        } else {
            PlaylistEntity(
                id = PlaylistIds.make(clock.epochMicros()),
                name = trimmed,
                createdAt = Timestamps.nowUtcMicros(clock),
            )
        }
        return try {
            playlistDao.insert(playlist)
            remoteSync?.onPlaylistCreated(playlist.id, owner)
            Result.success(playlist)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun renamePlaylist(id: String, name: String): Result<Unit> {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("歌单名称不能为空"))
        if (playlistDao.getById(id) == null) return Result.failure(NoSuchElementException("歌单不存在：$id"))
        playlistDao.rename(id, trimmed)
        remoteSync?.onPlaylistRenamed(id, trimmed)
        return Result.success(Unit)
    }

    suspend fun deletePlaylist(id: String) {
        playlistDao.delete(id)
        remoteSync?.onPlaylistDeleted(id)
    }

    /** Appends tracks in order, duplicates allowed, after compacting positions. */
    suspend fun addTracksToPlaylist(playlistId: String, trackIds: List<String>): Result<Unit> {
        if (trackIds.isEmpty()) return Result.success(Unit)
        if (playlistDao.getById(playlistId) == null) {
            return Result.failure(NoSuchElementException("歌单不存在：$playlistId"))
        }
        val owner = remoteSync?.playlistOwnerSourceId(playlistId)
        val serverOwner = owner?.takeIf { id ->
            sourceDao.getById(id)?.let { SourceKind.fromWire(it.kind) == SourceKind.TINGYU_SERVER } == true
        }
        if (serverOwner != null) {
            val tracks = trackIds.map { trackId ->
                trackDao.getById(trackId)
                    ?: return Result.failure(NoSuchElementException("曲目不存在：$trackId"))
            }
            PlaylistGuards.validateAddTracks(serverOwner, tracks)?.let { message ->
                return Result.failure(IllegalStateException(message))
            }
        }
        return try {
            database.withTransaction {
                val existing = compacted(playlistId)
                val next = existing.map { it.trackId }.toMutableList()
                next.addAll(trackIds)
                replaceItems(playlistId, next)
            }
            remoteSync?.onPlaylistTracksAdded(playlistId, trackIds)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Removes the item at [index] (the row the UI shows) and renumbers 0..n-1. */
    suspend fun removePlaylistItemAt(playlistId: String, index: Int): Result<Unit> {
        return try {
            var removedTrackId: String? = null
            database.withTransaction {
                val current = compacted(playlistId).map { it.trackId }.toMutableList()
                if (index !in current.indices) error("位置越界：$index")
                removedTrackId = current.removeAt(index)
                replaceItems(playlistId, current)
            }
            removedTrackId?.let { trackId ->
                remoteSync?.onPlaylistItemRemoved(playlistId, trackId, index)
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Moves the item at [from] to [to] and renumbers 0..n-1 in one transaction. */
    suspend fun movePlaylistItem(playlistId: String, from: Int, to: Int): Result<Unit> {
        return try {
            var ordered: List<String> = emptyList()
            database.withTransaction {
                val current = compacted(playlistId).map { it.trackId }.toMutableList()
                if (from !in current.indices || to !in current.indices) error("位置越界：$from → $to")
                val item = current.removeAt(from)
                current.add(to, item)
                ordered = current.toList()
                replaceItems(playlistId, current)
            }
            remoteSync?.onPlaylistMoved(playlistId, ordered)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ---- Remote mirror writes (never echo back through remoteSync) --------

    /**
     * Applies one remote playlist row locally under its stable remote ID.
     * Inserts it if missing, otherwise only refreshes the name.
     */
    suspend fun applyRemotePlaylist(playlist: PlaylistEntity) {
        val existing = playlistDao.getById(playlist.id)
        if (existing == null) {
            runCatching { playlistDao.insert(playlist) }
            return
        }
        if (existing.name != playlist.name) {
            playlistDao.rename(playlist.id, playlist.name)
        }
    }

    /** Replaces a mapped playlist's ordered items from a remote sync. */
    suspend fun replaceRemotePlaylistItems(playlistId: String, trackIds: List<String>) {
        if (playlistDao.getById(playlistId) == null) return
        database.withTransaction {
            replaceItems(playlistId, trackIds)
        }
    }

    /**
     * Reads the playlist items in order after removing holes left by cascaded
     * track deletions, so "row i" always equals "position i".
     */
    private suspend fun compacted(playlistId: String): List<PlaylistItemEntity> =
        playlistDao.itemsFor(playlistId)
            .sortedBy { it.position }

    private suspend fun replaceItems(playlistId: String, trackIds: List<String>) {
        playlistDao.deleteItemsFor(playlistId)
        if (trackIds.isNotEmpty()) {
            playlistDao.insertItems(
                trackIds.mapIndexed { position, trackId ->
                    PlaylistItemEntity(playlistId = playlistId, trackId = trackId, position = position)
                },
            )
        }
    }
}
