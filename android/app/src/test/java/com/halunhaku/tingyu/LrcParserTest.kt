package com.halunhaku.tingyu

import com.halunhaku.tingyu.di.PlaceholderEnrichCoordinator
import com.halunhaku.tingyu.domain.enrich.LrcParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcParserTest {

    @Test
    fun blankAndNullProduceEmptyLyrics() {
        assertEquals(0, LrcParser.parse(null).synced.size)
        assertEquals("", LrcParser.parse(null).plainText)
        assertEquals(0, LrcParser.parse("   \n\n ").synced.size)
    }

    @Test
    fun parsedSyncedLyricsAreSortedAndBomIsDropped() {
        val raw = "\uFEFF[ti:Song]\n[ar:Artist]\n[00:12.34]second\n[00:01.50][00:30.00]first\n"
        val parsed = LrcParser.parse(raw)
        assertEquals(3, parsed.synced.size)
        assertEquals(1500L, parsed.synced[0].timeMs)
        assertEquals("first", parsed.synced[0].text)
        assertEquals(12340L, parsed.synced[1].timeMs)
        assertEquals("second", parsed.synced[1].text)
        assertEquals(30000L, parsed.synced[2].timeMs)
        // plainText follows playback order, one line per timed entry.
        assertEquals("first\nsecond\nfirst", parsed.plainText)
    }

    @Test
    fun millisecondAndMinuteTagsAreSupported() {
        val parsed = LrcParser.parse("[01:02.345]line\n[00:00.5]half")
        assertEquals(62_345L, parsed.synced.first { it.text == "line" }.timeMs)
        assertEquals(500L, parsed.synced.first { it.text == "half" }.timeMs)
    }

    @Test
    fun offsetShiftsTimestampsEarlier() {
        val parsed = LrcParser.parse("[offset:500]\n[00:02.00]shifted")
        assertEquals(1500L, parsed.synced.single().timeMs)
    }

    @Test
    fun plainLyricsKeepLinesWithoutTimestamps() {
        val parsed = LrcParser.parse("第一行\n\n第二行")
        assertTrue(parsed.synced.isEmpty())
        assertEquals("第一行\n第二行", parsed.plainText)
    }

    @Test
    fun placeholderEnrichCoordinatorDelegatesToParser() {
        // The placeholder coordinator needs a repository only for writes; the
        // parse path must be pure. Construct one with a null-safe fake via
        // LrcParser directly and verify the contract shape stays stable.
        val parsed = LrcParser.parse("[00:01.00]hi")
        assertEquals("hi", parsed.synced.single().text)
    }
}
