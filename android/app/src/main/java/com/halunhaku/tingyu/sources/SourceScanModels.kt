package com.halunhaku.tingyu.sources

import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.data.db.UNKNOWN_ALBUM
import com.halunhaku.tingyu.data.db.UNKNOWN_ARTIST
import com.halunhaku.tingyu.data.repository.TrackIds

/** Placeholder albums the two remote sources write when the name carries none. */
const val WEBDAV_ALBUM = "WebDAV 曲库"
const val QUARK_ALBUM = "夸克曲库"

/** Title used only when a scanner could determine nothing at all. */
const val UNKNOWN_TITLE = "未知曲目"

/** One scanned candidate track, before it is merged into the library tables. */
data class ScannedTrack(
    val filePathOrUrl: String,
    val title: String,
    val artist: String = UNKNOWN_ARTIST,
    val album: String = UNKNOWN_ALBUM,
    /** Seconds, matching TrackEntity.duration. */
    val duration: Double = 0.0,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
    val bitrate: Int? = null,
    val sampleRate: Int? = null,
    val fileFormat: String = "mp3",
    val fileSize: Long = 0L,
    val etag: String? = null,
    val lastModified: String? = null,
    val coverArtPath: String? = null,
    val coverArtUrl: String? = null,
    val lyrics: String? = null,
    /** Remote favourite flag, applied only when the track is first inserted. */
    val isFavorite: Boolean = false,
    /** Authoritative remote timestamps/counters (null keeps local values). */
    val dateAdded: String? = null,
    val playCount: Long? = null,
    val lastPlayedAt: String? = null,
)

/**
 * One scan's outcome. [authoritative] is true only when the snapshot is
 * complete and nothing was skipped; only an authoritative snapshot may delete
 * tracks missing from it (the desktop scan.Result.Authoritative rule).
 */
data class ScanOutcome(
    val tracks: List<ScannedTrack>,
    val authoritative: Boolean = true,
    val skipped: Int = 0,
    val truncated: Boolean = false,
    val reason: String = "",
)

/** Builds the library row for one scanned track with the deterministic id. */
fun ScannedTrack.toTrackEntity(sourceId: String, dateAdded: String): TrackEntity = TrackEntity(
    id = TrackIds.make(sourceId, filePathOrUrl),
    sourceId = sourceId,
    title = title.ifBlank { UNKNOWN_TITLE },
    artist = artist.ifBlank { UNKNOWN_ARTIST },
    album = album.ifBlank { UNKNOWN_ALBUM },
    duration = duration,
    trackNumber = trackNumber,
    discNumber = discNumber,
    year = year,
    genre = genre,
    bitrate = bitrate,
    sampleRate = sampleRate,
    fileFormat = fileFormat.ifBlank { "mp3" },
    filePathOrUrl = filePathOrUrl,
    fileSize = fileSize,
    etag = etag,
    lastModified = lastModified,
    coverArtPath = coverArtPath,
    coverArtUrl = coverArtUrl,
    lyrics = lyrics,
    isFavorite = isFavorite,
    dateAdded = this.dateAdded?.takeIf { it.isNotBlank() } ?: dateAdded,
    playCount = playCount ?: 0L,
    lastPlayedAt = lastPlayedAt,
)

/** True when the artist is missing or still the library placeholder. */
fun isPlaceholderArtist(artist: String?): Boolean {
    val value = artist?.trim().orEmpty()
    return value.isEmpty() || value == UNKNOWN_ARTIST
}

/**
 * True when the album is missing, a source placeholder ("WebDAV 曲库"/"夸克曲库")
 * or only an audio-quality tag — values the merge may replace with real metadata.
 */
fun isPlaceholderAlbum(album: String?): Boolean {
    val value = album?.trim().orEmpty()
    if (value.isEmpty() || value == UNKNOWN_ALBUM || value == WEBDAV_ALBUM || value == QUARK_ALBUM) return true
    return TitleParser.isNoiseAlbum(value)
}
