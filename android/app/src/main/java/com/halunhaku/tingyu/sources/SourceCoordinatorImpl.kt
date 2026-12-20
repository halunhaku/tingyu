package com.halunhaku.tingyu.sources

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.halunhaku.tingyu.data.db.MusicSourceEntity
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.data.prefs.CredentialStore
import com.halunhaku.tingyu.data.repository.LibraryRepository
import com.halunhaku.tingyu.data.repository.Timestamps
import com.halunhaku.tingyu.data.repository.epochMicros
import com.halunhaku.tingyu.domain.model.LyricsCandidate
import com.halunhaku.tingyu.domain.model.ServerAiEnrichSuggestion
import com.halunhaku.tingyu.domain.model.QuarkFolderEntry
import com.halunhaku.tingyu.domain.model.QuarkQrPollResult
import com.halunhaku.tingyu.domain.model.QuarkQrSession
import com.halunhaku.tingyu.domain.model.ServerInfo
import com.halunhaku.tingyu.domain.model.ServerJob
import com.halunhaku.tingyu.domain.model.SourceCoordinator
import com.halunhaku.tingyu.domain.model.SourceKind
import com.halunhaku.tingyu.domain.model.StreamSpec
import com.halunhaku.tingyu.domain.model.SyncProgress
import com.halunhaku.tingyu.data.db.UNKNOWN_ALBUM
import java.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/**
 * Real [SourceCoordinator] over SAF, WebDAV, Quark and remote Tingyu Server.
 *
 * Sync semantics follow the desktop client's internal/sources/sync.go:
 *  - only an authoritative snapshot (complete, nothing skipped) may delete
 *    tracks missing from it;
 *  - a cancelled or truncated scan keeps every unscanned track and still
 *    writes the tracks it did find;
 *  - the merge overwrites file facts only and keeps user assets (favourite,
 *    lyrics, play stats, date added, covers unless the old value was blank);
 *  - credentials live in [CredentialStore]; a rotated Quark cookie is written
 *    back immediately.
 */
class SourceCoordinatorImpl(
    context: Context,
    private val repository: LibraryRepository,
    private val credentialStore: CredentialStore,
    httpClient: OkHttpClient,
    private val clock: Clock = Clock.systemUTC(),
    private val webDavClient: WebDavClient = WebDavClient(httpClient),
    private val quarkClient: QuarkClient = QuarkClient(httpClient),
    private val tingyuServerClient: TingyuServerClient = TingyuServerClient(httpClient),
    private val coverCache: CoverCache = CoverCache(context),
    private val localSafScanner: LocalSafScanner = LocalSafScanner(context, coverCache),
    private val serverSync: TingyuServerSync? = null,
    private val playlistMappings: PlaylistMappingStore = InMemoryPlaylistMappingStore(),
    private val onServerSourcesChanged: () -> Unit = {},
    private val onTingyuServerUpdated: () -> Unit = {},
) : SourceCoordinator {

    private val appContext: Context = context.applicationContext ?: context

    private val _syncProgress = MutableStateFlow<Map<String, SyncProgress>>(emptyMap())
    override val syncProgress: StateFlow<Map<String, SyncProgress>> = _syncProgress.asStateFlow()

    // ---- Local SAF --------------------------------------------------------

    override suspend fun addLocalSource(name: String, treeUri: String): Result<MusicSourceEntity> = sourceResult {
        val trimmedUri = treeUri.trim()
        if (trimmedUri.isEmpty()) {
            throw SourceOperationException(SourceErrorKind.OTHER, "请选择本地音乐文件夹")
        }
        try {
            appContext.contentResolver.takePersistableUriPermission(
                Uri.parse(trimmedUri),
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (_: Exception) {
            // The document picker normally grants persistable permission
            // already; failing here must not stop the source from being added.
        }
        val entity = MusicSourceEntity(
            id = nextSourceId(SourceKind.LOCAL),
            name = name.trim().ifEmpty { "本地音乐" },
            kind = SourceKind.LOCAL.wireValue,
            localFolderPath = trimmedUri,
            localBookmark = trimmedUri,
        )
        repository.addSource(entity)
    }

    // ---- WebDAV -----------------------------------------------------------

    override suspend fun testWebDav(
        url: String,
        username: String,
        password: String,
        rootPath: String,
    ): Result<Unit> = webDavClient.testConnection(url, username, password, rootPath)

    override suspend fun addWebDavSource(
        name: String,
        url: String,
        username: String,
        password: String,
        rootPath: String,
    ): Result<MusicSourceEntity> = sourceResult {
        webDavClient.testConnection(url, username, password, rootPath).getOrThrow()
        val id = nextSourceId(SourceKind.WEBDAV)
        val entity = MusicSourceEntity(
            id = id,
            name = name.trim().ifEmpty { "WebDAV" },
            kind = SourceKind.WEBDAV.wireValue,
            webdavUrl = url.trim(),
            webdavUsername = username.trim(),
            webdavRootPath = rootPath.trim(),
        )
        val stored = repository.addSource(entity)
        credentialStore.saveWebDavPassword(id, password)
        stored
    }

    // ---- Quark ------------------------------------------------------------

    override suspend fun startQuarkQrLogin(): Result<QuarkQrSession> = quarkClient.startQrLogin()

    override suspend fun pollQuarkQrLogin(token: String): QuarkQrPollResult = quarkClient.pollQrLogin(token)

    override suspend fun validateQuarkCookie(cookie: String): Result<String> = quarkClient.validateCookie(cookie)

    override suspend fun listQuarkFolders(cookie: String, parentFid: String): Result<List<QuarkFolderEntry>> =
        quarkClient.listFolder(cookie = cookie, parentFid = parentFid).map { listing ->
            listing.items.map { item ->
                QuarkFolderEntry(fid = item.fid, name = item.name, isDir = item.isDir)
            }
        }

    override suspend fun addQuarkSource(
        name: String,
        cookie: String,
        accountName: String?,
        folderFid: String,
        folderPath: String,
    ): Result<MusicSourceEntity> = sourceResult {
        val trimmedCookie = cookie.trim()
        if (trimmedCookie.isEmpty() || QuarkCookieJar.parse(trimmedCookie).isEmpty()) {
            throw SourceOperationException(SourceErrorKind.AUTH, SourceErrorMessages.QUARK_COOKIE_FORMAT)
        }
        val id = nextSourceId(SourceKind.QUARK)
        val entity = MusicSourceEntity(
            id = id,
            name = name.trim().ifEmpty { "夸克网盘" },
            kind = SourceKind.QUARK.wireValue,
            quarkFolderFid = folderFid.trim().ifEmpty { "0" },
            quarkFolderPath = folderPath.trim().ifEmpty { "/" },
            quarkAccountName = accountName?.trim()?.takeIf { it.isNotEmpty() },
        )
        val stored = repository.addSource(entity)
        credentialStore.saveQuarkCookie(id, trimmedCookie)
        stored
    }

    /**
     * Lets the playback layer hand rotated Set-Cookie headers back to the
     * stored Quark session, so a `__puus` rotation observed while streaming is
     * persisted for the next resolve or scan.
     */
    suspend fun onQuarkSetCookie(sourceId: String, setCookies: List<String>) {
        if (setCookies.isEmpty()) return
        val current = credentialStore.getQuarkCookie(sourceId) ?: return
        val manager = QuarkCookieManager(current)
        if (manager.mergeSetCookie(setCookies)) {
            credentialStore.saveQuarkCookie(sourceId, manager.header())
        }
    }

    // ---- Tingyu Server ----------------------------------------------------

    override suspend fun testTingyuServer(baseUrl: String, token: String): Result<ServerInfo> =
        sourceResult {
            val normalized = TingyuServerClient.normalizeBaseUrl(baseUrl)
            val trimmedToken = token.trim()
            if (trimmedToken.isEmpty()) {
                throw SourceOperationException(
                    SourceErrorKind.AUTH,
                    SourceErrorMessages.TINGYU_SERVER_UNAUTHORIZED,
                )
            }
            tingyuServerClient.configured(normalized, trimmedToken).getInfo().getOrThrow()
        }

    override suspend fun addTingyuServerSource(
        name: String,
        baseUrl: String,
        token: String,
    ): Result<MusicSourceEntity> = sourceResult {
        val normalized = TingyuServerClient.normalizeBaseUrl(baseUrl)
        val trimmedToken = token.trim()
        if (trimmedToken.isEmpty()) {
            throw SourceOperationException(
                SourceErrorKind.AUTH,
                SourceErrorMessages.TINGYU_SERVER_UNAUTHORIZED,
            )
        }
        // Verify connectivity and the bearer token before creating the source.
        tingyuServerClient.configured(normalized, trimmedToken).getInfo().getOrThrow()
        val id = nextSourceId(SourceKind.TINGYU_SERVER)
        val host = normalized.toHttpUrlOrNull()?.host.orEmpty()
        val entity = MusicSourceEntity(
            id = id,
            name = name.trim().ifEmpty { host.ifEmpty { "听屿服务端" } },
            kind = SourceKind.TINGYU_SERVER.wireValue,
            // The shared 4-table schema has no dedicated base_url column; the
            // WebDAV URL column carries the server root for this source kind.
            webdavUrl = normalized,
        )
        val stored = repository.addSource(entity)
        credentialStore.saveTingyuServerToken(id, trimmedToken)
        onServerSourcesChanged()
        stored
    }

    override suspend fun updateTingyuServerSource(
        sourceId: String,
        baseUrl: String,
        token: String?,
    ): Result<MusicSourceEntity> = sourceResult {
        val source = repository.getSource(sourceId)
            ?: throw SourceOperationException(SourceErrorKind.NOT_FOUND, "来源不存在：$sourceId")
        if (SourceKind.fromWire(source.kind) != SourceKind.TINGYU_SERVER) {
            throw SourceOperationException(SourceErrorKind.OTHER, "该来源不是听屿服务端")
        }
        val existingToken = credentialStore.getTingyuServerToken(sourceId)
        val plan = TingyuServerSourceEditor.plan(baseUrl, token, existingToken)
        tingyuServerClient.configured(plan.normalizedUrl, plan.token).getInfo().getOrThrow()
        val updated = source.copy(webdavUrl = plan.normalizedUrl)
        repository.addSource(updated)
        if (plan.tokenRotated) {
            credentialStore.saveTingyuServerToken(sourceId, plan.token)
        }
        onServerSourcesChanged()
        onTingyuServerUpdated()
        updated
    }

    override suspend fun enrichRemoteTrack(
        track: TrackEntity,
        title: String?,
        artist: String?,
        album: String?,
    ): Result<TrackEntity> = sourceResult {
        val (source, client, remoteId) = remoteTrackContext(track)
        val response = client.enrichTrack(remoteId, title, artist, album).getOrThrow()
        val updated = TingyuServerMapper.applyServerTrackUpdate(track, response.track) { id, version ->
            client.coverUrl(id, version)
        }
        repository.upsertTracks(listOf(updated))
        updated
    }

    override suspend fun enrichRemoteTrackAi(track: TrackEntity): Result<TrackEntity> = sourceResult {
        val (_, client, remoteId) = remoteTrackContext(track)
        val response = client.enrichTrackAi(remoteId, apply = true).getOrThrow()
        if (response.applied == false) {
            return@sourceResult track
        }
        val remoteTrack = client.getTrack(remoteId).getOrThrow()
        val updated = TingyuServerMapper.applyServerTrackUpdate(track, remoteTrack) { id, version ->
            client.coverUrl(id, version)
        }
        repository.upsertTracks(listOf(updated))
        updated
    }

    override suspend fun previewRemoteAiSuggestion(track: TrackEntity): Result<ServerAiEnrichSuggestion> = sourceResult {
        val (_, client, remoteId) = remoteTrackContext(track)
        val response = client.enrichTrackAi(remoteId, apply = false).getOrThrow()
        val suggestion = response.suggestion
            ?: throw SourceOperationException(SourceErrorKind.OTHER, "AI 没有返回可用的歌曲信息")
        if (suggestion.title.isBlank() && suggestion.artist.isBlank() && suggestion.album.isBlank()) {
            throw SourceOperationException(SourceErrorKind.OTHER, "AI 没有返回可用的歌曲信息")
        }
        suggestion
    }

    override suspend fun updateRemoteTrack(
        track: TrackEntity,
        title: String?,
        artist: String?,
        album: String?,
        coverArtUrl: String?,
    ): Result<TrackEntity> = sourceResult {
        val (_, client, remoteId) = remoteTrackContext(track)
        val remoteTrack = client.patchTrack(remoteId, title, artist, album, coverArtUrl).getOrThrow()
        val updated = TingyuServerMapper.applyServerTrackUpdate(track, remoteTrack) { id, version ->
            client.coverUrl(id, version)
        }
        repository.upsertTracks(listOf(updated))
        updated
    }

    override suspend fun searchRemoteLyrics(
        track: TrackEntity,
        includeText: Boolean,
        title: String,
        artist: String,
        album: String?,
        durationMs: Long,
    ): Result<List<LyricsCandidate>> = sourceResult {
        val (_, client, _) = remoteTrackContext(track)
        val queryAlbum = album
            ?.takeIf { it.isNotBlank() && it != UNKNOWN_ALBUM }
            ?.trim()
            .orEmpty()
        val response = client.searchLyrics(
            title = title.trim(),
            artist = artist.trim(),
            album = queryAlbum,
            durationMs = durationMs,
            includeText = includeText,
        ).getOrThrow()
        response.items.map(TingyuServerMapper::toLyricsCandidate)
    }

    override suspend fun applyTrackMatch(
        track: TrackEntity,
        title: String?,
        artist: String?,
        album: String?,
        coverUrl: String?,
        lyrics: String?,
        applyLyrics: Boolean,
    ): Result<TrackEntity> = sourceResult {
        val source = repository.getSource(track.sourceId)
        val kind = source?.let { SourceKind.fromWire(it.kind) }
        if (kind == SourceKind.TINGYU_SERVER) {
            val (_, client, remoteId) = remoteTrackContext(track)
            TingyuServerTrackMatchWriter.apply(
                client = client,
                track = track,
                remoteId = remoteId,
                title = title,
                artist = artist,
                album = album,
                coverUrl = coverUrl,
                lyrics = lyrics,
                applyLyrics = applyLyrics,
                persist = { updated -> repository.upsertTracks(listOf(updated)) },
            )
        } else {
            repository.applyLocalTrackMatch(
                id = track.id,
                title = title,
                artist = artist,
                album = album,
                coverArtUrl = coverUrl,
                lyrics = lyrics,
                applyLyrics = applyLyrics,
            ) ?: throw SourceOperationException(SourceErrorKind.NOT_FOUND, "曲目不存在：${track.id}")
        }
    }

    private suspend fun remoteTrackContext(
        track: TrackEntity,
    ): Triple<MusicSourceEntity, TingyuServerClient, String> {
        val source = repository.getSource(track.sourceId)
            ?: throw SourceOperationException(SourceErrorKind.NOT_FOUND, "来源不存在：${track.sourceId}")
        if (SourceKind.fromWire(source.kind) != SourceKind.TINGYU_SERVER) {
            throw SourceOperationException(SourceErrorKind.OTHER, "该曲目不是听屿服务端曲目")
        }
        val remoteId = track.filePathOrUrl.trim()
        if (remoteId.isEmpty()) {
            throw SourceOperationException(SourceErrorKind.OTHER, "曲目缺少远程 ID")
        }
        return Triple(source, tingyuServerClientFor(source), remoteId)
    }

    override suspend fun fetchRemoteLyrics(track: TrackEntity): Result<String?> = sourceResult {
        val source = repository.getSource(track.sourceId) ?: return@sourceResult null
        if (SourceKind.fromWire(source.kind) != SourceKind.TINGYU_SERVER) return@sourceResult null
        val remoteId = track.filePathOrUrl.trim()
        if (remoteId.isEmpty()) return@sourceResult null
        val client = tingyuServerClientFor(source)
        client.getTrackLyrics(remoteId).getOrThrow().lyrics.takeIf { it.isNotBlank() }
    }

    override suspend fun triggerRemoteScan(sourceId: String): Result<ServerJob> = sourceResult {
        val source = repository.getSource(sourceId)
            ?: throw SourceOperationException(SourceErrorKind.NOT_FOUND, "来源不存在：$sourceId")
        if (SourceKind.fromWire(source.kind) != SourceKind.TINGYU_SERVER) {
            throw SourceOperationException(SourceErrorKind.OTHER, "该来源不是听屿服务端")
        }
        tingyuServerClientFor(source).triggerScan().getOrThrow()
    }

    override suspend fun matchRemoteLyrics(track: TrackEntity): Result<String?> = sourceResult {
        val source = repository.getSource(track.sourceId)
            ?: throw SourceOperationException(SourceErrorKind.NOT_FOUND, "来源不存在：${track.sourceId}")
        if (SourceKind.fromWire(source.kind) != SourceKind.TINGYU_SERVER) {
            throw SourceOperationException(SourceErrorKind.OTHER, "该曲目不是听屿服务端曲目")
        }
        val remoteId = track.filePathOrUrl.trim()
        if (remoteId.isEmpty()) {
            throw SourceOperationException(SourceErrorKind.OTHER, "曲目缺少远程 ID")
        }
        val result = tingyuServerClientFor(source).matchTrackLyrics(remoteId).getOrThrow()
        if (result.changed && result.lyrics.isNotBlank()) {
            // The server already wrote the lyrics; do not echo them back.
            repository.updateLyrics(track.id, result.lyrics, syncRemote = false)
        }
        result.lyrics.takeIf { it.isNotBlank() }
    }

    private suspend fun tingyuServerClientFor(source: MusicSourceEntity): TingyuServerClient {
        val baseUrl = source.webdavUrl?.trim().orEmpty()
        if (baseUrl.isEmpty()) {
            throw SourceOperationException(
                SourceErrorKind.OTHER,
                SourceErrorMessages.TINGYU_SERVER_BLANK_URL,
            )
        }
        val token = credentialStore.getTingyuServerToken(source.id)
            ?: throw SourceOperationException(
                SourceErrorKind.AUTH,
                SourceErrorMessages.TINGYU_SERVER_TOKEN_MISSING,
            )
        return tingyuServerClient.configured(baseUrl, token)
    }

    // ---- Sync -------------------------------------------------------------

    override suspend fun syncSource(sourceId: String): Result<Int> {
        val source = repository.getSource(sourceId)
            ?: return Result.failure(
                SourceOperationException(SourceErrorKind.NOT_FOUND, "来源不存在：$sourceId"),
            )
        publishProgress(SyncProgress(sourceId = sourceId, running = true, message = "正在同步…"))
        repository.updateSourceSync(
            id = sourceId,
            status = STATUS_SYNCING,
            lastSyncedAt = source.lastSyncedAt,
            trackCount = source.trackCount,
        )
        return try {
            if (SourceKind.fromWire(source.kind) == SourceKind.TINGYU_SERVER) {
                // Replay offline write-backs before pulling so server rows do
                // not overwrite local unsynced edits.
                try {
                    serverSync?.flushOutbox(sourceId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Pull sync still attempts; merge preserves pending favorites.
                }
            }
            val outcome = scanSource(source)
            val counts = mergeScanned(source, outcome)
            if (SourceKind.fromWire(source.kind) == SourceKind.TINGYU_SERVER) {
                syncRemotePlaylistsBestEffort(source)
            }
            val status = syncStatusText(outcome, counts)
            repository.updateSourceSync(
                id = sourceId,
                status = status,
                lastSyncedAt = Timestamps.nowUtcMicros(clock),
                trackCount = counts.count,
            )
            publishProgress(
                SyncProgress(
                    sourceId = sourceId,
                    running = false,
                    scanned = outcome.tracks.size,
                    total = outcome.tracks.size,
                    message = status,
                ),
            )
            Result.success(counts.count)
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                repository.updateSourceSync(
                    id = sourceId,
                    status = STATUS_CANCELLED,
                    lastSyncedAt = source.lastSyncedAt,
                    trackCount = source.trackCount,
                )
                publishProgress(
                    SyncProgress(
                        sourceId = sourceId,
                        running = false,
                        message = STATUS_CANCELLED,
                    ),
                )
            }
            throw e
        } catch (e: Exception) {
            val message = e.message?.takeIf { it.isNotBlank() } ?: "同步失败"
            repository.updateSourceSync(
                id = sourceId,
                status = message,
                lastSyncedAt = source.lastSyncedAt,
                trackCount = source.trackCount,
            )
            publishProgress(SyncProgress(sourceId = sourceId, running = false, message = message))
            Result.failure(e)
        }
    }

    private suspend fun syncRemotePlaylistsBestEffort(source: MusicSourceEntity) {
        val sync = serverSync ?: return
        try {
            sync.syncPlaylists(source)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Playlist mirroring is secondary: a failure must not fail the
            // track sync that already succeeded.
        }
    }

    private suspend fun scanSource(source: MusicSourceEntity): ScanOutcome {
        val sourceId = source.id
        return when (SourceKind.fromWire(source.kind)) {
            SourceKind.LOCAL -> {
                val treeUri = source.localBookmark?.takeIf { it.isNotBlank() }
                    ?: source.localFolderPath?.takeIf { it.isNotBlank() }
                    ?: throw SourceOperationException(
                        SourceErrorKind.NOT_FOUND,
                        "本地来源缺少文件夹授权，请重新添加",
                    )
                localSafScanner.scan(sourceId, treeUri) { scanned, total, name ->
                    publishProgress(
                        SyncProgress(sourceId, running = true, scanned = scanned, total = total, message = name),
                    )
                }.getOrThrow()
            }
            SourceKind.WEBDAV -> {
                val url = source.webdavUrl?.takeIf { it.isNotBlank() }
                    ?: throw SourceOperationException(SourceErrorKind.OTHER, "WebDAV 来源缺少地址")
                val password = credentialStore.getWebDavPassword(sourceId)
                    ?: throw SourceOperationException(SourceErrorKind.AUTH, SourceErrorMessages.WEBDAV_UNAUTHORIZED)
                webDavClient.listAudioFiles(
                    baseUrl = url,
                    username = source.webdavUsername.orEmpty(),
                    password = password,
                    rootPath = source.webdavRootPath.orEmpty(),
                ) { scanned, total, name ->
                    publishProgress(
                        SyncProgress(sourceId, running = true, scanned = scanned, total = total, message = name),
                    )
                }.getOrThrow()
            }
            SourceKind.QUARK -> {
                val cookie = credentialStore.getQuarkCookie(sourceId)
                    ?: throw SourceOperationException(SourceErrorKind.AUTH, SourceErrorMessages.QUARK_UNAUTHENTICATED)
                quarkClient.listAudioRecursive(
                    cookie = cookie,
                    rootFid = source.quarkFolderFid?.takeIf { it.isNotBlank() } ?: "0",
                    onCookieRotated = { updated -> credentialStore.saveQuarkCookie(sourceId, updated) },
                    onProgress = { scanned, total, name ->
                        publishProgress(
                            SyncProgress(sourceId, running = true, scanned = scanned, total = total, message = name),
                        )
                    },
                ).getOrThrow()
            }
            SourceKind.TINGYU_SERVER -> {
                val client = tingyuServerClientFor(source)
                val remoteTracks = client.listAllTracks(
                    pageSize = TingyuServerClient.DEFAULT_PAGE_SIZE,
                ) { fetched, total ->
                    publishProgress(
                        SyncProgress(
                            sourceId = sourceId,
                            running = true,
                            scanned = fetched,
                            total = total,
                            message = "正在从服务端拉取曲库…",
                        ),
                    )
                }.getOrThrow()
                val scanned = TingyuServerMapper.toScannedTracks(remoteTracks) { remoteId, version ->
                    client.coverUrl(remoteId, version)
                }
                ScanOutcome(tracks = scanned, authoritative = true)
            }
            null -> throw SourceOperationException(
                SourceErrorKind.OTHER,
                "不支持的来源类型：${source.kind}",
            )
        }
    }

    private data class MergeCounts(
        val added: Int,
        val updated: Int,
        val removed: Int,
        val count: Int,
    )

    private suspend fun mergeScanned(source: MusicSourceEntity, outcome: ScanOutcome): MergeCounts {
        val sourceId = source.id
        val existing = repository.getTracksBySource(sourceId)
        val existingByPath = existing.associateBy { it.filePathOrUrl }
        val now = Timestamps.nowUtcMicros(clock)
        val seenPaths = mutableSetOf<String>()
        val toUpsert = mutableListOf<TrackEntity>()
        var added = 0
        var updated = 0

        val isRemoteServer = SourceKind.fromWire(source.kind) == SourceKind.TINGYU_SERVER
        val pendingFavorites = if (isRemoteServer) {
            serverSync?.pendingFavoriteRemoteTrackIds(sourceId).orEmpty()
        } else {
            emptySet()
        }
        for (scanned in outcome.tracks) {
            val path = scanned.filePathOrUrl
            if (path.isBlank() || !seenPaths.add(path)) continue
            val old = existingByPath[path]
            if (old == null) {
                toUpsert.add(scanned.toTrackEntity(sourceId, now))
                added++
            } else {
                val merged = TrackMerge.merge(
                    existing = old,
                    incoming = scanned,
                    authoritativeRemote = isRemoteServer,
                    preserveFavorite = isRemoteServer && path in pendingFavorites,
                )
                if (merged != old) {
                    toUpsert.add(merged)
                    updated++
                }
            }
        }
        if (toUpsert.isNotEmpty()) repository.upsertTracks(toUpsert)

        var removed = 0
        if (outcome.authoritative) {
            for (track in existing) {
                if (!seenPaths.contains(track.filePathOrUrl)) {
                    repository.deleteTrack(track.id)
                    removed++
                }
            }
        }
        if (removed > 0) collectCoverOrphans()
        val count = repository.getTracksBySource(sourceId).size
        return MergeCounts(added = added, updated = updated, removed = removed, count = count)
    }

    private fun syncStatusText(outcome: ScanOutcome, counts: MergeCounts): String {
        if (outcome.authoritative) {
            return "已同步（新增 ${counts.added} / 更新 ${counts.updated} / 移除 ${counts.removed}）"
        }
        if (outcome.truncated) {
            val reason = outcome.reason.ifBlank { "来源内容未枚举完" }
            return "部分同步（$reason；保留未扫描曲目；新增 ${counts.added} / 更新 ${counts.updated}）"
        }
        return "部分同步（跳过 ${outcome.skipped} 项；保留未扫描曲目；新增 ${counts.added} / 更新 ${counts.updated}）"
    }

    // ---- Stream resolution ------------------------------------------------

    override suspend fun resolve(track: TrackEntity): Result<StreamSpec> = sourceResult {
        val path = track.filePathOrUrl.trim()
        if (path.isEmpty()) {
            throw SourceOperationException(SourceErrorKind.NOT_FOUND, "曲目没有可播放的地址")
        }
        val source = repository.getSource(track.sourceId)
        val kind = source?.let { SourceKind.fromWire(it.kind) }
        when {
            path.startsWith(QuarkClient.QUARK_URI_SCHEME) -> resolveQuark(track, path)
            kind == SourceKind.QUARK -> resolveQuark(track, path)
            kind == SourceKind.WEBDAV -> resolveWebDav(track, source, path)
            kind == SourceKind.TINGYU_SERVER -> resolveTingyuServer(track, source, path)
            else -> StreamSpec(uri = path, sourceId = track.sourceId)
        }
    }

    private suspend fun resolveQuark(track: TrackEntity, path: String): StreamSpec {
        val fid = if (path.startsWith(QuarkClient.QUARK_URI_SCHEME)) {
            path.removePrefix(QuarkClient.QUARK_URI_SCHEME).trim()
        } else {
            ""
        }
        if (fid.isEmpty()) {
            throw SourceOperationException(SourceErrorKind.PARSE, "无效的夸克文件地址: $path")
        }
        val sourceId = track.sourceId
        val cookie = credentialStore.getQuarkCookie(sourceId)
            ?: throw SourceOperationException(SourceErrorKind.AUTH, SourceErrorMessages.QUARK_UNAUTHENTICATED)
        return quarkClient.getDownloadUrl(
            sourceId = sourceId,
            cookie = cookie,
            fid = fid,
            onCookieRotated = { updated -> credentialStore.saveQuarkCookie(sourceId, updated) },
        ).getOrThrow()
    }

    private suspend fun resolveTingyuServer(
        track: TrackEntity,
        source: MusicSourceEntity?,
        path: String,
    ): StreamSpec {
        if (source == null) {
            throw SourceOperationException(SourceErrorKind.NOT_FOUND, "听屿服务端来源不存在")
        }
        val client = tingyuServerClientFor(source)
        return client.buildStreamSpec(remoteTrackId = path, sourceId = track.sourceId)
    }

    private suspend fun resolveWebDav(
        track: TrackEntity,
        source: MusicSourceEntity?,
        path: String,
    ): StreamSpec {
        val username = source?.webdavUsername.orEmpty()
        val password = credentialStore.getWebDavPassword(track.sourceId).orEmpty()
        return webDavClient.buildStreamSpec(path, username, password, track.sourceId)
    }

    override suspend fun invalidateQuark(sourceId: String, fid: String) {
        quarkClient.invalidate(sourceId, fid)
    }

    // ---- Deletion ---------------------------------------------------------

    override suspend fun deleteSource(sourceId: String) {
        // Remove mirrored playlists and their mappings owned by a deleted
        // tingyu_server source so no ghost playlists remain locally.
        for ((playlistId, owner) in playlistMappings.owners()) {
            if (owner == sourceId) {
                repository.deleteRemoteMirrorPlaylist(playlistId)
                playlistMappings.removeOwner(playlistId)
            }
        }
        val source = repository.getSource(sourceId)
        repository.deleteSource(sourceId)
        credentialStore.clearForSource(sourceId)
        quarkClient.invalidateSource(sourceId)
        collectCoverOrphans()
        if (source != null && SourceKind.fromWire(source.kind) == SourceKind.TINGYU_SERVER) {
            onServerSourcesChanged()
        }
    }

    private suspend fun collectCoverOrphans() {
        try {
            coverCache.collectOrphans(repository.referencedCoverArtPaths())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Orphan cleanup is best-effort and must never fail deletion/sync.
        }
    }

    // ---- Helpers ----------------------------------------------------------

    private fun nextSourceId(kind: SourceKind): String =
        "src-${kind.wireValue}-${clock.epochMicros()}"

    private fun publishProgress(progress: SyncProgress) {
        _syncProgress.update { current -> current + (progress.sourceId to progress) }
    }

    companion object {
        const val STATUS_SYNCING = "同步中…"
        const val STATUS_CANCELLED = "已取消"
    }
}
