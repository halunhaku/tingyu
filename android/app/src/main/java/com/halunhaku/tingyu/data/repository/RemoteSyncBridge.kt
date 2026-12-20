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

    /**
     * Registers a newly created playlist. When [ownerServerSourceId] is
     * non-null the playlist belongs to that `tingyu_server` source and should
     * be mirrored (its remote row was already created through
     * [createServerPlaylist] so the local ID is the server ID).
     */
    fun onPlaylistCreated(playlistId: String, ownerServerSourceId: String? = null)

    /**
     * Creates a server-side playlist ahead of local insertion so the local
     * mirror can reuse the server's stable `pl-...` ID. Returns `null` when
     * the bridge does not support owned playlists.
     */
    suspend fun createServerPlaylist(
        ownerServerSourceId: String,
        name: String,
    ): Result<String>? = null
}
