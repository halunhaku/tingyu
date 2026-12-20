package com.halunhaku.tingyu.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.Process
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.core.content.ContextCompat
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.halunhaku.tingyu.R
import com.halunhaku.tingyu.TingyuApplication
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/**
 * Process-wide owner of the single ExoPlayer used by both
 * [TingyuPlaybackService] (which exposes it through a MediaSession for the
 * notification, lock screen and Bluetooth/car controls) and
 * [TingyuExoPlayerController] (which drives queue resolution and state).
 *
 * Keeping the player here guarantees the service and controller never create
 * two ExoPlayer instances or two data-source factories. The application
 * context is held only for creating the player; no Activity is leaked.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object PlaybackPlayerHolder {

    data class Components(
        val player: ExoPlayer,
        val registry: StreamHeaderRegistry,
        val dataSourceFactory: PerRequestHttpDataSourceFactory,
    )

    private val lock = Any()

    @Volatile
    private var components: Components? = null

    /**
     * Optional hook for rotated Quark cookies (`Set-Cookie` on a playback
     * response). The source layer can install it here so the shared OkHttp
     * interceptor persists a new `__puus` without exposing credentials to
     * other requests.
     */
    @Volatile
    var onSetCookie: ((sourceId: String, setCookies: List<String>) -> Unit)? = null

    fun ensure(context: Context, httpClient: OkHttpClient? = null): Components {
        components?.let { return it }
        synchronized(lock) {
            components?.let { return it }
            val appContext = context.applicationContext
            val client = httpClient ?: OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build()
            val registry = StreamHeaderRegistry()
            val dataSourceFactory = PerRequestHttpDataSourceFactory(
                baseClient = client,
                registry = registry,
                onSetCookie = { sourceId, setCookies ->
                    onSetCookie?.invoke(sourceId, setCookies)
                },
            )
            val defaultDataSourceFactory = DefaultDataSource.Factory(appContext, dataSourceFactory)
            val mediaSourceFactory = DefaultMediaSourceFactory(defaultDataSourceFactory)
            val audioAttributes = AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build()
            val player = ExoPlayer.Builder(appContext)
                .setLooper(Looper.getMainLooper())
                .setMediaSourceFactory(mediaSourceFactory)
                .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_LOCAL)
                .build()
            val created = Components(
                player = player,
                registry = registry,
                dataSourceFactory = dataSourceFactory,
            )
            components = created
            return created
        }
    }

    fun playerOrNull(): ExoPlayer? = components?.player

    fun componentsOrNull(): Components? = components

    /** Test/teardown helper: releases the shared player and clears the holder. */
    fun release() {
        synchronized(lock) {
            components?.player?.release()
            components = null
        }
    }
}

/**
 * Media3 [MediaSessionService] backing background playback.
 *
 * It hosts the MediaSession for notification/lock-screen/Bluetooth controls
 * and shares [PlaybackPlayerHolder]'s single ExoPlayer with
 * [TingyuExoPlayerController]. The service is only started when playback
 * actually begins ([start]); constructing the controller never starts it.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class TingyuPlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        // Explicit provider so the notification channel and small icon are
        // always created/configured for the media notification.
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider(this).apply {
                setSmallIcon(R.drawable.ic_launcher_monochrome)
            },
        )
        // Prefer the app container's shared OkHttp client so starting the
        // service before the controller never creates an isolated client.
        val sharedClient = (application as? TingyuApplication)?.container?.httpClient
        val components = PlaybackPlayerHolder.ensure(applicationContext, sharedClient)
        val builder = MediaSession.Builder(this, components.player)
        contentPendingIntent()?.let { builder.setSessionActivity(it) }
        builder.setCallback(object : MediaSession.Callback {
            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
            ): MediaSession.ConnectionResult =
                if (isAllowedController(controller)) {
                    super.onConnect(session, controller)
                } else {
                    MediaSession.ConnectionResult.reject()
                }
        })
        val session = builder.build()
        mediaSession = session
        // Media3 only attaches its MediaNotificationManager (and starts the
        // foreground notification) to sessions added to the service. Without
        // this call the service was started with startForegroundService() but
        // never entered the foreground and was killed after ~30 seconds.
        addSession(session)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        val session = mediaSession
        if (session != null) {
            removeSession(session)
            session.release()
        }
        mediaSession = null
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    /**
     * Only this app, the system media stack (SystemUI/notification/Bluetooth/
     * Android Auto) and trusted platform controllers may connect to the
     * session; arbitrary third-party packages are rejected.
     */
    private fun isAllowedController(controller: MediaSession.ControllerInfo): Boolean {
        if (controller.isTrusted) return true
        if (controller.uid == Process.myUid() || controller.uid == Process.SYSTEM_UID) return true
        val pkg = controller.packageName
        if (pkg == packageName) return true
        return pkg in ALLOWED_CONTROLLER_PACKAGES
    }

    private fun contentPendingIntent(): PendingIntent? {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName) ?: return null
        launchIntent.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        return PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        private val ALLOWED_CONTROLLER_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.android.bluetooth",
            "com.android.car",
            "com.android.car.media",
            "com.google.android.car",
            "com.google.android.projection.gearhead",
        )

        /**
         * Starts the foreground media service. Safe to call when the app is in
         * the background: Android 12+ may reject the start, in which case
         * in-process playback still works and the notification is skipped.
         */
        fun start(context: Context) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, TingyuPlaybackService::class.java)
            try {
                // A plain startService() avoids the 5s/30s foreground-start
                // timeout when streaming takes a while or playback is paused.
                // Media3's MediaNotificationManager promotes the service with
                // startForeground() automatically once the player is playing.
                appContext.startService(intent)
            } catch (_: IllegalStateException) {
                // Android 8+ background start restriction: fall back to a
                // foreground start, which Media3 still manages end-to-end.
                try {
                    ContextCompat.startForegroundService(appContext, intent)
                } catch (_: RuntimeException) {
                    // ForegroundServiceStartNotAllowedException (or similar)
                    // when started from the background; playback stays usable.
                }
            } catch (_: RuntimeException) {
                // Playback stays functional without the service.
            }
        }
    }
}
