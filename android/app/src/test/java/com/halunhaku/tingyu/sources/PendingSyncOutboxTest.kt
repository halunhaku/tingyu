package com.halunhaku.tingyu.sources

import com.halunhaku.tingyu.data.db.TrackEntity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingSyncOutboxTest {

    private fun outbox(): PendingSyncOutbox =
        PendingSyncOutbox(InMemoryOutboxStorage())

    @Test
    fun enqueueCoalescesFavoriteAndLyricsPerTrack() {
        val outbox = outbox()
        outbox.enqueue(
            PendingOutboxOp(
                type = OutboxOps.FAVORITE,
                sourceId = "src-local",
                trackId = "local-1",
                remoteTrackId = "src-1::/a.flac",
                favorite = true,
            ),
        )
        outbox.enqueue(
            PendingOutboxOp(
                type = OutboxOps.FAVORITE,
                sourceId = "src-local",
                trackId = "local-1",
                remoteTrackId = "src-1::/a.flac",
                favorite = false,
            ),
        )
        assertEquals(1, outbox.pending().size)
        assertEquals(false, outbox.pending().single().favorite)

        outbox.enqueue(
            PendingOutboxOp(
                type = OutboxOps.LYRICS,
                sourceId = "src-local",
                trackId = "local-1",
                remoteTrackId = "src-1::/a.flac",
                lyrics = "first",
                previousLyrics = "server-original",
            ),
        )
        outbox.enqueue(
            PendingOutboxOp(
                type = OutboxOps.LYRICS,
                sourceId = "src-local",
                trackId = "local-1",
                remoteTrackId = "src-1::/a.flac",
                lyrics = "second",
                previousLyrics = "first",
            ),
        )
        val lyricsOp = outbox.pending().single { it.type == OutboxOps.LYRICS }
        assertEquals("second", lyricsOp.lyrics)
        assertEquals("server-original", lyricsOp.previousLyrics)
        assertEquals(2, outbox.pending().size)
    }

    @Test
    fun flushRemovesSucceededAndStopsAtTransientFailure() = runTest {
        val outbox = outbox()
        outbox.enqueue(
            PendingOutboxOp(
                type = OutboxOps.FAVORITE,
                sourceId = "src-local",
                trackId = "local-1",
                remoteTrackId = "r-1",
                favorite = true,
            ),
        )
        outbox.enqueue(
            PendingOutboxOp(
                type = OutboxOps.PLAYLIST_RENAME,
                sourceId = "src-local",
                playlistId = "pl-1",
                name = "新名字",
            ),
        )

        val seen = mutableListOf<String>()
        val firstPass = outbox.flush("src-local") { op ->
            seen.add(op.type)
            if (op.type == OutboxOps.FAVORITE) OutboxFlushResult.SUCCESS else OutboxFlushResult.RETRY
        }
        assertEquals(1, firstPass)
        assertEquals(listOf(OutboxOps.FAVORITE, OutboxOps.PLAYLIST_RENAME), seen)
        assertEquals(1, outbox.pending().size)
        assertEquals(OutboxOps.PLAYLIST_RENAME, outbox.pending().single().type)

        val secondPass = outbox.flush("src-local") {
            seen.add(it.type)
            OutboxFlushResult.SUCCESS
        }
        assertEquals(1, secondPass)
        assertTrue(outbox.pending().isEmpty())
    }

    @Test
    fun pullMergePreservesLocalFavoriteWhilePendingOutboxUnflushed() = runTest {
        val outbox = outbox()
        val remoteId = "src-remote::/a.flac"
        outbox.enqueue(
            PendingOutboxOp(
                type = OutboxOps.FAVORITE,
                sourceId = "src-local",
                trackId = "src-local::$remoteId",
                remoteTrackId = remoteId,
                favorite = true,
            ),
        )
        val vendor = TrackEntity(
            id = "src-local::$remoteId",
            sourceId = "src-local",
            title = "A",
            artist = "Artist",
            album = "Album",
            filePathOrUrl = remoteId,
            isFavorite = true,
            dateAdded = "2026-01-01T00:00:00.000000Z",
        )
        val staleRemote = ScannedTrack(
            filePathOrUrl = remoteId,
            title = "A",
            artist = "Artist",
            album = "Album",
            isFavorite = false,
        )
        val pendingFavorites = outbox.pendingFavoriteRemoteTrackIds("src-local")
        assertTrue(remoteId in pendingFavorites)
        val mergedWhilePending = TrackMerge.merge(
            existing = vendor,
            incoming = staleRemote,
            authoritativeRemote = true,
            preserveFavorite = remoteId in pendingFavorites,
        )
        assertTrue(mergedWhilePending.isFavorite)

        outbox.flush("src-local") { OutboxFlushResult.SUCCESS }
        val mergedAfterFlush = TrackMerge.merge(
            existing = vendor,
            incoming = staleRemote,
            authoritativeRemote = true,
            preserveFavorite = remoteId in outbox.pendingFavoriteRemoteTrackIds("src-local"),
        )
        assertEquals(false, mergedAfterFlush.isFavorite)
    }
}
