package com.halunhaku.tingyu.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TitleParser mirrors the desktop client's internal/titleparse: the same
 * extension set, leading-number stripping, noise-tag removal and
 * Artist/Title/Album splitting rules.
 */
class TitleParserTest {

    @Test
    fun audioExtensionsMatchDesktopScannerSet() {
        val supported = listOf(
            "song.mp3", "song.FLAC", "song.m4a", "song.aac", "song.wav",
            "song.ogg", "song.opus", "song.aiff", "song.alac",
        )
        for (name in supported) {
            assertTrue("expected $name to be supported", TitleParser.isSupportedAudioFile(name))
        }
        val rejected = listOf("song.txt", "song.jpg", "mp3", "noext", ".mp3", "song.mp3.bak", "song.mp3/readme")
        for (name in rejected) {
            assertFalse("expected $name to be rejected", TitleParser.isSupportedAudioFile(name))
        }
        assertEquals(
            setOf("mp3", "flac", "m4a", "aac", "wav", "ogg", "opus", "aiff", "alac"),
            TitleParser.AUDIO_EXTENSIONS,
        )
    }

    @Test
    fun fileExtensionAndStemHandlePaths() {
        assertEquals("flac", TitleParser.fileExtension("dir.v1/晴天.FLAC"))
        assertEquals("", TitleParser.fileExtension("/music/noext"))
        assertEquals("", TitleParser.fileExtension(".mp3"))
        assertEquals("晴天", TitleParser.fileNameStem("/music/晴天.mp3"))
        assertEquals("readme", TitleParser.fileNameStem("readme"))
    }

    @Test
    fun twoPartNameWithKnownArtistSecondIsTitleFirst() {
        val parsed = TitleParser.parseFilename("七里香 - 周杰伦.flac")
        assertEquals("七里香", parsed.title)
        assertEquals("周杰伦", parsed.artist)
        assertEquals("未知专辑", parsed.album)
        assertFalse(parsed.ambiguousOrder)
    }

    @Test
    fun twoPartNameWithoutHintIsArtistFirstAndAmbiguous() {
        val parsed = TitleParser.parseFilename("周杰伦 - 七里香.mp3")
        assertEquals("七里香", parsed.title)
        assertEquals("周杰伦", parsed.artist)
        assertEquals("未知专辑", parsed.album)
        assertTrue(parsed.ambiguousOrder)
    }

    @Test
    fun leadingTrackNumberIsCapturedAndStripped() {
        val parsed = TitleParser.parseFilename("01. 晴天 - 周杰伦 - 叶惠美.mp3")
        assertEquals(1, parsed.trackNumber)
        assertEquals("晴天", parsed.title)
        assertEquals("周杰伦", parsed.artist)
        assertEquals("叶惠美", parsed.album)

        val single = TitleParser.parseFilename("03 - 夜曲.flac")
        assertEquals(3, single.trackNumber)
        assertEquals("夜曲", single.title)
        assertEquals("未知艺术家", single.artist)
        assertEquals("未知专辑", single.album)
    }

    @Test
    fun qualityTagSegmentNeverBecomesAlbum() {
        val parsed = TitleParser.parseFilename("清透 - 陈粒 - HQ.flac")
        assertFalse(parsed.album == "HQ")
        assertEquals("未知专辑", parsed.album)
        assertTrue(TitleParser.isNoiseAlbum("HQ"))
        assertTrue(TitleParser.isNoiseAlbum("无损"))
        assertTrue(TitleParser.isNoiseAlbum("Hi-Res"))
        assertFalse(TitleParser.isNoiseAlbum("叶惠美"))
    }

    @Test
    fun bracketedNoiseIsStrippedFromTitle() {
        val parsed = TitleParser.parseFilename("晴天 (Live) [320k].mp3")
        assertEquals("晴天", parsed.title)
        assertEquals("未知艺术家", parsed.artist)
        assertEquals("未知专辑", parsed.album)
        assertNull(parsed.trackNumber)
    }

    @Test
    fun htmlEntitiesAreDecoded() {
        val parsed = TitleParser.parseFilename("A &amp; B - C.mp3")
        assertEquals("C", parsed.title)
        assertEquals("A & B", parsed.artist)
        assertEquals("A & B", TitleParser.htmlUnescape("A &amp; B"))
        assertEquals("晴天", TitleParser.htmlUnescape("&#x6674;&#22825;"))
    }

    @Test
    fun singleNameBecomesTitleWithPlaceholders() {
        val parsed = TitleParser.parseFilename("晴天.mp3")
        assertEquals("晴天", parsed.title)
        assertEquals("未知艺术家", parsed.artist)
        assertEquals("未知专辑", parsed.album)
        assertNull(parsed.trackNumber)
    }
}
