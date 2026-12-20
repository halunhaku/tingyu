package com.halunhaku.tingyu.playback

import com.halunhaku.tingyu.domain.model.PlaybackErrorKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRecordThresholdTest {

    @Test
    fun normalTracksRecordAfterFiveSeconds() {
        assertEquals(5_000L, TingyuExoPlayerController.playRecordThresholdMs(0L))
        assertEquals(5_000L, TingyuExoPlayerController.playRecordThresholdMs(25_000L))
        assertEquals(5_000L, TingyuExoPlayerController.playRecordThresholdMs(240_000L))
    }

    @Test
    fun shortTracksRecordAfterTwentyPercent() {
        assertEquals(4_000L, TingyuExoPlayerController.playRecordThresholdMs(20_000L))
        assertEquals(1_200L, TingyuExoPlayerController.playRecordThresholdMs(6_000L))
        assertEquals(2, TingyuExoPlayerController.MAX_NETWORK_AUTO_RETRIES)
    }

    @Test
    fun serverHttpErrorsGetDistinctActionableCopy() {
        val token = PlaybackErrorMapper.mapHttpCode(401, isQuark = false, isTingyuServer = true)
        assertEquals(PlaybackErrorKind.LINK_EXPIRED, token.kind)
        assertTrue(token.message.contains("Token"))

        val upstream = PlaybackErrorMapper.mapHttpCode(422, isQuark = false, isTingyuServer = true)
        assertEquals(PlaybackErrorKind.LINK_EXPIRED, upstream.kind)
        assertTrue(upstream.message.contains("软路由服务中心"))

        val readOnly = PlaybackErrorMapper.mapHttpCode(403, isQuark = false, isTingyuServer = true)
        assertEquals(PlaybackErrorKind.SERVER_REJECTED, readOnly.kind)
        assertTrue(readOnly.message.contains("只读"))
    }
}
