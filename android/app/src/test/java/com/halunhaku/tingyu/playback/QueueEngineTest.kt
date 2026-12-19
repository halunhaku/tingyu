package com.halunhaku.tingyu.playback

import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.domain.model.RepeatMode
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueEngineTest {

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

    private val tracks = listOf(track(1), track(2), track(3), track(4), track(5))

    @Test
    fun emptyQueueHasNoCurrentTrackAndNoCandidates() {
        val engine = QueueEngine()
        assertEquals(-1, engine.currentIndex)
        assertNull(engine.currentTrack)
        assertTrue(engine.queue.isEmpty())
        assertEquals(-1, engine.nextIndex(isManualSkip = false))
        assertEquals(-1, engine.nextIndex(isManualSkip = true))
        assertEquals(-1, engine.previousIndex(0L))
        assertTrue(engine.prefetchCandidates().isEmpty())
        assertFalse(engine.playAt(0))
        assertFalse(engine.removeFromQueue(0))
        assertFalse(engine.moveQueueItem(0, 0))
    }

    @Test
    fun playQueueStartsAtRequestedIndexAndClamps() {
        val engine = QueueEngine()
        engine.playQueue(tracks, startIndex = 2)
        assertEquals(tracks, engine.queue)
        assertEquals(2, engine.currentIndex)
        assertEquals(tracks[2], engine.currentTrack)

        engine.playQueue(tracks, startIndex = 99)
        assertEquals(tracks.lastIndex, engine.currentIndex)

        engine.playQueue(tracks, startIndex = -5)
        assertEquals(0, engine.currentIndex)

        engine.playQueue(emptyList(), startIndex = 3)
        assertEquals(-1, engine.currentIndex)
        assertTrue(engine.queue.isEmpty())
        assertNull(engine.currentTrack)
    }

    @Test
    fun repeatOffAdvancesAndStopsAtEnd() {
        val engine = QueueEngine()
        engine.playQueue(tracks, startIndex = 0)
        assertEquals(1, engine.nextIndex(isManualSkip = false))
        engine.playAt(3)
        assertEquals(4, engine.nextIndex(isManualSkip = false))
        engine.playAt(4)
        assertEquals(-1, engine.nextIndex(isManualSkip = false))
        assertEquals(-1, engine.nextIndex(isManualSkip = true))
    }

    @Test
    fun repeatAllWrapsAtEndAndStart() {
        val engine = QueueEngine(initialRepeatMode = RepeatMode.ALL)
        engine.playQueue(tracks, startIndex = 4)
        assertEquals(0, engine.nextIndex(isManualSkip = false))
        assertEquals(0, engine.nextIndex(isManualSkip = true))
        engine.playAt(0)
        assertEquals(4, engine.previousIndex(0L))

        // Past three seconds "previous" restarts the current track.
        assertEquals(0, engine.previousIndex(QueueEngine.RESTART_THRESHOLD_MS + 1))
    }

    @Test
    fun repeatOneStaysOnNaturalEndAndAdvancesOnManualSkip() {
        val engine = QueueEngine(initialRepeatMode = RepeatMode.ONE)
        engine.playQueue(tracks, startIndex = 1)
        assertEquals(1, engine.nextIndex(isManualSkip = false))
        assertEquals(2, engine.nextIndex(isManualSkip = true))

        engine.playAt(4)
        assertEquals(4, engine.nextIndex(isManualSkip = false))
        assertEquals(-1, engine.nextIndex(isManualSkip = true))
    }

    @Test
    fun previousIndexHonoursRestartThresholdAndRepeatMode() {
        val engine = QueueEngine()
        engine.playQueue(tracks, startIndex = 2)
        assertEquals(1, engine.previousIndex(0L))
        assertEquals(1, engine.previousIndex(QueueEngine.RESTART_THRESHOLD_MS))
        assertEquals(2, engine.previousIndex(QueueEngine.RESTART_THRESHOLD_MS + 1))
        assertEquals(2, engine.previousIndex(60_000L))

        engine.playAt(0)
        assertEquals(0, engine.previousIndex(0L))

        engine.setRepeatMode(RepeatMode.ALL)
        assertEquals(4, engine.previousIndex(0L))
        // RepeatAll still restarts the current track when past three seconds.
        assertEquals(0, engine.previousIndex(5_000L))

        engine.setRepeatMode(RepeatMode.ONE)
        engine.playAt(0)
        assertEquals(0, engine.previousIndex(0L))
    }

    @Test
    fun shuffleKeepsCurrentTrackAtSameIndexAndRestoresOriginalTail() {
        val engine = QueueEngine(random = Random(42))
        engine.playQueue(tracks, startIndex = 1)
        val currentBefore = engine.currentTrack
        val queueBefore = engine.queue

        assertTrue(engine.toggleShuffle())
        assertTrue(engine.shuffleEnabled)
        assertEquals(1, engine.currentIndex)
        assertEquals(currentBefore, engine.currentTrack)
        assertEquals(queueBefore.size, engine.queue.size)
        assertEquals(queueBefore.map { it.id }.toSet(), engine.queue.map { it.id }.toSet())
        // The prefix up to and including the current track must not jump.
        assertEquals(queueBefore[0], engine.queue[0])
        assertEquals(queueBefore[1], engine.queue[1])

        assertFalse(engine.toggleShuffle())
        assertFalse(engine.shuffleEnabled)
        assertEquals(1, engine.currentIndex)
        assertEquals(currentBefore, engine.currentTrack)
        assertEquals(queueBefore, engine.queue)
    }

    @Test
    fun shuffleActuallyReordersTheTailAcrossSeeds() {
        var reordered = false
        for (seed in 1..20) {
            val engine = QueueEngine(random = Random(seed))
            engine.playQueue(tracks, startIndex = 0)
            engine.setShuffleEnabled(true)
            if (engine.queue != tracks) {
                reordered = true
                break
            }
        }
        assertTrue("Fisher-Yates shuffle should reorder the tail", reordered)
    }

    @Test
    fun unshuffleKeepsDuplicateTracks() {
        val duplicate = listOf(track(1), track(2), track(2), track(3), track(2), track(4))
        val engine = QueueEngine(random = Random(7))
        engine.playQueue(duplicate, startIndex = 1)
        engine.setShuffleEnabled(true)
        assertEquals(duplicate.size, engine.queue.size)
        assertEquals(duplicate.map { it.id }.sorted(), engine.queue.map { it.id }.sorted())
        assertEquals(duplicate[1], engine.currentTrack)
        assertEquals(1, engine.currentIndex)

        engine.setShuffleEnabled(false)
        assertEquals(duplicate, engine.queue)
        assertEquals(1, engine.currentIndex)
        assertEquals(duplicate[1], engine.currentTrack)
    }

    @Test
    fun playQueueWithShufflePutsChosenTrackFirstAndShufflesRest() {
        val engine = QueueEngine(initialShuffle = true, random = Random(11))
        engine.playQueue(tracks, startIndex = 3)
        assertEquals(0, engine.currentIndex)
        assertEquals(tracks[3], engine.currentTrack)
        assertEquals(tracks[3], engine.queue[0])
        assertEquals(tracks.map { it.id }.sorted(), engine.queue.map { it.id }.sorted())
        assertEquals(tracks.size, engine.queue.size)
    }

    @Test
    fun addRemoveAdjustsCurrentIndexConsistently() {
        val engine = QueueEngine()
        engine.playQueue(tracks.take(3), startIndex = 1)
        engine.addToQueue(tracks[3])
        assertEquals(4, engine.queue.size)
        assertEquals(1, engine.currentIndex)
        assertEquals(tracks[1], engine.currentTrack)

        // Removing before the current row shifts the index down; same track.
        assertTrue(engine.removeFromQueue(0))
        assertEquals(0, engine.currentIndex)
        assertEquals(tracks[1], engine.currentTrack)

        // Removing a later row leaves current untouched.
        assertTrue(engine.removeFromQueue(2))
        assertEquals(listOf(tracks[1], tracks[2]), engine.queue)
        assertEquals(0, engine.currentIndex)
        assertEquals(tracks[1], engine.currentTrack)

        // Removing the current row advances to the next track.
        assertTrue(engine.removeFromQueue(0))
        assertEquals(listOf(tracks[2]), engine.queue)
        assertEquals(0, engine.currentIndex)
        assertEquals(tracks[2], engine.currentTrack)

        // Removing the last row empties the queue.
        assertTrue(engine.removeFromQueue(0))
        assertTrue(engine.queue.isEmpty())
        assertEquals(-1, engine.currentIndex)
        assertNull(engine.currentTrack)
        assertFalse(engine.removeFromQueue(0))
    }

    @Test
    fun removingLastCurrentFallsBackToPreviousTrack() {
        val engine = QueueEngine()
        engine.playQueue(tracks.take(3), startIndex = 2)
        assertTrue(engine.removeFromQueue(2))
        assertEquals(2, engine.queue.size)
        assertEquals(1, engine.currentIndex)
        assertEquals(tracks[1], engine.currentTrack)
    }

    @Test
    fun addToQueueOnEmptySelectsTheFirstItem() {
        val engine = QueueEngine()
        engine.addToQueue(tracks[0])
        assertEquals(1, engine.queue.size)
        assertEquals(0, engine.currentIndex)
        assertEquals(tracks[0], engine.currentTrack)
    }

    @Test
    fun moveQueueItemTracksCurrentIndex() {
        val engine = QueueEngine()
        engine.playQueue(tracks.take(4), startIndex = 1)

        // Moving a later row above the current one shifts the index up.
        assertTrue(engine.moveQueueItem(from = 2, to = 0))
        assertEquals(listOf(tracks[2], tracks[0], tracks[1], tracks[3]), engine.queue)
        assertEquals(2, engine.currentIndex)
        assertEquals(tracks[1], engine.currentTrack)

        // Moving the current item itself moves the index with it.
        assertTrue(engine.moveQueueItem(from = 2, to = 0))
        assertEquals(0, engine.currentIndex)
        assertEquals(tracks[1], engine.currentTrack)

        assertTrue(engine.moveQueueItem(from = 0, to = 3))
        assertEquals(3, engine.currentIndex)
        assertEquals(tracks[1], engine.currentTrack)

        // Moving a row after the current one leaves the index alone.
        assertTrue(engine.moveQueueItem(from = 0, to = 1))
        assertEquals(3, engine.currentIndex)
        assertEquals(tracks[1], engine.currentTrack)

        // No-op / out-of-bounds moves are rejected.
        assertFalse(engine.moveQueueItem(from = 1, to = 1))
        assertFalse(engine.moveQueueItem(from = -1, to = 0))
        assertFalse(engine.moveQueueItem(from = 0, to = 99))
    }

    @Test
    fun prefetchCandidatesFollowsOrderAndRepeat() {
        val engine = QueueEngine()
        engine.playQueue(tracks, startIndex = 0)

        // RepeatOff in the middle: next two tracks.
        assertEquals(listOf(1, 2), engine.prefetchIndices(2))
        assertEquals(listOf(tracks[1], tracks[2]), engine.prefetchCandidates(2))
        assertEquals(listOf(1, 2, 3, 4), engine.prefetchIndices(10))

        // RepeatOff near the end: only what remains, no wrap.
        engine.playAt(3)
        assertEquals(listOf(4), engine.prefetchIndices(2))
        assertEquals(listOf(tracks[4]), engine.prefetchCandidates(2))

        engine.playAt(4)
        assertTrue(engine.prefetchIndices(2).isEmpty())
        assertTrue(engine.prefetchCandidates(2).isEmpty())

        // RepeatAll wraps but never prefetches the current track again.
        engine.setRepeatMode(RepeatMode.ALL)
        engine.playAt(4)
        assertEquals(listOf(0, 1), engine.prefetchIndices(2))
        assertEquals(listOf(tracks[0], tracks[1]), engine.prefetchCandidates(2))

        engine.playAt(2)
        assertEquals(listOf(3, 4), engine.prefetchIndices(2))

        // A single-track queue wrapping back to itself has nothing to prefetch.
        engine.playQueue(listOf(tracks[0]), startIndex = 0)
        assertTrue(engine.prefetchIndices(2).isEmpty())

        // RepeatOne never prefetches another track.
        engine.playQueue(tracks, startIndex = 1)
        engine.setRepeatMode(RepeatMode.ONE)
        assertTrue(engine.prefetchIndices(2).isEmpty())

        // Non-positive counts and empty queues return empty.
        engine.setRepeatMode(RepeatMode.OFF)
        assertTrue(engine.prefetchIndices(0).isEmpty())
        assertTrue(engine.prefetchCandidates(-1).isEmpty())
    }

    @Test
    fun repeatModeCyclesOffAllOne() {
        val engine = QueueEngine()
        assertEquals(RepeatMode.OFF, engine.repeatMode)
        assertEquals(RepeatMode.ALL, engine.cycleRepeatMode())
        assertEquals(RepeatMode.ONE, engine.cycleRepeatMode())
        assertEquals(RepeatMode.OFF, engine.cycleRepeatMode())
    }

    @Test
    fun clearResetsQueueButKeepsSettings() {
        val engine = QueueEngine(initialRepeatMode = RepeatMode.ALL, initialShuffle = true)
        engine.playQueue(tracks, startIndex = 0)
        engine.clear()
        assertTrue(engine.queue.isEmpty())
        assertEquals(-1, engine.currentIndex)
        assertNull(engine.currentTrack)
        assertEquals(RepeatMode.ALL, engine.repeatMode)
        assertTrue(engine.shuffleEnabled)
    }
}
