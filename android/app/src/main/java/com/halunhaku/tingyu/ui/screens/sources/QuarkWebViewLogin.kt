package com.halunhaku.tingyu.ui.screens.sources

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import com.halunhaku.tingyu.di.AppContainer
import com.halunhaku.tingyu.sources.QuarkClient
import com.halunhaku.tingyu.sources.hasQuarkSessionCookie
import com.halunhaku.tingyu.sources.mergeCookieHeaders
import com.halunhaku.tingyu.ui.screens.common.TingyuChipButton
import com.halunhaku.tingyu.ui.screens.common.TingyuIconButton
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * In-app Quark Netdisk web login.
 *
 * Ported from the Flutter client's quark_web_login_page.dart (commit
 * 8d008a22), which documented three traps that still apply:
 *  1. Do not open pan.quark.cn; its mobile page pushes the app download. Go to
 *     the official PC CAS login page instead.
 *  2. Do not use the default WebView UA (it carries `wv` / `Version/4.0` and
 *     Quark treats it as an embedded App page). Use the desktop Electron UA.
 *  3. Intercept non-http schemes (`intent://`, `quark://`, `ucbrowser://`,
 *     `market://`, `tbopen://`) so the login flow never hands off to the app
 *     store or the Quark app.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun QuarkWebViewLogin(
    container: AppContainer,
    onLoggedIn: (cookie: String, accountName: String?) -> Unit,
) {
    val colors = LocalTingyuColors.current
    val scope = rememberCoroutineScope()
    val latestOnLoggedIn by rememberUpdatedState(onLoggedIn)

    var webView by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var loading by remember { mutableStateOf(true) }
    var validating by remember { mutableStateOf(false) }
    var completed by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var lastAttemptedCookie by remember { mutableStateOf("") }
    var pageError by remember { mutableStateOf<String?>(null) }

    fun readCookieHeader(): String {
        val manager = CookieManager.getInstance()
        runCatching { manager.flush() }
        val headers = COOKIE_ORIGINS.map { origin ->
            runCatching { manager.getCookie(origin) }.getOrNull()
        }
        return mergeCookieHeaders(headers)
    }

    fun probe(auto: Boolean) {
        if (validating || completed) return
        val merged = readCookieHeader()
        if (merged.isEmpty()) {
            if (!auto) {
                statusIsError = true
                statusMessage = "还没读取到登录凭证，请先在页面里完成登录"
            }
            return
        }
        if (!hasQuarkSessionCookie(merged)) {
            if (!auto) {
                statusIsError = true
                statusMessage = "尚未检测到登录态 Cookie（__pus / __puus），请先完成登录"
            }
            return
        }
        if (auto && merged == lastAttemptedCookie) return
        lastAttemptedCookie = merged
        validating = true
        statusIsError = false
        statusMessage = "正在校验登录状态…"
        scope.launch {
            container.sourceCoordinator.validateQuarkCookie(merged)
                .onSuccess { name ->
                    validating = false
                    if (!completed) {
                        completed = true
                        statusMessage = "登录成功，正在进入下一步…"
                        latestOnLoggedIn(merged, name)
                    }
                }
                .onFailure { error ->
                    validating = false
                    if (!completed) {
                        statusIsError = true
                        statusMessage = error.message
                            ?.takeIf { it.isNotBlank() }
                            ?: "登录校验失败，请重试或点击「我已登录，继续」"
                    }
                }
        }
    }

    fun reloadLoginPage() {
        statusMessage = null
        statusIsError = false
        pageError = null
        lastAttemptedCookie = ""
        loading = true
        progress = 0f
        webView?.loadUrl(QUARK_LOGIN_URL)
    }

    fun clearCookiesAndReload() {
        val manager = CookieManager.getInstance()
        manager.removeAllCookies {
            runCatching { manager.flush() }
            reloadLoginPage()
        }
    }

    BackHandler(enabled = webView?.canGoBack() == true) {
        webView?.goBack()
    }

    // Login success often lands on a callback page that fires no reliable
    // navigation event, so poll gently in addition to onPageFinished.
    LaunchedEffect(Unit) {
        while (isActive && !completed) {
            delay(2_000L)
            probe(auto = true)
        }
    }

    // Insets are supplied by the full-screen Quark wizard container
    // (safeDrawingPadding), so no extra system-bar padding is needed here.
    Column(
        modifier = Modifier.fillMaxSize(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = TingyuSpace.Space8, vertical = TingyuSpace.Space4),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "在下方登录夸克账号",
                style = TingyuType.Label,
                color = colors.textSecondary,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = TingyuSpace.Space4),
                maxLines = 1,
            )
            TingyuIconButton(
                icon = Icons.Filled.Refresh,
                contentDescription = "刷新登录页面",
                onClick = {
                    statusMessage = null
                    webView?.reload()
                },
                tint = colors.textSecondary,
            )
            TingyuIconButton(
                icon = Icons.Filled.DeleteSweep,
                contentDescription = "清除 Cookie 重新登录",
                onClick = { clearCookiesAndReload() },
                tint = colors.textSecondary,
            )
            TingyuChipButton(
                label = if (validating) "验证中…" else "我已登录，继续",
                filled = true,
                enabled = !validating && !completed,
                onClick = { probe(auto = false) },
            )
        }
        if (loading && progress in 0f..0.999f) {
            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = colors.accent,
                trackColor = colors.surfaceSunken,
            )
        }
        val message = statusMessage
        if (!message.isNullOrBlank()) {
            Text(
                text = message,
                style = TingyuType.Small,
                color = if (statusIsError) colors.danger else colors.textSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = TingyuSpace.Space12, vertical = TingyuSpace.Space2),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { viewContext ->
                    WebView(viewContext).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = false
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.userAgentString = QuarkClient.USER_AGENT
                        val cookieManager = CookieManager.getInstance()
                        cookieManager.setAcceptCookie(true)
                        cookieManager.setAcceptThirdPartyCookies(this, true)
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress / 100f
                                loading = newProgress < 100
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                loading = true
                                pageError = null
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                loading = false
                                progress = 1f
                                if (isQuarkLoginDomain(url)) {
                                    view?.let { applyResponsiveViewport(it) }
                                    view?.let { rewriteIntentLinks(it) }
                                }
                                probe(auto = true)
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?,
                            ) {
                                if (request?.isForMainFrame != true) return
                                loading = false
                                val description = error?.description?.toString()
                                    ?.takeIf { it.isNotBlank() }
                                    ?: "网络连接失败"
                                pageError = "登录页面加载失败：$description"
                            }

                            override fun onReceivedHttpError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                errorResponse: WebResourceResponse?,
                            ) {
                                if (request?.isForMainFrame != true) return
                                val statusCode = errorResponse?.statusCode ?: return
                                if (statusCode < 400) return
                                loading = false
                                pageError = "登录页面加载失败（HTTP $statusCode），请检查网络后重试"
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): Boolean {
                                val target = request?.url?.toString() ?: return true
                                return handleWebNavigation(view, target) { probe(auto = true) }
                            }
                        }
                        webView = this
                        loadUrl(QUARK_LOGIN_URL)
                    }
                },
            )
            val error = pageError
            if (error != null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(colors.canvas)
                        .padding(TingyuSpace.Space24),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = "无法加载登录页面",
                        style = TingyuType.H3,
                        color = colors.textPrimary,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = error,
                        style = TingyuType.Small,
                        color = colors.danger,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = TingyuSpace.Space8),
                    )
                    TingyuChipButton(
                        label = "重新加载",
                        icon = Icons.Filled.Refresh,
                        filled = true,
                        onClick = { reloadLoginPage() },
                        modifier = Modifier.padding(top = TingyuSpace.Space16),
                    )
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webView?.let { view ->
                runCatching { view.stopLoading() }
                runCatching { view.loadUrl("about:blank") }
                runCatching {
                    (view.parent as? android.view.ViewGroup)?.removeView(view)
                }
                runCatching { view.destroy() }
            }
            webView = null
        }
    }
}

/**
 * Mobile SMS login page: verified on-device to return HTTP 200 (the old
 * `custom_login_type=common` page was retired).
 */
internal const val QUARK_LOGIN_URL =
    "https://uop.quark.cn/cas/custom/login?custom_login_type=mobile&client_id=532&display=pc"

/**
 * True when [rawUrl] belongs to Quark's own login domains. JavaScript
 * injection (viewport fix + intent link rewrite) is limited to this
 * whitelist so arbitrary navigated pages never receive injected scripts.
 */
internal fun isQuarkLoginDomain(rawUrl: String?): Boolean {
    val url = rawUrl?.trim().orEmpty().toHttpUrlOrNull() ?: return false
    if (url.scheme != "https" && url.scheme != "http") return false
    val host = url.host.lowercase()
    return host == "quark.cn" || host.endsWith(".quark.cn")
}

/** Quark domains that participate in the CAS login flow. */
private val COOKIE_ORIGINS = listOf(
    "https://pan.quark.cn",
    "https://drive.quark.cn",
    "https://drive-pc.quark.cn",
    "https://passport.quark.cn",
    "https://uop.quark.cn",
)

/**
 * Handles a top-level navigation request. Returns true when WebView should
 * block the URL itself (all non-http(s) schemes and APK downloads). For an
 * `intent://` URL with a web fallback, the fallback is loaded in place so the
 * login continues without leaving the WebView.
 */
internal fun handleWebNavigation(
    view: WebView?,
    rawUrl: String,
    onBlockedNonWeb: () -> Unit,
): Boolean {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return true
    val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return true
    val scheme = uri.scheme?.lowercase().orEmpty()
    if (scheme == "http" || scheme == "https") {
        val path = uri.path?.lowercase().orEmpty()
        return path.endsWith(".apk")
    }
    if (scheme == "intent") {
        val fallback = parseIntentFallbackUrl(trimmed)
        if (fallback != null && view != null) {
            view.loadUrl(fallback)
        } else if (fallback == null) {
            onBlockedNonWeb()
        }
        return true
    }
    onBlockedNonWeb()
    return true
}

/** Extracts an http(s) `S.browser_fallback_url` or `scheme=` target from intent URLs. */
internal fun parseIntentFallbackUrl(url: String): String? {
    val fallbackMatch = Regex("""S\.browser_fallback_url=([^;]+)""").find(url)
    if (fallbackMatch != null) {
        val decoded = runCatching { Uri.decode(fallbackMatch.groupValues[1]) }.getOrNull()
        if (decoded != null && (decoded.startsWith("http://") || decoded.startsWith("https://"))) {
            return decoded
        }
    }
    val schemeMatch = Regex(""";scheme=([^;]+);""").find(url)?.groupValues?.get(1)?.lowercase()
    if ((schemeMatch == "http" || schemeMatch == "https") && url.startsWith("intent://")) {
        val path = url.removePrefix("intent://").substringBefore('#')
        return "$schemeMatch://$path"
    }
    return null
}

/**
 * Gives the mobile login page a readable phone viewport instead of the old
 * `initial-scale=0.28` shrink, while keeping pinch-to-zoom available so the
 * SMS inputs stay legible and tappable.
 */
private fun applyResponsiveViewport(view: WebView) {
    view.evaluateJavascript(
        """(function () {
  var content = 'width=device-width, initial-scale=1.0, maximum-scale=5.0, user-scalable=yes';
  var metas = document.querySelectorAll('meta[name="viewport"]');
  if (!metas || metas.length === 0) {
    var meta = document.createElement('meta');
    meta.name = 'viewport';
    meta.content = content;
    document.head.appendChild(meta);
  } else {
    metas.forEach(function (node) { node.content = content; });
  }
})();""",
        null,
    )
}

/** Rewrites intent:// links with a browser fallback in their click handler. */
private fun rewriteIntentLinks(view: WebView) {
    view.evaluateJavascript(
        """(function () {
  function fallback(href) {
    var match = href.match(/S\.browser_fallback_url=([^;]+)/);
    if (match) {
      try { return decodeURIComponent(match[1]); } catch (e) { return null; }
    }
    return null;
  }
  document.addEventListener('click', function (event) {
    var node = event.target;
    while (node && node.tagName !== 'A') {
      node = node.parentElement;
    }
    if (!node || !node.href || node.href.indexOf('intent:') !== 0) {
      return;
    }
    var next = fallback(node.href);
    if (next) {
      event.preventDefault();
      event.stopPropagation();
      window.location.href = next;
    }
  }, true);
})();""",
        null,
    )
}
