package com.halunhaku.tingyu.di

import android.content.Context
import com.halunhaku.tingyu.BuildConfig
import com.halunhaku.tingyu.data.db.TingyuDatabase
import com.halunhaku.tingyu.data.prefs.CredentialStore
import com.halunhaku.tingyu.data.prefs.SettingsStore
import com.halunhaku.tingyu.data.repository.LibraryRepository
import com.halunhaku.tingyu.domain.model.EnrichCoordinator
import com.halunhaku.tingyu.domain.model.PlaybackController
import com.halunhaku.tingyu.domain.model.SourceCoordinator
import com.halunhaku.tingyu.enrich.MultiSourceEnricher
import com.halunhaku.tingyu.playback.TingyuExoPlayerController
import com.halunhaku.tingyu.sources.PendingSyncOutbox
import com.halunhaku.tingyu.sources.PrefsOutboxStorage
import com.halunhaku.tingyu.sources.PrefsPlaylistMappingStore
import com.halunhaku.tingyu.sources.SourceCoordinatorImpl
import com.halunhaku.tingyu.sources.TingyuServerClient
import com.halunhaku.tingyu.sources.TingyuServerCoverAuth
import com.halunhaku.tingyu.sources.TingyuServerCoverAuthInterceptor
import com.halunhaku.tingyu.sources.TingyuServerSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import java.util.concurrent.TimeUnit

/**
 * Manual dependency graph for the app. Everything is lazy so Application
 * creation stays cheap and unit tests can construct pieces in isolation.
 *
 * Stage 5 binds the real Media3 playback controller, SAF/WebDAV/Quark source
 * coordinator and multi-source enricher behind the interface types.
 */
class AppContainer(context: Context) {

    private val appContext: Context = context.applicationContext

    /** Long-lived IO scope for fire-and-forget callbacks (cookie rotation). */
    private val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: TingyuDatabase by lazy { TingyuDatabase.build(appContext) }

    val libraryRepository: LibraryRepository by lazy { LibraryRepository(database) }

    val settingsStore: SettingsStore by lazy { SettingsStore(appContext) }

    val credentialStore: CredentialStore by lazy { CredentialStore(appContext) }

    /**
     * Shared OkHttp client for WebDAV, Quark, lyrics and AI calls.
     * Debug builds log request lines and headers only — never bodies — so a
     * Cookie or password cannot leak into logcat.
     */
    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .apply {
                if (BuildConfig.DEBUG) {
                    addInterceptor(
                        HttpLoggingInterceptor().apply {
                            level = HttpLoggingInterceptor.Level.BASIC
                        },
                    )
                }
            }
            .build()
    }

    /**
     * Long-timeout client for server-side AI enrichment, lyric matching and
     * batch job triggers (the server may spend up to ~90s on one track).
     */
    val longTimeoutHttpClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(120, TimeUnit.SECONDS)
            .build()
    }

    val playlistMappingStore: PrefsPlaylistMappingStore by lazy {
        PrefsPlaylistMappingStore(appContext)
    }

    /**
     * Resolves the Bearer token for a `tingyu_server` cover URL from the
     * in-memory source registry so cover URLs stored in Room stay token-free.
     */
    val tingyuServerCoverAuth: TingyuServerCoverAuth by lazy {
        TingyuServerCoverAuth(
            credentialStore = credentialStore,
            loadServerSources = { libraryRepository.getSources() },
        )
    }

    /** Coil's HTTP client: adds Bearer auth only for `/api/v1/tracks/.../cover`. */
    val coverImageHttpClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .addInterceptor(
                TingyuServerCoverAuthInterceptor { url -> tingyuServerCoverAuth.tokenFor(url) },
            )
            .build()
    }

    val pendingSyncOutbox: PendingSyncOutbox by lazy {
        PendingSyncOutbox(PrefsOutboxStorage(appContext))
    }

    val tingyuServerSync: TingyuServerSync by lazy {
        TingyuServerSync(
            repository = libraryRepository,
            credentialStore = credentialStore,
            httpClient = httpClient,
            longHttpClient = longTimeoutHttpClient,
            playlistMappings = playlistMappingStore,
            scope = appScope,
            outbox = pendingSyncOutbox,
        )
    }

    init {
        // Attach the remote write-back bridge before any UI path can mutate
        // favorites, playlists or lyrics.
        libraryRepository.remoteSync = tingyuServerSync
    }

    val playbackController: PlaybackController by lazy {
        TingyuExoPlayerController(
            context = appContext,
            streamResolver = sourceCoordinator,
            libraryRepository = libraryRepository,
            settingsStore = settingsStore,
            httpClient = httpClient,
            onSetCookie = { sourceId, setCookies ->
                val coordinator = sourceCoordinator as? SourceCoordinatorImpl
                if (coordinator != null) {
                    appScope.launch {
                        runCatching { coordinator.onQuarkSetCookie(sourceId, setCookies) }
                    }
                }
            },
            remotePlaybackReporter = { track, durationMs ->
                tingyuServerSync.reportPlayed(track, durationMs)
            },
        )
    }

    val enrichCoordinator: EnrichCoordinator by lazy {
        MultiSourceEnricher(
            http = httpClient,
            repository = libraryRepository,
            settingsStore = settingsStore,
            credentialStore = credentialStore,
        )
    }

    val sourceCoordinator: SourceCoordinator by lazy {
        SourceCoordinatorImpl(
            context = appContext,
            repository = libraryRepository,
            credentialStore = credentialStore,
            httpClient = httpClient,
            serverSync = tingyuServerSync,
            tingyuServerClient = TingyuServerClient(
                http = httpClient,
                longHttp = longTimeoutHttpClient,
            ),
            playlistMappings = playlistMappingStore,
            onServerSourcesChanged = { tingyuServerCoverAuth.invalidate() },
            onTingyuServerUpdated = {
                (playbackController as? TingyuExoPlayerController)?.invalidateResolvedSpecs()
            },
        )
    }
}
