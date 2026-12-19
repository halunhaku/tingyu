package com.halunhaku.tingyu

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.halunhaku.tingyu.data.prefs.AiConfig
import com.halunhaku.tingyu.data.prefs.PlaybackMode
import com.halunhaku.tingyu.data.prefs.SettingsStore
import com.halunhaku.tingyu.data.prefs.ThemeMode
import com.halunhaku.tingyu.domain.model.RepeatMode
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * SettingsStore round-trips through a real DataStore file in a temp folder,
 * proving the preference keys and defaults survive process-real serialization.
 */
class SettingsStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newStore(scope: CoroutineScope): SettingsStore {
        val file = File(tempFolder.newFolder(), "test.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { file },
        )
        return SettingsStore(dataStore)
    }

    @Test
    fun defaultsMatchContract() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val store = newStore(scope)
            val snapshot = store.snapshot()
            assertEquals(ThemeMode.SYSTEM, snapshot.themeMode)
            assertEquals(PlaybackMode.REPEAT_OFF, snapshot.playbackMode)
            assertEquals(false, snapshot.shuffleEnabled)
            assertNull(snapshot.lastTrackId)
            assertEquals(0L, snapshot.lastPositionMs)
            assertTrue(snapshot.autoLyricsEnrichment)
            assertEquals(AiConfig(), snapshot.aiConfig)
            assertEquals("https://api.deepseek.com/v1", snapshot.aiConfig.baseUrl)
            assertEquals("deepseek-chat", snapshot.aiConfig.model)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun settingsPersistAndMapToRepeatMode() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val store = newStore(scope)
            store.setThemeMode(ThemeMode.DARK)
            store.setPlaybackMode(PlaybackMode.REPEAT_ALL)
            store.setShuffleEnabled(true)
            store.setLastPlayed("src::/a.flac", 42_000L)
            store.setAutoLyricsEnrichment(false)
            store.setAiConfig(AiConfig(enabled = true, baseUrl = "http://localhost:11434/v1", model = "qwen2.5:7b"))

            assertEquals(ThemeMode.DARK, store.themeMode.first())
            assertEquals(PlaybackMode.REPEAT_ALL, store.playbackMode.first())
            assertEquals(RepeatMode.ALL, store.playbackMode.first().toRepeatMode())
            assertEquals(PlaybackMode.REPEAT_ONE, PlaybackMode.fromRepeatMode(RepeatMode.ONE))
            assertEquals(RepeatMode.OFF, PlaybackMode.REPEAT_OFF.toRepeatMode())
            assertEquals(true, store.shuffleEnabled.first())
            assertEquals("src::/a.flac", store.lastTrackId.first())
            assertEquals(42_000L, store.lastPositionMs.first())
            assertEquals(false, store.autoLyricsEnrichment.first())

            val snapshot = store.snapshot()
            assertTrue(snapshot.aiConfig.enabled)
            assertEquals("http://localhost:11434/v1", snapshot.aiConfig.baseUrl)
            assertEquals("qwen2.5:7b", snapshot.aiConfig.model)

            store.setLastPlayed(null, 0L)
            assertNull(store.snapshot().lastTrackId)
        } finally {
            scope.cancel()
        }
    }
}
