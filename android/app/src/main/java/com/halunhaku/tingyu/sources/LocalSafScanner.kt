package com.halunhaku.tingyu.sources

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.halunhaku.tingyu.data.db.UNKNOWN_ALBUM
import com.halunhaku.tingyu.data.db.UNKNOWN_ARTIST
import com.halunhaku.tingyu.data.repository.Timestamps
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Local SAF scanner: walks a Storage Access Framework tree URI and reads tags
 * with MediaMetadataRetriever, mirroring the desktop client's internal/scan
 * contract (nine extensions, dot entries skipped, cover cache, sidecar lyrics).
 */
class LocalSafScanner(
    context: Context,
    private val coverCache: CoverCache = CoverCache(context),
) {
    private val appContext: Context = context.applicationContext ?: context

    /**
     * Recursively scans [treeUri] (a persisted SAF tree URI) and returns the
     * candidate tracks for [sourceId]. Each track's filePathOrUrl is its
     * document URI; the library id is derived from it via TrackIds.make.
     */
    suspend fun scan(
        sourceId: String,
        treeUri: String,
        onProgress: (scanned: Int, total: Int, name: String) -> Unit = { _, _, _ -> },
    ): Result<ScanOutcome> = sourceResult {
        withContext(Dispatchers.IO) {
            val trimmed = treeUri.trim()
            if (trimmed.isEmpty()) {
                throw SourceOperationException(SourceErrorKind.OTHER, "请选择本地音乐文件夹")
            }
            val root = try {
                DocumentFile.fromTreeUri(appContext, Uri.parse(trimmed))
            } catch (e: Exception) {
                throw SourceOperationException(SourceErrorKind.NOT_FOUND, "无法访问所选文件夹，请重新授权", e)
            } ?: throw SourceOperationException(SourceErrorKind.NOT_FOUND, "无法访问所选文件夹，请重新授权")
            if (!root.exists() || !root.isDirectory) {
                throw SourceOperationException(SourceErrorKind.NOT_FOUND, "所选文件夹不存在或无权限访问")
            }

            var unreadableDirs = 0
            val audioFiles = mutableListOf<Pair<DocumentFile, DocumentFile>>()
            collectAudioFiles(root, audioFiles) { unreadableDirs++ }

            val total = audioFiles.size
            val tracks = mutableListOf<ScannedTrack>()
            var unreadableFiles = 0
            var scanned = 0
            for ((parent, file) in audioFiles) {
                currentCoroutineContext().ensureActive()
                val track = readTrack(parent, file)
                if (track != null) {
                    tracks.add(track)
                } else {
                    unreadableFiles++
                }
                scanned++
                onProgress(scanned, total, track?.title ?: file.name.orEmpty())
            }

            val skipped = unreadableDirs + unreadableFiles
            ScanOutcome(
                tracks = tracks,
                authoritative = skipped == 0,
                skipped = skipped,
                truncated = false,
                reason = if (skipped > 0) "部分文件无法读取" else "",
            )
        }
    }

    /** Walks the tree depth-first, skipping dot entries, folders sorted by name. */
    private fun collectAudioFiles(
        dir: DocumentFile,
        out: MutableList<Pair<DocumentFile, DocumentFile>>,
        onDirError: () -> Unit,
    ) {
        val children: Array<DocumentFile>? = try {
            dir.listFiles()
        } catch (_: Exception) {
            onDirError()
            null
        }
        if (children == null) return
        val sorted = children.sortedBy { it.name.orEmpty().lowercase() }
        for (child in sorted) {
            val name = child.name ?: continue
            if (name.startsWith(".")) continue
            if (child.isDirectory) {
                collectAudioFiles(child, out, onDirError)
            } else if (TitleParser.isSupportedAudioFile(name)) {
                out.add(dir to child)
            }
        }
    }

    /** Reads one audio file into facts; null only when the document is gone. */
    private fun readTrack(parent: DocumentFile, file: DocumentFile): ScannedTrack? {
        val fileName = file.name ?: return null
        val docUri = file.uri ?: return null
        val format = TitleParser.fileExtension(fileName).ifEmpty { "mp3" }
        val parsed = TitleParser.parseFilename(fileName)

        var tagTitle: String? = null
        var tagArtist: String? = null
        var tagAlbum: String? = null
        var durationMs = 0L
        var year: Int? = null
        var trackNumber: Int? = parsed.trackNumber
        var discNumber: Int? = null
        var genre: String? = null
        var bitrate: Int? = null
        var sampleRate: Int? = null
        var embeddedPicture: ByteArray? = null

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(appContext, docUri)
            tagTitle = cleanTag(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE))
            tagArtist = cleanTag(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST))
                ?: cleanTag(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST))
            tagAlbum = cleanTag(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM))
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.trim()?.toLongOrNull() ?: 0L
            year = parseYear(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR))
            trackNumber = parseIndex(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)) ?: trackNumber
            discNumber = parseIndex(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER))
            genre = cleanTag(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE))
            bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.trim()?.toIntOrNull()?.takeIf { it > 0 }
            sampleRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.trim()?.toIntOrNull()?.takeIf { it > 0 }
            embeddedPicture = try {
                retriever.getEmbeddedPicture()
            } catch (_: Exception) {
                null
            }
        } catch (_: Exception) {
            // A file whose tags cannot be read still belongs in the library
            // with its name and file facts, exactly like the desktop scanner.
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
                // Ignore a failing release; nothing else can be done.
            }
        }

        var coverArtPath: String? = coverCache.save(embeddedPicture)
        if (coverArtPath == null) {
            val coverDocument = findDirectoryCover(parent)
            if (coverDocument != null) {
                coverArtPath = coverCache.save(readBytes(coverDocument))
            }
        }

        val sidecarLyrics = findSidecarLyric(parent, TitleParser.fileNameStem(fileName))?.let { readLyricText(it) }

        val lastModifiedMs = file.lastModified()
        val lastModified = if (lastModifiedMs > 0) Timestamps.formatUtc(Instant.ofEpochMilli(lastModifiedMs)) else null

        return ScannedTrack(
            filePathOrUrl = docUri.toString(),
            title = tagTitle ?: parsed.title.ifBlank { TitleParser.fileNameStem(fileName) },
            artist = tagArtist ?: parsed.artist.ifBlank { UNKNOWN_ARTIST },
            album = tagAlbum ?: parsed.album.ifBlank { UNKNOWN_ALBUM },
            duration = if (durationMs > 0) durationMs / 1000.0 else 0.0,
            trackNumber = trackNumber,
            discNumber = discNumber,
            year = year,
            genre = genre,
            bitrate = bitrate,
            sampleRate = sampleRate,
            fileFormat = format,
            fileSize = try {
                file.length()
            } catch (_: Exception) {
                0L
            },
            lastModified = lastModified,
            coverArtPath = coverArtPath,
            lyrics = sidecarLyrics,
        )
    }

    private fun cleanTag(value: String?): String? =
        value?.trim()?.takeIf { it.isNotEmpty() }

    private fun parseIndex(value: String?): Int? {
        val raw = value?.trim().orEmpty()
        if (raw.isEmpty()) return null
        // Some taggers write "3/12"; the leading number is the index.
        return raw.substringBefore('/').trim().toIntOrNull()?.takeIf { it > 0 }
    }

    private fun parseYear(value: String?): Int? {
        val raw = value?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return Regex("""\d{4}""").find(raw)?.value?.toIntOrNull()?.takeIf { it in 1000..2999 }
    }

    /** Same-directory cover art, checked in the conventional order. */
    private fun findDirectoryCover(parent: DocumentFile): DocumentFile? {
        val children = try {
            parent.listFiles()
        } catch (_: Exception) {
            null
        } ?: return null
        for (candidate in COVER_FILE_NAMES) {
            val match = children.firstOrNull { it.isFile && it.name?.lowercase() == candidate }
            if (match != null) return match
        }
        return null
    }

    /** Sidecar `<stem>.lrc` next to the audio file, matched case-insensitively. */
    private fun findSidecarLyric(parent: DocumentFile, stem: String): DocumentFile? {
        val target = "${stem.lowercase()}.lrc"
        val children = try {
            parent.listFiles()
        } catch (_: Exception) {
            null
        } ?: return null
        return children.firstOrNull { it.isFile && it.name?.lowercase() == target }
    }

    private fun readBytes(document: DocumentFile): ByteArray? = try {
        appContext.contentResolver.openInputStream(document.uri)?.use { stream -> stream.readBytes() }
    } catch (_: Exception) {
        null
    }

    private fun readLyricText(document: DocumentFile): String? {
        val bytes = readBytes(document) ?: return null
        if (bytes.isEmpty()) return null
        val text = try {
            String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            return null
        }
        val cleaned = text.removePrefix("\uFEFF").trim()
        return cleaned.ifEmpty { null }
    }

    companion object {
        private val COVER_FILE_NAMES = listOf("cover.jpg", "cover.png", "folder.jpg", "folder.png")
    }
}
