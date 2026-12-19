package com.halunhaku.tingyu.sources

import com.halunhaku.tingyu.data.db.UNKNOWN_ALBUM
import com.halunhaku.tingyu.data.db.UNKNOWN_ARTIST

/** What a file name could be split into (mirrors titleparse.ParsedSongInfo). */
data class ParsedFilename(
    val title: String,
    val artist: String,
    val album: String = UNKNOWN_ALBUM,
    val trackNumber: Int? = null,
    /** True when a two-part name was split into Artist/Title without a hint. */
    val ambiguousOrder: Boolean = false,
)

/**
 * SmartTitleParser: the port of the desktop client's internal/titleparse
 * (itself a port of the Flutter app's smart_title_parser.dart). Remote sources
 * only have file names, so this is the metadata the enricher starts from.
 */
object TitleParser {

    /**
     * The nine container formats the scanner accepts, matching the desktop
     * scan.SupportedExtensions set case-insensitively.
     */
    val AUDIO_EXTENSIONS: Set<String> = setOf(
        "mp3", "flac", "m4a", "aac", "wav", "ogg", "opus", "aiff", "alac",
    )

    private val NOISE_PATTERNS = listOf(
        Regex(
            """\s*\[(?:HQ|SQ|FLAC|Hi-Res|320k|128k|\d+kbps|无损|高品质|现场|Live|官方|伴奏|Remix).*?]""",
            RegexOption.IGNORE_CASE,
        ),
        Regex(
            """\s*\((?:HQ|SQ|FLAC|Hi-Res|320k|128k|\d+kbps|无损|高品质|现场|Live|伴奏|Remix|韩语中字|live版).*?\)""",
            RegexOption.IGNORE_CASE,
        ),
        Regex("""[-_](?:320k|128k|flac|hq|sq)""", RegexOption.IGNORE_CASE),
    )

    private val NOISE_ALBUM = Regex(
        """^(?:HQ|SQ|FLAC|Hi-?Res|HR|320k|128k|192k|256k|\d+kbps|无损|高品质|高品|母带|超品)$""",
        RegexOption.IGNORE_CASE,
    )

    private val LEADING_NUMBER = Regex("""^\s*(\d{1,3})\s*[-._\s]\s*""")
    private val EDGE_PUNCTUATION = Regex("""^[.\s_-]+|[.\s_-]+$""")
    private val PART_SEPARATOR = Regex("""[-_|]""")
    private val HTML_ENTITY = Regex("""&(#x?[0-9A-Fa-f]+|[A-Za-z]+);""")

    private val NAMED_ENTITIES = mapOf(
        "amp" to "&",
        "lt" to "<",
        "gt" to ">",
        "quot" to "\"",
        "apos" to "'",
        "nbsp" to " ",
    )

    /** True when [nameOrPath] ends with one of the nine supported extensions. */
    fun isSupportedAudioFile(nameOrPath: String): Boolean {
        val ext = fileExtension(nameOrPath)
        return ext.isNotEmpty() && ext in AUDIO_EXTENSIONS
    }

    /** Lower-case extension without the dot, empty for dot-files and no suffix. */
    fun fileExtension(nameOrPath: String): String {
        val slash = maxOf(nameOrPath.lastIndexOf('/'), nameOrPath.lastIndexOf('\\'))
        val dot = nameOrPath.lastIndexOf('.')
        if (dot <= 0 || dot <= slash || dot == nameOrPath.length - 1) return ""
        return nameOrPath.substring(dot + 1).lowercase()
    }

    /** The last path segment with its final extension removed. */
    fun fileNameStem(nameOrPath: String): String {
        val slash = maxOf(nameOrPath.lastIndexOf('/'), nameOrPath.lastIndexOf('\\'))
        val base = nameOrPath.substring(slash + 1)
        val dot = base.lastIndexOf('.')
        return if (dot > 0) base.substring(0, dot) else base
    }

    /**
     * Parses `歌手 - 歌名 - 专辑`, `歌名 - 周杰伦`, `01. 歌名` and the rest of
     * the conventions the desktop parser understands.
     */
    fun parseFilename(filename: String): ParsedFilename {
        var clean = htmlUnescape(filename)

        // 1. Drop the extension when the caller left it on.
        val dot = clean.lastIndexOf('.')
        if (dot > 0 && dot >= clean.length - 5) {
            val ext = clean.substring(dot + 1).lowercase()
            if (ext in AUDIO_EXTENSIONS) clean = clean.substring(0, dot)
        }

        // 2. Capture the track number, then drop the leading number.
        val trackNumber = LEADING_NUMBER.find(clean)?.groupValues?.get(1)?.toIntOrNull()
        clean = stripLeadingNumbers(clean)

        // 3. Split on the separators, cleaning each part and dropping pure
        //    quality/version tags so they never leak into the Album.
        val parts = PART_SEPARATOR.split(clean)
            .map { cleanPart(it) }
            .filter { it.isNotEmpty() }
            .filter { !isNoiseAlbum(it) }

        return when {
            parts.size >= 3 -> {
                if (looksLikeKnownArtist(parts[1])) {
                    // 歌名 - 艺术家 - 专辑
                    ParsedFilename(
                        title = parts[0],
                        artist = parts[1],
                        album = parts[2],
                        trackNumber = trackNumber,
                    )
                } else {
                    // 艺术家 - 歌名 - 专辑/版本
                    ParsedFilename(
                        title = stripLeadingNumbers(parts[1]),
                        artist = stripLeadingNumbers(parts[0]),
                        album = cleanPart(parts[2]),
                        trackNumber = trackNumber,
                    )
                }
            }
            parts.size == 2 -> {
                if (looksLikeKnownArtist(parts[1])) {
                    // 歌名 - 艺术家
                    ParsedFilename(
                        title = stripLeadingNumbers(parts[0]),
                        artist = stripLeadingNumbers(parts[1]),
                        album = UNKNOWN_ALBUM,
                        trackNumber = trackNumber,
                    )
                } else {
                    // 艺术家 - 歌名 (could equally be 歌名 - 艺术家; the enricher retries)
                    ParsedFilename(
                        title = stripLeadingNumbers(parts[1]),
                        artist = stripLeadingNumbers(parts[0]),
                        album = UNKNOWN_ALBUM,
                        trackNumber = trackNumber,
                        ambiguousOrder = true,
                    )
                }
            }
            parts.size == 1 -> ParsedFilename(
                title = parts[0],
                artist = UNKNOWN_ARTIST,
                album = UNKNOWN_ALBUM,
                trackNumber = trackNumber,
            )
            else -> ParsedFilename(
                title = cleanPart(clean),
                artist = UNKNOWN_ARTIST,
                album = UNKNOWN_ALBUM,
                trackNumber = trackNumber,
            )
        }
    }

    /** Keeps only the desktop parser's rule: 周杰伦 and the 周杰 prefix. */
    private fun looksLikeKnownArtist(part: String): Boolean {
        val value = part.trim()
        return value == "周杰伦" || value == "周杰倫" || value.contains("周杰")
    }

    /** True when [s] is a pure audio quality/version tag (HQ, FLAC, 无损, ...). */
    fun isNoiseAlbum(s: String): Boolean {
        val value = trimPunctuation(s.trim())
        if (value.isEmpty()) return false
        return NOISE_ALBUM.matches(value)
    }

    /** Trims edge punctuation and strips bitrate/quality annotations. */
    fun cleanPart(input: String): String {
        var value = trimPunctuation(htmlUnescape(input))
        for (pattern in NOISE_PATTERNS) {
            value = pattern.replace(value, "")
        }
        return trimPunctuation(value)
    }

    /** Removes `01. ` / `3 - ` / `12_` prefixes. */
    fun stripLeadingNumbers(input: String): String =
        trimPunctuation(LEADING_NUMBER.replace(input, ""))

    private fun trimPunctuation(value: String): String = EDGE_PUNCTUATION.replace(value, "")

    /** Decodes the HTML entities the desktop parser handles via html.UnescapeString. */
    fun htmlUnescape(value: String): String {
        if (!value.contains('&')) return value
        return HTML_ENTITY.replace(value) { match ->
            val body = match.groupValues[1]
            when {
                body.startsWith("#x", ignoreCase = true) ->
                    body.substring(2).toIntOrNull(16)?.let(::codePointString) ?: match.value
                body.startsWith("#") ->
                    body.substring(1).toIntOrNull()?.let(::codePointString) ?: match.value
                else -> NAMED_ENTITIES[body.lowercase()] ?: match.value
            }
        }
    }

    private fun codePointString(codePoint: Int): String? = when {
        codePoint in 0x1..0x10FFFF && codePoint !in 0xD800..0xDFFF ->
            String(Character.toChars(codePoint))
        else -> null
    }
}
