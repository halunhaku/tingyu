package com.halunhaku.tingyu.sources

import com.halunhaku.tingyu.data.db.TrackEntity

/**
 * Merge rules for a scanned track over an existing local row.
 *
 * Local/WebDAV/Quark scans keep user-owned fields (favourite, lyrics, covers,
 * play stats, date added) and only fill holes. A `tingyu_server` scan is
 * authoritative for its own rows: server metadata, cover (including clearing
 * it when the server has none), duration, favourite and play stats overwrite
 * the local row directly so web-side enrichment/edits show up after sync.
 */
object TrackMerge {

    fun merge(
        existing: TrackEntity,
        incoming: ScannedTrack,
        authoritativeRemote: Boolean,
        preserveFavorite: Boolean = false,
    ): TrackEntity {
        if (authoritativeRemote) {
            return mergeAuthoritativeRemote(existing, incoming, preserveFavorite)
        }

        var merged = existing.copy(
            duration = if (incoming.duration > 0.0) incoming.duration else existing.duration,
            fileSize = if (incoming.fileSize > 0L) incoming.fileSize else existing.fileSize,
            fileFormat = incoming.fileFormat.ifBlank { existing.fileFormat },
            etag = incoming.etag ?: existing.etag,
            lastModified = incoming.lastModified ?: existing.lastModified,
            isFavorite = TingyuServerMapper.mergeFavorite(
                existing = existing.isFavorite,
                incomingRemote = incoming.isFavorite,
                isRemoteServerSource = false,
            ),
        )
        if (existing.title.isBlank() && incoming.title.isNotBlank()) {
            merged = merged.copy(title = incoming.title)
        }
        if (isPlaceholderArtist(existing.artist) && !isPlaceholderArtist(incoming.artist)) {
            merged = merged.copy(artist = incoming.artist)
        }
        if (isPlaceholderAlbum(existing.album) && incoming.album.isNotBlank() && !isPlaceholderAlbum(incoming.album)) {
            merged = merged.copy(album = incoming.album)
        }
        if (existing.coverArtPath.isNullOrBlank() && !incoming.coverArtPath.isNullOrBlank()) {
            merged = merged.copy(coverArtPath = incoming.coverArtPath)
        }
        if (existing.coverArtUrl.isNullOrBlank() && !incoming.coverArtUrl.isNullOrBlank()) {
            merged = merged.copy(coverArtUrl = incoming.coverArtUrl)
        }
        if (existing.trackNumber == null && incoming.trackNumber != null) {
            merged = merged.copy(trackNumber = incoming.trackNumber)
        }
        if (existing.discNumber == null && incoming.discNumber != null) {
            merged = merged.copy(discNumber = incoming.discNumber)
        }
        if (existing.year == null && incoming.year != null) {
            merged = merged.copy(year = incoming.year)
        }
        if (existing.genre.isNullOrBlank() && !incoming.genre.isNullOrBlank()) {
            merged = merged.copy(genre = incoming.genre)
        }
        if (existing.bitrate == null && incoming.bitrate != null) {
            merged = merged.copy(bitrate = incoming.bitrate)
        }
        if (existing.sampleRate == null && incoming.sampleRate != null) {
            merged = merged.copy(sampleRate = incoming.sampleRate)
        }
        if (existing.lyrics.isNullOrBlank() && !incoming.lyrics.isNullOrBlank()) {
            merged = merged.copy(lyrics = incoming.lyrics)
        }
        return merged
    }

    private fun mergeAuthoritativeRemote(
        existing: TrackEntity,
        incoming: ScannedTrack,
        preserveFavorite: Boolean,
    ): TrackEntity = existing.copy(
        title = incoming.title.ifBlank { existing.title },
        artist = incoming.artist,
        album = incoming.album,
        duration = incoming.duration,
        trackNumber = incoming.trackNumber,
        discNumber = incoming.discNumber,
        year = incoming.year,
        genre = incoming.genre,
        bitrate = incoming.bitrate,
        sampleRate = incoming.sampleRate,
        fileFormat = incoming.fileFormat.ifBlank { existing.fileFormat },
        fileSize = if (incoming.fileSize > 0L) incoming.fileSize else existing.fileSize,
        etag = incoming.etag ?: existing.etag,
        lastModified = incoming.lastModified ?: existing.lastModified,
        // Always overwrite: a server-side cover change or removal must win,
        // and this also replaces legacy `?token=` URLs saved by older builds.
        coverArtPath = incoming.coverArtPath,
        coverArtUrl = incoming.coverArtUrl,
        lyrics = existing.lyrics?.takeIf { it.isNotBlank() } ?: incoming.lyrics,
        // A pending offline favorite toggle must not be overwritten by the
        // stale server value the pull just returned.
        isFavorite = if (preserveFavorite) existing.isFavorite else incoming.isFavorite,
        dateAdded = incoming.dateAdded?.takeIf { it.isNotBlank() } ?: existing.dateAdded,
        playCount = incoming.playCount ?: existing.playCount,
        lastPlayedAt = incoming.lastPlayedAt,
    )
}
