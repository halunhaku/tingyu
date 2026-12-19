package com.halunhaku.tingyu.playback

import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.domain.model.RepeatMode
import kotlin.random.Random

/**
 * Pure JVM playback queue state machine.
 *
 * The queue is stored in *play order*: in sequential mode it is the order the
 * caller supplied, in shuffle mode the current track is first and the rest is
 * a Fisher-Yates permutation. [originalOrder] keeps the list the caller passed
 * to [playQueue] so turning shuffle off can restore the unplayed tail without
 * dropping duplicate entries.
 *
 * Everything here is synchronous and Android-free, so the tricky rules
 * (repeat, wrap-around, index adjustment on move/remove, prefetch) are unit
 * tested without ExoPlayer.
 */
class QueueEngine(
    initialRepeatMode: RepeatMode = RepeatMode.OFF,
    initialShuffle: Boolean = false,
    private val random: Random = Random.Default,
) {
    private val items = mutableListOf<TrackEntity>()
    private val originalOrder = mutableListOf<TrackEntity>()

    var repeatMode: RepeatMode = initialRepeatMode
        private set

    var shuffleEnabled: Boolean = initialShuffle
        private set

    /** Index into [queue]; -1 when the queue is empty. */
    var currentIndex: Int = -1
        private set

    val queue: List<TrackEntity>
        get() = items.toList()

    val currentTrack: TrackEntity?
        get() = items.getOrNull(currentIndex)

    fun setRepeatMode(mode: RepeatMode) {
        repeatMode = mode
    }

    fun cycleRepeatMode(): RepeatMode {
        repeatMode = when (repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        return repeatMode
    }

    /**
     * Toggles shuffle and returns the state it settled in. Only the tail after
     * [currentIndex] is reordered, so the track that is playing stays at the
     * same index and keeps playing without a jump.
     */
    fun toggleShuffle(): Boolean {
        setShuffleEnabled(!shuffleEnabled)
        return shuffleEnabled
    }

    fun setShuffleEnabled(enabled: Boolean) {
        if (shuffleEnabled == enabled) return
        shuffleEnabled = enabled
        reorderTail()
    }

    /**
     * Replaces the queue and selects [startIndex].
     *
     * In sequential mode the queue keeps the caller's order and [currentIndex]
     * is [startIndex]. In shuffle mode the chosen track is placed first and
     * the remaining tracks are shuffled (Fisher-Yates), matching the desktop
     * controller's play order so every track is reachable before RepeatOff
     * stops at the end.
     */
    fun playQueue(tracks: List<TrackEntity>, startIndex: Int = 0) {
        items.clear()
        originalOrder.clear()
        if (tracks.isEmpty()) {
            currentIndex = -1
            return
        }
        originalOrder.addAll(tracks)
        val start = startIndex.coerceIn(0, tracks.lastIndex)
        if (shuffleEnabled) {
            items.add(tracks[start])
            val rest = tracks.toMutableList().apply { removeAt(start) }
            rest.shuffleFisherYates(random)
            items.addAll(rest)
            currentIndex = 0
        } else {
            items.addAll(tracks)
            currentIndex = start
        }
    }

    fun playAt(index: Int): Boolean {
        if (index !in items.indices) return false
        currentIndex = index
        return true
    }

    fun addToQueue(track: TrackEntity) {
        items.add(track)
        originalOrder.add(track)
        if (items.size == 1) currentIndex = 0
    }

    /**
     * Removes the queue row at [index]. The current index is adjusted so the
     * same track stays current when an earlier row disappears; removing the
     * current row advances to what is now at the same index (or the last row).
     */
    fun removeFromQueue(index: Int): Boolean {
        if (index !in items.indices) return false
        val removed = items.removeAt(index)
        val originalIndex = originalOrder.indexOfFirst { it.id == removed.id }
        if (originalIndex >= 0) originalOrder.removeAt(originalIndex)
        if (items.isEmpty()) {
            currentIndex = -1
            return true
        }
        currentIndex = when {
            index < currentIndex -> currentIndex - 1
            index == currentIndex -> currentIndex.coerceAtMost(items.lastIndex)
            else -> currentIndex
        }
        return true
    }

    fun moveQueueItem(from: Int, to: Int): Boolean {
        if (from !in items.indices || to !in items.indices || from == to) return false
        val item = items.removeAt(from)
        items.add(to, item)
        currentIndex = when {
            currentIndex == from -> to
            from < currentIndex && to >= currentIndex -> currentIndex - 1
            from > currentIndex && to <= currentIndex -> currentIndex + 1
            else -> currentIndex
        }
        return true
    }

    fun clear() {
        items.clear()
        originalOrder.clear()
        currentIndex = -1
    }

    /**
     * Index the queue should advance to.
     *
     * [isManualSkip] distinguishes the user pressing next from the current
     * file finishing naturally: RepeatOne stays on the current track only for
     * a natural end, a manual skip advances. RepeatAll wraps the last track to
     * 0; RepeatOff returns -1 at the end so the controller can stop and rewind.
     */
    fun nextIndex(isManualSkip: Boolean): Int {
        if (items.isEmpty() || currentIndex !in items.indices) return -1
        if (repeatMode == RepeatMode.ONE && !isManualSkip) return currentIndex
        val next = currentIndex + 1
        if (next <= items.lastIndex) return next
        return if (repeatMode == RepeatMode.ALL) 0 else -1
    }

    /**
     * Index "previous" should land on.
     *
     * Past [RESTART_THRESHOLD_MS] this returns [currentIndex] as a suggestion
     * to replay the current track from 0 (the controller decides). Within the
     * first three seconds it goes back one track; RepeatAll wraps the first
     * track to the last, while RepeatOff/RepeatOne stay on index 0 to restart.
     */
    fun previousIndex(positionMs: Long): Int {
        if (items.isEmpty() || currentIndex !in items.indices) return -1
        if (positionMs > RESTART_THRESHOLD_MS) return currentIndex
        if (currentIndex > 0) return currentIndex - 1
        return if (repeatMode == RepeatMode.ALL) items.lastIndex else currentIndex
    }

    /**
     * The queue indices of the next [count] tracks that will play, used by the
     * controller to resolve remote streams ahead of time. The current track is
     * never included; RepeatOne has nothing else to prefetch and RepeatOff
     * stops at the end of the queue.
     */
    fun prefetchIndices(count: Int = 2): List<Int> {
        if (count <= 0 || items.isEmpty() || currentIndex !in items.indices) return emptyList()
        if (repeatMode == RepeatMode.ONE) return emptyList()
        val result = ArrayList<Int>(count.coerceAtMost(items.size))
        var cursor = currentIndex
        var steps = 0
        while (result.size < count && steps < items.size) {
            steps++
            var candidate = cursor + 1
            if (candidate > items.lastIndex) {
                if (repeatMode != RepeatMode.ALL) break
                candidate = 0
            }
            if (candidate == currentIndex) break
            if (candidate !in result) result.add(candidate)
            cursor = candidate
        }
        return result
    }

    fun prefetchCandidates(count: Int = 2): List<TrackEntity> =
        prefetchIndices(count).mapNotNull { items.getOrNull(it) }

    private fun reorderTail() {
        if (items.isEmpty() || currentIndex !in items.indices) return
        val from = currentIndex + 1
        if (from >= items.size) return
        val tail = items.subList(from, items.size).toMutableList()
        val prefix = items.take(from)
        val reordered = if (shuffleEnabled) {
            tail.shuffleFisherYates(random)
            tail
        } else {
            restoreFromOriginal(tail, prefix)
        }
        for (i in reordered.indices) {
            items[from + i] = reordered[i]
        }
    }

    /**
     * Restores the order of the not-yet-played tail from [originalOrder],
     * consuming matching entries by id so a playlist that repeats a track keeps
     * every duplicate. Entries still in the fixed [prefix] (up to and including
     * the current track) are skipped first, so a duplicate of the current track
     * earlier in [originalOrder] is not mistaken for a tail entry.
     */
    private fun restoreFromOriginal(tail: List<TrackEntity>, prefix: List<TrackEntity>): List<TrackEntity> {
        val owed = HashMap<String, Int>(tail.size)
        for (track in tail) {
            owed[track.id] = (owed[track.id] ?: 0) + 1
        }
        val prefixRemaining = HashMap<String, Int>(prefix.size)
        for (track in prefix) {
            prefixRemaining[track.id] = (prefixRemaining[track.id] ?: 0) + 1
        }
        val restored = ArrayList<TrackEntity>(tail.size)
        for (track in originalOrder) {
            val inPrefix = prefixRemaining[track.id] ?: 0
            if (inPrefix > 0) {
                prefixRemaining[track.id] = inPrefix - 1
                continue
            }
            val remaining = owed[track.id] ?: 0
            if (remaining <= 0) continue
            restored.add(track)
            owed[track.id] = remaining - 1
        }
        if (restored.size < tail.size) {
            // Defensive: entries not present in originalOrder (should not
            // happen) still have to stay in the queue.
            for (track in tail) {
                val remaining = owed[track.id] ?: 0
                if (remaining > 0) {
                    restored.add(track)
                    owed[track.id] = remaining - 1
                }
            }
        }
        return restored
    }

    private fun MutableList<TrackEntity>.shuffleFisherYates(rng: Random) {
        for (i in size - 1 downTo 1) {
            val j = rng.nextInt(i + 1)
            val tmp = this[i]
            this[i] = this[j]
            this[j] = tmp
        }
    }

    companion object {
        const val RESTART_THRESHOLD_MS: Long = 3_000L
    }
}
