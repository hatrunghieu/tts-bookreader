package com.ttsaudiobook.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ttsaudiobook.app.R
import com.ttsaudiobook.app.data.AppLanguage
import com.ttsaudiobook.app.data.ReaderTheme
import com.ttsaudiobook.app.data.UserPreferences
import com.ttsaudiobook.app.data.UserPreferencesRepository
import com.ttsaudiobook.app.tts.EdgeTtsClient
import com.ttsaudiobook.app.tts.EdgeTtsConstants
import com.ttsaudiobook.app.tts.EdgeVoice
import com.ttsaudiobook.app.tts.TtsAudioCache
import com.ttsaudiobook.app.ui.i18n.UiText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val cacheSizeBytes: Long = 0L,
    val voices: List<EdgeVoice> = EdgeTtsConstants.FALLBACK_VOICES,
    val isLoadingVoices: Boolean = false,
    val message: UiText? = null
)

class SettingsViewModel(
    private val prefsRepository: UserPreferencesRepository,
    private val audioCache: TtsAudioCache,
    private val edgeTtsClient: EdgeTtsClient
) : ViewModel() {

    val preferences: StateFlow<UserPreferences> = prefsRepository.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferences())

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        refreshCacheSize()
        fetchVoices()
    }

    fun refreshCacheSize() {
        viewModelScope.launch {
            val size = audioCache.getCacheSizeBytes()
            _uiState.update { it.copy(cacheSizeBytes = size) }
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            audioCache.clearCache()
            val remaining = audioCache.getCacheSizeBytes()
            _uiState.update {
                it.copy(
                    cacheSizeBytes = remaining,
                    message = UiText.Res(R.string.settings_cache_cleared)
                )
            }
        }
    }

    fun fetchVoices() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingVoices = true) }
            try {
                val list = edgeTtsClient.fetchVoices()
                if (list.isNotEmpty()) {
                    _uiState.update { it.copy(voices = list, isLoadingVoices = false) }
                } else {
                    _uiState.update { it.copy(isLoadingVoices = false) }
                }
            } catch (_: Exception) {
                _uiState.update { it.copy(isLoadingVoices = false) }
            }
        }
    }

    fun setVoice(shortName: String) {
        viewModelScope.launch { prefsRepository.setVoice(shortName) }
    }

    fun setSpeechRate(rate: Float) {
        viewModelScope.launch { prefsRepository.setSpeechRate(rate) }
    }

    fun setPitchHz(pitchHz: Int) {
        viewModelScope.launch { prefsRepository.setPitchHz(pitchHz) }
    }

    fun setTheme(theme: ReaderTheme) {
        viewModelScope.launch { prefsRepository.setReaderTheme(theme) }
    }

    fun setAppLanguage(language: AppLanguage) {
        viewModelScope.launch { prefsRepository.setAppLanguage(language) }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    class Factory(
        private val prefsRepository: UserPreferencesRepository,
        private val audioCache: TtsAudioCache,
        private val edgeTtsClient: EdgeTtsClient
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(prefsRepository, audioCache, edgeTtsClient) as T
        }
    }
}
