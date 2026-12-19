package com.halunhaku.tingyu.playback

import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.domain.model.PlaybackErrorKind
import com.halunhaku.tingyu.domain.model.StreamResolver
import com.halunhaku.tingyu.domain.model.StreamSpec
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuarkLinkRecovererTest {

    private class FakeStreamResolver : StreamResolver {
        val invalidated = mutableListOf<Pair<String, String>>()
        val resolvedTracks = mutableListOf<TrackEntity>()
        var nextResult: Result<StreamSpec> = Result.failure(IllegalStateException("not configured"))
        var invalidateFailure: Throwable? = null

        override suspend fun resolve(track: TrackEntity): Result<StreamSpec> {
            resolvedTracks.add(track)
            return nextResult
        }

        override suspend fun invalidateQuark(sourceId: String, fid: String) {
            invalidated.add(sourceId to fid)
            invalidateFailure?.let { throw it }
        }
    }

    private fun quarkTrack(fid: String = "fid-1", sourceId: String = "quark-src") = TrackEntity(
        id = "$sourceId::quark://$fid",
        sourceId = sourceId,
        title = "晴天",
        artist = "周杰伦",
        album = "叶惠美",
        duration = 269.0,
        filePathOrUrl = "quark://$fid",
        dateAdded = "2026-12-19T00:00:00.000000Z",
    )

    private fun httpTrack() = TrackEntity(
        id = "webdav-src::https://dav.example/a.flac",
        sourceId = "webdav-src",
        title = "Remote",
        filePathOrUrl = "https://dav.example/a.flac",
        dateAdded = "2026-12-19T00:00:00.000000Z",
    )

    private fun freshSpec(fid: String = "fid-1", sourceId: String = "quark-src") = StreamSpec(
        uri = "https://cdn.quark.example/download/$fid?sign=fresh",
        headers = mapOf("Cookie" to "c=1", "Referer" to "https://pan.quark.cn"),
        quarkFid = fid,
        sourceId = sourceId,
    )

    @Test
    fun firstRecoveryInvalidatesResolvesAndReturnsNewSpecWithPosition() = runTest {
        val resolver = FakeStreamResolver()
        val spec = freshSpec()
        resolver.nextResult = Result.success(spec)
        var now = 100_000L
        val recoverer = QuarkLinkRecoverer(
            streamResolver = resolver,
            cooldownMs = QuarkLinkRecoverer.DEFAULT_COOLDOWN_MS,
            nowMs = { now },
        )
        val track = quarkTrack()

        val outcome = recoverer.recover(track, httpCode = 403, savedPositionMs = 12_500L)

        assertTrue(outcome is QuarkRecoveryOutcome.Recovered)
        val recovered = outcome as QuarkRecoveryOutcome.Recovered
        assertEquals(spec, recovered.spec)
        assertEquals(12_500L, recovered.savedPositionMs)
        assertEquals(listOf("quark-src" to "fid-1"), resolver.invalidated)
        assertEquals(listOf(track), resolver.resolvedTracks)
    }

    @Test
    fun eachRecoverableHttpCodeTriggersRecovery() = runTest {
        for (code in listOf(401, 403, 412)) {
            val resolver = FakeStreamResolver()
            resolver.nextResult = Result.success(freshSpec())
            val now = 50_000L
            val recoverer = QuarkLinkRecoverer(
                streamResolver = resolver,
                cooldownMs = QuarkLinkRecoverer.DEFAULT_COOLDOWN_MS,
                nowMs = { now },
            )
            val outcome = recoverer.recover(quarkTrack(), httpCode = code, savedPositionMs = 0L)
            assertTrue("HTTP $code should recover", outcome is QuarkRecoveryOutcome.Recovered)
        }
    }

    @Test
    fun cooldownBlocksSameFidForThirtySeconds() = runTest {
        val resolver = FakeStreamResolver()
        val spec = freshSpec()
        resolver.nextResult = Result.success(spec)
        var now = 100_000L
        val recoverer = QuarkLinkRecoverer(streamResolver = resolver, nowMs = { now })
        val track = quarkTrack()

        val first = recoverer.recover(track, httpCode = 403, savedPositionMs = 1_000L)
        assertTrue(first is QuarkRecoveryOutcome.Recovered)
        assertEquals(1, resolver.resolvedTracks.size)

        now = 129_999L
        val cooling = recoverer.recover(track, httpCode = 403, savedPositionMs = 1_000L)
        assertTrue(cooling is QuarkRecoveryOutcome.CoolingDown)
        assertEquals(1L, (cooling as QuarkRecoveryOutcome.CoolingDown).remainingMs)
        assertEquals(1, resolver.resolvedTracks.size)
        assertEquals(1, resolver.invalidated.size)

        now = 130_000L
        val allowedAgain = recoverer.recover(track, httpCode = 403, savedPositionMs = 1_000L)
        assertTrue(allowedAgain is QuarkRecoveryOutcome.Recovered)
        assertEquals(2, resolver.resolvedTracks.size)
        assertEquals(2, resolver.invalidated.size)
    }

    @Test
    fun cooldownIsTrackedPerFid() = runTest {
        val resolver = FakeStreamResolver()
        var now = 0L
        val recoverer = QuarkLinkRecoverer(streamResolver = resolver, nowMs = { now })
        val fid1 = quarkTrack(fid = "fid-1")
        val fid2 = quarkTrack(fid = "fid-2")

        resolver.nextResult = Result.failure(RuntimeException("first failure"))
        val first = recoverer.recover(fid1, httpCode = 403, savedPositionMs = 0L)
        assertTrue(first is QuarkRecoveryOutcome.Failed)

        now = 1_000L
        resolver.nextResult = Result.success(freshSpec(fid = "fid-2"))
        val secondOutcome = recoverer.recover(fid2, httpCode = 403, savedPositionMs = 500L)
        assertTrue(secondOutcome is QuarkRecoveryOutcome.Recovered)
        assertEquals(500L, (secondOutcome as QuarkRecoveryOutcome.Recovered).savedPositionMs)

        val stillCooling = recoverer.recover(fid1, httpCode = 403, savedPositionMs = 0L)
        assertTrue(stillCooling is QuarkRecoveryOutcome.CoolingDown)
        assertEquals(29_000L, (stillCooling as QuarkRecoveryOutcome.CoolingDown).remainingMs)
    }

    @Test
    fun failedRecoveryPassesThroughCauseAndStillStartsCooldown() = runTest {
        val resolver = FakeStreamResolver()
        val cause = IllegalStateException("quark login expired")
        resolver.nextResult = Result.failure(cause)
        var now = 5_000L
        val recoverer = QuarkLinkRecoverer(streamResolver = resolver, nowMs = { now })
        val track = quarkTrack()

        val outcome = recoverer.recover(track, httpCode = 403, savedPositionMs = 7_000L)
        assertTrue(outcome is QuarkRecoveryOutcome.Failed)
        val failed = outcome as QuarkRecoveryOutcome.Failed
        assertEquals(cause, failed.cause)
        assertEquals(PlaybackErrorKind.LINK_EXPIRED, failed.playbackError.kind)
        assertEquals(403, failed.playbackError.httpCode)
        assertTrue(failed.playbackError.message.contains("quark login expired"))
        assertEquals(1, resolver.invalidated.size)
        assertEquals(1, resolver.resolvedTracks.size)

        // The failed attempt still counts as the last attempt for this fid.
        val blocked = recoverer.recover(track, httpCode = 403, savedPositionMs = 7_000L)
        assertTrue(blocked is QuarkRecoveryOutcome.CoolingDown)
        assertEquals(1, resolver.resolvedTracks.size)

        now = 5_000L + QuarkLinkRecoverer.DEFAULT_COOLDOWN_MS
        val retry = recoverer.recover(track, httpCode = 403, savedPositionMs = 7_000L)
        assertTrue(retry is QuarkRecoveryOutcome.Failed)
        assertEquals(2, resolver.resolvedTracks.size)
    }

    @Test
    fun failedInvalidatePassesThroughAndStartsCooldown() = runTest {
        val resolver = FakeStreamResolver()
        val cause = IllegalStateException("credential store unavailable")
        resolver.invalidateFailure = cause
        var now = 0L
        val recoverer = QuarkLinkRecoverer(streamResolver = resolver, nowMs = { now })

        val outcome = recoverer.recover(quarkTrack(), httpCode = 401, savedPositionMs = 300L)
        assertTrue(outcome is QuarkRecoveryOutcome.Failed)
        val failed = outcome as QuarkRecoveryOutcome.Failed
        assertEquals(cause, failed.cause)
        assertTrue(failed.playbackError.message.contains("credential store unavailable"))
        assertTrue(resolver.resolvedTracks.isEmpty())
        assertEquals(1, resolver.invalidated.size)

        val blocked = recoverer.recover(quarkTrack(), httpCode = 401, savedPositionMs = 300L)
        assertTrue(blocked is QuarkRecoveryOutcome.CoolingDown)
    }

    @Test
    fun inapplicableStatusOrTrackReturnsNotApplicable() = runTest {
        val resolver = FakeStreamResolver()
        val recoverer = QuarkLinkRecoverer(streamResolver = resolver, nowMs = { 0L })
        resolver.nextResult = Result.success(freshSpec())

        assertTrue(recoverer.recover(quarkTrack(), httpCode = null, savedPositionMs = 0L) is QuarkRecoveryOutcome.NotApplicable)
        assertTrue(recoverer.recover(quarkTrack(), httpCode = 404, savedPositionMs = 0L) is QuarkRecoveryOutcome.NotApplicable)
        assertTrue(recoverer.recover(quarkTrack(), httpCode = 500, savedPositionMs = 0L) is QuarkRecoveryOutcome.NotApplicable)
        assertTrue(recoverer.recover(httpTrack(), httpCode = 403, savedPositionMs = 0L) is QuarkRecoveryOutcome.NotApplicable)
        assertTrue(
            recoverer.recover(
                quarkTrack(fid = "fid-1").copy(filePathOrUrl = "quark://"),
                httpCode = 403,
                savedPositionMs = 0L,
            ) is QuarkRecoveryOutcome.NotApplicable,
        )

        assertTrue(resolver.invalidated.isEmpty())
        assertTrue(resolver.resolvedTracks.isEmpty())
    }

    @Test
    fun explicitFidOverridesPathAndNegativePositionClampsToZero() = runTest {
        val resolver = FakeStreamResolver()
        resolver.nextResult = Result.success(freshSpec(fid = "fid-explicit"))
        val recoverer = QuarkLinkRecoverer(streamResolver = resolver, nowMs = { 10L })

        val outcome = recoverer.recover(
            track = quarkTrack(fid = "fid-1"),
            httpCode = 412,
            savedPositionMs = -250L,
            fid = "fid-explicit",
        )
        assertTrue(outcome is QuarkRecoveryOutcome.Recovered)
        val recovered = outcome as QuarkRecoveryOutcome.Recovered
        assertEquals(0L, recovered.savedPositionMs)
        assertEquals(listOf("quark-src" to "fid-explicit"), resolver.invalidated)
    }

    @Test
    fun fidExtractionHandlesSchemeAndBlankValues() {
        assertEquals("fid-1", QuarkLinkRecoverer.fidOf("quark://fid-1"))
        assertEquals("fid-1", QuarkLinkRecoverer.fidOf("  quark://fid-1  "))
        assertEquals("abc123", QuarkLinkRecoverer.fidOf("quark:// abc123 "))
        assertNull(QuarkLinkRecoverer.fidOf("quark://"))
        assertNull(QuarkLinkRecoverer.fidOf("quark://   "))
        assertNull(QuarkLinkRecoverer.fidOf("https://cdn.example/a.flac"))
        assertNull(QuarkLinkRecoverer.fidOf("/music/a.flac"))
    }
}
