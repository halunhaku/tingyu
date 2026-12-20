package com.halunhaku.tingyu.sources

import android.content.Context
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Operation kinds persisted by [PendingSyncOutbox]. */
object OutboxOps {
    const val FAVORITE = "favorite"
    const val LYRICS = "lyrics"
    const val REPORT_PLAYED = "report_played"
    const val PLAYLIST_RENAME = "playlist_rename"
    const val PLAYLIST_DELETE = "playlist_delete"
    const val PLAYLIST_ADD_TRACKS = "playlist_add_tracks"
    const val PLAYLIST_REMOVE_TRACK = "playlist_remove_track"
    const val PLAYLIST_REORDER = "playlist_reorder"
}

/** One pending write-back to the remote Tingyu Server. */
@Serializable
data class PendingOutboxOp(
    val id: String = "",
    val type: String,
    val sourceId: String,
    val trackId: String = "",
    val remoteTrackId: String = "",
    val favorite: Boolean? = null,
    val lyrics: String? = null,
    val previousLyrics: String? = null,
    val playlistId: String = "",
    val name: String = "",
    val position: Int? = null,
    val remoteTrackIds: List<String> = emptyList(),
    val durationMs: Long = 0L,
    val createdAtMs: Long = System.currentTimeMillis(),
)

/** Outcome of one outbox flush attempt. */
enum class OutboxFlushResult {
    /** Applied remotely; remove from the queue. */
    SUCCESS,

    /** Transient failure; keep the op and stop flushing to preserve ordering. */
    RETRY,

    /** Permanently rejected; drop the op so it cannot block the queue forever. */
    DROP,
}

/** Storage port for the outbox JSON (SharedPreferences on device, in-memory in tests). */
interface OutboxStorage {
    fun read(): String?
    fun write(json: String)
}

class InMemoryOutboxStorage(private var content: String? = null) : OutboxStorage {
    override fun read(): String? = content
    override fun write(json: String) {
        content = json
    }
}

/** SharedPreferences-backed outbox storage (no secrets, only operation metadata). */
class PrefsOutboxStorage(context: Context) : OutboxStorage {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun read(): String? = prefs.getString(KEY_QUEUE, null)

    override fun write(json: String) {
        prefs.edit().putString(KEY_QUEUE, json).apply()
    }

    companion object {
        const val PREFS_NAME = "tingyu_server_outbox"
        const val KEY_QUEUE = "queue_json"
    }
}

/**
 * Lightweight persistent queue of fire-and-forget remote write-backs that
 * failed because the network was unavailable or timed out.
 *
 * Room schema is intentionally untouched; the queue lives as a JSON array in
 * [OutboxStorage]. Same-track favorite and lyrics operations coalesce so
 * repeated offline toggles/edits never grow unbounded or lose
 * `previous_lyrics` for optimistic conflict detection.
 */
class PendingSyncOutbox(
    private val storage: OutboxStorage,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    },
) {
    private val lock = Any()
    private var ops: MutableList<PendingOutboxOp>? = null

    private fun load(): MutableList<PendingOutboxOp> {
        ops?.let { return it }
        val raw = storage.read().orEmpty()
        val decoded = if (raw.isBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<PendingOutboxOp>>(raw) }.getOrDefault(emptyList())
        }
        return decoded.toMutableList().also { ops = it }
    }

    private fun persist() {
        val current = ops ?: return
        val encoded = json.encodeToString(current.toList())
        storage.write(encoded)
    }

    /**
     * Adds an operation. Favorite and lyrics changes for the same remote track
     * are idempotently merged in place; the earliest `previousLyrics` is kept
     * so the server's optimistic check still matches its untouched row.
     */
    fun enqueue(op: PendingOutboxOp): PendingOutboxOp {
        synchronized(lock) {
            val list = load()
            val id = op.id.ifBlank { UUID.randomUUID().toString() }
            val candidate = op.copy(
                id = id,
                createdAtMs = if (op.createdAtMs > 0L) op.createdAtMs else System.currentTimeMillis(),
            )
            val keyMatches: (PendingOutboxOp) -> Boolean = { existing ->
                existing.sourceId == candidate.sourceId &&
                    existing.remoteTrackId == candidate.remoteTrackId &&
                    existing.trackId == candidate.trackId
            }
            val existingIndex = when (candidate.type) {
                OutboxOps.FAVORITE, OutboxOps.LYRICS ->
                    list.indexOfFirst { keyMatches(it) && it.type == candidate.type }
                else -> -1
            }
            if (existingIndex >= 0) {
                val existing = list[existingIndex]
                val merged = if (candidate.type == OutboxOps.LYRICS) {
                    candidate.copy(
                        id = existing.id,
                        previousLyrics = existing.previousLyrics ?: candidate.previousLyrics,
                        createdAtMs = existing.createdAtMs,
                    )
                } else {
                    candidate.copy(id = existing.id, createdAtMs = existing.createdAtMs)
                }
                list[existingIndex] = merged
                persist()
                return merged
            }
            list.add(candidate)
            persist()
            return candidate
        }
    }

    fun pending(): List<PendingOutboxOp> = synchronized(lock) { load().toList() }

    fun pendingForSource(sourceId: String): List<PendingOutboxOp> =
        synchronized(lock) { load().filter { it.sourceId == sourceId } }

    /** Remote track IDs whose favorite toggle is still waiting for upload. */
    fun pendingFavoriteRemoteTrackIds(sourceId: String): Set<String> =
        synchronized(lock) {
            load()
                .asSequence()
                .filter { it.sourceId == sourceId && it.type == OutboxOps.FAVORITE }
                .map { it.remoteTrackId }
                .filter { it.isNotBlank() }
                .toSet()
        }

    fun remove(id: String) {
        synchronized(lock) {
            val list = load()
            if (list.removeAll { it.id == id }) persist()
        }
    }

    fun clear() {
        synchronized(lock) {
            load().clear()
            persist()
        }
    }

    /**
     * Applies pending ops for [sourceId] in order through [handler]. A
     * transient failure stops the flush (keeping remaining ops for later);
     * success/drop removes the op.
     */
    suspend fun flush(
        sourceId: String,
        handler: suspend (PendingOutboxOp) -> OutboxFlushResult,
    ): Int {
        val snapshot = pendingForSource(sourceId)
        var flushed = 0
        for (op in snapshot) {
            when (handler(op)) {
                OutboxFlushResult.SUCCESS -> {
                    remove(op.id)
                    flushed++
                }
                OutboxFlushResult.DROP -> remove(op.id)
                OutboxFlushResult.RETRY -> return flushed
            }
        }
        return flushed
    }
}
