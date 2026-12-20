package com.halunhaku.tingyu.sources

import com.halunhaku.tingyu.data.db.TrackEntity

/**
 * Server-side write-back for a manual track/lyrics match on a remote
 * `tingyu_server` row:
 *
 *  1. `PATCH /api/v1/tracks/{id}` writes edited title/artist/album/cover URL
 *     and maps the returned full Track (including the new versioned cover URL)
 *     into Room immediately;
 *  2. when lyrics are requested, `PUT /api/v1/tracks/{id}/lyrics` writes them
 *     with `previous_lyrics` conflict protection and updates the persisted row.
 *
 * Kept as a standalone collaborator so the request order and persistence
 * semantics are unit-testable against MockWebServer without Room.
 */
internal object TingyuServerTrackMatchWriter {

    suspend fun apply(
        client: TingyuServerClient,
        track: TrackEntity,
        remoteId: String,
        title: String? = null,
        artist: String? = null,
        album: String? = null,
        coverUrl: String? = null,
        lyrics: String? = null,
        applyLyrics: Boolean = false,
        persist: suspend (TrackEntity) -> Unit,
    ): TrackEntity {
        val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() }
        val cleanArtist = artist?.trim()
        val cleanAlbum = album?.trim()
        val cleanCover = coverUrl?.trim()?.takeIf { it.isNotEmpty() }
        val patchRequested = cleanTitle != null || cleanArtist != null || cleanAlbum != null || cleanCover != null

        var updated = track
        if (patchRequested) {
            val remote = client.patchTrack(
                trackId = remoteId,
                title = cleanTitle,
                artist = cleanArtist,
                album = cleanAlbum,
                coverArtUrl = cleanCover,
            ).getOrThrow()
            updated = TingyuServerMapper.applyServerTrackUpdate(track, remote) { id, version ->
                client.coverUrl(id, version)
            }
            persist(updated)
        }

        if (applyLyrics) {
            val text = lyrics?.removePrefix("\uFEFF")?.trim().orEmpty()
            if (text.isNotEmpty() && text != updated.lyrics) {
                client.saveTrackLyrics(
                    trackId = remoteId,
                    lyrics = text,
                    previousLyrics = track.lyrics,
                ).getOrThrow()
                updated = updated.copy(lyrics = text)
                persist(updated)
            }
        }
        return updated
    }
}
