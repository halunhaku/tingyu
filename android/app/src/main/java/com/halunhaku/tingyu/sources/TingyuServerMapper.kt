package com.halunhaku.tingyu.sources

import com.halunhaku.tingyu.data.db.UNKNOWN_ALBUM
import com.halunhaku.tingyu.data.db.UNKNOWN_ARTIST
import com.halunhaku.tingyu.domain.model.ServerTrack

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
        serverCoverUrl: (remoteTrackId: String) -> String? = { null },
    ): ScannedTrack? {
        val remoteId = track.id.trim()
        if (remoteId.isEmpty()) return null

        val coverPath = track.coverArtPath?.trim().orEmpty()
        val externalCover = track.coverArtUrl?.trim().orEmpty()
        val coverUrl = when {
            coverPath.isNotEmpty() -> serverCoverUrl(remoteId)
            externalCover.isNotEmpty() -> externalCover
            else -> null
        }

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
        )
    }

    /** Maps a full remote listing; rows without an ID are skipped. */
    fun toScannedTracks(
        tracks: List<ServerTrack>,
        serverCoverUrl: (remoteTrackId: String) -> String? = { null },
    ): List<ScannedTrack> = tracks.mapNotNull { toScannedTrack(it, serverCoverUrl) }
}
