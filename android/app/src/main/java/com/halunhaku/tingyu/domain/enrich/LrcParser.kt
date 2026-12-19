package com.halunhaku.tingyu.domain.enrich

import com.halunhaku.tingyu.domain.model.LrcLine
import com.halunhaku.tingyu.domain.model.ParsedLyrics

/**
 * LRC / plain-lyric parser shared by the enrich layer.
 *
 * Handles:
 *  - a leading UTF-8 BOM (dropped, as the desktop client does);
 *  - multiple time tags on one line (`[00:12.34][01:02.50]text`);
 *  - centisecond and millisecond fractions (`[mm:ss.xx]`, `[mm:ss.xxx]`);
 *  - `[offset:±ms]` (positive offset shifts lyrics earlier, per the LRC spec);
 *  - metadata tags (`[ti:]`, `[ar:]`, `[al:]`, `[by:]`, ...) which are skipped;
 *  - plain lyrics with no timestamps (synced is empty, plainText keeps lines).
 *
 * Timed lines are sorted by time; identical timestamps keep their file order.
 */
object LrcParser {

    private val TIME_TAG = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val OFFSET_TAG = Regex("""^\s*\[offset:\s*([+-]?\d+)\s*]\s*$""", RegexOption.IGNORE_CASE)
    private val METADATA_TAG = Regex("""^\s*\[[a-zA-Z#][^]]*:.*]\s*$""")

    fun parse(raw: String?): ParsedLyrics {
        if (raw.isNullOrBlank()) return ParsedLyrics(emptyList(), "")
        val text = raw.removePrefix("\uFEFF")
        val lines = text.split("\r\n", "\n", "\r")

        var offsetMs = 0L
        val synced = mutableListOf<LrcLine>()
        val plainLines = mutableListOf<String>()
        var sawTimestamp = false

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue

            OFFSET_TAG.matchEntire(trimmed)?.let { match ->
                offsetMs = match.groupValues[1].toLongOrNull() ?: 0L
                return@let
            }
            if (OFFSET_TAG.matches(trimmed)) continue

            val matches = TIME_TAG.findAll(trimmed).toList()
            if (matches.isEmpty()) {
                // Metadata-only tags carry no lyric text; plain lines do.
                if (!METADATA_TAG.matches(trimmed)) {
                    plainLines.add(trimmed)
                }
                continue
            }
            sawTimestamp = true
            val content = TIME_TAG.replace(trimmed, "").trim()
            if (content.isNotEmpty()) plainLines.add(content)
            for (match in matches) {
                val minutes = match.groupValues[1].toLongOrNull() ?: continue
                val seconds = match.groupValues[2].toLongOrNull() ?: continue
                val fractionRaw = match.groupValues[3]
                val fractionMs = when (fractionRaw.length) {
                    0 -> 0L
                    1 -> (fractionRaw.toLong() * 100L)
                    2 -> (fractionRaw.toLong() * 10L)
                    else -> fractionRaw.take(3).toLong()
                }
                var timeMs = minutes * 60_000L + seconds * 1_000L + fractionMs
                timeMs = (timeMs - offsetMs).coerceAtLeast(0L)
                synced.add(LrcLine(timeMs = timeMs, text = content))
            }
        }

        // Stable sort preserves the file order of equal timestamps.
        val ordered = if (sawTimestamp) synced.sortedBy { it.timeMs } else emptyList()
        // With timestamps, plainText follows playback order; without any, it
        // keeps the file's own lines.
        val plain = if (ordered.isNotEmpty()) {
            ordered.joinToString("\n") { it.text }
        } else {
            plainLines.joinToString("\n")
        }
        return ParsedLyrics(synced = ordered, plainText = plain)
    }
}
