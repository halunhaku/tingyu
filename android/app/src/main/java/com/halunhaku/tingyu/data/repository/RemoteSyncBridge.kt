package com.halunhaku.tingyu.data.repository

import com.halunhaku.tingyu.data.db.TrackEntity

/**
 * Fire-and-forget hooks the repository calls after local writes so a mapped
 * `tingyu_server` library can mirror them back to the remote server. Every
 * hook must return immediately (implementations launch their own coroutine)
 * and must never affect the local write result.
 */
interface RemoteSyncBridge {
    fun onFavoriteChanged(track: TrackEntity, favorite: Boolean)

    fun onLyricsSaved(trackId: String, lyrics: String?, previousLyrics: String?)

    /**
     * Local `tingyu_server` source ID owning this mirrored playlist, or null
     * for playlists that are purely local (or not mapped to a server source).
     */
    fun playlistOwnerSourceId(playlistId: String): String?

    fun onPlaylistRenamed(playlistId: String, newName: String)

    fun onPlaylistDeleted(playlistId: String)

    fun onPlaylistTracksAdded(playlistId: String, trackIds: List<String>)

    fun onPlaylistItemRemoved(playlistId: String, trackId: String, position: Int)

    fun onPlaylistMoved(playlistId: String, orderedTrackIds: List<String>)
}
