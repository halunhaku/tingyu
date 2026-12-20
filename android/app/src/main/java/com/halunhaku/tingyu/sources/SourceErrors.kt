package com.halunhaku.tingyu.sources

import kotlinx.coroutines.CancellationException

/** Coarse failure classification for the source layer (mirrors sources.ErrorKind). */
enum class SourceErrorKind {
    AUTH,
    RATE_LIMITED,
    NETWORK,
    NOT_FOUND,
    PARSE,
    OTHER,

    /** Remote server is running in read-only mode (`403 read_only`). */
    READ_ONLY,

    /** An upstream source on the server rejected its credentials (`422 source_auth_failed`). */
    UPSTREAM_AUTH,
}

/**
 * A classified source failure carrying the sentence the UI shows. The copy in
 * [SourceErrorMessages] is byte-identical to the desktop client's
 * internal/sources/errors.go (which itself ports the Flutter client).
 */
class SourceOperationException(
    val kind: SourceErrorKind,
    message: String,
    cause: Throwable? = null,
    /** Optional server error code (`{"error":{"code":...}}`) for specific handling. */
    val code: String? = null,
) : Exception(message, cause)

object SourceErrorMessages {
    const val WEBDAV_BLANK_URL = "请填写 WebDAV 地址"
    const val WEBDAV_INVALID_URL = "WebDAV 地址无效：需要 http(s):// 开头的完整地址"
    const val WEBDAV_UNAUTHORIZED = "WebDAV 认证失败，请检查账号和应用专用密码"
    const val WEBDAV_FORBIDDEN = "WebDAV 拒绝访问该目录 (403 Forbidden)"

    /** Nutstore's temporary flow-control answer. */
    const val WEBDAV_FLOW_CONTROL = "坚果云提示请求过于频繁 (503 临时流控)，请等待 5-10 分钟自动解封"
    const val WEBDAV_BLOCKED = "坚果云提示请求过于频繁（临时封禁中），请稍候 5-10 分钟自动解封"

    const val QUARK_UNAUTHENTICATED = "夸克网盘登录凭据已失效，请重新登录"
    const val QUARK_RATE_LIMITED = "夸克网盘请求过于频繁，请稍候再试"
    const val QUARK_COOKIE_FORMAT = "Cookie 为空或格式不正确，请粘贴完整的 Cookie 请求头"
    const val QUARK_SESSION_EXPIRED = "Cookie 已失效或过期，请重新选择登录方式"
    const val QUARK_AUTH_UNAVAILABLE = "暂时无法校验夸克登录，请检查网络后重试"

    const val TINGYU_SERVER_BLANK_URL = "请填写听屿服务端地址"
    const val TINGYU_SERVER_INVALID_URL = "服务端地址无效：需要 http:// 或 https:// 开头的完整地址"
    const val TINGYU_SERVER_HTTPS_REQUIRED =
        "公网地址请使用 https://，仅局域网或 Tailscale 内网允许 http://"
    const val TINGYU_SERVER_BASE_PATH_NOT_ALLOWED =
        "服务端地址只需填写根地址（如 http://100.x.y.z:8787），不要包含 /api/v1 等路径"
    const val TINGYU_SERVER_UNAUTHORIZED = "访问令牌无效或已过期，请检查服务端访问令牌"
    const val TINGYU_SERVER_TOKEN_MISSING = "听屿服务端来源缺少访问令牌，请重新添加来源"
    const val TINGYU_SERVER_READ_ONLY = "听屿服务端当前为只读模式，无法写入曲库"
    const val TINGYU_SERVER_UPSTREAM_AUTH = "服务端上游来源认证失败，请到软路由服务中心重新登录上游来源"
}

/** True when the failure means the stored credential must be re-entered. */
fun Throwable.isAuthFailure(): Boolean =
    this is SourceOperationException && kind == SourceErrorKind.AUTH

/**
 * Runs [block] and wraps its outcome in a [Result], letting coroutine
 * cancellation propagate instead of being swallowed into a failure.
 */
internal suspend fun <T> sourceResult(block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }
