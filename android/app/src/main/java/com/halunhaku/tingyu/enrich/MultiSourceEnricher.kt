package com.halunhaku.tingyu.enrich

import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.data.prefs.CredentialStore
import com.halunhaku.tingyu.data.prefs.SettingsStore
import com.halunhaku.tingyu.data.repository.LibraryRepository
import com.halunhaku.tingyu.domain.enrich.LrcParser
import com.halunhaku.tingyu.domain.model.EnrichCoordinator
import com.halunhaku.tingyu.domain.model.EnrichResult
import com.halunhaku.tingyu.domain.model.LyricsCandidate
import com.halunhaku.tingyu.domain.model.ParsedLyrics
import com.halunhaku.tingyu.domain.model.TrackAiSuggestion
import com.halunhaku.tingyu.sources.TitleParser
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.OkHttpClient

/**
 * Multi-source metadata and lyrics enrichment, ported from the desktop client's
 * internal/metadata pipeline (internal/enrich writes the results back).
 *
 *  - [searchLyrics] queries LRCLIB, NetEase, QQ Music and Kugou in parallel;
 *    a dead provider is skipped and never hides the others' candidates, which
 *    are ranked synced-first and by title/artist/duration match, then
 *    de-duplicated.
 *  - [enrichTrack] combines an iTunes Search lookup (cover/album/canonical
 *    title) with the multi-source lyric search, fills only the holes and
 *    writes the row back through [EnrichStore].
 *  - [enrichWithAi] calls an OpenAI-compatible `/chat/completions` endpoint
 *    with the key from [CredentialStore] and writes title/artist/album/year/
 *    genre back.
 *
 * Every provider is optional: a failing or timing-out source contributes
 * nothing instead of failing the whole call.
 */
class MultiSourceEnricher(
    http: OkHttpClient,
    private val store: EnrichStore,
    private val settingsStore: SettingsStore,
    private val credentialStore: CredentialStore,
    private val endpoints: EnrichEndpoints = EnrichEndpoints(),
) : EnrichCoordinator {

    /** On-device wiring: persistence goes through the shared library repository. */
    constructor(
        http: OkHttpClient,
        repository: LibraryRepository,
        settingsStore: SettingsStore,
        credentialStore: CredentialStore,
        endpoints: EnrichEndpoints = EnrichEndpoints(),
    ) : this(
        http = http,
        store = RepositoryEnrichStore(repository),
        settingsStore = settingsStore,
        credentialStore = credentialStore,
        endpoints = endpoints,
    )

    private val httpClient = EnrichHttp(http)
    private val providers = LyricsProviders(httpClient, endpoints)

    // ---- Lyrics -----------------------------------------------------------

    override fun parseLyrics(raw: String?): ParsedLyrics = LrcParser.parse(raw)

    override suspend fun searchLyrics(
        title: String,
        artist: String,
        album: String?,
        durationSec: Double?,
    ): List<LyricsCandidate> {
        val terms = buildQuery(title, artist, album)
        if (terms.title.isEmpty()) return emptyList()
        val results = searchAllProviders(terms.title, terms.artist, terms.album)
        return rankCandidates(
            candidates = results.flatMap { it.candidates },
            title = terms.title,
            artist = terms.artist,
            album = terms.album,
            durationSec = durationSec,
        )
    }

    private data class SearchTerms(val title: String, val artist: String, val album: String)

    private fun buildQuery(title: String, artist: String, album: String?): SearchTerms {
        val cleanTitle = MetadataText.cleanSearchTitle(title).ifEmpty { title.trim() }
        return SearchTerms(
            title = cleanTitle,
            artist = artist.trim(),
            album = album?.trim().orEmpty(),
        )
    }

    /**
     * Queries every lyric provider concurrently. Provider failures are already
     * folded into `ok = false`, so one dead upstream never hides the others.
     */
    private suspend fun searchAllProviders(
        title: String,
        artist: String,
        album: String,
    ): List<ProviderResult> = coroutineScope {
        val qq = async { providers.qqSearch(title, artist, album) }
        val netease = async { providers.neteaseSearch(title, artist, album) }
        val kugou = async { providers.kugouSearch(title, artist, album) }
        val lrclib = async { providers.lrclibSearch(title, artist) }
        listOf(qq.await(), netease.await(), kugou.await(), lrclib.await())
    }

    /**
     * Synced lyrics first, then the title/artist/duration match score, then
     * provider order; identical (title, artist, synced) hits are de-duplicated.
     */
    private fun rankCandidates(
        candidates: List<LyricsCandidate>,
        title: String,
        artist: String,
        album: String,
        durationSec: Double?,
    ): List<LyricsCandidate> {
        if (candidates.isEmpty()) return emptyList()
        val scored = candidates.map { candidate ->
            if (candidate.score != 0) {
                candidate
            } else {
                candidate.copy(
                    score = scoreCandidate(candidate, title, artist, album, durationSec).coerceAtLeast(0),
                )
            }
        }
        val sorted = scored.sortedWith(
            compareByDescending<LyricsCandidate> { it.isSynced }
                .thenBy { if (com.halunhaku.tingyu.domain.model.TrackMatchFormat.providerRank(it.provider) == 0) 0 else 1 }
                .thenByDescending { it.score }
                .thenBy { com.halunhaku.tingyu.domain.model.TrackMatchFormat.providerRank(it.provider) },
        )
        val seen = mutableSetOf<String>()
        val out = mutableListOf<LyricsCandidate>()
        for (candidate in sorted) {
            val key = MetadataText.identity(candidate.title) + "\u0000" +
                MetadataText.identity(candidate.artist) + "\u0000" + candidate.isSynced
            if (!seen.add(key)) continue
            out.add(candidate)
        }
        return out
    }

    private fun scoreCandidate(
        candidate: LyricsCandidate,
        title: String,
        artist: String,
        album: String,
        durationSec: Double?,
    ): Int {
        var score = 0
        val wantedTitle = MetadataText.identity(title)
        val foundTitle = MetadataText.identity(candidate.title)
        if (wantedTitle.isNotEmpty() && foundTitle.isNotEmpty()) {
            when {
                wantedTitle == foundTitle -> score += 100
                foundTitle.contains(wantedTitle) || wantedTitle.contains(foundTitle) -> score += 50
            }
        }
        if (!MetadataText.isPlaceholderArtist(artist) && MetadataText.lyricArtistMatch(artist, candidate.artist)) {
            score += 80
        }
        val candidateDuration = candidate.durationSec
        if (durationSec != null && durationSec > 0 && candidateDuration != null && candidateDuration > 0) {
            val delta = abs(durationSec - candidateDuration)
            score += when {
                delta <= 5.0 -> 40
                delta > 20.0 -> -30
                else -> 0
            }
        }
        val wantedAlbum = MetadataText.identity(album)
        if (!MetadataText.isPlaceholderAlbum(album) && wantedAlbum.isNotEmpty() &&
            wantedAlbum == MetadataText.identity(candidate.album)
        ) {
            score += 10
        }
        return score
    }

    // ---- Track enrichment -------------------------------------------------

    override suspend fun enrichTrack(track: TrackEntity): Result<EnrichResult> {
        return try {
            val current = store.getTrack(track.id) ?: track
            val originalTitle = current.title.trim()
            val parsed = TitleParser.parseFilename(originalTitle)
            var queryTitle = originalTitle
            var artist = current.artist.trim()
            var album = current.album.trim()
            var titleChanged = false
            var artistChanged = false
            var albumChanged = false

            // A title that still looks like a file name gets its cleaned form
            // written back even when no source is queried.
            if (MetadataText.looksMessy(originalTitle) && parsed.title.isNotBlank() && parsed.title != queryTitle) {
                queryTitle = parsed.title
                titleChanged = queryTitle != originalTitle
            }
            if (MetadataText.isPlaceholderArtist(artist) && !MetadataText.isPlaceholderArtist(parsed.artist)) {
                artist = parsed.artist
                artistChanged = true
            }
            if (MetadataText.isPlaceholderAlbum(album) && !MetadataText.isPlaceholderAlbum(parsed.album)) {
                album = parsed.album
                albumChanged = true
            }

            val needsLyrics = current.lyrics.isNullOrBlank()
            val needsCover = current.coverArtUrl.isNullOrBlank() && current.coverArtPath.isNullOrBlank()
            val needsAlbum = MetadataText.isPlaceholderAlbum(album)
            val needsArtist = MetadataText.isPlaceholderArtist(artist)
            val needsTitle = titleChanged

            if (!needsLyrics && !needsCover && !needsAlbum && !needsArtist && !needsTitle) {
                return Result.success(EnrichResult(null, null, null, null, null, ""))
            }

            val durationSec = current.duration.takeIf { it > 0 }
            var anyProviderAnswered = false
            var lastError: Exception? = null
            var lyricCandidate: LyricsCandidate? = null
            var coverUrl: String? = null
            var titleFromItunes: String? = null
            var artistFromItunes: String? = null
            var albumFromItunes: String? = null

            if (needsLyrics) {
                // LRCLIB's exact lookup first (best recording match when the
                // metadata is right), then the multi-source search.
                val exact = providers.lrclibGet(queryTitle, artist, album, durationSec)
                if (exact.ok) {
                    anyProviderAnswered = true
                } else {
                    lastError = exact.error ?: lastError
                }
                val attempts = searchAllProviders(queryTitle, artist, album)
                if (attempts.any { it.ok }) anyProviderAnswered = true
                lastError = attempts.firstNotNullOfOrNull { it.error } ?: lastError

                val pool = mutableListOf<LyricsCandidate>()
                pool.addAll(exact.candidates)
                pool.addAll(attempts.flatMap { it.candidates })
                val ranked = rankCandidates(pool, queryTitle, artist, album, durationSec)
                lyricCandidate = pickAutoMatch(ranked, queryTitle, artist, durationSec)
            }

            val matched = lyricCandidate
            if (matched != null) {
                if (needsAlbum && !matched.album.isNullOrBlank() && !MetadataText.isPlaceholderAlbum(matched.album)) {
                    album = matched.album
                    albumChanged = true
                }
                if (needsArtist && !MetadataText.isPlaceholderArtist(matched.artist)) {
                    artist = matched.artist
                    artistChanged = true
                }
            }

            if (needsCover || needsAlbum || needsArtist) {
                val lookup = providers.itunesLookup(queryTitle, artist, album)
                if (lookup.answered) {
                    anyProviderAnswered = true
                    if (needsCover && !lookup.coverUrl.isNullOrBlank()) {
                        coverUrl = lookup.coverUrl
                    }
                    if (MetadataText.isPlaceholderAlbum(album) && !lookup.album.isNullOrBlank()) {
                        album = lookup.album
                        albumChanged = true
                        albumFromItunes = lookup.album
                    }
                    if (MetadataText.isPlaceholderArtist(artist) && !lookup.artist.isNullOrBlank()) {
                        artist = lookup.artist
                        artistChanged = true
                        artistFromItunes = lookup.artist
                    }
                    if (!lookup.title.isNullOrBlank() && (titleChanged || MetadataText.looksMessy(queryTitle))) {
                        queryTitle = lookup.title
                        titleChanged = true
                        titleFromItunes = lookup.title
                    }
                } else if (lookup.error != null) {
                    lastError = lookup.error
                }
            }

            val newTitle = if (titleChanged && queryTitle.isNotBlank() && queryTitle != originalTitle) {
                queryTitle
            } else {
                null
            }
            val newArtist = if (artistChanged && !MetadataText.isPlaceholderArtist(artist) && artist != current.artist) {
                artist
            } else {
                null
            }
            val newAlbum = if (albumChanged && !MetadataText.isPlaceholderAlbum(album) && album != current.album) {
                album
            } else {
                null
            }
            val chosen = lyricCandidate
            val newLyrics = if (needsLyrics) chosen?.lyrics?.takeIf { it.isNotBlank() } else null
            val newCoverUrl = if (needsCover) coverUrl?.takeIf { it.isNotBlank() } else null

            if (newTitle == null && newArtist == null && newAlbum == null && newLyrics == null && newCoverUrl == null) {
                if (!anyProviderAnswered) {
                    val message = lastError?.message?.takeIf { it.isNotBlank() }
                        ?: "未找到可补全的元数据或歌词，请检查网络后重试"
                    return Result.failure(EnrichException(message))
                }
                return Result.success(EnrichResult(null, null, null, null, null, ""))
            }

            val contributors = mutableListOf<String>()
            if (newLyrics != null && chosen != null) {
                contributors.add(chosen.provider)
            }
            val itunesContributed = newCoverUrl != null ||
                (albumFromItunes != null && newAlbum == albumFromItunes) ||
                (artistFromItunes != null && newArtist == artistFromItunes) ||
                (titleFromItunes != null && newTitle == titleFromItunes)
            if (itunesContributed) contributors.add(LyricsProviders.PROVIDER_ITUNES)

            val updated = current.copy(
                title = newTitle ?: current.title,
                artist = newArtist ?: current.artist,
                album = newAlbum ?: current.album,
                coverArtUrl = newCoverUrl ?: current.coverArtUrl,
                lyrics = newLyrics ?: current.lyrics,
            )
            store.upsert(updated)
            Result.success(
                EnrichResult(
                    title = newTitle,
                    artist = newArtist,
                    album = newAlbum,
                    coverUrl = newCoverUrl,
                    lyrics = newLyrics,
                    provider = contributors.distinct().joinToString("+"),
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(if (e is EnrichException) e else EnrichException(e.message ?: "元数据补全失败", e))
        }
    }

    /** Accepts only the same song, the same artist (when known) and a close duration. */
    private fun pickAutoMatch(
        ranked: List<LyricsCandidate>,
        title: String,
        artist: String,
        durationSec: Double?,
    ): LyricsCandidate? {
        for (candidate in ranked) {
            if (!MetadataText.lyricTitleMatch(title, candidate.title)) continue
            if (!MetadataText.isPlaceholderArtist(artist) && !MetadataText.lyricArtistMatch(artist, candidate.artist)) {
                continue
            }
            val candidateDuration = candidate.durationSec
            if (durationSec != null && durationSec > 0 && candidateDuration != null && candidateDuration > 0 &&
                abs(durationSec - candidateDuration) > 8.0
            ) {
                continue
            }
            return candidate
        }
        return null
    }

    override suspend fun saveTrackLyrics(trackId: String, rawLyrics: String) {
        val cleaned = rawLyrics.removePrefix("\uFEFF").trim()
        store.updateLyrics(trackId, cleaned.ifEmpty { null })
    }

    // ---- AI enrichment ----------------------------------------------------

    override suspend fun previewAiSuggestion(track: TrackEntity): Result<TrackAiSuggestion> =
        try {
            val current = store.getTrack(track.id) ?: track
            requestAiRecognition(current).map { recognition ->
                TrackAiSuggestion(
                    title = recognition.title.orEmpty(),
                    artist = recognition.artist.orEmpty(),
                    album = recognition.album.orEmpty(),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(if (e is EnrichException) e else EnrichException(e.message ?: "AI 识别失败，请稍后重试", e))
        }

    override suspend fun enrichWithAi(track: TrackEntity): Result<EnrichResult> {
        return try {
            val current = store.getTrack(track.id) ?: track
            val recognition = requestAiRecognition(current).getOrElse { return Result.failure(it) }
            val newTitle = recognition.title
            val newArtist = recognition.artist
            val newAlbum = recognition.album
            val newYear = recognition.year
            val newGenre = recognition.genre

            if (newTitle == null && newArtist == null && newAlbum == null && newYear == null && newGenre == null) {
                return Result.failure(EnrichException("AI 没有返回可用的歌曲信息，请重试"))
            }

            val updated = current.copy(
                title = newTitle ?: current.title,
                artist = newArtist ?: current.artist,
                album = newAlbum ?: current.album,
                year = newYear ?: current.year,
                genre = newGenre ?: current.genre,
            )
            store.upsert(updated)
            Result.success(
                EnrichResult(
                    title = newTitle,
                    artist = newArtist,
                    album = newAlbum,
                    coverUrl = null,
                    lyrics = null,
                    provider = PROVIDER_AI,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(if (e is EnrichException) e else EnrichException(e.message ?: "AI 识别失败，请稍后重试", e))
        }
    }

    private data class AiRecognition(
        val title: String?,
        val artist: String?,
        val album: String?,
        val year: Int?,
        val genre: String?,
    )

    private suspend fun requestAiRecognition(current: TrackEntity): Result<AiRecognition> {
        val apiKey = credentialStore.getAiApiKey()?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            return Result.failure(EnrichException("未配置 AI API 密钥，请先在设置中填写"))
        }
        val snapshot = settingsStore.snapshot()
        val baseUrl = snapshot.aiConfig.baseUrl.trim().trimEnd('/')
        val model = snapshot.aiConfig.model.trim()
        if (baseUrl.isEmpty() || model.isEmpty()) {
            return Result.failure(EnrichException("请先在设置中配置 AI 接口地址与模型名称"))
        }
        val endpoint = "$baseUrl/chat/completions"

        val payload = buildJsonObject {
            put("model", model)
            put("temperature", 0.1)
            putJsonArray("messages") {
                add(
                    buildJsonObject {
                        put("role", "system")
                        put("content", AI_SYSTEM_PROMPT)
                    },
                )
                add(
                    buildJsonObject {
                        put("role", "user")
                        put(
                            "content",
                            "请识别这首歌曲的元数据：\n文件名：${current.title}\n" +
                                "当前歌手：${current.artist}\n当前专辑：${current.album}",
                        )
                    },
                )
            }
        }.toString()

        val response = try {
            httpClient.postJson(endpoint, payload, mapOf("Authorization" to "Bearer $apiKey"))
        } catch (e: EnrichException) {
            return Result.failure(e)
        }

        when (response.status) {
            401, 403 -> return Result.failure(EnrichException("AI 认证失败，请检查 API 密钥和模型权限"))
            404 -> return Result.failure(EnrichException("AI 接口或模型不存在，请检查接口地址和模型名称"))
            429 -> return Result.failure(EnrichException("AI 服务限流或额度不足，请稍后重试"))
        }
        if (!response.isSuccess) {
            return Result.failure(EnrichException("AI 服务返回错误（HTTP ${response.status}），请稍后重试"))
        }

        val root = response.json() as? JsonObject
            ?: return Result.failure(EnrichException("AI 返回的内容无法解析，请重试"))
        val content = (root.arr("choices")?.firstOrNull() as? JsonObject)
            ?.obj("message")?.string("content").orEmpty()
        if (content.isBlank()) {
            return Result.failure(EnrichException("AI 返回了空内容，请重试"))
        }
        val aiObject = extractJsonObject(content)
            ?: return Result.failure(EnrichException("AI 返回的内容无法解析，请重试"))

        val newTitle = aiObject.string("title").trim().takeIf { it.isNotEmpty() }
        val newArtist = aiObject.string("artist").trim().takeIf { it.isNotEmpty() }
        val newAlbum = aiObject.string("album").trim().takeIf { it.isNotEmpty() }
        val newYear = aiObject["year"].longOrNull()?.toInt()?.takeIf { it in 1000..2999 }
        val newGenre = aiObject.string("genre").trim().takeIf { it.isNotEmpty() }

        if (newTitle == null && newArtist == null && newAlbum == null && newYear == null && newGenre == null) {
            return Result.failure(EnrichException("AI 没有返回可用的歌曲信息，请重试"))
        }
        return Result.success(AiRecognition(newTitle, newArtist, newAlbum, newYear, newGenre))
    }

    /** Pulls the JSON object out of a model reply that may wrap it in a code fence. */
    private fun extractJsonObject(content: String): JsonObject? {
        var text = content.trim()
        if (text.startsWith("```")) {
            val newline = text.indexOf('\n')
            if (newline >= 0) text = text.substring(newline + 1)
            val end = text.lastIndexOf("```")
            if (end >= 0) text = text.substring(0, end)
            text = text.trim()
        }
        val first = text.indexOf('{')
        val last = text.lastIndexOf('}')
        if (first < 0 || last <= first) return null
        return parseEnrichJson(text.substring(first, last + 1)) as? JsonObject
    }

    companion object {
        const val PROVIDER_AI = "ai"

        const val AI_SYSTEM_PROMPT =
            "你是一位资深音乐元数据专家。请根据用户提供的信息识别歌曲的真实元数据。\n" +
                "要求：\n" +
                "1. title：官方歌名，去掉前导序号与扩展名，但保留 Live、现场、伴奏、Remix 等版本信息；\n" +
                "2. artist：主要歌手，华语歌曲使用常见简体中文；\n" +
                "3. album：与该版本相符的专辑，无法确定时留空；\n" +
                "4. year：四位数字发行年份，无法确定时留空；\n" +
                "5. genre：音乐风格，无法确定时留空。\n" +
                "只输出一个合法 JSON 对象，不要包含任何解释或 Markdown 代码块：\n" +
                "{\"title\":\"园游会\",\"artist\":\"周杰伦\",\"album\":\"七里香\",\"year\":2004,\"genre\":\"流行\"}"
    }
}
