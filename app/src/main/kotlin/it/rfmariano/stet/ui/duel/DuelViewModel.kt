package it.rfmariano.stet.ui.duel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import it.rfmariano.stet.data.BookRepository
import it.rfmariano.stet.domain.ranking.PairwiseRankingEngine
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.ComparisonOutcome
import it.rfmariano.stet.model.QuickPlaceState
import it.rfmariano.stet.model.ReadingStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class DuelMode {
    SWISS,
    QUICK_PLACE,
}

data class DuelUiState(
    val mode: DuelMode = DuelMode.SWISS,
    val bookA: Book? = null,
    val bookB: Book? = null,
    val quickPlaceState: QuickPlaceState? = null,
    val quickPlaceCandidates: List<Book> = emptyList(),
    val readCount: Int = 0,
    val totalDuels: Int = 0,
    val canUndo: Boolean = false,
    val rankByBookId: Map<String, Int> = emptyMap(),
)

/**
 * Dedicated Duel ViewModel.
 *
 * Fixes:
 * - Bug #6: Mutex guard prevents rapid double-tap duel races; `undoLastDuel` atomically rolls back
 *   both Quick Place state AND its final `placedRating` write.
 * - P9: Precomputes `rankByBookId` off Main thread.
 */
class DuelViewModel(
    private val repository: BookRepository,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val actionMutex = Mutex()
    private val _mode = MutableStateFlow(DuelMode.SWISS)
    private val _quickPlace = MutableStateFlow<QuickPlaceState?>(null)
    private val _skippedPairs = MutableStateFlow<Set<Pair<String, String>>>(emptySet())

    val uiState: StateFlow<DuelUiState> = combine(
        repository.snapshot.map { it.books to it.comparisons }.distinctUntilChanged(),
        repository.canUndo,
        _mode,
        _quickPlace,
        _skippedPairs,
    ) { (books, comparisons), canUndo, mode, quickPlace, skipped ->
        val ranked = PairwiseRankingEngine.rankedBooks(books)
        val rankMap = HashMap<String, Int>(ranked.size * 2)
        ranked.forEachIndexed { idx, b -> rankMap[b.id] = idx + 1 }
        val byId = books.associateBy { it.id }

        val activeQp = quickPlace?.takeIf { qp ->
            !qp.isComplete && byId[qp.targetBookId]?.status == ReadingStatus.READ &&
                qp.pivotBookId != null && byId[qp.pivotBookId] != null
        }

        val (bookA, bookB) = if (mode == DuelMode.QUICK_PLACE && activeQp != null) {
            byId[activeQp.targetBookId] to byId[activeQp.pivotBookId]
        } else if (mode == DuelMode.SWISS) {
            val pair = PairwiseRankingEngine.pickSwissPair(books, comparisons, skipped)
            pair?.first to pair?.second
        } else {
            null to null
        }

        val qpCandidates = ranked.sortedWith(
            compareBy<Book> { it.comparisonCount }.thenByDescending { it.ratingDeviation },
        )

        DuelUiState(
            mode = mode,
            bookA = bookA,
            bookB = bookB,
            quickPlaceState = activeQp,
            quickPlaceCandidates = qpCandidates,
            readCount = ranked.size,
            totalDuels = comparisons.size,
            canUndo = canUndo,
            rankByBookId = rankMap,
        )
    }
        .flowOn(computeDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = DuelUiState(),
        )

    fun setMode(mode: DuelMode) {
        _mode.value = mode
        if (mode == DuelMode.SWISS) {
            _quickPlace.value = null
        }
    }

    fun startQuickPlaceForBook(bookId: String) {
        viewModelScope.launch {
            val books = repository.snapshot.value.books
            val target = books.firstOrNull { it.id == bookId } ?: return@launch
            val qp = withContext(computeDispatcher) {
                PairwiseRankingEngine.startQuickPlace(target, books)
            }
            _mode.value = DuelMode.QUICK_PLACE
            _quickPlace.value = qp
        }
    }

    fun submitChoice(outcome: ComparisonOutcome, onQuickPlaceFinished: (String) -> Unit = {}) {
        viewModelScope.launch {
            actionMutex.withLock {
                val snapshot = repository.snapshot.value
                val currentQp = _quickPlace.value

                if (_mode.value == DuelMode.QUICK_PLACE && currentQp != null && !currentQp.isComplete) {
                    val byId = withContext(computeDispatcher) { snapshot.books.associateBy { it.id } }
                    val a = byId[currentQp.targetBookId] ?: return@withLock
                    val b = currentQp.pivotBookId?.let { byId[it] } ?: return@withLock
                    val nextQp = PairwiseRankingEngine.advanceQuickPlace(currentQp, outcome)
                    val placedOverride = if (nextQp.isComplete) {
                        currentQp.targetBookId to PairwiseRankingEngine.computePlacedRating(nextQp, byId)
                    } else {
                        null
                    }
                    repository.recordDuel(
                        bookAId = a.id,
                        bookBId = b.id,
                        outcome = outcome,
                        previousQuickPlace = currentQp,
                        overridePlacedRating = placedOverride,
                    )
                    if (nextQp.isComplete) {
                        _quickPlace.value = null
                        _mode.value = DuelMode.SWISS
                        onQuickPlaceFinished(a.title)
                    } else {
                        _quickPlace.value = nextQp
                    }
                } else {
                    val pair = withContext(computeDispatcher) {
                        PairwiseRankingEngine.pickSwissPair(
                            snapshot.books,
                            snapshot.comparisons,
                            _skippedPairs.value,
                        )
                    } ?: return@withLock
                    repository.recordDuel(bookAId = pair.first.id, bookBId = pair.second.id, outcome = outcome)
                }
            }
        }
    }

    fun skipCurrentPair() {
        if (_mode.value == DuelMode.QUICK_PLACE) {
            _quickPlace.value = null
            _mode.value = DuelMode.SWISS
            return
        }
        viewModelScope.launch {
            val snapshot = repository.snapshot.value
            val skipped = _skippedPairs.value
            val updated = withContext(computeDispatcher) {
                val pair = PairwiseRankingEngine.pickSwissPair(
                    snapshot.books,
                    snapshot.comparisons,
                    skipped,
                ) ?: return@withContext null
                val key = PairwiseRankingEngine.canonicalPair(pair.first.id, pair.second.id)
                val next = skipped + key
                val readCount = snapshot.books.count { it.status == ReadingStatus.READ }
                val maxPairs = (readCount * (readCount - 1)) / 2
                if (next.size >= maxPairs) emptySet() else next
            } ?: return@launch
            _skippedPairs.value = updated
        }
    }

    fun undoLastDuel(onUndone: () -> Unit = {}) {
        viewModelScope.launch {
            actionMutex.withLock {
                val entry = repository.undoLastDuel() ?: return@withLock
                val prevQp = entry.previousQuickPlace
                if (prevQp != null) {
                    val byId = repository.snapshot.value.books.associateBy { it.id }
                    if (byId[prevQp.targetBookId]?.status == ReadingStatus.READ &&
                        prevQp.pivotBookId != null &&
                        byId[prevQp.pivotBookId]?.status == ReadingStatus.READ
                    ) {
                        _mode.value = DuelMode.QUICK_PLACE
                        _quickPlace.value = prevQp
                    }
                }
                onUndone()
            }
        }
    }
}
