package com.halunhaku.tingyu.sources

import com.halunhaku.tingyu.data.db.PlaylistEntity
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.data.db.UNKNOWN_ALBUM
import com.halunhaku.tingyu.data.db.UNKNOWN_ARTIST
import com.halunhaku.tingyu.data.repository.Timestamps
import com.halunhaku.tingyu.data.repository.TrackIds
import com.halunhaku.tingyu.domain.enrich.LrcParser
import com.halunhaku.tingyu.domain.model.LyricsCandidate
import com.halunhaku.tingyu.domain.model.ServerLyricsCandidate
import com.halunhaku.tingyu.domain.model.ServerPlaylist
import com.halunhaku.tingyu.domain.model.ServerTrack
import com.halunhaku.tingyu.domain.model.SourceKind
import java.security.MessageDigest

/**
 * Maps remote Tingyu Server track rows onto the local scanner's
 * [ScannedTrack] shape. The remote track ID (`source_id::path`) is kept in
 * `filePathOrUrl`, which makes it the stable merge key and the segment used
 * for `/stream`, `/cover` and `/lyrics` calls; the local row ID becomes
 * `<androidSourceId>::<remoteTrackId>`.
 */
object TingyuServerMapper {

    fun toScannedTrack(
        track: ServerTrack,
        serverCoverUrl: (remoteTrackId: String, version: String) -> String? = { _, _ -> null },
    ): ScannedTrack? {
        val remoteId = track.id.trim()
        if (remoteId.isEmpty()) return null

        val coverVersion = coverVersion(track)
        val coverUrl = coverVersion?.let { version -> serverCoverUrl(remoteId, version) }

        return ScannedTrack(
            filePathOrUrl = remoteId,
            title = track.title.trim(),
            artist = track.artist.trim().ifEmpty { UNKNOWN_ARTIST },
            album = track.album.trim().ifEmpty { UNKNOWN_ALBUM },
            duration = if (track.durationMs > 0L) track.durationMs / 1000.0 else 0.0,
            trackNumber = track.trackNumber.takeIf { it > 0 },
            discNumber = track.discNumber.takeIf { it > 0 },
            year = track.year.takeIf { it > 0 },
            genre = track.genre.trim().takeIf { it.isNotEmpty() },
            bitrate = track.bitrate.takeIf { it > 0 },
            sampleRate = track.sampleRate.takeIf { it > 0 },
            fileFormat = track.fileFormat.trim().ifEmpty { "mp3" },
            fileSize = track.fileSize.coerceAtLeast(0L),
            lastModified = track.lastModified,
            coverArtPath = null,
            coverArtUrl = coverUrl,
            lyrics = track.lyrics.takeIf { it.isNotBlank() },
            isFavorite = track.isFavorite,
            dateAdded = normalizeTimestamp(track.dateAdded).takeIf { it.isNotBlank() },
            playCount = track.playCount.coerceAtLeast(0L),
            lastPlayedAt = normalizeTimestamp(track.lastPlayedAt).takeIf { it.isNotBlank() },
        )
    }

    /**
     * Stable short content version for a track's cover, derived from whichever
     * cover source the server reports (`cover_art_path` preferred, otherwise
     * `cover_art_url`). Returns null when the track has no cover at all.
     */
    fun coverVersion(track: ServerTrack): String? {
        val fingerprint = track.coverArtPath?.trim()?.takeIf { it.isNotEmpty() }
            ?: track.coverArtUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: return null
        return shortStableHash(fingerprint)
    }

    /** Deterministic short hash used as a cache-busting `?v=` value. */
    fun shortStableHash(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
    }

    /**
     * Applies an authoritative server Track returned by enrich/patch onto a
     * local row (updates metadata, cover, favorite and remote lyrics).
     */
    fun applyServerTrackUpdate(
        local: TrackEntity,
        remote: ServerTrack,
        serverCoverUrl: (remoteTrackId: String, version: String) -> String? = { _, _ -> null },
    ): TrackEntity {
        val scanned = toScannedTrack(remote, serverCoverUrl) ?: return local
        val merged = TrackMerge.merge(local, scanned, authoritativeRemote = true)
        return if (remote.lyrics.isNotBlank()) merged.copy(lyrics = remote.lyrics) else merged
    }

    /**
     * Maps one `GET /api/v1/lyrics/search` candidate keeping every field the
     * desktop MatchDialog shows (album, cover, duration, score, note, text,
     * source id). Empty lyrics are preserved as candidates so the user can
     * still adopt the song metadata or pick another hit.
     */
    fun toLyricsCandidate(remote: ServerLyricsCandidate): LyricsCandidate {
        val text = remote.text.trim()
        return LyricsCandidate(
            provider = remote.provider.trim().ifBlank { "tingyu" },
            title = remote.title,
            artist = remote.artist,
            album = remote.album.trim().takeIf { it.isNotEmpty() && it != UNKNOWN_ALBUM },
            durationSec = remote.durationMs.takeIf { it > 0L }?.let { it / 1000.0 },
            lyrics = text,
            isSynced = text.isNotEmpty() && LrcParser.parse(text).synced.isNotEmpty(),
            coverUrl = remote.coverUrl.trim().takeIf { it.isNotEmpty() },
            score = remote.score,
            sourceId = remote.sourceId,
            note = remote.note,
        )
    }

    /** Maps a full remote listing; rows without an ID are skipped. */
    fun toScannedTracks(
        tracks: List<ServerTrack>,
        serverCoverUrl: (remoteTrackId: String, version: String) -> String? = { _, _ -> null },
    ): List<ScannedTrack> = tracks.mapNotNull { toScannedTrack(it, serverCoverUrl) }

    // ---- Bidirectional sync mapping ---------------------------------------

    /**
     * Stable playlist mapping: the local Room row reuses the server playlist
     * ID (`pl-...`) as its primary key, so syncing never creates duplicates
     * and every later local operation on that ID targets the same server row.
     */
    fun localPlaylistIdFor(remotePlaylistId: String): String = remotePlaylistId.trim()

    fun toLocalPlaylist(remote: ServerPlaylist): PlaylistEntity = PlaylistEntity(
        id = localPlaylistIdFor(remote.id),
        name = remote.name.trim(),
        createdAt = normalizeTimestamp(remote.createdAt),
    )

    /**
     * Maps a remote playlist's ordered tracks to local track IDs for the
     * linked `tingyu_server` source. Duplicates and order are preserved; an
     * optional [exists] filter drops tracks that are not in the local library.
     */
    fun toLocalPlaylistTrackIds(
        remoteTracks: List<ServerTrack>,
        localSourceId: String,
        exists: (String) -> Boolean = { true },
    ): List<String> = remoteTracks.mapNotNull { remote ->
        val remoteId = remote.id.trim()
        if (remoteId.isEmpty()) return@mapNotNull null
        val localId = TrackIds.make(localSourceId, remoteId)
        localId.takeIf(exists)
    }

    /**
     * The remote track ID for a local row, or null when the row does not
     * belong to a `tingyu_server` source (the local ID is `<sourceId>::<remoteId>`).
     */
    fun toRemoteTrackId(track: TrackEntity, sourceKind: String?): String? {
        if (SourceKind.fromWire(sourceKind.orEmpty()) != SourceKind.TINGYU_SERVER) return null
        return track.filePathOrUrl.trim().takeIf { it.isNotEmpty() }
    }

    /** Maps local playlist tracks to remote track IDs, skipping non-server rows. */
    fun toRemoteTrackIds(
        tracks: List<TrackEntity>,
        sourceKindBySourceId: Map<String, String>,
    ): List<String> = tracks.mapNotNull { track ->
        toRemoteTrackId(track, sourceKindBySourceId[track.sourceId])
    }

    /**
     * Merge rule for `is_favorite`: the server is authoritative for its own
     * rows while syncing, while local sources keep the local flag. The same
     * rule applies when a remote playlist/folder change is pulled down.
     */
    fun mergeFavorite(existing: Boolean, incomingRemote: Boolean, isRemoteServerSource: Boolean): Boolean =
        if (isRemoteServerSource) incomingRemote else existing

    /** Normalizes an RFC3339 server timestamp to the shared microsecond layout. */
    fun normalizeTimestamp(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        val instant = Timestamps.parseUtc(trimmed) ?: return trimmed
        return Timestamps.formatUtc(instant)
    }
}
