package it.rfmariano.stet.ui.shelf

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import it.rfmariano.stet.data.BookRepository
import it.rfmariano.stet.data.source.BookDiscoverySource
import it.rfmariano.stet.data.source.BookSearchOutcome
import it.rfmariano.stet.domain.ranking.EditorialTier
import it.rfmariano.stet.domain.ranking.PairwiseRankingEngine
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.domain.text.LanguageDetector
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.BookSearchResult
import it.rfmariano.stet.model.ReadingStatus
import it.rfmariano.stet.model.ShelfSort
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class OnlineSearchStatus {
    IDLE,
    SEARCHING,
    RESULTS,
    NO_RESULTS,
    OFFLINE_ONLY,
    FAILED,
}

data class RankedShelfItem(
    val book: Book,
    val rank: Int?, // 1-based rank for READ books, null for non-READ
    val tier: EditorialTier?,
)

data class ShelfUiState(
    val isLoaded: Boolean = false,
    val totalBookCount: Int = 0,
    val statusCounts: Map<ReadingStatus, Int> = emptyMap(),
    val selectedStatus: ReadingStatus? = null, // null = All
    val sort: ShelfSort = ShelfSort.RANK,
    val searchQuery: String = "",
    val podiumBooks: List<RankedShelfItem> = emptyList(),
    val filteredItems: List<RankedShelfItem> = emptyList(),
)

/**
 * Dedicated Shelf ViewModel: runs sorting, ranking, and case-insensitive search (including moods!)
 * off the main thread (`Dispatchers.Default`).
 */
class ShelfViewModel(
    private val repository: BookRepository,
    private val discoverySource: BookDiscoverySource,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val _selectedStatus = MutableStateFlow<ReadingStatus?>(null)
    private val _sort = MutableStateFlow(ShelfSort.RANK)
    private val _searchQuery = MutableStateFlow("")
    private var onlineSearchJob: Job? = null

    private val _onlineSearchResults = MutableStateFlow<List<BookSearchResult>>(emptyList())
    val onlineSearchResults: StateFlow<List<BookSearchResult>> = _onlineSearchResults.asStateFlow()

    private val _isSearchingOnline = MutableStateFlow(false)
    val isSearchingOnline: StateFlow<Boolean> = _isSearchingOnline.asStateFlow()

    private val _onlineSearchStatus = MutableStateFlow(OnlineSearchStatus.IDLE)
    val onlineSearchStatus: StateFlow<OnlineSearchStatus> = _onlineSearchStatus.asStateFlow()

    private data class RankedLibraryCache(
        val books: List<Book>,
        val rankedRead: List<Book>,
        val rankById: Map<String, Int>,
        val statusCounts: Map<ReadingStatus, Int>,
    )

    // Precompute Glicko ranking and status counts only when books change (not on search keystrokes).
    private val rankedLibrary = repository.snapshot
        .map { it.books }
        .distinctUntilChanged()
        .map { books ->
            val rankedRead = PairwiseRankingEngine.rankedBooks(books)
            val rankById = HashMap<String, Int>(rankedRead.size * 2)
            rankedRead.forEachIndexed { idx, b -> rankById[b.id] = idx + 1 }
            RankedLibraryCache(
                books = books,
                rankedRead = rankedRead,
                rankById = rankById,
                statusCounts = books.groupingBy { it.status }.eachCount(),
            )
        }
        .flowOn(computeDispatcher)

    val uiState: StateFlow<ShelfUiState> = combine(
        repository.isLoaded,
        rankedLibrary,
        _selectedStatus,
        _sort,
        _searchQuery,
    ) { isLoaded, lib, selectedStatus, sort, query ->
        if (!isLoaded) {
            return@combine ShelfUiState(isLoaded = false)
        }
        val books = lib.books
        val rankedRead = lib.rankedRead
        val rankById = lib.rankById

        val podium = if (
            sort == ShelfSort.RANK &&
            query.isBlank() &&
            (selectedStatus == null || selectedStatus == ReadingStatus.READ)
        ) {
            rankedRead.take(3).mapIndexed { idx, b ->
                RankedShelfItem(book = b, rank = idx + 1, tier = PairwiseRankingEngine.tierFor(b))
            }
        } else {
            emptyList()
        }
        val podiumIds = podium.mapTo(HashSet(podium.size * 2)) { it.book.id }

        val counts = lib.statusCounts
        val lowerQuery = query.trim().lowercase()
        val filtered = books
            .asSequence()
            .filter { selectedStatus == null || it.status == selectedStatus }
            .filter { book ->
                if (lowerQuery.isEmpty()) {
                    true
                } else {
                    book.title.lowercase().contains(lowerQuery) ||
                        book.author.lowercase().contains(lowerQuery) ||
                        book.tags.any { it.lowercase().contains(lowerQuery) } ||
                        book.moods.any { it.lowercase().contains(lowerQuery) } // Case-insensitive mood search fix!
                }
            }
            .toList()

        val sorted = when (sort) {
            ShelfSort.RANK -> filtered.sortedWith(
                compareBy<Book> { if (it.status == ReadingStatus.READ) 0 else 1 }
                    .thenBy { rankById[it.id] ?: Int.MAX_VALUE }
                    .thenByDescending { it.addedAtEpochMs },
            )
            ShelfSort.RECENTLY_READ -> filtered.sortedWith(
                // Fix YYYY/MM/DD vs YYYY-MM-DD sort bug!
                compareByDescending<Book> { BookTextMatcher.formatDateSortable(it.lastDateRead) }
                    .thenByDescending { it.addedAtEpochMs },
            )
            ShelfSort.TITLE -> filtered.sortedBy { it.title.lowercase() }
            ShelfSort.AUTHOR -> filtered.sortedBy { BookTextMatcher.authorSurname(it.author) }
            ShelfSort.NEWEST_ADDED -> filtered.sortedByDescending { it.addedAtEpochMs }
        }

        val items = sorted
            .filterNot { it.id in podiumIds }
            .map { b ->
                val rank = rankById[b.id]
                RankedShelfItem(
                    book = b,
                    rank = rank,
                    tier = if (b.status == ReadingStatus.READ) PairwiseRankingEngine.tierFor(b) else null,
                )
            }

        ShelfUiState(
            isLoaded = true,
            totalBookCount = books.size,
            statusCounts = counts,
            selectedStatus = selectedStatus,
            sort = sort,
            searchQuery = query,
            podiumBooks = podium,
            filteredItems = items,
        )
    }
        .flowOn(computeDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = ShelfUiState(isLoaded = false),
        )

    fun setStatusFilter(status: ReadingStatus?) {
        _selectedStatus.value = status
    }

    fun setSort(sort: ShelfSort) {
        _sort.value = sort
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun searchOnlineBooks(query: String) {
        val trimmed = query.trim()
        onlineSearchJob?.cancel()
        if (trimmed.length < 2) {
            _isSearchingOnline.value = false
            _onlineSearchResults.value = emptyList()
            _onlineSearchStatus.value = OnlineSearchStatus.IDLE
            return
        }
        onlineSearchJob = viewModelScope.launch {
            _isSearchingOnline.value = true
            _onlineSearchStatus.value = OnlineSearchStatus.SEARCHING
            try {
                when (val outcome = discoverySource.searchBooksWithStatus(trimmed, limit = 5)) {
                    is BookSearchOutcome.Success -> {
                        _onlineSearchResults.value = outcome.results
                        _onlineSearchStatus.value = if (outcome.results.isEmpty()) {
                            OnlineSearchStatus.NO_RESULTS
                        } else {
                            OnlineSearchStatus.RESULTS
                        }
                    }
                    BookSearchOutcome.OfflineDisabled -> {
                        _onlineSearchResults.value = emptyList()
                        _onlineSearchStatus.value = OnlineSearchStatus.OFFLINE_ONLY
                    }
                    BookSearchOutcome.Failed -> {
                        _onlineSearchResults.value = emptyList()
                        _onlineSearchStatus.value = OnlineSearchStatus.FAILED
                    }
                }
            } finally {
                _isSearchingOnline.value = false
            }
        }
    }

    fun clearOnlineSearch() {
        onlineSearchJob?.cancel()
        onlineSearchJob = null
        _isSearchingOnline.value = false
        _onlineSearchResults.value = emptyList()
        _onlineSearchStatus.value = OnlineSearchStatus.IDLE
    }

    fun addManualBook(
        title: String,
        author: String,
        isbn: String,
        status: ReadingStatus,
        coverUrl: String = "",
        workKey: String = "",
        firstPublishYear: Int = 0,
        tags: List<String> = emptyList(),
        onAdded: (Book) -> Unit = {},
    ) {
        val cleanTitle = title.trim()
        val cleanAuthor = author.trim()
        if (cleanTitle.isEmpty() || cleanAuthor.isEmpty()) return

        viewModelScope.launch {
            val lang = LanguageDetector.detectLanguageFromIsbn(isbn)
                .ifEmpty { LanguageDetector.detectLanguageFromText(cleanTitle) }
            val newBook = Book(
                id = UUID.randomUUID().toString(),
                title = cleanTitle,
                author = cleanAuthor,
                isbn = isbn.trim(),
                workKey = workKey,
                status = status,
                firstPublishYear = firstPublishYear,
                tags = tags,
                coverUrlOverride = coverUrl,
                language = lang,
                addedAtEpochMs = System.currentTimeMillis(),
            )
            val saved = repository.addBook(newBook)
            onAdded(saved)
        }
    }
}
