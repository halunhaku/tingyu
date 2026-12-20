package com.halunhaku.tingyu.enrich

import com.halunhaku.tingyu.domain.model.LyricsCandidate
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** One provider's answer: whether it responded at all, plus its candidates. */
internal data class ProviderResult(
    val ok: Boolean,
    val candidates: List<LyricsCandidate> = emptyList(),
    val error: Exception? = null,
)

/** iTunes' answer: artwork plus whatever names the hit knows. */
internal data class ItunesLookup(
    val answered: Boolean = false,
    val coverUrl: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val error: Exception? = null,
)

/**
 * The four public lyric providers, ported from the desktop client's
 * internal/metadata/{lrclib,netease,qq,kugou}.go, plus iTunes for artwork.
 *
 * Every method catches its own failures and reports `ok = false` instead of
 * throwing, so one dead provider can never hide the results the others return.
 */
internal class LyricsProviders(
    private val http: EnrichHttp,
    private val endpoints: EnrichEndpoints,
) {

    // ---- LRCLIB -----------------------------------------------------------

    /** GET /api/search returns JSON candidates; timed lyrics win over plain. */
    suspend fun lrclibSearch(title: String, artist: String, limit: Int = SEARCH_LIMIT): ProviderResult {
        val params = mutableListOf("track_name" to title)
        if (!MetadataText.isPlaceholderArtist(artist)) params.add("artist_name" to artist)
        return try {
            val response = http.get(endpoints.lrclibSearch, params)
            if (!response.isSuccess) {
                return ProviderResult(ok = false, error = EnrichException("LRCLIB 返回 HTTP ${response.status}"))
            }
            val array = response.json() as? JsonArray
                ?: return ProviderResult(ok = false, error = EnrichException("LRCLIB 返回无法识别的数据"))
            val out = mutableListOf<LyricsCandidate>()
            for (element in array) {
                if (out.size >= limit) break
                val hit = element as? JsonObject ?: continue
                if (hit.bool("instrumental")) continue
                val synced = hit.string("syncedLyrics").trim()
                val plain = hit.string("plainLyrics").trim()
                val text = synced.ifEmpty { plain }
                if (text.isEmpty()) continue
                out.add(
                    LyricsCandidate(
                        provider = PROVIDER_LRCLIB,
                        title = hit.string("trackName"),
                        artist = hit.string("artistName"),
                        album = hit.string("albumName").ifBlank { null },
                        durationSec = hit.double("duration").takeIf { it > 0 },
                        lyrics = text,
                        isSynced = synced.isNotEmpty(),
                        sourceId = hit.long("id").takeIf { it > 0L }?.toString().orEmpty(),
                    ),
                )
            }
            ProviderResult(ok = true, candidates = out)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ProviderResult(ok = false, error = e)
        }
    }

    /** GET /api/get is the exact lookup; 404/400 means "no exact match", not an outage. */
    suspend fun lrclibGet(
        title: String,
        artist: String,
        album: String?,
        durationSec: Double?,
    ): ProviderResult {
        val params = mutableListOf("track_name" to title)
        if (!MetadataText.isPlaceholderArtist(artist)) params.add("artist_name" to artist)
        val trimmedAlbum = album?.trim().orEmpty()
        if (!MetadataText.isPlaceholderAlbum(trimmedAlbum)) params.add("album_name" to trimmedAlbum)
        if (durationSec != null && durationSec > 0) params.add("duration" to durationSec.toInt().toString())
        return try {
            val response = http.get(endpoints.lrclibGet, params)
            if (response.status == 400 || response.status == 404) {
                return ProviderResult(ok = true)
            }
            if (!response.isSuccess) {
                return ProviderResult(ok = false, error = EnrichException("LRCLIB 返回 HTTP ${response.status}"))
            }
            val hit = response.json() as? JsonObject
                ?: return ProviderResult(ok = false, error = EnrichException("LRCLIB 返回无法识别的数据"))
            if (hit.bool("instrumental")) return ProviderResult(ok = true)
            val synced = hit.string("syncedLyrics").trim()
            val plain = hit.string("plainLyrics").trim()
            val text = synced.ifEmpty { plain }
            if (text.isEmpty()) return ProviderResult(ok = true)
            val candidate = LyricsCandidate(
                provider = PROVIDER_LRCLIB,
                title = hit.string("trackName").ifBlank { title },
                artist = hit.string("artistName").ifBlank { artist },
                album = hit.string("albumName").ifBlank { null },
                durationSec = hit.double("duration").takeIf { it > 0 },
                lyrics = text,
                isSynced = synced.isNotEmpty(),
                sourceId = hit.long("id").takeIf { it > 0L }?.toString().orEmpty(),
            )
            ProviderResult(ok = true, candidates = listOf(candidate))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ProviderResult(ok = false, error = e)
        }
    }

    // ---- NetEase ----------------------------------------------------------

    /** Search NetEase and load the LRC of the first few hits. */
    suspend fun neteaseSearch(title: String, artist: String, album: String?): ProviderResult {
        val query = MetadataText.buildSearchQuery(title, artist, album)
        if (query.isEmpty()) return ProviderResult(ok = true)
        return try {
            val response = http.get(
                endpoints.neteaseSearch,
                listOf(
                    "csrf_token" to "",
                    "s" to query,
                    "type" to "1",
                    "offset" to "0",
                    "total" to "true",
                    "limit" to SEARCH_LIMIT.toString(),
                ),
                NETEASE_HEADERS,
            )
            if (!response.isSuccess) {
                return ProviderResult(ok = false, error = EnrichException("网易云音乐返回 HTTP ${response.status}"))
            }
            val root = response.json() as? JsonObject
                ?: return ProviderResult(ok = false, error = EnrichException("网易云音乐返回无法识别的数据"))
            val songs = root.obj("result")?.arr("songs") ?: return ProviderResult(ok = true)
            val out = mutableListOf<LyricsCandidate>()
            for (element in songs) {
                if (out.size >= LYRICS_PER_PROVIDER) break
                val song = element as? JsonObject ?: continue
                val id = song.long("id")
                val songTitle = song.string("name")
                if (id == 0L || songTitle.isEmpty()) continue
                val lyrics = try {
                    fetchNeteaseLyrics(id)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ""
                }
                if (lyrics.isEmpty()) continue
                val durationMs = song.double("duration")
                val albumObject = song.obj("album")
                out.add(
                    LyricsCandidate(
                        provider = PROVIDER_NETEASE,
                        title = songTitle,
                        artist = firstArtist(song, "artists"),
                        album = albumObject?.string("name")?.ifBlank { null },
                        durationSec = (durationMs / 1000.0).takeIf { it > 0 },
                        lyrics = lyrics,
                        isSynced = MetadataText.hasTimeTag(lyrics),
                        coverUrl = normalizeNeteaseCover(albumObject?.string("picUrl").orEmpty()),
                        sourceId = id.toString(),
                    ),
                )
            }
            ProviderResult(ok = true, candidates = out)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ProviderResult(ok = false, error = e)
        }
    }

    private suspend fun fetchNeteaseLyrics(id: Long): String {
        val response = http.get(
            endpoints.neteaseLyrics,
            listOf("os" to "pc", "id" to id.toString(), "lv" to "-1", "kv" to "-1", "tv" to "-1"),
            NETEASE_HEADERS,
        )
        if (!response.isSuccess) return ""
        val root = response.json() as? JsonObject ?: return ""
        return root.obj("lrc")?.string("lyric").orEmpty().trim()
    }

    // ---- QQ Music ---------------------------------------------------------

    /** Search QQ Music and fetch each hit's lyric document. */
    suspend fun qqSearch(title: String, artist: String, album: String?): ProviderResult {
        val query = MetadataText.buildSearchQuery(title, artist, album)
        if (query.isEmpty()) return ProviderResult(ok = true)
        return try {
            val response = http.get(
                endpoints.qqSearch,
                listOf("p" to "1", "n" to SEARCH_LIMIT.toString(), "w" to query, "format" to "json"),
                QQ_HEADERS,
            )
            if (!response.isSuccess) {
                return ProviderResult(ok = false, error = EnrichException("QQ 音乐返回 HTTP ${response.status}"))
            }
            val root = response.json() as? JsonObject
                ?: return ProviderResult(ok = false, error = EnrichException("QQ 音乐返回无法识别的数据"))
            val list = root.obj("data")?.obj("song")?.arr("list") ?: return ProviderResult(ok = true)
            val out = mutableListOf<LyricsCandidate>()
            for (element in list) {
                if (out.size >= LYRICS_PER_PROVIDER) break
                val song = element as? JsonObject ?: continue
                val mid = song.string("songmid")
                val songTitle = song.string("songname")
                if (mid.isEmpty() || songTitle.isEmpty()) continue
                val lyrics = try {
                    fetchQqLyrics(mid)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ""
                }
                if (lyrics.isEmpty()) continue
                val albumMid = song.string("albummid")
                out.add(
                    LyricsCandidate(
                        provider = PROVIDER_QQ,
                        title = songTitle,
                        artist = firstArtist(song, "singer"),
                        album = song.string("albumname").ifBlank { null },
                        durationSec = song.double("interval").takeIf { it > 0 },
                        lyrics = lyrics,
                        isSynced = MetadataText.hasTimeTag(lyrics),
                        coverUrl = if (albumMid.isNotEmpty()) {
                            "https://y.gtimg.cn/music/photo_new/T002R800x800M000$albumMid.jpg"
                        } else {
                            null
                        },
                        sourceId = mid,
                    ),
                )
            }
            ProviderResult(ok = true, candidates = out)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ProviderResult(ok = false, error = e)
        }
    }

    private suspend fun fetchQqLyrics(songMid: String): String {
        val response = http.get(
            endpoints.qqLyrics,
            listOf("songmid" to songMid, "format" to "json", "nobase64" to "1"),
            QQ_HEADERS,
        )
        if (!response.isSuccess) return ""
        val root = response.json() as? JsonObject ?: return ""
        // QQ answers code 0 for a lyric hit; any other code means unavailable.
        if (root.long("code") != 0L) return ""
        var text = root.string("lyric").trim()
        if (text.none { it == '[' || it == '\n' }) {
            val decoded = MetadataText.decodeBase64Utf8(text)
            if (decoded != null && decoded.any { it == '[' || it == '\n' }) {
                text = decoded
            }
        }
        return MetadataText.htmlUnescape(text).trim()
    }

    // ---- Kugou ------------------------------------------------------------

    /**
     * Kugou's lyric search yields id/accesskey pairs; the LRC is fetched per
     * candidate and Base64-decoded. When the keyword search misses (copyright
     * restricted titles) the song search supplies a hash to re-run it.
     */
    suspend fun kugouSearch(
        title: String,
        artist: String,
        album: String?,
    ): ProviderResult {
        val keyword = kugouKeyword(title, artist)
        if (keyword.isEmpty()) return ProviderResult(ok = true)
        return try {
            var hits = fetchKugouHits(keyword, "", 0L)
            if (hits.isEmpty()) {
                val songHash = fetchKugouSongHash(title, artist, album)
                if (songHash != null) {
                    hits = fetchKugouHits(keyword, songHash.first, songHash.second)
                }
            }
            val out = mutableListOf<LyricsCandidate>()
            for (hit in hits) {
                if (out.size >= LYRICS_PER_PROVIDER) break
                val lyrics = try {
                    fetchKugouLyrics(hit.id, hit.accessKey)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ""
                }
                if (lyrics.isEmpty()) continue
                out.add(
                    LyricsCandidate(
                        provider = PROVIDER_KUGOU,
                        title = hit.title,
                        artist = hit.artist,
                        album = null,
                        durationSec = (hit.durationMs / 1000.0).takeIf { it > 0 },
                        lyrics = lyrics,
                        isSynced = MetadataText.hasTimeTag(lyrics),
                        sourceId = hit.id,
                    ),
                )
            }
            ProviderResult(ok = true, candidates = out)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The lyrics search endpoints change without notice: degrade
            // silently to "no candidates from this provider".
            ProviderResult(ok = false, error = e)
        }
    }

    private data class KugouHit(
        val id: String,
        val accessKey: String,
        val title: String,
        val artist: String,
        val durationMs: Long,
    )

    private fun kugouKeyword(title: String, artist: String): String {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return ""
        return if (!MetadataText.isPlaceholderArtist(artist)) {
            "${artist.trim()} - $cleanTitle"
        } else {
            cleanTitle
        }
    }

    private suspend fun fetchKugouHits(keyword: String, hash: String, durationMs: Long): List<KugouHit> {
        val params = mutableListOf(
            "ver" to "1",
            "man" to "yes",
            "client" to "mobi",
            "keyword" to keyword,
        )
        if (hash.isNotEmpty()) {
            params.add("hash" to hash)
            params.add("album_audio_id" to "")
        }
        if (durationMs > 0) params.add("duration" to durationMs.toString())
        val response = http.get(endpoints.kugouSearch, params)
        if (!response.isSuccess) throw EnrichException("酷狗音乐返回 HTTP ${response.status}")
        val root = response.json() as? JsonObject ?: return emptyList()
        val entries = root.arr("candidates") ?: return emptyList()
        val hits = mutableListOf<KugouHit>()
        for (element in entries) {
            val hit = element as? JsonObject ?: continue
            val id = hit.string("id")
            val accessKey = hit.string("accesskey")
            if (id.isEmpty() || accessKey.isEmpty()) continue
            hits.add(
                KugouHit(
                    id = id,
                    accessKey = accessKey,
                    title = hit.string("song"),
                    artist = hit.string("singer"),
                    durationMs = hit.long("duration"),
                ),
            )
        }
        return hits
    }

    private suspend fun fetchKugouSongHash(
        title: String,
        artist: String?,
        album: String?,
    ): Pair<String, Long>? {
        val keyword = MetadataText.buildSearchQuery(title, artist, album)
        if (keyword.isEmpty()) return null
        val response = http.get(
            endpoints.kugouSong,
            listOf(
                "format" to "json",
                "keyword" to keyword,
                "page" to "1",
                "pagesize" to "5",
                "showtype" to "1",
            ),
        )
        if (!response.isSuccess) return null
        val info = (response.json() as? JsonObject)?.obj("data")?.arr("info") ?: return null
        for (element in info) {
            val song = element as? JsonObject ?: continue
            val hash = song.string("hash")
            if (hash.isEmpty()) continue
            // song search reports seconds; the lyric search takes milliseconds.
            val durationMs = (song.double("duration") * 1000.0).toLong()
            return hash to durationMs
        }
        return null
    }

    private suspend fun fetchKugouLyrics(id: String, accessKey: String): String {
        val response = http.get(
            endpoints.kugouDownload,
            listOf(
                "ver" to "1",
                "client" to "pc",
                "id" to id,
                "accesskey" to accessKey,
                "fmt" to "lrc",
                "charset" to "utf8",
            ),
        )
        if (!response.isSuccess) return ""
        val root = response.json() as? JsonObject ?: return ""
        val status = root.long("status")
        if (status != 0L && status != 200L) return ""
        val content = root.string("content")
        if (content.isEmpty()) return ""
        val decoded = MetadataText.decodeBase64Utf8(content) ?: return ""
        return decoded.removePrefix("\uFEFF").trim()
    }

    // ---- iTunes -----------------------------------------------------------

    /**
     * iTunes Search API: artwork plus artist/album/title. With an album the
     * album entity is queried (the desktop CoverURL path); without one the
     * song entity is used instead, which also returns a canonical title.
     */
    suspend fun itunesLookup(title: String, artist: String, album: String?): ItunesLookup {
        val trimmedAlbum = album?.trim().orEmpty()
        val trimmedArtist = artist.trim()
        val useAlbumSearch = !MetadataText.isPlaceholderAlbum(trimmedAlbum)
        val baseTerm = if (useAlbumSearch) trimmedAlbum else title.trim()
        if (baseTerm.isEmpty()) return ItunesLookup(answered = true)
        val term = if (MetadataText.isPlaceholderArtist(trimmedArtist)) baseTerm else "$baseTerm $trimmedArtist"
        val params = listOf(
            "term" to term,
            "entity" to if (useAlbumSearch) "album" else "song",
            "limit" to "1",
        )
        return try {
            val response = http.get(endpoints.itunesSearch, params)
            if (!response.isSuccess) {
                return ItunesLookup(error = EnrichException("iTunes 返回 HTTP ${response.status}"))
            }
            val root = response.json() as? JsonObject
                ?: return ItunesLookup(error = EnrichException("iTunes 返回无法识别的数据"))
            val results = root.arr("results") ?: return ItunesLookup(answered = true)
            val first = results.firstOrNull() as? JsonObject ?: return ItunesLookup(answered = true)
            val artwork = first.string("artworkUrl100").ifBlank { first.string("artworkUrl60") }
            ItunesLookup(
                answered = true,
                coverUrl = MetadataText.highResolutionArtwork(artwork).takeIf { it.isNotEmpty() },
                title = if (useAlbumSearch) null else first.string("trackName").ifBlank { null },
                artist = first.string("artistName").ifBlank { null },
                album = first.string("collectionName").ifBlank { null },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ItunesLookup(error = if (e is EnrichException) e else EnrichException("iTunes 请求失败", e))
        }
    }

    private fun firstArtist(song: JsonObject, key: String): String {
        val list = song[key] as? JsonArray ?: return ""
        for (element in list) {
            val name = (element as? JsonObject)?.string("name").orEmpty()
            if (name.isNotEmpty()) return name
        }
        return ""
    }

    private fun normalizeNeteaseCover(raw: String): String? {
        val clean = raw.trim()
        if (clean.isEmpty()) return null
        val secure = clean.replaceFirst("http://", "https://")
        return if (secure.contains('?')) "$secure&param=800y800" else "$secure?param=800y800"
    }

    companion object {
        const val PROVIDER_LRCLIB = "lrclib"
        const val PROVIDER_NETEASE = "netease"
        const val PROVIDER_QQ = "qqmusic"
        const val PROVIDER_KUGOU = "kugou"
        const val PROVIDER_ITUNES = "itunes"

        /** How many hits one search asks for (the desktop searchLimit). */
        const val SEARCH_LIMIT = 8

        /** How many hits per provider get their lyric document fetched. */
        const val LYRICS_PER_PROVIDER = 3

        private val NETEASE_HEADERS = mapOf(
            "User-Agent" to "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36",
            "Referer" to "https://music.163.com",
        )
        private val QQ_HEADERS = mapOf("Referer" to "https://y.qq.com")
    }
}
