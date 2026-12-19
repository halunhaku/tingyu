package com.halunhaku.tingyu

import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.di.PlaceholderPlaybackController
import com.halunhaku.tingyu.domain.model.PlaybackError
import com.halunhaku.tingyu.domain.model.PlaybackErrorKind
import com.halunhaku.tingyu.domain.model.RepeatMode
import com.halunhaku.tingyu.domain.model.StreamSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the stage 4 contracts: the placeholder controller must satisfy the
 * PlaybackController state machine exactly as the real one will, and the
 * model defaults must stay stable for the parallel UI threads.
 */
class PlaceholderContractTest {

    private fun track(n: Int): TrackEntity = TrackEntity(
        id = "src::$n",
        sourceId = "src",
        title = "Track $n",
        artist = "Artist $n",
        album = "Album $n",
        duration = (100 + n).toDouble(),
        filePathOrUrl = "/music/$n.flac",
        dateAdded = "2026-12-19T00:00:00.000000Z",
    )

    private val tracks = listOf(track(1), track(2), track(3))

    @Test
    fun initialPlaybackStateIsIdle() {
        val controller = PlaceholderPlaybackController()
        val state = controller.state.value
        assertNull(state.currentTrack)
        assertTrue(state.queue.isEmpty())
        assertEquals(-1, state.currentIndex)
        assertFalse(state.isPlaying)
        assertFalse(state.isBuffering)
        assertEquals(0L, state.positionMs)
        assertEquals(0L, state.durationMs)
        assertEquals(RepeatMode.OFF, state.repeatMode)
        assertFalse(state.shuffleEnabled)
        assertNull(state.error)
    }

    @Test
    fun playQueueStartsAtRequestedIndex() {
        val controller = PlaceholderPlaybackController()
        controller.playQueue(tracks, startIndex = 1)
        val state = controller.state.value
        assertEquals(tracks, state.queue)
        assertEquals(1, state.currentIndex)
        assertEquals(tracks[1], state.currentTrack)
        assertTrue(state.isPlaying)
        assertEquals(102_000L, state.durationMs)

        controller.togglePlayPause()
        assertFalse(controller.state.value.isPlaying)
        controller.togglePlayPause()
        assertTrue(controller.state.value.isPlaying)
    }

    @Test
    fun skipNextRespectsRepeatAndWrapsOnlyWhenAll() {
        val controller = PlaceholderPlaybackController()
        controller.playQueue(tracks, startIndex = 2)
        controller.skipNext()
        val stopped = controller.state.value
        assertEquals(2, stopped.currentIndex)
        assertFalse(stopped.isPlaying)

        controller.playAt(0)
        controller.cycleRepeatMode()
        assertEquals(RepeatMode.ALL, controller.state.value.repeatMode)
        controller.playAt(2)
        controller.skipNext()
        assertEquals(0, controller.state.value.currentIndex)
        assertEquals(tracks[0], controller.state.value.currentTrack)
        assertTrue(controller.state.value.isPlaying)

        controller.cycleRepeatMode()
        assertEquals(RepeatMode.ONE, controller.state.value.repeatMode)
        controller.seekTo(40_000L)
        controller.skipNext()
        assertEquals(0, controller.state.value.currentIndex)
        assertEquals(0L, controller.state.value.positionMs)

        controller.cycleRepeatMode()
        assertEquals(RepeatMode.OFF, controller.state.value.repeatMode)
    }

    @Test
    fun skipPreviousRestartsThenGoesBackAndWraps() {
        val controller = PlaceholderPlaybackController()
        controller.playQueue(tracks, startIndex = 1)
        controller.seekTo(5_000L)
        controller.skipPrevious()
        assertEquals(1, controller.state.value.currentIndex)
        assertEquals(0L, controller.state.value.positionMs)

        controller.skipPrevious()
        assertEquals(0, controller.state.value.currentIndex)
        controller.skipPrevious()
        assertEquals(2, controller.state.value.currentIndex)
    }

    @Test
    fun seekClampsToDuration() {
        val controller = PlaceholderPlaybackController()
        controller.playQueue(tracks, startIndex = 0)
        controller.seekTo(-10L)
        assertEquals(0L, controller.state.value.positionMs)
        controller.seekTo(999_999L)
        assertEquals(101_000L, controller.state.value.positionMs)
    }

    @Test
    fun queueEditsKeepCurrentTrackConsistent() {
        val controller = PlaceholderPlaybackController()
        controller.playQueue(tracks, startIndex = 1)
        controller.addToQueue(track(4))
        assertEquals(4, controller.state.value.queue.size)

        // Removing an earlier row shifts the current index down with it.
        controller.removeFromQueue(0)
        assertEquals(0, controller.state.value.currentIndex)
        assertEquals(tracks[1], controller.state.value.currentTrack)

        // Moving a later row above the current one shifts the index up.
        controller.moveQueueItem(from = 2, to = 0)
        assertEquals(tracks[1], controller.state.value.currentTrack)
        assertEquals(1, controller.state.value.currentIndex)

        // Moving the current item itself moves the index with it.
        controller.moveQueueItem(from = 1, to = 0)
        assertEquals(tracks[1], controller.state.value.currentTrack)
        assertEquals(0, controller.state.value.currentIndex)

        controller.moveQueueItem(from = 0, to = 2)
        assertEquals(tracks[1], controller.state.value.currentTrack)
        assertEquals(2, controller.state.value.currentIndex)

        val empty = PlaceholderPlaybackController()
        empty.addToQueue(track(9))
        assertEquals(0, empty.state.value.currentIndex)
        assertNotNull(empty.state.value.currentTrack)
        empty.removeFromQueue(0)
        assertNull(empty.state.value.currentTrack)
        assertEquals(-1, empty.state.value.currentIndex)
    }

    @Test
    fun shuffleAndErrorClearing() {
        val controller = PlaceholderPlaybackController()
        controller.toggleShuffle()
        assertTrue(controller.state.value.shuffleEnabled)
        controller.toggleShuffle()
        assertFalse(controller.state.value.shuffleEnabled)

        controller.setError(PlaybackError(PlaybackErrorKind.LINK_EXPIRED, "直链已过期", 403))
        assertEquals(403, controller.state.value.error?.httpCode)
        controller.clearError()
        assertNull(controller.state.value.error)
    }

    @Test
    fun streamSpecDefaults() {
        val spec = StreamSpec(uri = "https://example/x", sourceId = "src")
        assertTrue(spec.headers.isEmpty())
        assertNull(spec.quarkFid)
        assertEquals("src", spec.sourceId)

        val quark = StreamSpec(
            uri = "https://example/direct",
            headers = mapOf("Cookie" to "c=1"),
            quarkFid = "fid-1",
            sourceId = "src-quark",
        )
        assertEquals("fid-1", quark.quarkFid)
        assertEquals("c=1", quark.headers["Cookie"])
    }
}
