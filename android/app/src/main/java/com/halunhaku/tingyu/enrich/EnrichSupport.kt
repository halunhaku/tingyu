package com.halunhaku.tingyu.enrich

import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.data.repository.LibraryRepository
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** A readable enrichment failure; [message] is safe to show in the UI. */
class EnrichException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Narrow persistence port for the enricher, so the enrichment pipeline can be
 * unit-tested on the JVM without Room. The on-device implementation is
 * [RepositoryEnrichStore], which writes through [LibraryRepository].
 */
interface EnrichStore {
    suspend fun getTrack(id: String): TrackEntity?
    suspend fun updateLyrics(id: String, lyrics: String?)
    suspend fun upsert(track: TrackEntity)
}

/** [EnrichStore] backed by the shared library repository. */
class RepositoryEnrichStore(private val repository: LibraryRepository) : EnrichStore {
    override suspend fun getTrack(id: String): TrackEntity? = repository.getTrack(id)

    override suspend fun updateLyrics(id: String, lyrics: String?) = repository.updateLyrics(id, lyrics)

    override suspend fun upsert(track: TrackEntity) = repository.upsertTrack(track)
}

/**
 * Upstream endpoints for the enrichment providers. Every field is overridable
 * so tests point at MockWebServer and never reach the real services; the
 * defaults are the desktop client's public endpoints.
 */
data class EnrichEndpoints(
    val lrclibGet: String = "https://lrclib.net/api/get",
    val lrclibSearch: String = "https://lrclib.net/api/search",
    val neteaseSearch: String = "https://music.163.com/api/search/get/web",
    val neteaseLyrics: String = "https://music.163.com/api/song/lyric",
    val qqSearch: String = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp",
    val qqLyrics: String = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg",
    val kugouSearch: String = "https://krcs.kugou.com/search",
    val kugouDownload: String = "https://lyrics.kugou.com/download",
    val kugouSong: String = "https://mobilecdn.kugou.com/api/v3/search/song",
    val itunesSearch: String = "https://itunes.apple.com/search",
)

// ---- HTTP -------------------------------------------------------------------

internal class HttpResponse(val status: Int, val body: String) {
    val isSuccess: Boolean get() = status in 200..299

    fun json(): JsonElement? = parseEnrichJson(body)
}

/** JSON helpers built on kotlinx.serialization (org.json is a stub on the JVM). */
internal val ENRICH_JSON: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

internal fun parseEnrichJson(body: String): JsonElement? {
    if (body.isBlank()) return null
    return try {
        ENRICH_JSON.parseToJsonElement(body)
    } catch (_: Exception) {
        null
    }
}

internal fun JsonElement?.stringOrEmpty(): String {
    val primitive = this as? JsonPrimitive ?: return ""
    if (primitive is JsonNull) return ""
    return primitive.content.trim()
}

internal fun JsonElement?.longOrZero(): Long {
    val primitive = this as? JsonPrimitive ?: return 0L
    if (primitive is JsonNull) return 0L
    val content = primitive.content.trim()
    return content.toLongOrNull() ?: content.toDoubleOrNull()?.toLong() ?: 0L
}

internal fun JsonElement?.longOrNull(): Long? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    val content = primitive.content.trim()
    return content.toLongOrNull() ?: content.toDoubleOrNull()?.toLong()
}

internal fun JsonElement?.doubleOrZero(): Double {
    val primitive = this as? JsonPrimitive ?: return 0.0
    if (primitive is JsonNull) return 0.0
    return primitive.content.trim().toDoubleOrNull() ?: 0.0
}

internal fun JsonElement?.boolOrFalse(): Boolean {
    val primitive = this as? JsonPrimitive ?: return false
    if (primitive is JsonNull) return false
    return primitive.content.equals("true", ignoreCase = true)
}

internal fun JsonObject.string(key: String): String = this[key].stringOrEmpty()

internal fun JsonObject.long(key: String): Long = this[key].longOrZero()

internal fun JsonObject.double(key: String): Double = this[key].doubleOrZero()

internal fun JsonObject.bool(key: String): Boolean = this[key].boolOrFalse()

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

internal fun networkErrorMessage(error: Throwable): String = when (error) {
    is SocketTimeoutException -> "请求超时，请检查网络或模型响应速度"
    is InterruptedIOException -> "请求超时，请检查网络或模型响应速度"
    else -> "网络连接失败，请检查网络或代理设置"
}

/**
 * The tiny HTTP client the enrichment providers share. One upstream request is
 * bounded by the OkHttp client's timeouts; transport failures become
 * [EnrichException]s with the friendly sentence the desktop AI errors use.
 */
internal class EnrichHttp(private val http: OkHttpClient) {

    suspend fun get(
        url: String,
        params: List<Pair<String, String>> = emptyList(),
        headers: Map<String, String> = emptyMap(),
    ): HttpResponse {
        val builder = url.toHttpUrlOrNull()?.newBuilder()
            ?: throw EnrichException("无效的接口地址：$url")
        for ((name, value) in params) builder.addQueryParameter(name, value)
        val requestBuilder = Request.Builder()
            .url(builder.build())
            .header("User-Agent", DEFAULT_USER_AGENT)
            .header("Accept", "application/json")
            .get()
        for ((name, value) in headers) requestBuilder.header(name, value)
        return execute(requestBuilder.build())
    }

    suspend fun postJson(
        url: String,
        payload: String,
        headers: Map<String, String> = emptyMap(),
    ): HttpResponse {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", DEFAULT_USER_AGENT)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
        for ((name, value) in headers) builder.header(name, value)
        return execute(builder.build())
    }

    private suspend fun execute(request: Request): HttpResponse = withContext(Dispatchers.IO) {
        try {
            http.newCall(request).execute().use { response ->
                HttpResponse(response.code, response.body?.string().orEmpty())
            }
        } catch (e: IOException) {
            throw EnrichException(networkErrorMessage(e), e)
        }
    }

    companion object {
        const val DEFAULT_USER_AGENT = "Tingyu/1.0 (https://github.com/halunhaku/tingyu)"
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
    }
}
