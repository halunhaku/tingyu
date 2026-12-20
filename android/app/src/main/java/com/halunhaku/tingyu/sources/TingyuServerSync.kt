package com.halunhaku.tingyu.sources

import android.content.Context
import android.util.Log
import com.halunhaku.tingyu.data.db.MusicSourceEntity
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.data.prefs.CredentialStore
import com.halunhaku.tingyu.data.repository.LibraryRepository
import com.halunhaku.tingyu.data.repository.RemoteSyncBridge
import com.halunhaku.tingyu.domain.model.ServerAiEnrichResponse
import com.halunhaku.tingyu.domain.model.ServerAiSettings
import com.halunhaku.tingyu.domain.model.ServerDeletePlaylistResponse
import com.halunhaku.tingyu.domain.model.ServerDeleteSourceResponse
import com.halunhaku.tingyu.domain.model.ServerInfo
import com.halunhaku.tingyu.domain.model.ServerJob
import com.halunhaku.tingyu.domain.model.ServerPlaylist
import com.halunhaku.tingyu.domain.model.ServerQuarkCookieResponse
import com.halunhaku.tingyu.domain.model.ServerQuarkFolder
import com.halunhaku.tingyu.domain.model.ServerSource
import com.halunhaku.tingyu.domain.model.SourceKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/**
 * Mapping between local Room playlists and the server's playlists.
 *
 * A remote playlist keeps its `pl-...` ID as the local Room primary key, so
 * syncing is idempotent. This store remembers which local playlists were
 * written by a server sync (and which local server source they belong to),
 * letting renames/deletes/track edits be mirrored without treating pure local
 * playlists as remote ones.
 */
interface PlaylistMappingStore {
    fun ownerOf(playlistId: String): String?
    fun setOwner(playlistId: String, localServerSourceId: String)
    fun removeOwner(playlistId: String)
    fun owners(): Map<String, String>
}

class InMemoryPlaylistMappingStore : PlaylistMappingStore {
    private val map = mutableMapOf<String, String>()
    override fun ownerOf(playlistId: String): String? = map[playlistId]
    override fun setOwner(playlistId: String, localServerSourceId: String) {
        map[playlistId] = localServerSourceId
    }
    override fun removeOwner(playlistId: String) {
        map.remove(playlistId)
    }
    override fun owners(): Map<String, String> = map.toMap()
}

/** SharedPreferences-backed mapping store (contains only IDs, no secrets). */
class PrefsPlaylistMappingStore(context: Context) : PlaylistMappingStore {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun ownerOf(playlistId: String): String? =
        prefs.getString(KEY_PREFIX + playlistId, null)?.takeIf { it.isNotBlank() }

    override fun setOwner(playlistId: String, localServerSourceId: String) {
        prefs.edit().putString(KEY_PREFIX + playlistId, localServerSourceId).apply()
    }

    override fun removeOwner(playlistId: String) {
        prefs.edit().remove(KEY_PREFIX + playlistId).apply()
    }

    override fun owners(): Map<String, String> = prefs.all.mapNotNull { (key, value) ->
        if (!key.startsWith(KEY_PREFIX) || value !is String || value.isBlank()) return@mapNotNull null
        key.removePrefix(KEY_PREFIX) to value
    }.toMap()

    companion object {
        const val PREFS_NAME = "tingyu_server_sync"
        const val KEY_PREFIX = "playlist_owner:"
    }
}

/**
 * Remote Tingyu Server manager and bidirectional library sync.
 *
 * - Provides typed wrappers over [TingyuServerClient] for a local
 *   `tingyu_server` source (its base URL lives in `webdav_url`, its token in
 *   [CredentialStore]).
 * - Implements [RemoteSyncBridge] so local favorite / playlist / lyric edits
 *   are echoed to the server asynchronously (never blocking local writes).
 * - Pulls remote playlists into Room on every library sync using stable IDs.
 * - Reports remote playback counts/durations fire-and-forget.
 */
class TingyuServerSync(
    private val repository: LibraryRepository,
    private val credentialStore: CredentialStore,
    httpClient: OkHttpClient,
    longHttpClient: OkHttpClient = httpClient,
    private val playlistMappings: PlaylistMappingStore = InMemoryPlaylistMappingStore(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val logger: (String, Throwable?) -> Unit = { message, error ->
        Log.w(TAG, message, error)
    },
) : RemoteSyncBridge {

    private val clientBase = TingyuServerClient(httpClient, longHttp = longHttpClient)

    // ---- Client resolution ------------------------------------------------

    private suspend fun clientForSource(localSourceId: String): TingyuServerClient {
        val source = repository.getSource(localSourceId)
            ?: throw SourceOperationException(SourceErrorKind.NOT_FOUND, "来源不存在：$localSourceId")
        return clientFor(source)
    }

    private suspend fun clientFor(source: MusicSourceEntity): TingyuServerClient {
        if (SourceKind.fromWire(source.kind) != SourceKind.TINGYU_SERVER) {
            throw SourceOperationException(SourceErrorKind.OTHER, "该来源不是听屿服务端")
        }
        val baseUrl = source.webdavUrl?.trim().orEmpty()
        if (baseUrl.isEmpty()) {
            throw SourceOperationException(SourceErrorKind.OTHER, SourceErrorMessages.TINGYU_SERVER_BLANK_URL)
        }
        val token = credentialStore.getTingyuServerToken(source.id)
            ?: throw SourceOperationException(SourceErrorKind.AUTH, SourceErrorMessages.TINGYU_SERVER_TOKEN_MISSING)
        return clientBase.configured(baseUrl, token)
    }

    // ---- System / overview -------------------------------------------------

    suspend fun getInfo(localSourceId: String): Result<ServerInfo> = sourceResult {
        clientForSource(localSourceId).getInfo().getOrThrow()
    }

    // ---- Remote sources ----------------------------------------------------

    suspend fun listSources(localSourceId: String): Result<List<ServerSource>> = sourceResult {
        clientForSource(localSourceId).listSources().getOrThrow()
    }

    suspend fun addLocalSource(
        localSourceId: String,
        path: String,
        name: String = "",
    ): Result<ServerSource> = sourceResult {
        clientForSource(localSourceId).addLocalSource(path, name).getOrThrow()
    }

    suspend fun addWebDavSource(
        localSourceId: String,
        url: String,
        username: String,
        password: String,
        rootPath: String = "",
        name: String = "",
    ): Result<ServerSource> = sourceResult {
        clientForSource(localSourceId)
            .addWebDavSource(url, username, password, rootPath, name)
            .getOrThrow()
    }

    suspend fun deleteSource(
        localSourceId: String,
        remoteSourceId: String,
    ): Result<ServerDeleteSourceResponse> = sourceResult {
        clientForSource(localSourceId).deleteSource(remoteSourceId).getOrThrow()
    }

    suspend fun triggerScan(
        localSourceId: String,
        remoteSourceId: String? = null,
    ): Result<ServerJob> = sourceResult {
        clientForSource(localSourceId).triggerScan(remoteSourceId).getOrThrow()
    }

    suspend fun getJob(localSourceId: String, jobId: String): Result<ServerJob> = sourceResult {
        clientForSource(localSourceId).getJob(jobId).getOrThrow()
    }

    suspend fun listJobs(
        localSourceId: String,
        status: String? = null,
        type: String? = null,
    ): Result<List<ServerJob>> = sourceResult {
        clientForSource(localSourceId).listJobs(status = status, type = type).getOrThrow()
    }

    suspend fun cancelJob(localSourceId: String, jobId: String): Result<ServerJob> = sourceResult {
        clientForSource(localSourceId).cancelJob(jobId).getOrThrow()
    }

    // ---- Remote Quark ------------------------------------------------------

    suspend fun pushQuarkCookie(
        localSourceId: String,
        cookie: String,
        remoteSourceId: String? = null,
    ): Result<ServerQuarkCookieResponse> = sourceResult {
        clientForSource(localSourceId).pushQuarkCookie(cookie, remoteSourceId).getOrThrow()
    }

    suspend fun listQuarkFolders(
        localSourceId: String,
        remoteSourceId: String,
        parentFid: String = "0",
    ): Result<List<ServerQuarkFolder>> = sourceResult {
        clientForSource(localSourceId).listQuarkFolders(remoteSourceId, parentFid).getOrThrow()
    }

    suspend fun saveQuarkFolder(
        localSourceId: String,
        remoteSourceId: String,
        folderFid: String,
        folderPath: String = "",
        name: String = "",
    ): Result<ServerSource> = sourceResult {
        clientForSource(localSourceId)
            .saveQuarkFolder(remoteSourceId, folderFid, folderPath, name)
            .getOrThrow()
    }

    // ---- Remote AI ---------------------------------------------------------

    suspend fun getAiSettings(localSourceId: String): Result<ServerAiSettings> = sourceResult {
        clientForSource(localSourceId).getAiSettings().getOrThrow()
    }

    suspend fun updateAiSettings(
        localSourceId: String,
        enabled: Boolean,
        preset: String,
        baseUrl: String,
        model: String,
        apiKey: String? = null,
    ): Result<ServerAiSettings> = sourceResult {
        clientForSource(localSourceId)
            .updateAiSettings(enabled, preset, baseUrl, model, apiKey)
            .getOrThrow()
    }

    suspend fun enrichTrackAi(
        localSourceId: String,
        remoteTrackId: String,
        apply: Boolean = true,
    ): Result<ServerAiEnrichResponse> = sourceResult {
        clientForSource(localSourceId).enrichTrackAi(remoteTrackId, apply).getOrThrow()
    }

    suspend fun startBatchAiEnrich(
        localSourceId: String,
        tagsOnly: Boolean = false,
        limit: Int = 0,
    ): Result<ServerJob> = sourceResult {
        clientForSource(localSourceId).startBatchAiEnrich(tagsOnly, limit).getOrThrow()
    }

    // ---- Playback report ---------------------------------------------------

    /** Fire-and-forget remote play report; throws on failure for the caller to swallow. */
    suspend fun reportPlayed(track: TrackEntity, durationMs: Long) {
        val source = repository.getSource(track.sourceId) ?: return
        val remoteId = TingyuServerMapper.toRemoteTrackId(track, source.kind) ?: return
        clientFor(source).reportPlayed(remoteId, durationMs).getOrThrow()
    }

    suspend fun reportPlayed(trackId: String, durationMs: Long) {
        val track = repository.getTrack(trackId) ?: return
        reportPlayed(track, durationMs)
    }

    // ---- Playlist pull sync ------------------------------------------------

    /**
     * Pulls all remote playlists and their ordered tracks into Room using the
     * remote playlist ID as the stable local ID. Local-only playlists are
     * never touched. Playlists that disappear from the server simply lose
     * their owner mapping (they stay locally as normal local playlists).
     */
    suspend fun syncPlaylists(
        source: MusicSourceEntity,
        providedClient: TingyuServerClient? = null,
    ) {
        if (SourceKind.fromWire(source.kind) != SourceKind.TINGYU_SERVER) return
        val client = providedClient ?: clientFor(source)
        val summaries = client.listPlaylists().getOrThrow()
        val remoteIds = summaries.map { it.id }.toSet()
        val existingTrackIds = repository.getTracksBySource(source.id).map { it.id }.toSet()

        for (summary in summaries) {
            if (summary.id.isBlank()) continue
            val detail = client.getPlaylist(summary.id).getOrThrow()
            val localPlaylist = TingyuServerMapper.toLocalPlaylist(
                ServerPlaylist(
                    id = summary.id,
                    name = detail.name.ifBlank { summary.name },
                    createdAt = detail.createdAt.ifBlank { summary.createdAt },
                    trackCount = detail.trackCount,
                ),
            )
            repository.applyRemotePlaylist(localPlaylist)
            val localTrackIds = TingyuServerMapper.toLocalPlaylistTrackIds(
                remoteTracks = detail.tracks,
                localSourceId = source.id,
                exists = { it in existingTrackIds },
            )
            repository.replaceRemotePlaylistItems(localPlaylist.id, localTrackIds)
            playlistMappings.setOwner(localPlaylist.id, source.id)
        }

        for ((playlistId, owner) in playlistMappings.owners()) {
            if (owner == source.id && playlistId !in remoteIds) {
                // The remote playlist was deleted: drop its local mirror and
                // mapping instead of leaving a ghost playlist behind.
                repository.deleteRemoteMirrorPlaylist(playlistId)
                playlistMappings.removeOwner(playlistId)
            }
        }
    }

    // ---- RemoteSyncBridge (fire-and-forget write-back) ---------------------

    override fun onFavoriteChanged(track: TrackEntity, favorite: Boolean) {
        launchSilently("收藏回传") {
            val source = repository.getSource(track.sourceId) ?: return@launchSilently
            val remoteId = TingyuServerMapper.toRemoteTrackId(track, source.kind) ?: return@launchSilently
            clientFor(source).setFavorite(remoteId, favorite).getOrThrow()
        }
    }

    override fun playlistOwnerSourceId(playlistId: String): String? =
        playlistMappings.ownerOf(playlistId)

    override fun onLyricsSaved(trackId: String, lyrics: String?, previousLyrics: String?) {
        val text = lyrics?.takeIf { it.isNotBlank() } ?: return
        launchSilently("歌词回传") {
            val track = repository.getTrack(trackId) ?: return@launchSilently
            val source = repository.getSource(track.sourceId) ?: return@launchSilently
            val remoteId = TingyuServerMapper.toRemoteTrackId(track, source.kind) ?: return@launchSilently
            val client = clientFor(source)
            val result = runCatching {
                client.saveTrackLyrics(remoteId, text, previousLyrics = previousLyrics).getOrThrow()
            }
            val error = result.exceptionOrNull()
            if (error != null && isLyricsConflict(error)) {
                logger(
                    "歌词回传冲突（409 lyrics_conflict）：服务端歌词已被修改，本地修改未覆盖服务端；正在重新拉取服务端歌词",
                    error,
                )
                runCatching { client.getTrackLyrics(remoteId).getOrThrow().lyrics }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?.let { remoteLyrics ->
                        repository.updateLyrics(trackId, remoteLyrics, syncRemote = false)
                    }
                return@launchSilently
            }
            result.getOrThrow()
        }
    }

    private fun isLyricsConflict(error: Throwable): Boolean {
        val sourceError = error as? SourceOperationException
        if (sourceError?.code == "lyrics_conflict") return true
        val message = error.message.orEmpty()
        return message.contains("lyrics_conflict", ignoreCase = true) ||
            (message.contains("歌词") && message.contains("冲突"))
    }

    override fun onPlaylistRenamed(playlistId: String, newName: String) {
        val owner = playlistMappings.ownerOf(playlistId) ?: return
        launchSilently("歌单重命名回传") {
            clientForSource(owner).renamePlaylist(playlistId, newName).getOrThrow()
        }
    }

    override fun onPlaylistDeleted(playlistId: String) {
        val owner = playlistMappings.ownerOf(playlistId) ?: return
        launchSilently("歌单删除回传") {
            try {
                clientForSource(owner).deletePlaylist(playlistId).getOrThrow()
            } finally {
                playlistMappings.removeOwner(playlistId)
            }
        }
    }

    override fun onPlaylistTracksAdded(playlistId: String, trackIds: List<String>) {
        if (trackIds.isEmpty()) return
        val owner = playlistMappings.ownerOf(playlistId) ?: return
        launchSilently("歌单加歌回传") {
            val remoteIds = mutableListOf<String>()
            for (trackId in trackIds) {
                val track = repository.getTrack(trackId) ?: continue
                val remoteId = remoteIdForLocalTrack(track) ?: continue
                remoteIds.add(remoteId)
            }
            if (remoteIds.isEmpty()) return@launchSilently
            clientForSource(owner).addTracksToPlaylist(playlistId, remoteIds).getOrThrow()
        }
    }

    override fun onPlaylistItemRemoved(playlistId: String, trackId: String, position: Int) {
        val owner = playlistMappings.ownerOf(playlistId) ?: return
        launchSilently("歌单移歌回传") {
            val track = repository.getTrack(trackId) ?: return@launchSilently
            val remoteId = remoteIdForLocalTrack(track) ?: return@launchSilently
            val client = clientForSource(owner)
            val withPosition = client.removeTrackFromPlaylist(playlistId, remoteId, position)
            if (withPosition.isFailure &&
                (withPosition.exceptionOrNull() as? SourceOperationException)?.kind == SourceErrorKind.NOT_FOUND
            ) {
                client.removeTrackFromPlaylist(playlistId, remoteId).getOrThrow()
            } else {
                withPosition.getOrThrow()
            }
        }
    }

    override fun onPlaylistMoved(playlistId: String, orderedTrackIds: List<String>) {
        val owner = playlistMappings.ownerOf(playlistId) ?: return
        launchSilently("歌单排序回传") {
            val remoteIds = mutableListOf<String>()
            for (trackId in orderedTrackIds) {
                val track = repository.getTrack(trackId) ?: continue
                val remoteId = remoteIdForLocalTrack(track) ?: continue
                remoteIds.add(remoteId)
            }
            // Only mirror a reorder when every local row maps to a server track;
            // otherwise the server's multiset check would reject the order.
            if (remoteIds.size != orderedTrackIds.size) return@launchSilently
            clientForSource(owner).reorderPlaylist(playlistId, remoteIds).getOrThrow()
        }
    }

    private suspend fun remoteIdForLocalTrack(track: TrackEntity): String? {
        val kind = repository.getSource(track.sourceId)?.kind
        return TingyuServerMapper.toRemoteTrackId(track, kind)
    }

    private fun launchSilently(label: String, block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logger("听屿服务端$label 失败：${e.message ?: "未知错误"}", e)
            }
        }
    }

    companion object {
        private const val TAG = "TingyuServerSync"
    }
}
