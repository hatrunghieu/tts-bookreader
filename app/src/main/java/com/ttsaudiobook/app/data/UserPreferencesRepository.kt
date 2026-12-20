package com.ttsaudiobook.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ttsaudiobook.app.tts.EdgeTtsConstants
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "user_prefs")

enum class ReaderTheme(val label: String) {
    LIGHT("Light"),
    SEPIA("Sepia"),
    DARK("Dark"),
    AMOLED("AMOLED")
}

enum class AppLanguage {
    SYSTEM,
    EN,
    VI
}

data class UserPreferences(
    val voiceShortName: String = EdgeTtsConstants.DEFAULT_VOICE,
    val speechRate: Float = 1.0f,
    val pitchHz: Int = 0,
    val fontSizeSp: Int = 18,
    val lineHeightMultiplier: Float = 1.6f,
    val readerTheme: ReaderTheme = ReaderTheme.SEPIA,
    val appLanguage: AppLanguage = AppLanguage.SYSTEM
)

class UserPreferencesRepository(private val context: Context) {
    private object Keys {
        val VOICE = stringPreferencesKey("voice_short_name")
        val SPEECH_RATE = floatPreferencesKey("speech_rate")
        val PITCH_HZ = intPreferencesKey("pitch_hz")
        val FONT_SIZE = intPreferencesKey("font_size_sp")
        val LINE_HEIGHT = floatPreferencesKey("line_height_multiplier")
        val THEME = stringPreferencesKey("reader_theme")
        val APP_LANGUAGE = stringPreferencesKey("app_language")
    }

    val preferencesFlow: Flow<UserPreferences> = context.dataStore.data.map { prefs ->
        val themeName = prefs[Keys.THEME] ?: ReaderTheme.SEPIA.name
        val theme = ReaderTheme.entries.firstOrNull { it.name == themeName } ?: ReaderTheme.SEPIA
        val langName = prefs[Keys.APP_LANGUAGE] ?: AppLanguage.SYSTEM.name
        val lang = AppLanguage.entries.firstOrNull { it.name == langName } ?: AppLanguage.SYSTEM
        UserPreferences(
            voiceShortName = prefs[Keys.VOICE] ?: EdgeTtsConstants.DEFAULT_VOICE,
            speechRate = (prefs[Keys.SPEECH_RATE] ?: 1.0f).coerceIn(0.5f, 2.0f),
            pitchHz = (prefs[Keys.PITCH_HZ] ?: 0).coerceIn(-20, 20),
            fontSizeSp = (prefs[Keys.FONT_SIZE] ?: 18).coerceIn(14, 28),
            lineHeightMultiplier = (prefs[Keys.LINE_HEIGHT] ?: 1.6f).coerceIn(1.3f, 2.0f),
            readerTheme = theme,
            appLanguage = lang
        )
    }

    suspend fun currentPreferences(): UserPreferences = preferencesFlow.first()

    suspend fun setVoice(shortName: String) {
        context.dataStore.edit { it[Keys.VOICE] = shortName }
    }

    suspend fun setSpeechRate(rate: Float) {
        context.dataStore.edit { it[Keys.SPEECH_RATE] = rate.coerceIn(0.5f, 2.0f) }
    }

    suspend fun setPitchHz(pitchHz: Int) {
        context.dataStore.edit { it[Keys.PITCH_HZ] = pitchHz.coerceIn(-20, 20) }
    }

    suspend fun setFontSize(sizeSp: Int) {
        context.dataStore.edit { it[Keys.FONT_SIZE] = sizeSp.coerceIn(14, 28) }
    }

    suspend fun setLineHeight(multiplier: Float) {
        context.dataStore.edit { it[Keys.LINE_HEIGHT] = multiplier.coerceIn(1.3f, 2.0f) }
    }

    suspend fun setReaderTheme(theme: ReaderTheme) {
        context.dataStore.edit { it[Keys.THEME] = theme.name }
    }

    suspend fun setAppLanguage(language: AppLanguage) {
        context.dataStore.edit { it[Keys.APP_LANGUAGE] = language.name }
    }
}
