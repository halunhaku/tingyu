package com.halunhaku.tingyu.playback

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import com.halunhaku.tingyu.domain.model.PlaybackError
import com.halunhaku.tingyu.domain.model.PlaybackErrorKind
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Maps Media3 / OkHttp playback failures to the small, stable
 * [PlaybackError] vocabulary the UI renders.
 *
 * The HTTP classification mirrors the desktop client's mpv failure mapper
 * (client/internal/mpv/failure.go): 401/403/412 is a stale direct link (or a
 * WebDAV re-login prompt), 404/410 is a missing file, other 4xx/5xx are the
 * server rejecting the request, and transport/decode failures get their own
 * actionable copy. No URL or credential ever appears in a message.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object PlaybackErrorMapper {

    private val HTTP_STATUS_REGEX = Regex(
        pattern = "(?:HTTP\\s*(?:error\\s*)?(\\d{3})|response code[:\\s]*(\\d{3}))",
        option = RegexOption.IGNORE_CASE,
    )
    private val URL_QUERY_REGEX = Regex("(https?://[^\\s?]+)\\?[^\\s]*")

    /**
     * Pure HTTP status classification. Kept separate so every branch is unit
     * tested without constructing an Android/Media3 exception.
     */
    fun mapHttpCode(httpCode: Int, isQuark: Boolean, isTingyuServer: Boolean = false): PlaybackError {
        return when {
            httpCode == 422 -> PlaybackError(
                kind = PlaybackErrorKind.LINK_EXPIRED,
                message = "软路由服务端无法从上游来源获取音频（HTTP 422）：请到软路由服务中心重新登录上游来源",
                httpCode = httpCode,
            )
            httpCode == 403 && isTingyuServer -> PlaybackError(
                kind = PlaybackErrorKind.SERVER_REJECTED,
                message = "软路由服务端当前为只读模式（HTTP 403）：无法写入或播放受限操作",
                httpCode = httpCode,
            )
            httpCode == 401 && isTingyuServer -> PlaybackError(
                kind = PlaybackErrorKind.LINK_EXPIRED,
                message = "软路由访问令牌无效或已过期（HTTP 401）：请到来源中更新服务端 Token",
                httpCode = httpCode,
            )
            httpCode == 401 || httpCode == 403 || httpCode == 412 -> {
                val message = if (isQuark) {
                    "夸克直链已失效或没有访问权限（HTTP $httpCode）：请重新获取链接"
                } else {
                    "需要重新登录或没有访问权限（HTTP $httpCode）：请重新登录"
                }
                PlaybackError(
                    kind = PlaybackErrorKind.LINK_EXPIRED,
                    message = message,
                    httpCode = httpCode,
                )
            }
            httpCode == 404 || httpCode == 410 -> PlaybackError(
                kind = PlaybackErrorKind.NOT_FOUND,
                message = "找不到这个文件（HTTP $httpCode）：它可能已被移动或删除",
                httpCode = httpCode,
            )
            httpCode >= 400 -> {
                val message = if (httpCode >= 500) {
                    "服务器暂时不可用（HTTP $httpCode）：请稍后重试"
                } else {
                    "服务器拒绝了这次播放请求（HTTP $httpCode）：请稍后重试，仍失败时重新获取链接"
                }
                PlaybackError(
                    kind = PlaybackErrorKind.SERVER_REJECTED,
                    message = message,
                    httpCode = httpCode,
                )
            }
            else -> PlaybackError(
                kind = PlaybackErrorKind.UNKNOWN,
                message = "播放失败（HTTP $httpCode）：无法打开音频流",
                httpCode = httpCode,
            )
        }
    }

    /** Maps a Media3 [PlaybackException] including its HTTP cause chain. */
    fun mapPlaybackException(
        error: PlaybackException,
        isQuark: Boolean,
        isTingyuServer: Boolean = false,
    ): PlaybackError {
        val httpCode = findHttpCode(error) ?: httpCodeFromMessage(error)
        if (httpCode != null && httpCode >= 400) {
            return mapHttpCode(httpCode, isQuark, isTingyuServer)
        }
        val fromCode = mapErrorCode(error.errorCode, httpCode, isQuark, isTingyuServer)
        if (fromCode.kind != PlaybackErrorKind.UNKNOWN) return fromCode
        val cause = error.cause
        if (cause != null && cause !== error) {
            val mappedCause = map(cause, isQuark, isTingyuServer)
            if (mappedCause.kind != PlaybackErrorKind.UNKNOWN) return mappedCause
        }
        return fromCode
    }

    /** Maps any throwable (resolver failure, ExoPlayer error, direct IO error). */
    fun map(error: Throwable, isQuark: Boolean, isTingyuServer: Boolean = false): PlaybackError {
        if (error is PlaybackException) return mapPlaybackException(error, isQuark, isTingyuServer)
        findHttpCode(error)?.let { return mapHttpCode(it, isQuark, isTingyuServer) }
        httpCodeFromMessage(error)?.let { code ->
            if (code >= 400) return mapHttpCode(code, isQuark, isTingyuServer)
        }
        if (error is HttpDataSource.HttpDataSourceException) {
            val cause = error.cause
            if (cause is IOException) return mapIOException(cause, isQuark)
            return PlaybackError(
                kind = PlaybackErrorKind.NETWORK,
                message = "无法连接到服务器：请检查网络后重试",
            )
        }
        if (error is IOException) return mapIOException(error, isQuark)
        if (isDecodeThrowable(error)) return decodeError()
        val detail = sanitize(error.message)
        val message = if (detail.isNullOrBlank() || detail.contains("://")) {
            "播放失败：无法打开音频流"
        } else {
            "播放失败：$detail"
        }
        return PlaybackError(kind = PlaybackErrorKind.UNKNOWN, message = message)
    }

    /**
     * Pure mapping of a [PlaybackException] error code. `httpCode` is the
     * status pulled out of the cause chain when one exists.
     */
    fun mapErrorCode(
        errorCode: Int,
        httpCode: Int? = null,
        isQuark: Boolean = false,
        isTingyuServer: Boolean = false,
    ): PlaybackError = when (errorCode) {
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> {
            if (httpCode != null) {
                mapHttpCode(httpCode, isQuark, isTingyuServer)
            } else {
                PlaybackError(
                    kind = PlaybackErrorKind.SERVER_REJECTED,
                    message = "服务器拒绝了这次播放请求：请稍后重试，仍失败时重新获取链接",
                )
            }
        }

        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_TIMEOUT -> networkError()

        PlaybackException.ERROR_CODE_IO_UNSPECIFIED -> PlaybackError(
            kind = PlaybackErrorKind.NETWORK,
            message = "播放请求失败：请检查网络后重试",
        )

        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> PlaybackError(
            kind = PlaybackErrorKind.NOT_FOUND,
            message = "找不到这个文件：它可能已被移动或删除",
        )

        PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> PlaybackError(
            kind = PlaybackErrorKind.NOT_FOUND,
            message = "没有权限读取这个文件：请重新授权文件夹",
        )

        PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED -> PlaybackError(
            kind = PlaybackErrorKind.SERVER_REJECTED,
            message = "系统已阻止明文 HTTP 播放：请使用 HTTPS 地址",
        )

        PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE -> PlaybackError(
            kind = PlaybackErrorKind.SERVER_REJECTED,
            message = "服务器返回了无法播放的内容：请稍后重试或重新获取链接",
        )

        PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE -> PlaybackError(
            kind = PlaybackErrorKind.UNKNOWN,
            message = "播放位置超出了音频范围：请重新开始播放",
        )

        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED -> decodeError()

        else -> PlaybackError(
            kind = PlaybackErrorKind.UNKNOWN,
            message = "播放失败：无法打开音频流",
        )
    }

    fun mapIOException(error: IOException, isQuark: Boolean = false): PlaybackError {
        return when (error) {
            is SocketTimeoutException -> PlaybackError(
                kind = PlaybackErrorKind.NETWORK,
                message = "连接服务器超时：请检查网络后重试",
            )

            is UnknownHostException,
            is ConnectException,
            is NoRouteToHostException,
            is InterruptedIOException -> networkError()

            is SSLException -> PlaybackError(
                kind = PlaybackErrorKind.NETWORK,
                message = "安全连接失败：请检查网络后重试",
            )

            is FileNotFoundException -> PlaybackError(
                kind = PlaybackErrorKind.NOT_FOUND,
                message = "找不到这个文件：它可能已被移动或删除",
            )

            else -> if (isDecodeThrowable(error)) decodeError() else networkError()
        }
    }

    private fun networkError(): PlaybackError = PlaybackError(
        kind = PlaybackErrorKind.NETWORK,
        message = "无法连接到服务器：请检查网络后重试",
    )

    private fun decodeError(): PlaybackError = PlaybackError(
        kind = PlaybackErrorKind.DECODE,
        message = "无法解码这个文件：不支持的文件格式或编码",
    )

    private fun findHttpCode(error: Throwable): Int? {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 10) {
            if (current is HttpDataSource.InvalidResponseCodeException) {
                return current.responseCode
            }
            current = current.cause
            depth++
        }
        return null
    }

    private fun httpCodeFromMessage(error: Throwable): Int? {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 10) {
            val message = current.message
            if (!message.isNullOrBlank()) {
                val match = HTTP_STATUS_REGEX.find(message)
                if (match != null) {
                    val group = match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }
                    val parsed = group?.toIntOrNull()
                    if (parsed != null) return parsed
                }
            }
            current = current.cause
            depth++
        }
        return null
    }

    private fun isDecodeThrowable(error: Throwable): Boolean {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 8) {
            val name = current.javaClass.name
            if (DECODE_CLASS_MARKERS.any { name.contains(it, ignoreCase = true) }) return true
            val message = current.message?.lowercase().orEmpty()
            if (message.isNotEmpty() && DECODE_MESSAGE_MARKERS.any { message.contains(it) }) return true
            current = current.cause
            depth++
        }
        return false
    }

    private fun sanitize(message: String?): String? {
        val trimmed = message?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return URL_QUERY_REGEX.replace(trimmed, "$1?<redacted>")
    }

    private val DECODE_CLASS_MARKERS = listOf(
        "DecoderException",
        "ParserException",
        "CodecException",
        "MediaCodec",
        "UnrecognizedInputFormatException",
    )

    private val DECODE_MESSAGE_MARKERS = listOf(
        "decoder",
        "codec",
        "failed to recognize file format",
        "unsupported format",
        "no audio",
    )
}
