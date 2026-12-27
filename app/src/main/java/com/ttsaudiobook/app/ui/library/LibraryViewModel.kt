package com.ttsaudiobook.app.ui.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ttsaudiobook.app.R
import com.ttsaudiobook.app.data.BookRepository
import com.ttsaudiobook.app.data.db.BookEntity
import com.ttsaudiobook.app.epub.EpubErrorCode
import com.ttsaudiobook.app.epub.EpubImportException
import com.ttsaudiobook.app.playback.TtsPlaybackManager
import com.ttsaudiobook.app.playback.TtsPlaybackState
import com.ttsaudiobook.app.ui.i18n.UiText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class LibraryUiState(
    val books: List<BookEntity> = emptyList(),
    val searchQuery: String = "",
    val isImporting: Boolean = false,
    val message: UiText? = null
)

class LibraryViewModel(
    private val bookRepository: BookRepository,
    private val playbackManager: TtsPlaybackManager
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val isImporting = MutableStateFlow(false)
    private val message = MutableStateFlow<UiText?>(null)

    val playbackState: StateFlow<TtsPlaybackState> = playbackManager.state

    val uiState: StateFlow<LibraryUiState> = combine(
        bookRepository.observeBooks(),
        searchQuery,
        isImporting,
        message
    ) { allBooks, query, importing, msg ->
        val filtered = if (query.isBlank()) {
            allBooks
        } else {
            val q = query.trim()
            allBooks.filter {
                it.title.contains(q, ignoreCase = true) ||
                    it.author.contains(q, ignoreCase = true)
            }
        }
        LibraryUiState(
            books = filtered,
            searchQuery = query,
            isImporting = importing,
            message = msg
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LibraryUiState())

    fun onSearchQueryChange(query: String) {
        searchQuery.value = query
    }

    fun importEpub(uri: Uri, onImported: (String) -> Unit = {}) {
        if (isImporting.value) return
        viewModelScope.launch {
            isImporting.value = true
            val result = bookRepository.importEpub(uri)
            isImporting.value = false
            result.onSuccess { book ->
                message.value = UiText.Res(R.string.library_added_book, listOf(book.title, book.totalChapters))
                onImported(book.id)
            }.onFailure { err ->
                message.value = if (err is EpubImportException) {
                    val resId = when (err.code) {
                        EpubErrorCode.CANNOT_OPEN_FILE -> R.string.epub_error_cannot_open
                        EpubErrorCode.EMPTY_FILE -> R.string.epub_error_empty
                        EpubErrorCode.FILE_TOO_LARGE -> R.string.epub_error_too_large
                        EpubErrorCode.MISSING_CONTAINER -> R.string.epub_error_missing_container
                        EpubErrorCode.MISSING_OPF_PATH -> R.string.epub_error_missing_opf_path
                        EpubErrorCode.MISSING_OPF_FILE -> R.string.epub_error_missing_opf_file
                        EpubErrorCode.EMPTY_SPINE -> R.string.epub_error_empty_spine
                        EpubErrorCode.NO_CHAPTERS -> R.string.epub_error_no_chapters
                        EpubErrorCode.ENTRY_TOO_LARGE -> R.string.epub_error_entry_too_large
                    }
                    UiText.Res(resId)
                } else {
                    val detail = err.message?.takeIf { it.isNotBlank() }
                    if (detail != null) {
                        UiText.Res(R.string.library_import_error, listOf(detail))
                    } else {
                        UiText.Res(R.string.library_invalid_file)
                    }
                }
            }
        }
    }

    fun deleteBook(book: BookEntity) {
        viewModelScope.launch {
            if (playbackManager.state.value.bookId == book.id) {
                playbackManager.stop()
            }
            bookRepository.deleteBook(book.id)
            message.value = UiText.Res(R.string.library_deleted_book, listOf(book.title))
        }
    }

    fun togglePlayPause() {
        playbackManager.togglePlayPause()
    }

    fun stopPlayback() {
        playbackManager.stop()
    }

    fun clearMessage() {
        message.value = null
    }

    class Factory(
        private val bookRepository: BookRepository,
        private val playbackManager: TtsPlaybackManager
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return LibraryViewModel(bookRepository, playbackManager) as T
        }
    }
}
