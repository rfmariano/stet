package it.rfmariano.stet.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import it.rfmariano.stet.data.BookRepository
import it.rfmariano.stet.data.source.PlayBooksPreviewResolver
import it.rfmariano.stet.domain.ranking.EditorialTier
import it.rfmariano.stet.domain.ranking.PairwiseRankingEngine
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.ReadingStatus
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class BookDetailUiState(
    val book: Book? = null,
    val rank: Int? = null,
    val totalRead: Int = 0,
    val tier: EditorialTier? = null,
)

class BookDetailViewModel(
    private val repository: BookRepository,
    private val previewResolver: PlayBooksPreviewResolver,
) : ViewModel() {

    fun observeBook(bookId: String): StateFlow<BookDetailUiState> =
        repository.snapshot
            .map { snapshot ->
                val book = snapshot.books.firstOrNull { it.id == bookId }
                if (book == null) {
                    BookDetailUiState()
                } else {
                    val ranked = PairwiseRankingEngine.rankedBooks(snapshot.books)
                    val idx = ranked.indexOfFirst { it.id == bookId }
                    BookDetailUiState(
                        book = book,
                        rank = if (idx >= 0) idx + 1 else null,
                        totalRead = ranked.size,
                        tier = if (book.status == ReadingStatus.READ) PairwiseRankingEngine.tierFor(book) else null,
                    )
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000L),
                initialValue = BookDetailUiState(),
            )

    fun updateStatus(bookId: String, status: ReadingStatus) {
        viewModelScope.launch {
            repository.updateBook(bookId) { it.copy(status = status) }
        }
    }

    fun updateNotes(bookId: String, notes: String) {
        viewModelScope.launch {
            repository.updateBook(bookId) { it.copy(notes = notes.trim()) }
        }
    }

    fun deleteBook(bookId: String, onDeleted: () -> Unit) {
        viewModelScope.launch {
            repository.deleteBook(bookId)
            onDeleted()
        }
    }

    fun resolvePlayBooksPreview(book: Book, onResolved: (String?) -> Unit) {
        if (!previewResolver.isNetworkAllowed()) {
            onResolved(null)
            return
        }
        if (book.playBooksPreviewUrl.isNotBlank()) {
            onResolved(book.playBooksPreviewUrl)
            return
        }
        viewModelScope.launch {
            val url = previewResolver.resolvePreviewUrl(
                title = book.title,
                author = book.author,
                isbn = book.isbn,
                language = book.language,
            )
            if (!url.isNullOrBlank() && PlayBooksPreviewResolver.isExactPreviewUrl(url)) {
                repository.updateBook(book.id) { it.copy(playBooksPreviewUrl = url) }
            }
            onResolved(url)
        }
    }
}
