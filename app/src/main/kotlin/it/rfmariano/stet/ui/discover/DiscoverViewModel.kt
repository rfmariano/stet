package it.rfmariano.stet.ui.discover

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import it.rfmariano.stet.data.BookRepository
import it.rfmariano.stet.data.TasteGraphState
import it.rfmariano.stet.data.TasteGraphStore
import it.rfmariano.stet.data.source.BookDiscoverySource
import it.rfmariano.stet.data.source.PlayBooksPreviewResolver
import it.rfmariano.stet.domain.discovery.CfScorer
import it.rfmariano.stet.domain.discovery.CfScoringResult
import it.rfmariano.stet.domain.discovery.DiscoveryEngine
import it.rfmariano.stet.domain.discovery.DiversityReranker
import it.rfmariano.stet.domain.discovery.SeriesGuard
import it.rfmariano.stet.domain.graph.TasteGraph
import it.rfmariano.stet.domain.planner.ReadingPlanBuilder
import it.rfmariano.stet.domain.preference.SignedPreferenceModel
import it.rfmariano.stet.domain.text.LanguageDetector
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.BookSourcePreference
import it.rfmariano.stet.model.ComparisonRecord
import it.rfmariano.stet.model.DiscoveryFilter
import it.rfmariano.stet.model.DiscoveryRecommendation
import it.rfmariano.stet.model.DismissedRecommendation
import it.rfmariano.stet.model.ReadingPlan
import it.rfmariano.stet.model.ReadingPlanConfig
import it.rfmariano.stet.model.ReadingPlanItem
import it.rfmariano.stet.model.ReadingStatus
import it.rfmariano.stet.model.TasteProfile
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LiveRefreshOutcome {
    UPDATED,
    OFFLINE_ONLY,
    FAILED,
}

data class DiscoverUiState(
    val isGraphLoading: Boolean = true,
    val isRefreshingLive: Boolean = false,
    val selectedFilter: DiscoveryFilter = DiscoveryFilter.ALL,
    val tasteProfile: TasteProfile = TasteProfile(),
    val recommendations: List<DiscoveryRecommendation> = emptyList(),
    val liveDiscoveryEnabled: Boolean = true,
)

private data class SharedScoringBundle(
    val books: List<Book>,
    val comparisons: List<ComparisonRecord>,
    val dismissals: List<DismissedRecommendation>,
    val cachedDiscovery: List<DiscoveryRecommendation>,
    val graph: TasteGraph?,
    val cfResult: CfScoringResult?,
    val preferenceModel: SignedPreferenceModel,
    val tasteProfile: TasteProfile,
    val seriesGuard: SeriesGuard,
)

/**
 * Dedicated For You (Discover) & Reading Plan ViewModel.
 *
 * Performance wins (P1):
 * - Computes `CfScoringResult` + `SignedPreferenceModel` ONCE per library/graph change on
 *   `Dispatchers.Default`, shared across Discover feed, Taste DNA, and Reading Plan Builder!
 * - Uses `SharingStarted.Lazily` on derived flows and caches `matchBook` lookups by book metadata.
 */
class DiscoverViewModel(
    private val repository: BookRepository,
    private val graphStore: TasteGraphStore,
    private val discoverySource: BookDiscoverySource,
    private val previewResolver: PlayBooksPreviewResolver,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val matchCache = ConcurrentHashMap<String, Int>()
    private val _selectedFilter = MutableStateFlow(DiscoveryFilter.ALL)
    private val _isRefreshingLive = MutableStateFlow(false)
    private val resolvingPreview = AtomicBoolean(false)
    private var readingPlanJob: Job? = null

    private val _planConfig = MutableStateFlow(ReadingPlanConfig())
    val planConfig: StateFlow<ReadingPlanConfig> = _planConfig.asStateFlow()

    private val _readingPlan = MutableStateFlow<ReadingPlan?>(null)
    val readingPlan: StateFlow<ReadingPlan?> = _readingPlan.asStateFlow()

    private var planSeedCounter = 42L

    private val sharedBundle: StateFlow<SharedScoringBundle?> = combine(
        repository.snapshot
            .map { Triple(it.books, it.comparisons, it.dismissedRecommendations to it.cachedDiscovery) }
            .distinctUntilChanged(),
        graphStore.state.onStart { graphStore.ensureLoaded() },
    ) { (books, comparisons, discPair), graphState ->
        val (dismissals, cached) = discPair
        val graph = (graphState as? TasteGraphState.Ready)?.graph

        val matched = if (graph != null) {
            if (matchCache.size > 4096) matchCache.clear()
            val map = HashMap<String, Int>(books.size * 2)
            for (b in books) {
                val metaKey = "${b.id}|${b.title}|${b.author}|${b.isbn}|${b.workKey}"
                val idx = matchCache.getOrPut(metaKey) { graph.matchBook(b) }
                map[b.id] = idx
            }
            map
        } else {
            emptyMap()
        }

        val cfResult = if (graph != null) CfScorer.score(books, graph, matched) else null
        val model = SignedPreferenceModel.fit(books, comparisons, graph, matched)
        val profile = SignedPreferenceModel.buildTasteProfile(books, model, graph, matched)
        val seriesGuard = SeriesGuard.fromLibrary(books, graph, matched)

        SharedScoringBundle(
            books = books,
            comparisons = comparisons,
            dismissals = dismissals,
            cachedDiscovery = cached,
            graph = graph,
            cfResult = cfResult,
            preferenceModel = model,
            tasteProfile = profile,
            seriesGuard = seriesGuard,
        )
    }
        .flowOn(computeDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = null,
        )

    val uiState: StateFlow<DiscoverUiState> = combine(
        sharedBundle,
        graphStore.state,
        _selectedFilter,
        _isRefreshingLive,
        repository.snapshot.map { it.settings.liveDiscoveryEnabled }.distinctUntilChanged(),
    ) { bundle, graphState, filter, refreshing, liveEnabled ->
        val isGraphLoading = graphState is TasteGraphState.Loading
        if (bundle == null) {
            return@combine DiscoverUiState(
                isGraphLoading = isGraphLoading,
                isRefreshingLive = refreshing,
                selectedFilter = filter,
                liveDiscoveryEnabled = liveEnabled,
            )
        }

        val langProfile = LanguageDetector.inferUserProfile(bundle.books)
        val rescoredCache = DiscoveryEngine.rescoreCachedDiscovery(
            cached = bundle.cachedDiscovery,
            books = bundle.books,
            graph = bundle.graph,
            cfResult = bundle.cfResult,
            preferenceModel = bundle.preferenceModel,
            dismissals = bundle.dismissals,
            preferredLanguages = langProfile.preferredLanguages,
        )

        val graphPicks = if (bundle.graph != null && bundle.cfResult != null) {
            DiscoveryEngine.generateGraphRecommendations(
                books = bundle.books,
                graph = bundle.graph,
                cfResult = bundle.cfResult,
                preferenceModel = bundle.preferenceModel,
                dismissals = bundle.dismissals,
                filter = filter,
                limit = 24,
            )
        } else {
            emptyList()
        }

        val filteredCache = DiversityReranker.filterCandidates(
            candidates = rescoredCache,
            filter = filter,
            libraryBooks = bundle.books,
            seriesGuard = bundle.seriesGuard,
        )

        val combined = if (filteredCache.size >= 8 && filter != DiscoveryFilter.ALL) {
            DiversityReranker.selectDiverse(filteredCache, limit = 24)
        } else {
            val existingIds = filteredCache.map { it.id }.toHashSet()
            val merged = filteredCache + graphPicks.filter { it.id !in existingIds }
            DiversityReranker.selectDiverse(merged, limit = 24)
        }

        DiscoverUiState(
            isGraphLoading = isGraphLoading,
            isRefreshingLive = refreshing,
            selectedFilter = filter,
            tasteProfile = bundle.tasteProfile,
            recommendations = combined,
            liveDiscoveryEnabled = liveEnabled,
        )
    }
        .flowOn(computeDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = DiscoverUiState(),
        )

    fun setFilter(filter: DiscoveryFilter) {
        _selectedFilter.value = filter
    }

    fun refreshLiveDiscovery(onResult: (LiveRefreshOutcome) -> Unit = {}) {
        if (_isRefreshingLive.value) return
        val settings = repository.snapshot.value.settings
        if (settings.searchSource == BookSourcePreference.NONE || !settings.liveDiscoveryEnabled) {
            onResult(LiveRefreshOutcome.OFFLINE_ONLY)
            return
        }
        viewModelScope.launch {
            _isRefreshingLive.value = true
            try {
                graphStore.ensureLoaded()
                val bundle = sharedBundle.value ?: sharedBundle.filterNotNull().first()
                val topTags = bundle.tasteProfile.topThemes.map { it.tag }
                val refreshResult = DiscoveryEngine.refreshLiveDiscoveryWithStatus(
                    books = bundle.books,
                    graph = bundle.graph,
                    cfResult = bundle.cfResult,
                    preferenceModel = bundle.preferenceModel,
                    topTags = topTags,
                    dismissals = bundle.dismissals,
                    source = discoverySource,
                    limit = 24,
                )
                if (refreshResult.remoteUpdated && refreshResult.recommendations.isNotEmpty()) {
                    repository.updateCachedDiscovery(refreshResult.recommendations)
                    onResult(LiveRefreshOutcome.UPDATED)
                } else {
                    onResult(LiveRefreshOutcome.FAILED)
                }
            } finally {
                _isRefreshingLive.value = false
            }
        }
    }

    fun saveRecommendationToTbr(rec: DiscoveryRecommendation, onSaved: (String) -> Unit = {}) {
        viewModelScope.launch {
            val newBook = Book(
                id = UUID.randomUUID().toString(),
                title = rec.title,
                author = rec.author,
                isbn = rec.isbn,
                workKey = rec.workKey,
                status = ReadingStatus.TO_READ,
                firstPublishYear = rec.firstPublishYear,
                tags = rec.tags,
                coverUrlOverride = rec.coverUrl,
                playBooksPreviewUrl = rec.playBooksPreviewUrl,
                language = rec.language,
                addedAtEpochMs = System.currentTimeMillis(),
            )
            repository.addBook(newBook)
            onSaved(rec.title)
        }
    }

    fun dismissRecommendation(rec: DiscoveryRecommendation) {
        viewModelScope.launch {
            repository.dismissRecommendation(rec)
        }
    }

    fun resolvePreviewUrl(rec: DiscoveryRecommendation, onResolved: (String?) -> Unit) {
        if (!previewResolver.isNetworkAllowed()) {
            onResolved(null)
            return
        }
        if (previewResolver.shouldUseCachedPreviewUrl(rec.playBooksPreviewUrl, rec.language)) {
            onResolved(previewResolver.localizePreviewUrl(rec.playBooksPreviewUrl, rec.language))
            return
        }
        if (!resolvingPreview.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val url = previewResolver.resolvePreviewUrl(
                    title = rec.title,
                    author = rec.author,
                    isbn = rec.isbn,
                    language = rec.language,
                    workKey = rec.workKey,
                )
                onResolved(url)
            } finally {
                resolvingPreview.set(false)
            }
        }
    }

    fun updatePlanConfig(transform: (ReadingPlanConfig) -> ReadingPlanConfig) {
        _planConfig.value = transform(_planConfig.value)
        regenerateReadingPlan(incrementSeed = false, debounceMs = 120L)
    }

    fun regenerateReadingPlan(incrementSeed: Boolean = true, debounceMs: Long = 0L) {
        if (incrementSeed) planSeedCounter++
        val seed = planSeedCounter
        val config = _planConfig.value
        readingPlanJob?.cancel()
        readingPlanJob = viewModelScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            graphStore.ensureLoaded()
            val bundle = sharedBundle.value?.takeIf {
                it.graph != null || graphStore.state.value is TasteGraphState.Unavailable
            } ?: sharedBundle.filterNotNull().first {
                it.graph != null || graphStore.state.value is TasteGraphState.Unavailable
            }
            val plan = withContext(computeDispatcher) {
                ReadingPlanBuilder.buildPlan(
                    config = config,
                    books = bundle.books,
                    graph = bundle.graph,
                    cfResult = bundle.cfResult,
                    preferenceModel = bundle.preferenceModel,
                    dismissals = bundle.dismissals,
                    seed = seed,
                )
            }
            _readingPlan.value = plan
        }
    }

    fun savePlanItemsToTbr(items: List<ReadingPlanItem>, onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val toAdd = items.filterNot { it.isFromTbr }.mapIndexed { idx, item ->
                Book(
                    id = UUID.randomUUID().toString(),
                    title = item.title,
                    author = item.author,
                    isbn = item.isbn,
                    status = ReadingStatus.TO_READ,
                    firstPublishYear = item.firstPublishYear,
                    tags = item.tags,
                    coverUrlOverride = item.coverUrl,
                    addedAtEpochMs = now - idx,
                )
            }
            val addedCount = repository.addBooks(toAdd)
            onDone(addedCount)
        }
    }
}
