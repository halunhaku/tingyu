package com.halunhaku.tingyu.playback

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.halunhaku.tingyu.domain.model.StreamSpec
import okhttp3.OkHttpClient

/** Headers and owner of one resolved stream URI. */
data class StreamHeaderEntry(
    val sourceId: String,
    val headers: Map<String, String>,
)

/**
 * Thread-safe per-request header registry.
 *
 * Each resolved [StreamSpec] (Quark Cookie/Referer/User-Agent, WebDAV
 * Authorization) is keyed by its exact URI and optionally by a mediaId / track
 * id. The data source only injects headers on a matching request; there is no
 * global default request property, so a Cookie or Authorization header can
 * never bleed into an unrelated source (or an unrelated image/lyric request).
 */
class StreamHeaderRegistry {

    private val lock = Any()
    private val byUri = HashMap<String, StreamHeaderEntry>()
    private val uriByKey = HashMap<String, String>()

    fun register(
        uri: String,
        headers: Map<String, String>,
        sourceId: String,
        key: String? = null,
    ) {
        if (uri.isBlank()) return
        synchronized(lock) {
            byUri[uri] = StreamHeaderEntry(sourceId = sourceId, headers = headers.toMap())
            if (!key.isNullOrBlank()) {
                uriByKey[key] = uri
            }
        }
    }

    fun register(spec: StreamSpec, key: String? = null) {
        register(
            uri = spec.uri,
            headers = spec.headers,
            sourceId = spec.sourceId,
            key = key,
        )
    }

    fun lookup(uri: String?, key: String? = null): StreamHeaderEntry? {
        synchronized(lock) {
            if (!uri.isNullOrBlank()) {
                byUri[uri]?.let { return it }
            }
            if (!key.isNullOrBlank()) {
                uriByKey[key]?.let { mappedUri -> byUri[mappedUri]?.let { return it } }
                byUri[key]?.let { return it }
            }
            return null
        }
    }

    fun headersFor(uri: String?, key: String? = null): Map<String, String> =
        lookup(uri, key)?.headers ?: emptyMap()

    fun sourceIdFor(uri: String?, key: String? = null): String? =
        lookup(uri, key)?.sourceId

    fun remove(uri: String) {
        synchronized(lock) {
            byUri.remove(uri)
            val iterator = uriByKey.entries.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().value == uri) iterator.remove()
            }
        }
    }

    /** Keeps only the URIs of the current track and its prefetch window. */
    fun pruneExcept(uris: Set<String>) {
        synchronized(lock) {
            val iterator = byUri.keys.iterator()
            while (iterator.hasNext()) {
                if (iterator.next() !in uris) iterator.remove()
            }
            val keyIterator = uriByKey.entries.iterator()
            while (keyIterator.hasNext()) {
                if (keyIterator.next().value !in uris) keyIterator.remove()
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            byUri.clear()
            uriByKey.clear()
        }
    }

    val size: Int
        get() = synchronized(lock) { byUri.size }
}

/**
 * Wraps Media3's [OkHttpDataSource.Factory] so every request gets only the
 * headers registered for *its* URI (or mediaId).
 *
 * The old implementation used a single global OkHttp client with default
 * headers, which leaked Quark cookies into WebDAV requests and vice versa.
 * Here the delegate factory has no default request properties; headers travel
 * on the [DataSpec] (`withRequestHeaders`) and are chosen per `open()`.
 *
 * [onSetCookie] is invoked from an OkHttp network interceptor when a playback
 * response rotates a cookie (`Set-Cookie`), with the source id resolved from
 * the same registry.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PerRequestHttpDataSourceFactory(
    baseClient: OkHttpClient,
    val registry: StreamHeaderRegistry = StreamHeaderRegistry(),
    private val onSetCookie: ((sourceId: String, setCookies: List<String>) -> Unit)? = null,
) : DataSource.Factory {

    private val client: OkHttpClient = run {
        val cookieCallback = onSetCookie
        if (cookieCallback == null) {
            baseClient
        } else {
            baseClient.newBuilder()
                .addNetworkInterceptor { chain ->
                    val request = chain.request()
                    val response = chain.proceed(request)
                    val cookies = response.headers.values("Set-Cookie")
                    if (cookies.isNotEmpty()) {
                        val entry = registry.lookup(uri = request.url.toString())
                        if (entry != null) {
                            cookieCallback.invoke(entry.sourceId, cookies)
                        }
                    }
                    response
                }
                .build()
        }
    }

    private val delegateFactory: OkHttpDataSource.Factory = OkHttpDataSource.Factory(client)

    override fun createDataSource(): DataSource =
        HeaderInjectingDataSource(delegateFactory.createDataSource(), registry)
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class HeaderInjectingDataSource(
    private val delegate: DataSource,
    private val registry: StreamHeaderRegistry,
) : DataSource {

    override fun addTransferListener(transferListener: TransferListener) {
        delegate.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val entry = registry.lookup(uri = dataSpec.uri.toString(), key = dataSpec.key)
        val effective = if (entry == null || entry.headers.isEmpty()) {
            dataSpec
        } else {
            dataSpec.withRequestHeaders(dataSpec.httpRequestHeaders + entry.headers)
        }
        return delegate.open(effective)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        delegate.read(buffer, offset, length)

    override fun getUri(): Uri? = delegate.getUri()

    override fun getResponseHeaders(): Map<String, List<String>> = delegate.getResponseHeaders()

    override fun close() {
        delegate.close()
    }
}
