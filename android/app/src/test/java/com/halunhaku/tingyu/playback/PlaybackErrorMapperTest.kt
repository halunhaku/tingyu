package com.halunhaku.tingyu.playback

import androidx.media3.common.PlaybackException
import com.halunhaku.tingyu.domain.model.PlaybackErrorKind
import java.io.FileNotFoundException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackErrorMapperTest {

    private class FakeDecoderException(message: String) : Exception(message)

    @Test
    fun quarkAuthCodesMapToLinkExpiredWithQuarkCopy() {
        for (code in listOf(401, 403, 412)) {
            val error = PlaybackErrorMapper.mapHttpCode(code, isQuark = true)
            assertEquals(PlaybackErrorKind.LINK_EXPIRED, error.kind)
            assertEquals(code, error.httpCode)
            assertTrue("夸克 copy should mention 直链: ${error.message}", error.message.contains("直链"))
            assertTrue(error.message.contains(code.toString()))
        }
    }

    @Test
    fun webdavAuthCodesMapToLinkExpiredWithReloginCopy() {
        for (code in listOf(401, 403, 412)) {
            val error = PlaybackErrorMapper.mapHttpCode(code, isQuark = false)
            assertEquals(PlaybackErrorKind.LINK_EXPIRED, error.kind)
            assertEquals(code, error.httpCode)
            assertTrue("WebDAV copy should mention 登录: ${error.message}", error.message.contains("登录"))
            assertTrue(error.message.contains(code.toString()))
        }
    }

    @Test
    fun notFoundCodesMapToNotFound() {
        for (code in listOf(404, 410)) {
            val quark = PlaybackErrorMapper.mapHttpCode(code, isQuark = true)
            assertEquals(PlaybackErrorKind.NOT_FOUND, quark.kind)
            assertEquals(code, quark.httpCode)
            assertTrue(quark.message.contains("找不到"))
        }
    }

    @Test
    fun otherClientErrorsMapToServerRejected() {
        for (code in listOf(400, 405, 408, 413, 416, 429)) {
            val error = PlaybackErrorMapper.mapHttpCode(code, isQuark = false)
            assertEquals("HTTP $code", PlaybackErrorKind.SERVER_REJECTED, error.kind)
            assertEquals(code, error.httpCode)
            assertTrue(error.message.contains("拒绝"))
            assertTrue(error.message.contains(code.toString()))
        }
    }

    @Test
    fun serverErrorsMapToServerRejectedWithTemporaryUnavailableCopy() {
        for (code in listOf(500, 502, 503, 504)) {
            val error = PlaybackErrorMapper.mapHttpCode(code, isQuark = true)
            assertEquals("HTTP $code", PlaybackErrorKind.SERVER_REJECTED, error.kind)
            assertEquals(code, error.httpCode)
            assertTrue(error.message.contains("暂时不可用"))
        }
    }

    @Test
    fun nonErrorHttpCodesMapToUnknown() {
        for (code in listOf(200, 204, 206, 301, 302)) {
            val error = PlaybackErrorMapper.mapHttpCode(code, isQuark = false)
            assertEquals(PlaybackErrorKind.UNKNOWN, error.kind)
            assertEquals(code, error.httpCode)
        }
    }

    @Test
    fun networkErrorCodesMapToNetwork() {
        val codes = listOf(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        )
        for (code in codes) {
            val error = PlaybackErrorMapper.mapErrorCode(code)
            assertEquals("error code $code", PlaybackErrorKind.NETWORK, error.kind)
            assertTrue(error.message.contains("网络"))
            assertNull(error.httpCode)
        }
    }

    @Test
    fun decodeAndParserErrorCodesMapToDecode() {
        val codes = listOf(
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
        )
        for (code in codes) {
            val error = PlaybackErrorMapper.mapErrorCode(code)
            assertEquals("error code $code", PlaybackErrorKind.DECODE, error.kind)
            assertTrue(error.message.contains("解码"))
        }
    }

    @Test
    fun badHttpStatusErrorCodeUsesCauseStatusCodeWhenPresent() {
        val quark403 = PlaybackErrorMapper.mapErrorCode(
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            httpCode = 403,
            isQuark = true,
        )
        assertEquals(PlaybackErrorKind.LINK_EXPIRED, quark403.kind)
        assertEquals(403, quark403.httpCode)

        val notFound = PlaybackErrorMapper.mapErrorCode(
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            httpCode = 404,
            isQuark = false,
        )
        assertEquals(PlaybackErrorKind.NOT_FOUND, notFound.kind)
        assertEquals(404, notFound.httpCode)

        val server = PlaybackErrorMapper.mapErrorCode(
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            httpCode = 503,
            isQuark = false,
        )
        assertEquals(PlaybackErrorKind.SERVER_REJECTED, server.kind)
        assertEquals(503, server.httpCode)

        val noCode = PlaybackErrorMapper.mapErrorCode(
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            httpCode = null,
            isQuark = false,
        )
        assertEquals(PlaybackErrorKind.SERVER_REJECTED, noCode.kind)
        assertNull(noCode.httpCode)
        assertTrue(noCode.message.contains("拒绝"))
    }

    @Test
    fun ioErrorCodesMapToActionableKinds() {
        val fileNotFound = PlaybackErrorMapper.mapErrorCode(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
        assertEquals(PlaybackErrorKind.NOT_FOUND, fileNotFound.kind)

        val noPermission = PlaybackErrorMapper.mapErrorCode(PlaybackException.ERROR_CODE_IO_NO_PERMISSION)
        assertEquals(PlaybackErrorKind.NOT_FOUND, noPermission.kind)
        assertTrue(noPermission.message.contains("权限"))

        val cleartext = PlaybackErrorMapper.mapErrorCode(PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED)
        assertEquals(PlaybackErrorKind.SERVER_REJECTED, cleartext.kind)
        assertTrue(cleartext.message.contains("HTTPS"))

        val badContentType = PlaybackErrorMapper.mapErrorCode(
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
        )
        assertEquals(PlaybackErrorKind.SERVER_REJECTED, badContentType.kind)

        val outOfRange = PlaybackErrorMapper.mapErrorCode(
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
        )
        assertEquals(PlaybackErrorKind.UNKNOWN, outOfRange.kind)
    }

    @Test
    fun unknownErrorCodeStaysUnknown() {
        val error = PlaybackErrorMapper.mapErrorCode(PlaybackException.ERROR_CODE_UNSPECIFIED)
        assertEquals(PlaybackErrorKind.UNKNOWN, error.kind)
        assertTrue(error.message.contains("无法打开音频流"))
    }

    @Test
    fun transportExceptionsMapToNetwork() {
        val exceptions = listOf(
            UnknownHostException("no host"),
            ConnectException("refused"),
            NoRouteToHostException("no route"),
            SocketTimeoutException("timeout"),
            InterruptedIOException("interrupted"),
        )
        for (exception in exceptions) {
            val mapped = PlaybackErrorMapper.map(exception, isQuark = false)
            assertEquals(exception.javaClass.simpleName, PlaybackErrorKind.NETWORK, mapped.kind)
            assertTrue(mapped.message.contains("网络") || mapped.message.contains("超时"))
            assertNull(mapped.httpCode)
        }

        val timeout = PlaybackErrorMapper.map(SocketTimeoutException("timed out"), isQuark = false)
        assertTrue(timeout.message.contains("超时"))
    }

    @Test
    fun fileNotFoundIoMapsToNotFound() {
        val mapped = PlaybackErrorMapper.map(FileNotFoundException("/music/missing.flac"), isQuark = false)
        assertEquals(PlaybackErrorKind.NOT_FOUND, mapped.kind)
        assertTrue(mapped.message.contains("找不到"))
    }

    @Test
    fun decodeExceptionsMapToDecode() {
        val fromName = PlaybackErrorMapper.map(FakeDecoderException("bad sample"), isQuark = false)
        assertEquals(PlaybackErrorKind.DECODE, fromName.kind)
        assertTrue(fromName.message.contains("解码"))

        val fromMessage = PlaybackErrorMapper.map(IllegalStateException("Failed to initialize decoder"), isQuark = false)
        assertEquals(PlaybackErrorKind.DECODE, fromMessage.kind)
    }

    @Test
    fun httpStatusInThrowableMessageIsClassified() {
        val quark = PlaybackErrorMapper.map(IllegalStateException("HTTP 403 Forbidden"), isQuark = true)
        assertEquals(PlaybackErrorKind.LINK_EXPIRED, quark.kind)
        assertEquals(403, quark.httpCode)

        val okhttpStyle = PlaybackErrorMapper.map(
            IllegalStateException("Invalid response code: 404"),
            isQuark = false,
        )
        assertEquals(PlaybackErrorKind.NOT_FOUND, okhttpStyle.kind)
        assertEquals(404, okhttpStyle.httpCode)

        val server = PlaybackErrorMapper.map(IllegalStateException("HTTP 502 Bad Gateway"), isQuark = false)
        assertEquals(PlaybackErrorKind.SERVER_REJECTED, server.kind)
        assertEquals(502, server.httpCode)
    }

    @Test
    fun unknownExceptionUsesSafeFallbackCopy() {
        val mapped = PlaybackErrorMapper.map(
            IllegalStateException("failed opening https://cdn.example/song.flac?sign=secret"),
            isQuark = false,
        )
        assertEquals(PlaybackErrorKind.UNKNOWN, mapped.kind)
        assertTrue(mapped.message.contains("无法打开音频流"))
        assertTrue("URL query must not leak", !mapped.message.contains("sign=secret"))
        assertNull(mapped.httpCode)
    }
}
