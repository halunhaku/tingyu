package com.halunhaku.tingyu.enrich

import com.halunhaku.tingyu.sources.TitleParser
import java.util.Base64

/**
 * Text rules shared by the enrichment providers, ported from the desktop
 * client's internal/metadata (provider.go, lrclib.go): placeholder detection,
 * normalised identity, feature-credit stripping, artist splitting and base64
 * decoding of upstream lyrics.
 */
internal object MetadataText {

    private const val UNKNOWN_ARTIST = "未知艺术家"
    private const val UNKNOWN_ALBUM = "未知专辑"
    private val PLACEHOLDER_ALBUMS = setOf(UNKNOWN_ALBUM, "WebDAV 曲库", "夸克曲库")

    /** Words that name a different recording of the same song. */
    private val VERSION_MARKERS = listOf(
        "live", "现场", "演唱会", "伴奏", "instrumental", "karaoke", "ktv",
        "翻唱", "cover", "dj", "remix", "铃声", "纯音乐",
    )

    private val PARENTHETICAL = Regex("""[（(\[【][^）)\]】]*[）)\]】]""")
    private val REPEATED_SPACE = Regex("""\s+""")
    private val TIME_TAG = Regex("""\[\d{1,3}:\d{2}""")
    private val ARTIST_SEPARATORS = charArrayOf('/', '\\', '、', ',', '，', ';', '；', '&', '+', '|')

    fun isPlaceholderArtist(artist: String?): Boolean {
        val value = artist?.trim().orEmpty()
        return value.isEmpty() || value == UNKNOWN_ARTIST
    }

    fun isPlaceholderAlbum(album: String?): Boolean {
        val value = album?.trim().orEmpty()
        if (value.isEmpty() || value in PLACEHOLDER_ALBUMS) return true
        return TitleParser.isNoiseAlbum(value)
    }

    /** Lower-cased letters and digits only: punctuation and case are ignored. */
    fun identity(value: String?): String =
        value.orEmpty().lowercase().filter { it.isLetterOrDigit() }

    fun hasVersionMarker(value: String?): Boolean {
        val lower = value.orEmpty().lowercase()
        return VERSION_MARKERS.any { lower.contains(it) }
    }

    /**
     * The title to send upstream: HTML entities decoded, the feature credit and
     * a purely Latin parenthetical subtitle dropped. Version words stay,
     * because they identify the recording the row wants.
     */
    fun cleanSearchTitle(value: String): String {
        val unescaped = TitleParser.htmlUnescape(value)
        val withoutCredit = stripFeatureCredit(unescaped)
        val withoutSubtitles = PARENTHETICAL.replace(withoutCredit) { match ->
            val text = match.value
            if (hasVersionMarker(text)) {
                text
            } else {
                val inner = text.trim('（', '(', '[', '【', '）', ')', ']', '】')
                if (hasCjk(inner)) text else " "
            }
        }
        return REPEATED_SPACE.replace(withoutSubtitles, " ").trim()
    }

    /** Cuts a "feat."/"ft." credit and everything after it, bracket included. */
    fun stripFeatureCredit(value: String): String {
        val out = value.trim()
        val lower = out.lowercase()
        for (marker in listOf("feat.", "featuring", "ft.", "feat ", "ft ")) {
            val index = lower.indexOf(marker)
            if (index >= 0) {
                var prefix = out.substring(0, index).trim()
                for (open in listOf("(", "（", "[")) {
                    if (prefix.endsWith(open)) {
                        prefix = prefix.dropLast(open.length).trim()
                        break
                    }
                }
                return prefix
            }
        }
        return out
    }

    /** buildMetadataSearchQuery: placeholders never reach the upstream. */
    fun buildSearchQuery(title: String, artist: String?, album: String?): String {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return ""
        val parts = mutableListOf(cleanTitle)
        val trimmedArtist = artist?.trim().orEmpty()
        if (!isPlaceholderArtist(trimmedArtist)) parts.add(trimmedArtist)
        val trimmedAlbum = album?.trim().orEmpty()
        if (!isPlaceholderAlbum(trimmedAlbum)) parts.add(trimmedAlbum)
        return parts.joinToString(" ")
    }

    /** Same recording: normalised equality, or equality after dropping a feature credit. */
    fun lyricTitleMatch(queryTitle: String, hitTitle: String): Boolean {
        val wanted = identity(queryTitle)
        val found = identity(hitTitle)
        if (wanted.isEmpty() || found.isEmpty()) return false
        if (wanted == found) return true
        val strippedWanted = identity(stripFeatureCredit(queryTitle))
        val strippedFound = identity(stripFeatureCredit(hitTitle))
        return strippedWanted.isNotEmpty() && strippedWanted == strippedFound
    }

    /** Equal artists, or a multi-artist credit that contains the wanted one. */
    fun lyricArtistMatch(queryArtist: String, hitArtist: String): Boolean {
        val wanted = identity(queryArtist)
        if (wanted.isEmpty()) return false
        if (wanted == identity(hitArtist)) return true
        for (part in splitArtists(hitArtist)) {
            if (identity(part) == wanted) return true
        }
        for (part in splitArtists(queryArtist)) {
            if (identity(part) == identity(hitArtist)) return true
        }
        return false
    }

    fun splitArtists(value: String): List<String> =
        value.split(*ARTIST_SEPARATORS).map { it.trim() }.filter { it.isNotEmpty() }

    /** Left-to-right multi-byte UTF-8 decode of a Base64 payload, null on garbage. */
    fun decodeBase64Utf8(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        return try {
            val bytes = Base64.getDecoder().decode(trimmed)
            val decoded = String(bytes, Charsets.UTF_8)
            if (decoded.contains('\uFFFD')) null else decoded
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun hasTimeTag(lyrics: String): Boolean = TIME_TAG.containsMatchIn(lyrics)

    /** A title that still looks like a file name (extension, separator, dot). */
    fun looksMessy(title: String): Boolean {
        val lower = title.trim().lowercase()
        for (suffix in listOf(".mp3", ".flac", ".m4a", ".wav", ".ogg", ".aac", ".opus", ".aiff", ".alac")) {
            if (lower.endsWith(suffix)) return true
        }
        return lower.contains('-') || lower.contains('_') || lower.contains('.')
    }

    /** iTunes' 100x100 artwork template upgraded to 600x600. */
    fun highResolutionArtwork(url: String): String =
        if (url.isEmpty()) "" else url.replace("100x100bb", "600x600bb")

    fun htmlUnescape(value: String): String = TitleParser.htmlUnescape(value)

    private fun hasCjk(value: String): Boolean =
        value.any { it.code in 0x4E00..0x9FFF || it.code in 0x3400..0x4DBF }
}
