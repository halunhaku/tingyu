package com.halunhaku.tingyu.playback

import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.domain.model.PlaybackError
import com.halunhaku.tingyu.domain.model.PlaybackErrorKind
import com.halunhaku.tingyu.domain.model.StreamResolver
import com.halunhaku.tingyu.domain.model.StreamSpec
import kotlinx.coroutines.CancellationException

/** Outcome of one expired-Quark-link recovery attempt. */
sealed interface QuarkRecoveryOutcome {
    /** A fresh direct link was minted; replay from [savedPositionMs]. */
    data class Recovered(val spec: StreamSpec, val savedPositionMs: Long) : QuarkRecoveryOutcome

    /** The same fid failed recently; callers must not spin on it. */
    data class CoolingDown(val remainingMs: Long) : QuarkRecoveryOutcome

    /** Invalidation or re-resolution failed; the error is passed through. */
    data class Failed(val playbackError: PlaybackError, val cause: Throwable) : QuarkRecoveryOutcome

    /** Not a Quark direct-link rejection (wrong URL or HTTP status). */
    data object NotApplicable : QuarkRecoveryOutcome
}

/**
 * Refreshes expired Quark direct links with a per-fid cooldown.
 *
 * A Quark playback URL is signed and short-lived; the CDN answers 401/403/412
 * once the signature or cookie no longer satisfies it. Recovering means
 * invalidating the cached link for that fid, resolving the track again, and
 * replaying the new URI from the saved position. The 30-second cooldown is
 * recorded *before* the refresh attempt so a revoked login cannot become a
 * tight retry loop.
 *
 * Pure JVM (clock and resolver are injected) so the cooldown and pass-through
 * behaviour are unit tested without Android or network.
 */
class QuarkLinkRecoverer(
    private val streamResolver: StreamResolver,
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val lock = Any()
    private val lastAttemptMs = HashMap<String, Long>()

    suspend fun recover(
        track: TrackEntity,
        httpCode: Int?,
        savedPositionMs: Long,
        fid: String? = null,
    ): QuarkRecoveryOutcome {
        if (httpCode == null || httpCode !in RECOVERABLE_HTTP_CODES) {
            return QuarkRecoveryOutcome.NotApplicable
        }
        val targetFid = fid?.trim()?.takeIf { it.isNotEmpty() }
            ?: fidOf(track.filePathOrUrl)
            ?: return QuarkRecoveryOutcome.NotApplicable

        val remaining = reserveAttempt(targetFid, nowMs())
        if (remaining > 0L) return QuarkRecoveryOutcome.CoolingDown(remaining)

        val position = savedPositionMs.coerceAtLeast(0L)
        try {
            streamResolver.invalidateQuark(track.sourceId, targetFid)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return failure(httpCode, e)
        }

        val result = try {
            streamResolver.resolve(track)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }

        val spec = result.getOrNull()
        if (spec == null) {
            val cause = result.exceptionOrNull() ?: IllegalStateException("无法解析夸克直链")
            return failure(httpCode, cause)
        }
        return QuarkRecoveryOutcome.Recovered(spec = spec, savedPositionMs = position)
    }

    /**
     * Returns 0 when an attempt may start (and records it), or the remaining
     * cooldown in milliseconds when the fid is still cooling down.
     */
    private fun reserveAttempt(fid: String, now: Long): Long {
        synchronized(lock) {
            val last = lastAttemptMs[fid]
            if (last != null) {
                val elapsed = now - last
                if (elapsed >= 0L && elapsed < cooldownMs) {
                    return cooldownMs - elapsed
                }
            }
            lastAttemptMs[fid] = now
            return 0L
        }
    }

    private fun failure(httpCode: Int, cause: Throwable): QuarkRecoveryOutcome.Failed {
        return QuarkRecoveryOutcome.Failed(
            playbackError = PlaybackError(
                kind = PlaybackErrorKind.LINK_EXPIRED,
                message = "刷新夸克直链失败：${failureDetail(cause)}",
                httpCode = httpCode,
            ),
            cause = cause,
        )
    }

    private fun failureDetail(cause: Throwable): String {
        val message = cause.message?.trim().orEmpty()
        if (message.isEmpty() || message.contains("://")) return "请稍后重试"
        return message
    }

    companion object {
        const val QUARK_SCHEME = "quark://"
        const val DEFAULT_COOLDOWN_MS = 30_000L
        val RECOVERABLE_HTTP_CODES = setOf(401, 403, 412)

        /** Extracts `<fid>` from a `quark://<fid>` library path, or null. */
        fun fidOf(filePathOrUrl: String): String? {
            val trimmed = filePathOrUrl.trim()
            if (!trimmed.startsWith(QUARK_SCHEME)) return null
            return trimmed.removePrefix(QUARK_SCHEME).trim().ifEmpty { null }
        }
    }
}
