package com.halunhaku.tingyu.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.halunhaku.tingyu.domain.model.RepeatMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** System / light / dark, matching the theme switch in settings. */
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK;

    companion object {
        fun fromName(value: String?): ThemeMode =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: SYSTEM
    }
}

/** Stored repeat setting: REPEAT_OFF / REPEAT_ALL / REPEAT_ONE. */
enum class PlaybackMode {
    REPEAT_OFF,
    REPEAT_ALL,
    REPEAT_ONE;

    fun toRepeatMode(): RepeatMode = when (this) {
        REPEAT_OFF -> RepeatMode.OFF
        REPEAT_ALL -> RepeatMode.ALL
        REPEAT_ONE -> RepeatMode.ONE
    }

    companion object {
        fun fromRepeatMode(mode: RepeatMode): PlaybackMode = when (mode) {
            RepeatMode.OFF -> REPEAT_OFF
            RepeatMode.ALL -> REPEAT_ALL
            RepeatMode.ONE -> REPEAT_ONE
        }

        fun fromName(value: String?): PlaybackMode =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: REPEAT_OFF
    }
}

/** AI metadata provider configuration stored in DataStore (the key itself is in CredentialStore). */
data class AiConfig(
    val enabled: Boolean = false,
    val baseUrl: String = DEFAULT_AI_BASE_URL,
    val model: String = DEFAULT_AI_MODEL,
) {
    companion object {
        const val DEFAULT_AI_BASE_URL = "https://api.deepseek.com/v1"
        const val DEFAULT_AI_MODEL = "deepseek-chat"
    }
}

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "tingyu_settings")

/**
 * Persistent user settings on top of DataStore Preferences.
 *
 * The constructor takes a [DataStore] so unit tests can pass a temporary file
 * store; [forContext] is the on-device factory.
 */
class SettingsStore(private val dataStore: DataStore<Preferences>) {

    constructor(context: Context) : this(context.applicationContext.dataStore)

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val PLAYBACK_MODE = stringPreferencesKey("playback_mode")
        val SHUFFLE_ENABLED = booleanPreferencesKey("shuffle_enabled")
        val LAST_TRACK_ID = stringPreferencesKey("last_track_id")
        val LAST_POSITION_MS = longPreferencesKey("last_position_ms")
        val AUTO_LYRICS_ENRICH = booleanPreferencesKey("auto_lyrics_enrich")
        val AI_ENABLED = booleanPreferencesKey("ai_enabled")
        val AI_BASE_URL = stringPreferencesKey("ai_base_url")
        val AI_MODEL = stringPreferencesKey("ai_model")
    }

    private val preferences: Flow<Preferences> = dataStore.data

    val themeMode: Flow<ThemeMode> =
        preferences.map { ThemeMode.fromName(it[Keys.THEME_MODE]) }

    val playbackMode: Flow<PlaybackMode> =
        preferences.map { PlaybackMode.fromName(it[Keys.PLAYBACK_MODE]) }

    val shuffleEnabled: Flow<Boolean> =
        preferences.map { it[Keys.SHUFFLE_ENABLED] ?: false }

    val lastTrackId: Flow<String?> =
        preferences.map { it[Keys.LAST_TRACK_ID] }

    val lastPositionMs: Flow<Long> =
        preferences.map { it[Keys.LAST_POSITION_MS] ?: 0L }

    val autoLyricsEnrichment: Flow<Boolean> =
        preferences.map { it[Keys.AUTO_LYRICS_ENRICH] ?: true }

    val aiConfig: Flow<AiConfig> = preferences.map { prefs ->
        AiConfig(
            enabled = prefs[Keys.AI_ENABLED] ?: false,
            baseUrl = prefs[Keys.AI_BASE_URL] ?: AiConfig.DEFAULT_AI_BASE_URL,
            model = prefs[Keys.AI_MODEL] ?: AiConfig.DEFAULT_AI_MODEL,
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setPlaybackMode(mode: PlaybackMode) {
        dataStore.edit { it[Keys.PLAYBACK_MODE] = mode.name }
    }

    suspend fun setShuffleEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.SHUFFLE_ENABLED] = enabled }
    }

    suspend fun setLastPlayed(trackId: String?, positionMs: Long) {
        dataStore.edit { prefs ->
            if (trackId.isNullOrBlank()) {
                prefs.remove(Keys.LAST_TRACK_ID)
            } else {
                prefs[Keys.LAST_TRACK_ID] = trackId
            }
            prefs[Keys.LAST_POSITION_MS] = positionMs.coerceAtLeast(0L)
        }
    }

    suspend fun setAutoLyricsEnrichment(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_LYRICS_ENRICH] = enabled }
    }

    suspend fun setAiConfig(config: AiConfig) {
        dataStore.edit { prefs ->
            prefs[Keys.AI_ENABLED] = config.enabled
            prefs[Keys.AI_BASE_URL] = config.baseUrl
            prefs[Keys.AI_MODEL] = config.model
        }
    }

    suspend fun setAiEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.AI_ENABLED] = enabled }
    }

    suspend fun setAiBaseUrl(baseUrl: String) {
        dataStore.edit { it[Keys.AI_BASE_URL] = baseUrl }
    }

    suspend fun setAiModel(model: String) {
        dataStore.edit { it[Keys.AI_MODEL] = model }
    }

    /** One-shot snapshot, handy when a non-UI component needs the current values. */
    suspend fun snapshot(): SettingsSnapshot {
        val prefs = dataStore.data.first()
        return SettingsSnapshot(
            themeMode = ThemeMode.fromName(prefs[Keys.THEME_MODE]),
            playbackMode = PlaybackMode.fromName(prefs[Keys.PLAYBACK_MODE]),
            shuffleEnabled = prefs[Keys.SHUFFLE_ENABLED] ?: false,
            lastTrackId = prefs[Keys.LAST_TRACK_ID],
            lastPositionMs = prefs[Keys.LAST_POSITION_MS] ?: 0L,
            autoLyricsEnrichment = prefs[Keys.AUTO_LYRICS_ENRICH] ?: true,
            aiConfig = AiConfig(
                enabled = prefs[Keys.AI_ENABLED] ?: false,
                baseUrl = prefs[Keys.AI_BASE_URL] ?: AiConfig.DEFAULT_AI_BASE_URL,
                model = prefs[Keys.AI_MODEL] ?: AiConfig.DEFAULT_AI_MODEL,
            ),
        )
    }
}

data class SettingsSnapshot(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val playbackMode: PlaybackMode = PlaybackMode.REPEAT_OFF,
    val shuffleEnabled: Boolean = false,
    val lastTrackId: String? = null,
    val lastPositionMs: Long = 0L,
    val autoLyricsEnrichment: Boolean = true,
    val aiConfig: AiConfig = AiConfig(),
)
