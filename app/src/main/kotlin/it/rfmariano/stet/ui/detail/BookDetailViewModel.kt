package it.rfmariano.stet.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import it.rfmariano.stet.data.BookRepository
import it.rfmariano.stet.data.source.PlayBooksPreviewResolver
import it.rfmariano.stet.domain.ranking.EditorialTier
import it.rfmariano.stet.domain.ranking.PairwiseRankingEngine
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.ReadingStatus
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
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
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val bookFlows = ConcurrentHashMap<String, StateFlow<BookDetailUiState>>()
    private val resolvingPreview = AtomicBoolean(false)

    fun observeBook(bookId: String): StateFlow<BookDetailUiState> {
        if (bookFlows.size > 32) {
            bookFlows.clear()
        }
        return bookFlows.getOrPut(bookId) {
            val initial = computeState(repository.snapshot.value.books, bookId)
            repository.snapshot
                .map { it.books }
                .distinctUntilChanged()
                .map { books -> computeState(books, bookId) }
                .flowOn(computeDispatcher)
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5_000L),
                    initialValue = initial,
                )
        }
    }

    private fun computeState(books: List<Book>, bookId: String): BookDetailUiState {
        val book = books.firstOrNull { it.id == bookId } ?: return BookDetailUiState()
        val ranked = PairwiseRankingEngine.rankedBooks(books)
        val idx = ranked.indexOfFirst { it.id == bookId }
        return BookDetailUiState(
            book = book,
            rank = if (idx >= 0) idx + 1 else null,
            totalRead = ranked.size,
            tier = if (book.status == ReadingStatus.READ) PairwiseRankingEngine.tierFor(book) else null,
        )
    }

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
            bookFlows.remove(bookId)
            onDeleted()
        }
    }

    fun resolvePlayBooksPreview(book: Book, onResolved: (String?) -> Unit) {
        if (!previewResolver.isNetworkAllowed()) {
            onResolved(null)
            return
        }
        if (previewResolver.shouldUseCachedPreviewUrl(book.playBooksPreviewUrl, book.language)) {
            onResolved(previewResolver.localizePreviewUrl(book.playBooksPreviewUrl, book.language))
            return
        }
        if (!resolvingPreview.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val url = previewResolver.resolvePreviewUrl(
                    title = book.title,
                    author = book.author,
                    isbn = book.isbn,
                    language = book.language,
                    workKey = book.workKey,
                )
                if (!url.isNullOrBlank() && PlayBooksPreviewResolver.isExactPreviewUrl(url)) {
                    repository.updateBook(book.id) { it.copy(playBooksPreviewUrl = url) }
                }
                onResolved(url)
            } finally {
                resolvingPreview.set(false)
            }
        }
    }
}
