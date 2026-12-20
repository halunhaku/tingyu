package com.halunhaku.tingyu.sources

import com.halunhaku.tingyu.data.db.MusicSourceEntity
import com.halunhaku.tingyu.data.prefs.CredentialStore
import com.halunhaku.tingyu.domain.model.SourceKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * OkHttp interceptor that attaches `Authorization: Bearer <token>` to
 * authenticated Tingyu Server `/cover` requests. Cover URLs stored in Room
 * are versioned but token-free, so credentials never leak into the database
 * or cloud backups; the interceptor resolves the token for the matching
 * `tingyu_server` base URL from an in-memory registry.
 */
class TingyuServerCoverAuthInterceptor(
    private val tokenProvider: (HttpUrl) -> String?,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        if (request.header(AUTHORIZATION) == null && isCoverRequest(url)) {
            val token = tokenProvider(url)?.trim()?.takeIf { it.isNotEmpty() }
            if (token != null) {
                val authed = request.newBuilder()
                    .header(AUTHORIZATION, "Bearer $token")
                    .build()
                return chain.proceed(authed)
            }
        }
        return chain.proceed(request)
    }

    companion object {
        const val AUTHORIZATION = "Authorization"
        private val COVER_PATH = Regex("^/api/v1/tracks/[^/]+/cover$")

        fun isCoverRequest(url: HttpUrl): Boolean = COVER_PATH.matches(url.encodedPath)
    }
}

/**
 * In-memory `base URL -> token` registry for [TingyuServerCoverAuthInterceptor].
 * The first lookup loads all `tingyu_server` sources off the main thread (the
 * interceptor always runs on an OkHttp dispatcher thread) and caches the map;
 * [invalidate] is called when sources are added/deleted or tokens rotate.
 */
class TingyuServerCoverAuth(
    private val credentialStore: CredentialStore,
    private val loadServerSources: suspend () -> List<MusicSourceEntity>,
) {
    private data class Entry(val baseUrl: HttpUrl, val token: String)

    @Volatile
    private var entries: List<Entry>? = null

    fun invalidate() {
        entries = null
    }

    fun tokenFor(url: HttpUrl): String? {
        val list = entries ?: synchronized(this) {
            entries ?: loadEntries().also { entries = it }
        }
        return list
            .filter { matchesBase(url, it.baseUrl) }
            .maxByOrNull { it.baseUrl.encodedPath.length }
            ?.token
    }

    private fun matchesBase(url: HttpUrl, base: HttpUrl): Boolean =
        url.scheme == base.scheme &&
            url.host == base.host &&
            url.port == base.port &&
            basePathPrefix(base).let { url.encodedPath.startsWith(it) }

    private fun basePathPrefix(base: HttpUrl): String {
        val root = base.encodedPath.trimEnd('/')
        return "$root/api/v1/tracks/"
    }

    private fun loadEntries(): List<Entry> {
        val sources = runBlocking(Dispatchers.IO) { loadServerSources() }
        return sources.mapNotNull { source ->
            if (SourceKind.fromWire(source.kind) != SourceKind.TINGYU_SERVER) return@mapNotNull null
            val raw = source.webdavUrl?.trim().orEmpty()
            if (raw.isEmpty()) return@mapNotNull null
            // Invalid/legacy public-HTTP bases are skipped (never attach the
            // bearer token to a scheme/host the URL policy rejects).
            val base = runCatching { TingyuServerClient.normalizeBaseUrl(raw).toHttpUrlOrNull() }
                .getOrNull()
                ?: return@mapNotNull null
            val token = credentialStore.getTingyuServerTokenBlocking(source.id)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            Entry(base, token)
        }
    }
}
