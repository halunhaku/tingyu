package com.halunhaku.tingyu.sources

import android.content.Context
import java.io.File
import java.security.MessageDigest

/**
 * Content-addressed cover cache. Cover bytes are stored under their SHA-256
 * digest inside `filesDir/covers`, and the file name is what
 * TrackEntity.coverArtPath records, so one album's embedded cover is stored
 * once no matter how many tracks carry it.
 */
class CoverCache(private val directory: File) {

    constructor(context: Context) : this(File(context.applicationContext.filesDir, DIR_NAME))

    /**
     * Stores [data] under its content name and returns the file name, or null
     * when there is nothing to store. Writing the same bytes twice is a no-op.
     */
    fun save(data: ByteArray?): String? {
        if (data == null || data.isEmpty()) return null
        val name = coverName(data)
        val target = File(directory, name)
        try {
            if (target.isFile && target.length() == data.size.toLong()) return name
            if (!directory.exists() && !directory.mkdirs()) return null
            val temp = File(directory, "$name.tmp")
            temp.writeBytes(data)
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                // Rename can fail across some document providers; fall back to a direct write.
                target.writeBytes(data)
                temp.delete()
            }
            return name
        } catch (_: Exception) {
            return null
        }
    }

    /** Full path for a stored cover name, or null when the name is unusable. */
    fun resolve(name: String?): File? {
        if (name.isNullOrBlank() || !isCoverName(name)) return null
        val file = File(directory, name)
        return if (file.isFile) file else null
    }

    /** The cache directory (created on demand by [save]). */
    fun directory(): File = directory

    /** Removes every cover file in the cache. */
    fun clear(): Int {
        if (!directory.isDirectory) return 0
        var removed = 0
        directory.listFiles()?.forEach { entry ->
            if (entry.isFile && entry.delete()) removed++
        }
        return removed
    }

    /**
     * Deletes every content-addressed cover file whose name [keep] does not
     * list. Covers are shared across tracks and sources, so callers pass every
     * name still referenced.
     */
    fun collectOrphans(keep: Set<String>): Int {
        if (!directory.isDirectory) return 0
        var removed = 0
        directory.listFiles()?.forEach { entry ->
            val name = entry.name
            if (entry.isFile && isCoverName(name) && !keep.contains(name)) {
                if (entry.delete()) removed++
            }
        }
        return removed
    }

    companion object {
        const val DIR_NAME = "covers"

        private val PNG_MAGIC = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47,
        )

        /**
         * SHA-256 content name: 64 lowercase hex digits plus `.png` only for
         * the PNG signature, `.jpg` for everything else.
         */
        fun coverName(data: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(data)
            val hex = StringBuilder(digest.size * 2)
            for (byte in digest) {
                hex.append(HEX[(byte.toInt() shr 4) and 0x0F])
                hex.append(HEX[byte.toInt() and 0x0F])
            }
            val extension = if (isPng(data)) ".png" else ".jpg"
            return hex.toString() + extension
        }

        /** True for one of [coverName]'s names: 64 hex digits + .jpg/.png. */
        fun isCoverName(name: String): Boolean {
            if (name.length != 68 && name.length != 69) return false
            for (i in 0 until 64) {
                val c = name[i]
                if (c !in '0'..'9' && c !in 'a'..'f') return false
            }
            val extension = name.substring(64)
            return extension == ".jpg" || extension == ".png"
        }

        private fun isPng(data: ByteArray): Boolean {
            if (data.size < PNG_MAGIC.size) return false
            for (i in PNG_MAGIC.indices) {
                if (data[i] != PNG_MAGIC[i]) return false
            }
            return true
        }

        private const val HEX = "0123456789abcdef"
    }
}
