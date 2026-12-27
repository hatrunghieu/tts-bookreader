package com.ttsaudiobook.app.ui.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ttsaudiobook.app.R
import com.ttsaudiobook.app.data.BookRepository
import com.ttsaudiobook.app.data.ReaderTheme
import com.ttsaudiobook.app.data.UserPreferences
import com.ttsaudiobook.app.data.UserPreferencesRepository
import com.ttsaudiobook.app.data.db.BookEntity
import com.ttsaudiobook.app.data.db.ChapterEntity
import com.ttsaudiobook.app.playback.TtsPlaybackManager
import com.ttsaudiobook.app.playback.TtsPlaybackState
import com.ttsaudiobook.app.tts.EdgeTtsClient
import com.ttsaudiobook.app.tts.EdgeTtsConstants
import com.ttsaudiobook.app.tts.EdgeVoice
import com.ttsaudiobook.app.ui.i18n.UiText
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ReaderUiState(
    val book: BookEntity? = null,
    val chapters: List<ChapterEntity> = emptyList(),
    val currentChapterIndex: Int = 0,
    val paragraphs: List<String> = emptyList(),
    val isLoading: Boolean = true,
    val voices: List<EdgeVoice> = EdgeTtsConstants.FALLBACK_VOICES,
    val isLoadingVoices: Boolean = false,
    val toastMessage: UiText? = null
) {
    val currentChapter: ChapterEntity? get() = chapters.getOrNull(currentChapterIndex)
}

class ReaderViewModel(
    private val bookId: String,
    private val bookRepository: BookRepository,
    private val prefsRepository: UserPreferencesRepository,
    private val edgeTtsClient: EdgeTtsClient,
    private val playbackManager: TtsPlaybackManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(ReaderUiState())
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    private var chapterLoadJob: Job? = null

    val playbackState: StateFlow<TtsPlaybackState> = playbackManager.state
    val preferences: StateFlow<UserPreferences> = prefsRepository.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferences())

    init {
        loadBook()
        observePlaybackChapterSync()
    }

    private fun loadBook() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val book = bookRepository.getBook(bookId)
            val chapters = bookRepository.getChapters(bookId)
            if (book == null || chapters.isEmpty()) {
                _uiState.update {
                    it.copy(isLoading = false, toastMessage = UiText.Res(R.string.reader_open_error))
                }
                return@launch
            }
            val activeState = playbackManager.state.value
            val startChapter = if (activeState.bookId == bookId) {
                activeState.chapterIndex
            } else {
                book.currentChapterIndex
            }.coerceIn(0, chapters.lastIndex)

            val paragraphs = bookRepository.loadChapterParagraphs(chapters[startChapter])
            _uiState.update {
                it.copy(
                    book = book,
                    chapters = chapters,
                    currentChapterIndex = startChapter,
                    paragraphs = paragraphs,
                    isLoading = false
                )
            }
        }
    }

    private fun observePlaybackChapterSync() {
        viewModelScope.launch {
            playbackManager.state
                .map { it.bookId to it.chapterIndex }
                .distinctUntilChanged()
                .collect { (activeBookId, activeChapterIndex) ->
                    if (activeBookId == bookId &&
                        _uiState.value.chapters.isNotEmpty() &&
                        activeChapterIndex != _uiState.value.currentChapterIndex
                    ) {
                        val ch = _uiState.value.chapters.getOrNull(activeChapterIndex) ?: return@collect
                        chapterLoadJob?.cancel()
                        chapterLoadJob = viewModelScope.launch {
                            val paras = bookRepository.loadChapterParagraphs(ch)
                            _uiState.update {
                                it.copy(
                                    currentChapterIndex = activeChapterIndex,
                                    paragraphs = paras
                                )
                            }
                        }
                    }
                }
        }
    }

    fun selectChapter(chapterIndex: Int, startAudio: Boolean = false) {
        val chapters = _uiState.value.chapters
        val safeIdx = chapterIndex.coerceIn(0, (chapters.size - 1).coerceAtLeast(0))
        val target = chapters.getOrNull(safeIdx) ?: return
        chapterLoadJob?.cancel()
        chapterLoadJob = viewModelScope.launch {
            val paras = bookRepository.loadChapterParagraphs(target)
            _uiState.update {
                it.copy(
                    currentChapterIndex = safeIdx,
                    paragraphs = paras
                )
            }
            bookRepository.updateReadingProgress(bookId, safeIdx, 0)
            if (startAudio || playbackManager.state.value.bookId == bookId && playbackManager.state.value.isPlaying) {
                playbackManager.startPlayback(bookId, safeIdx, 0)
            }
        }
    }

    fun playFromParagraph(paragraphIndex: Int) {
        playbackManager.startPlayback(bookId, _uiState.value.currentChapterIndex, paragraphIndex)
    }

    fun togglePlayPause() {
        val pState = playbackManager.state.value
        val curChapter = _uiState.value.currentChapterIndex
        if (pState.bookId != bookId) {
            val startPara = _uiState.value.book?.currentParagraphIndex
                ?.takeIf { _uiState.value.book?.currentChapterIndex == curChapter }
                ?: 0
            playbackManager.startPlayback(bookId, curChapter, startPara)
        } else if (!pState.isPlaying && pState.chapterIndex != curChapter) {
            playbackManager.startPlayback(bookId, curChapter, 0)
        } else {
            playbackManager.togglePlayPause()
        }
    }

    fun nextParagraph() {
        val pState = playbackManager.state.value
        if (pState.bookId == bookId) {
            playbackManager.nextParagraph()
        } else {
            playFromParagraph(0)
        }
    }

    fun previousParagraph() {
        val pState = playbackManager.state.value
        if (pState.bookId == bookId) {
            playbackManager.previousParagraph()
        }
    }

    fun stopPlayback() {
        playbackManager.stop()
    }

    fun retryPlayback() {
        playbackManager.retry()
    }

    fun setSleepTimer(minutes: Int?) {
        playbackManager.setSleepTimer(minutes)
    }

    fun setTheme(theme: ReaderTheme) {
        viewModelScope.launch { prefsRepository.setReaderTheme(theme) }
    }

    fun setFontSize(sizeSp: Int) {
        viewModelScope.launch { prefsRepository.setFontSize(sizeSp) }
    }

    fun setLineHeight(multiplier: Float) {
        viewModelScope.launch { prefsRepository.setLineHeight(multiplier) }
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

    fun loadVoicesIfNeeded() {
        if (_uiState.value.isLoadingVoices || _uiState.value.voices.size > EdgeTtsConstants.FALLBACK_VOICES.size) {
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingVoices = true) }
            try {
                val remoteVoices = edgeTtsClient.fetchVoices()
                if (remoteVoices.isNotEmpty()) {
                    _uiState.update { it.copy(voices = remoteVoices, isLoadingVoices = false) }
                } else {
                    _uiState.update { it.copy(isLoadingVoices = false) }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoadingVoices = false,
                        toastMessage = UiText.Res(R.string.reader_offline_voices_toast)
                    )
                }
            }
        }
    }

    fun previewVoice(shortName: String) {
        playbackManager.previewVoice(shortName) { err ->
            _uiState.update { it.copy(toastMessage = UiText.Plain(err)) }
        }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    class Factory(
        private val bookId: String,
        private val bookRepository: BookRepository,
        private val prefsRepository: UserPreferencesRepository,
        private val edgeTtsClient: EdgeTtsClient,
        private val playbackManager: TtsPlaybackManager
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ReaderViewModel(
                bookId = bookId,
                bookRepository = bookRepository,
                prefsRepository = prefsRepository,
                edgeTtsClient = edgeTtsClient,
                playbackManager = playbackManager
            ) as T
        }
    }
}
