package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.LanguageMode
import com.example.domain.ThemeMode
import com.example.domain.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.audiobookPrefsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "my_audiobook_prefs"
)

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LANGUAGE_MODE = stringPreferencesKey("language_mode")
        val ENGLISH_VOICE_ID = stringPreferencesKey("english_voice_id")
        val HINDI_VOICE_ID = stringPreferencesKey("hindi_voice_id")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val SPEECH_PITCH = floatPreferencesKey("speech_pitch")
        val PLAYER_VOLUME = floatPreferencesKey("player_volume")
    }

    val preferencesFlow: Flow<UserPreferences> = context.audiobookPrefsDataStore.data.map { prefs ->
        UserPreferences(
            themeMode = ThemeMode.fromKey(prefs[Keys.THEME_MODE]),
            languageMode = LanguageMode.fromKey(prefs[Keys.LANGUAGE_MODE]),
            selectedEnglishVoiceId = prefs[Keys.ENGLISH_VOICE_ID],
            selectedHindiVoiceId = prefs[Keys.HINDI_VOICE_ID],
            playbackSpeed = (prefs[Keys.PLAYBACK_SPEED] ?: 1.0f).coerceIn(0.5f, 4.0f),
            speechPitch = (prefs[Keys.SPEECH_PITCH] ?: 1.0f).coerceIn(0.5f, 2.0f),
            playerVolume = (prefs[Keys.PLAYER_VOLUME] ?: 1.0f).coerceIn(0.0f, 1.0f)
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.audiobookPrefsDataStore.edit { it[Keys.THEME_MODE] = mode.key }
    }

    suspend fun setLanguageMode(mode: LanguageMode) {
        context.audiobookPrefsDataStore.edit { it[Keys.LANGUAGE_MODE] = mode.key }
    }

    suspend fun setSelectedVoice(languageCode: String, voiceId: String?) {
        context.audiobookPrefsDataStore.edit { prefs ->
            val key = if (languageCode == "hi") Keys.HINDI_VOICE_ID else Keys.ENGLISH_VOICE_ID
            if (voiceId.isNullOrBlank()) {
                prefs.remove(key)
            } else {
                prefs[key] = voiceId
            }
        }
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        context.audiobookPrefsDataStore.edit {
            it[Keys.PLAYBACK_SPEED] = speed.coerceIn(0.5f, 4.0f)
        }
    }

    suspend fun setSpeechPitch(pitch: Float) {
        context.audiobookPrefsDataStore.edit {
            it[Keys.SPEECH_PITCH] = pitch.coerceIn(0.5f, 2.0f)
        }
    }

    suspend fun setPlayerVolume(volume: Float) {
        context.audiobookPrefsDataStore.edit {
            it[Keys.PLAYER_VOLUME] = volume.coerceIn(0.0f, 1.0f)
        }
    }
}
