package com.halunhaku.tingyu.enrich

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.data.prefs.AiConfig
import com.halunhaku.tingyu.data.prefs.CredentialStorage
import com.halunhaku.tingyu.data.prefs.CredentialStore
import com.halunhaku.tingyu.data.prefs.SecretCipher
import com.halunhaku.tingyu.data.prefs.SettingsStore
import java.io.File
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * MultiSourceEnricher against MockWebServer: LRCLIB/QQ answers, a dead NetEase
 * and a garbage Kugou degrade gracefully, iTunes fills the artwork/album and
 * the AI endpoint is exercised with an OpenAI-compatible reply.
 */
class MultiSourceEnricherTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class InMemoryStorage : CredentialStorage {
        val map = mutableMapOf<String, String>()
        override fun get(key: String): String? = map[key]
        override fun put(key: String, value: String) {
            map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
        override fun keys(): Set<String> = map.keys.toSet()
    }

    private class FakeCipher : SecretCipher {
        override fun encrypt(plain: String): String = "v1:fake:$plain"
        override fun decrypt(payload: String): String {
            require(payload.startsWith("v1:fake:")) { "bad payload" }
            return payload.removePrefix("v1:fake:")
        }
    }

    private class FakeStore(initial: List<TrackEntity> = emptyList()) : EnrichStore {
        val tracks = initial.associateBy { it.id }.toMutableMap()

        override suspend fun getTrack(id: String): TrackEntity? = tracks[id]

        override suspend fun updateLyrics(id: String, lyrics: String?) {
            val existing = tracks[id] ?: return
            tracks[id] = existing.copy(lyrics = lyrics)
        }

        override suspend fun upsert(track: TrackEntity) {
            tracks[track.id] = track
        }
    }

    private fun newSettingsStore(scope: CoroutineScope): SettingsStore {
        val file = File(tempFolder.newFolder(), "test.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        return SettingsStore(dataStore)
    }

    private fun endpoints(base: String): EnrichEndpoints = EnrichEndpoints(
        lrclibGet = "$base/lrclib/get",
        lrclibSearch = "$base/lrclib/search",
        neteaseSearch = "$base/netease/search",
        neteaseLyrics = "$base/netease/lyric",
        qqSearch = "$base/qq/search",
        qqLyrics = "$base/qq/lyric",
        kugouSearch = "$base/kugou/search",
        kugouDownload = "$base/kugou/download",
        kugouSong = "$base/kugou/song",
        itunesSearch = "$base/itunes/search",
    )

    private fun testClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private fun track(
        id: String = "src-1::track-1",
        title: String = "晴天",
        artist: String = "周杰伦",
        album: String = "未知专辑",
        duration: Double = 269.0,
        lyrics: String? = null,
        coverArtUrl: String? = null,
    ): TrackEntity = TrackEntity(
        id = id,
        sourceId = "src-1",
        title = title,
        artist = artist,
        album = album,
        duration = duration,
        filePathOrUrl = "content://doc/1",
        coverArtUrl = coverArtUrl,
        lyrics = lyrics,
        dateAdded = "2026-12-19T00:00:00.000000Z",
    )

    @Test
    fun searchLyricsPrefersSyncedAndDegradesWhenAProviderFails() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = (request.path ?: "").substringBefore('?')
                return when (path) {
                    "/lrclib/search" -> MockResponse().setResponseCode(200).setBody(
                        """[{"id":1,"trackName":"晴天","artistName":"周杰伦","albumName":"叶惠美","duration":269,""" +
                            """"syncedLyrics":"[00:00.00]晴天","plainLyrics":"晴天","instrumental":false}]""",
                    )
                    "/netease/search" -> MockResponse().setResponseCode(500).setBody("oops")
                    "/qq/search" -> MockResponse().setResponseCode(200).setBody(
                        """{"data":{"song":{"list":[{"songmid":"m1","songname":"晴天","albumname":"叶惠美",""" +
                            """"interval":269,"singer":[{"name":"周杰伦"}]}]}}}""",
                    )
                    "/qq/lyric" -> MockResponse().setResponseCode(200).setBody(
                        """{"code":0,"lyric":"晴天\n第二行"}""",
                    )
                    "/kugou/search" -> MockResponse().setResponseCode(200).setBody("not json at all")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val base = server.url("/").toString().trimEnd('/')
            val enricher = MultiSourceEnricher(
                http = testClient(),
                store = FakeStore(),
                settingsStore = newSettingsStore(scope),
                credentialStore = CredentialStore(InMemoryStorage(), FakeCipher()),
                endpoints = endpoints(base),
            )
            val candidates = enricher.searchLyrics("晴天", "周杰伦", "叶惠美", 269.0)
            assertEquals(2, candidates.size)
            assertEquals("lrclib", candidates[0].provider)
            assertTrue(candidates[0].isSynced)
            assertTrue(candidates[0].lyrics.contains("[00:00.00]"))
            assertEquals("qqmusic", candidates[1].provider)
            assertFalse(candidates[1].isSynced)
            assertTrue(candidates[1].lyrics.contains("第二行"))
        } finally {
            server.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun searchLyricsReturnsCoverDurationScoreAndSourceId() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = (request.path ?: "").substringBefore('?')
                return when (path) {
                    "/lrclib/search" -> MockResponse().setResponseCode(200).setBody("[]")
                    "/qq/search" -> MockResponse().setResponseCode(200).setBody(
                        """{"data":{"song":{"list":[{"songmid":"0039Mn","songname":"晴天",""" +
                            """"albummid":"002g","albumname":"叶惠美","interval":269,""" +
                            """"singer":[{"name":"周杰伦"}]}]}}}""",
                    )
                    "/qq/lyric" -> MockResponse().setResponseCode(200).setBody(
                        """{"code":0,"lyric":"[00:00.00]晴天\n[00:05.00]第二行"}""",
                    )
                    "/netease/search" -> MockResponse().setResponseCode(200).setBody(
                        """{"result":{"songs":[{"id":7,"name":"晴天","duration":269000,""" +
                            """"artists":[{"name":"周杰伦"}],""" +
                            """"album":{"name":"叶惠美","picUrl":"http://p1.music.126.net/a.jpg"}}]}}""",
                    )
                    "/netease/lyric" -> MockResponse().setResponseCode(200).setBody(
                        """{"lrc":{"lyric":"晴天歌词"}}""",
                    )
                    "/kugou/search" -> MockResponse().setResponseCode(500)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val base = server.url("/").toString().trimEnd('/')
            val enricher = MultiSourceEnricher(
                http = testClient(),
                store = FakeStore(),
                settingsStore = newSettingsStore(scope),
                credentialStore = CredentialStore(InMemoryStorage(), FakeCipher()),
                endpoints = endpoints(base),
            )
            val candidates = enricher.searchLyrics("晴天", "周杰伦", "叶惠美", 269.0)
            assertEquals(2, candidates.size)

            val qq = candidates.single { it.provider == "qqmusic" }
            assertEquals("叶惠美", qq.album)
            assertEquals("0039Mn", qq.sourceId)
            assertEquals(269.0, qq.durationSec!!, 0.001)
            assertTrue(qq.coverUrl!!.contains("T002R800x800M000002g"))
            assertTrue(qq.isSynced)
            assertEquals(230, qq.score)

            val netease = candidates.single { it.provider == "netease" }
            assertEquals("叶惠美", netease.album)
            assertEquals("7", netease.sourceId)
            assertEquals(269.0, netease.durationSec!!, 0.001)
            assertEquals("https://p1.music.126.net/a.jpg?param=800y800", netease.coverUrl)
            assertFalse(netease.isSynced)
            assertEquals(230, netease.score)
        } finally {
            server.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun previewAiSuggestionDoesNotWriteToStore() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(200).setBody(
                    """{"choices":[{"message":{"content":"{\"title\":\"晴天\",\"artist\":\"周杰伦\",\"album\":\"叶惠美\"}"}}]}""",
                )
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val base = server.url("/").toString().trimEnd('/')
            val settings = newSettingsStore(scope)
            settings.setAiConfig(AiConfig(enabled = true, baseUrl = "$base/v1", model = "deepseek-chat"))
            val credentials = CredentialStore(InMemoryStorage(), FakeCipher())
            credentials.saveAiApiKey("sk-test")
            val original = track(artist = "未知艺术家", album = "未知专辑")
            val store = FakeStore(listOf(original))
            val enricher = MultiSourceEnricher(
                http = testClient(),
                store = store,
                settingsStore = settings,
                credentialStore = credentials,
            )

            val suggestion = enricher.previewAiSuggestion(original).getOrThrow()
            assertEquals("晴天", suggestion.title)
            assertEquals("周杰伦", suggestion.artist)
            assertEquals("叶惠美", suggestion.album)
            // Preview never mutates the library row.
            assertEquals(original, store.tracks.getValue(original.id))
        } finally {
            server.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun enrichTrackFillsCoverAlbumAndLyrics() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = (request.path ?: "").substringBefore('?')
                return when (path) {
                    "/lrclib/get" -> MockResponse().setResponseCode(404)
                    "/lrclib/search" -> MockResponse().setResponseCode(200).setBody(
                        """[{"id":1,"trackName":"晴天","artistName":"周杰伦","albumName":"叶惠美","duration":269,""" +
                            """"syncedLyrics":"[00:00.00]晴天","plainLyrics":null,"instrumental":false}]""",
                    )
                    "/itunes/search" -> MockResponse().setResponseCode(200).setBody(
                        """{"resultCount":1,"results":[{"artworkUrl100":"https://is1.mzstatic.com/image/100x100bb.jpg",""" +
                            """"collectionName":"叶惠美","artistName":"周杰伦","trackName":"晴天"}]}""",
                    )
                    "/netease/search", "/qq/search", "/kugou/search" -> MockResponse().setResponseCode(500)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val original = track()
            val store = FakeStore(listOf(original))
            val base = server.url("/").toString().trimEnd('/')
            val enricher = MultiSourceEnricher(
                http = testClient(),
                store = store,
                settingsStore = newSettingsStore(scope),
                credentialStore = CredentialStore(InMemoryStorage(), FakeCipher()),
                endpoints = endpoints(base),
            )
            val result = enricher.enrichTrack(original).getOrThrow()
            assertNull(result.title)
            assertNull(result.artist)
            assertEquals("叶惠美", result.album)
            assertNotNull(result.lyrics)
            assertTrue(result.lyrics!!.contains("晴天"))
            assertNotNull(result.coverUrl)
            assertTrue(result.coverUrl!!.endsWith("600x600bb.jpg"))
            assertTrue(result.provider.contains("lrclib"))
            assertTrue(result.provider.contains("itunes"))

            val saved = store.tracks.getValue(original.id)
            assertEquals("晴天", saved.title)
            assertEquals("周杰伦", saved.artist)
            assertEquals("叶惠美", saved.album)
            assertEquals("[00:00.00]晴天", saved.lyrics)
            assertEquals("https://is1.mzstatic.com/image/600x600bb.jpg", saved.coverArtUrl)
        } finally {
            server.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun enrichTrackFailsWhenEveryProviderErrors() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(500).setBody("down")
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val base = server.url("/").toString().trimEnd('/')
            val enricher = MultiSourceEnricher(
                http = testClient(),
                store = FakeStore(listOf(track())),
                settingsStore = newSettingsStore(scope),
                credentialStore = CredentialStore(InMemoryStorage(), FakeCipher()),
                endpoints = endpoints(base),
            )
            val result = enricher.enrichTrack(track())
            assertTrue(result.isFailure)
            val message = result.exceptionOrNull()?.message.orEmpty()
            assertTrue("expected a readable failure, got '$message'", message.isNotBlank())
        } finally {
            server.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun enrichTrackSkipsCompleteTrackWithoutAnyRequest() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(500)
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val complete = track(
                album = "叶惠美",
                lyrics = "[00:00.00]晴天",
                coverArtUrl = "https://example.com/cover.jpg",
            )
            val store = FakeStore(listOf(complete))
            val base = server.url("/").toString().trimEnd('/')
            val enricher = MultiSourceEnricher(
                http = testClient(),
                store = store,
                settingsStore = newSettingsStore(scope),
                credentialStore = CredentialStore(InMemoryStorage(), FakeCipher()),
                endpoints = endpoints(base),
            )
            val result = enricher.enrichTrack(complete).getOrThrow()
            assertNull(result.title)
            assertNull(result.album)
            assertNull(result.coverUrl)
            assertNull(result.lyrics)
            assertEquals("", result.provider)
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun saveTrackLyricsStripsBom() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val original = track()
            val store = FakeStore(listOf(original))
            val enricher = MultiSourceEnricher(
                http = testClient(),
                store = store,
                settingsStore = newSettingsStore(scope),
                credentialStore = CredentialStore(InMemoryStorage(), FakeCipher()),
            )
            enricher.saveTrackLyrics(original.id, "\uFEFF[00:01.00]你好")
            assertEquals("[00:01.00]你好", store.tracks.getValue(original.id).lyrics)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun enrichWithAiRequiresApiKey() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val original = track()
            val enricher = MultiSourceEnricher(
                http = testClient(),
                store = FakeStore(listOf(original)),
                settingsStore = newSettingsStore(scope),
                credentialStore = CredentialStore(InMemoryStorage(), FakeCipher()),
                endpoints = EnrichEndpoints(),
            )
            val result = enricher.enrichWithAi(original)
            assertTrue(result.isFailure)
            val message = result.exceptionOrNull()?.message.orEmpty()
            assertTrue("expected a key hint, got '$message'", message.contains("密钥"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun enrichWithAiParsesReplyAndWritesBack() = runTest {
        val server = MockWebServer()
        val requests = Collections.synchronizedList(mutableListOf<RecordedRequest>())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                return MockResponse().setResponseCode(200).setBody(
                    """{"choices":[{"message":{"content":"```json\n""" +
                        """{\"title\":\"晴天\",\"artist\":\"周杰伦\",\"album\":\"叶惠美\",\"year\":2003,\"genre\":\"流行\"}""" +
                        """\n```"}}]}""",
                )
            }
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val base = server.url("/").toString().trimEnd('/')
            val settings = newSettingsStore(scope)
            settings.setAiConfig(AiConfig(enabled = true, baseUrl = "$base/v1", model = "deepseek-chat"))
            val credentials = CredentialStore(InMemoryStorage(), FakeCipher())
            credentials.saveAiApiKey("sk-test")
            val original = track(artist = "未知艺术家")
            val store = FakeStore(listOf(original))
            val enricher = MultiSourceEnricher(
                http = testClient(),
                store = store,
                settingsStore = settings,
                credentialStore = credentials,
            )
            val result = enricher.enrichWithAi(original).getOrThrow()
            assertEquals("晴天", result.title)
            assertEquals("周杰伦", result.artist)
            assertEquals("叶惠美", result.album)
            assertEquals("ai", result.provider)

            val saved = store.tracks.getValue(original.id)
            assertEquals("晴天", saved.title)
            assertEquals("周杰伦", saved.artist)
            assertEquals("叶惠美", saved.album)
            assertEquals(2003, saved.year)
            assertEquals("流行", saved.genre)

            val request = requests.single()
            assertEquals("/v1/chat/completions", request.path)
            assertEquals("Bearer sk-test", request.getHeader("Authorization"))
            val body = request.body.readUtf8()
            assertTrue(body.contains("deepseek-chat"))
            assertTrue(body.contains("晴天"))
        } finally {
            server.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun enrichWithAiMapsAuthenticationFailure() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(401).setBody("""{"error":"bad key"}""")
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val base = server.url("/").toString().trimEnd('/')
            val settings = newSettingsStore(scope)
            settings.setAiConfig(AiConfig(enabled = true, baseUrl = "$base/v1", model = "deepseek-chat"))
            val credentials = CredentialStore(InMemoryStorage(), FakeCipher())
            credentials.saveAiApiKey("sk-wrong")
            val original = track()
            val enricher = MultiSourceEnricher(
                http = testClient(),
                store = FakeStore(listOf(original)),
                settingsStore = settings,
                credentialStore = credentials,
            )
            val result = enricher.enrichWithAi(original)
            assertTrue(result.isFailure)
            val message = result.exceptionOrNull()?.message.orEmpty()
            assertTrue("expected an auth sentence, got '$message'", message.contains("认证失败"))
        } finally {
            server.shutdown()
            scope.cancel()
        }
    }
}
