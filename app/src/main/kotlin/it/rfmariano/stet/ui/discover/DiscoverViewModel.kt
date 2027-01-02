package it.rfmariano.stet.ui.discover

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import it.rfmariano.stet.data.BookRepository
import it.rfmariano.stet.data.InMemoryUiPreferences
import it.rfmariano.stet.data.TasteGraphState
import it.rfmariano.stet.data.TasteGraphStore
import it.rfmariano.stet.data.UiPreferencesPort
import it.rfmariano.stet.data.source.BookDiscoverySource
import it.rfmariano.stet.data.source.PlayBooksPreviewResolver
import it.rfmariano.stet.domain.discovery.CfScorer
import it.rfmariano.stet.domain.discovery.CfScoringResult
import it.rfmariano.stet.domain.discovery.DiscoveryEngine
import it.rfmariano.stet.domain.discovery.DiversityReranker
import it.rfmariano.stet.domain.discovery.EditionLocalizationRequest
import it.rfmariano.stet.domain.discovery.EditionLocalizer
import it.rfmariano.stet.domain.discovery.SeriesGuard
import it.rfmariano.stet.domain.graph.TasteGraph
import it.rfmariano.stet.domain.planner.ReadingPlanBuilder
import it.rfmariano.stet.domain.preference.SignedPreferenceModel
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.domain.text.LanguageDetector
import it.rfmariano.stet.domain.text.ReadingLanguagePolicy
import it.rfmariano.stet.domain.text.ResolvedLanguagePolicy
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.BookSourcePreference
import it.rfmariano.stet.model.ComparisonRecord
import it.rfmariano.stet.model.DiscoveryFilter
import it.rfmariano.stet.model.DiscoveryRecommendation
import it.rfmariano.stet.model.DismissedRecommendation
import it.rfmariano.stet.model.LanguageOption
import it.rfmariano.stet.model.LocalizedEdition
import it.rfmariano.stet.model.ReadingPlan
import it.rfmariano.stet.model.ReadingPlanConfig
import it.rfmariano.stet.model.ReadingPlanItem
import it.rfmariano.stet.model.ReadingStatus
import it.rfmariano.stet.model.TasteProfile
import java.util.Locale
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
import kotlinx.coroutines.flow.onEach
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
    val editionTargetLanguage: String = "en",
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

private data class DiscoveryControlState(
    val liveDiscoveryEnabled: Boolean,
    val searchSource: BookSourcePreference,
    val coverSource: BookSourcePreference,
    val uiLanguage: LanguageOption,
)

/**
 * Dedicated For You (Discover) & Reading Plan ViewModel.
 *
 * Features:
 * - Single shared CF + SignedPreferenceModel scoring pass per library/graph change on `Dispatchers.Default`.
 * - Unified [ReadingLanguagePolicy] reconciling explicit UI language, system locale, and shelf language.
 * - Category-aware live refresh + lazy per-tab and Reading Plan batch localization with negative miss caching.
 * - Debounced 404 cover recovery strictly gated on `coverSource != NONE`.
 */
class DiscoverViewModel(
    private val repository: BookRepository,
    private val graphStore: TasteGraphStore,
    private val discoverySource: BookDiscoverySource,
    private val previewResolver: PlayBooksPreviewResolver,
    private val uiPreferencesPort: UiPreferencesPort = InMemoryUiPreferences(),
    private val systemLocaleProvider: () -> String = { Locale.getDefault().language },
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val matchCache = ConcurrentHashMap<String, Int>()
    private val _selectedFilter = MutableStateFlow(DiscoveryFilter.ALL)
    private val _isRefreshingLive = MutableStateFlow(false)
    private val _localizedOverlay = MutableStateFlow<Map<String, LocalizedEdition>>(emptyMap())
    private val attemptedEnrichKeys = ConcurrentHashMap<String, Boolean>()
    private val attemptedCoverRecovery = ConcurrentHashMap<String, Boolean>()
    private val resolvingPreview = AtomicBoolean(false)
    private var readingPlanJob: Job? = null
    private var lazyEnrichJob: Job? = null

    private val _planConfig = MutableStateFlow(ReadingPlanConfig())
    val planConfig: StateFlow<ReadingPlanConfig> = _planConfig.asStateFlow()

    private val _readingPlan = MutableStateFlow<ReadingPlan?>(null)
    val readingPlan: StateFlow<ReadingPlan?> = _readingPlan.asStateFlow()

    private var planSeedCounter = 42L

    private val controlState = combine(
        repository.snapshot
            .map { Triple(it.settings.liveDiscoveryEnabled, it.settings.searchSource, it.settings.coverSource) }
            .distinctUntilChanged(),
        uiPreferencesPort.state.map { it.language }.distinctUntilChanged(),
    ) { (liveEnabled, searchSource, coverSource), uiLang ->
        DiscoveryControlState(
            liveDiscoveryEnabled = liveEnabled,
            searchSource = searchSource,
            coverSource = coverSource,
            uiLanguage = uiLang,
        )
    }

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
        combine(_isRefreshingLive, _localizedOverlay) { r, o -> r to o },
        controlState,
    ) { bundle, graphState, filter, (refreshing, overlay), controls ->
        val isGraphLoading = graphState is TasteGraphState.Loading
        if (bundle == null) {
            return@combine DiscoverUiState(
                isGraphLoading = isGraphLoading,
                isRefreshingLive = refreshing,
                selectedFilter = filter,
                liveDiscoveryEnabled = controls.liveDiscoveryEnabled,
            )
        }

        val policy = resolveLanguagePolicy(bundle.books, controls.uiLanguage)
        val targetLang = policy.editionTargetLanguage

        // Scope cached live/localized cards strictly to the active editionTargetLanguage
        // so switching UI language IT -> ES/EN immediately avoids stale old-language cards.
        val rescoredCache = DiscoveryEngine.rescoreCachedDiscovery(
            cached = bundle.cachedDiscovery,
            books = bundle.books,
            graph = bundle.graph,
            cfResult = bundle.cfResult,
            preferenceModel = bundle.preferenceModel,
            dismissals = bundle.dismissals,
            preferredLanguages = listOf(targetLang),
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
                targetLanguage = targetLang,
                coverSource = controls.coverSource,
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

        // Avoid double-MMR: `graphPicks` is already Steck-KL-calibrated & monotonically ordered!
        val isMixedFilter = filter == DiscoveryFilter.ALL ||
            filter == DiscoveryFilter.NEW_AUTHORS ||
            filter == DiscoveryFilter.AWARD_WINNERS
        val maxPerAuthor = when (filter) {
            DiscoveryFilter.NEW_AUTHORS,
            DiscoveryFilter.AWARD_WINNERS,
            DiscoveryFilter.CLASSICS,
            -> 1
            else -> 2
        }
        val targetNfShare = if (isMixedFilter) 1.0 - bundle.tasteProfile.fictionShare else null

        val combined = when {
            filteredCache.isEmpty() -> graphPicks
            filteredCache.size >= 8 && filter != DiscoveryFilter.ALL -> {
                DiversityReranker.selectDiverse(
                    candidates = filteredCache,
                    limit = 24,
                    maxPerAuthor = maxPerAuthor,
                    targetNonFictionShare = targetNfShare,
                    enforceMonotonicPresentation = true,
                )
            }
            else -> {
                val existingIds = filteredCache.map { it.id }.toHashSet()
                val merged = filteredCache + graphPicks.filter { it.id !in existingIds }
                DiversityReranker.selectDiverse(
                    candidates = merged,
                    limit = 24,
                    maxPerAuthor = maxPerAuthor,
                    targetNonFictionShare = targetNfShare,
                    enforceMonotonicPresentation = true,
                )
            }
        }

        val enriched = applyOverlay(combined, overlay, targetLang, controls.coverSource)

        DiscoverUiState(
            isGraphLoading = isGraphLoading,
            isRefreshingLive = refreshing,
            selectedFilter = filter,
            tasteProfile = bundle.tasteProfile,
            recommendations = enriched,
            liveDiscoveryEnabled = controls.liveDiscoveryEnabled,
            editionTargetLanguage = targetLang,
        )
    }
        .flowOn(computeDispatcher)
        .onEach { state ->
            if (!state.isGraphLoading && state.recommendations.isNotEmpty()) {
                scheduleLazyTabEnrichment(state.recommendations, state.editionTargetLanguage)
            }
        }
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
                val policy = resolveLanguagePolicy(bundle.books, uiPreferencesPort.state.value.language)
                val targetLang = policy.editionTargetLanguage
                val topTags = bundle.tasteProfile.topThemes.map { it.tag }

                // Allow manual refresh to retry previous misses for the active target language
                val suffix = "|$targetLang"
                attemptedEnrichKeys.keys.removeIf { it.endsWith(suffix) }

                val refreshResult = DiscoveryEngine.refreshLiveDiscoveryWithStatus(
                    books = bundle.books,
                    graph = bundle.graph,
                    cfResult = bundle.cfResult,
                    preferenceModel = bundle.preferenceModel,
                    topTags = topTags,
                    dismissals = bundle.dismissals,
                    source = discoverySource,
                    limit = 24,
                    targetLanguage = targetLang,
                    coverSource = settings.coverSource,
                )
                if (refreshResult.remoteUpdated && refreshResult.recommendations.isNotEmpty()) {
                    recordOverlayFromRecommendations(refreshResult.recommendations, targetLang)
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

    /**
     * Single-attempt debounced 404 cover recovery invoked by [BookCoverArt] on image load error.
     * Strictly honors `coverSource == NONE` (0 outbound requests).
     */
    fun recoverMissingCover(rec: DiscoveryRecommendation) {
        val settings = repository.snapshot.value.settings
        if (settings.coverSource == BookSourcePreference.NONE) return
        val targetLang = uiState.value.editionTargetLanguage
        val key = overlayKey(rec.workKey, rec.title, rec.author, targetLang)
        if (attemptedCoverRecovery.putIfAbsent(key, true) != null) return

        viewModelScope.launch {
            val fallbackUrl = discoverySource.findCoverUrl(rec.title, rec.author, rec.isbn)
            if (!fallbackUrl.isNullOrBlank() &&
                !EditionLocalizer.isForeignCoverUrl(
                    coverUrl = fallbackUrl,
                    targetLanguage = targetLang,
                    allowEnglishFallback = (targetLang == "en"),
                )
            ) {
                val existing = _localizedOverlay.value[key]
                val updated = existing?.copy(coverUrl = fallbackUrl) ?: LocalizedEdition(
                    title = rec.title,
                    author = rec.author,
                    isbn = rec.isbn,
                    workKey = rec.workKey,
                    coverUrl = fallbackUrl,
                    language = rec.language.ifBlank { targetLang },
                    sourceLabel = "",
                )
                _localizedOverlay.value = _localizedOverlay.value + (key to updated)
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
                    series = rec.series,
                    expectedSeriesPosition = rec.seriesPosition,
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
            val settings = repository.snapshot.value.settings
            val policy = resolveLanguagePolicy(bundle.books, uiPreferencesPort.state.value.language)
            val targetLang = policy.editionTargetLanguage
            val langOverlay = extractOverlayForLanguage(_localizedOverlay.value, targetLang)

            val plan = withContext(computeDispatcher) {
                ReadingPlanBuilder.buildPlan(
                    config = config,
                    books = bundle.books,
                    graph = bundle.graph,
                    cfResult = bundle.cfResult,
                    preferenceModel = bundle.preferenceModel,
                    dismissals = bundle.dismissals,
                    seed = seed,
                    targetLanguage = targetLang,
                    coverSource = settings.coverSource,
                    localizedOverlay = langOverlay,
                )
            }
            _readingPlan.value = plan

            // Lazy Reading Plan enrichment when online & live discovery is enabled
            if (settings.liveDiscoveryEnabled && settings.searchSource != BookSourcePreference.NONE) {
                enrichReadingPlanInPlace(plan, targetLang, settings.coverSource)
            }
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
                    workKey = item.workKey,
                    status = ReadingStatus.TO_READ,
                    firstPublishYear = item.firstPublishYear,
                    tags = item.tags,
                    coverUrlOverride = item.coverUrl,
                    language = item.language,
                    addedAtEpochMs = now - idx,
                )
            }
            val addedCount = repository.addBooks(toAdd)
            onDone(addedCount)
        }
    }

    internal fun resolveLanguagePolicy(
        books: List<Book>,
        languageOption: LanguageOption,
    ): ResolvedLanguagePolicy = ReadingLanguagePolicy.resolve(
        books = books,
        explicitAppLanguage = languageOption.languageTag,
        systemLocaleLanguage = systemLocaleProvider(),
    )

    private fun scheduleLazyTabEnrichment(
        recommendations: List<DiscoveryRecommendation>,
        targetLanguage: String,
    ) {
        val settings = repository.snapshot.value.settings
        if (!settings.liveDiscoveryEnabled || settings.searchSource == BookSourcePreference.NONE) return
        val normLang = LanguageDetector.normalizeIsoLanguage(targetLanguage)
        if (normLang.isEmpty()) return

        val graph = sharedBundle.value?.graph
        val pendingRequests = ArrayList<EditionLocalizationRequest>(15)
        for (rec in recommendations) {
            if (pendingRequests.size >= 15) break
            val eligibleSource = rec.sourceLabel.contains("Taste Graph", ignoreCase = true) ||
                rec.sourceLabel.contains("Open Library", ignoreCase = true)
            if (!eligibleSource) continue
            val alreadyTarget = rec.language.equals(normLang, ignoreCase = true)
            val needsCover = settings.coverSource != BookSourcePreference.NONE &&
                (rec.coverUrl.isBlank() || EditionLocalizer.isForeignCoverUrl(rec.coverUrl, normLang, allowEnglishFallback = (normLang == "en")))
            val needsEnrich = if (normLang == "en") needsCover else (!alreadyTarget || !rec.isLiveSource || needsCover)
            if (!needsEnrich) continue

            val canonicalTitle = if (graph != null && rec.cfNodeIndex in 0 until graph.size) {
                graph.nodeAt(rec.cfNodeIndex).title
            } else {
                rec.title
            }
            val hint = if (graph != null && rec.cfNodeIndex in 0 until graph.size) {
                graph.localizedTitleOf(rec.cfNodeIndex, normLang).orEmpty()
            } else {
                ""
            }
            val reqRec = if (canonicalTitle != rec.title) rec.copy(title = canonicalTitle) else rec
            val req = EditionLocalizer.buildRequest(reqRec, normLang, localizedTitleHint = hint)
            val cacheKey = "${req.requestKey()}|$normLang"
            if (cacheKey in _localizedOverlay.value) continue
            if (attemptedEnrichKeys.putIfAbsent(cacheKey, true) != null) continue
            pendingRequests.add(req)
        }
        if (pendingRequests.isEmpty()) return

        lazyEnrichJob?.cancel()
        lazyEnrichJob = viewModelScope.launch {
            val hits = discoverySource.localizeEditionsBatch(pendingRequests, normLang)
            if (hits.isNotEmpty()) {
                val updates = HashMap<String, LocalizedEdition>(hits.size * 2)
                for ((reqKey, edition) in hits) {
                    updates["$reqKey|$normLang"] = edition
                }
                _localizedOverlay.value = _localizedOverlay.value + updates
            }
        }
    }

    private suspend fun enrichReadingPlanInPlace(
        plan: ReadingPlan,
        targetLanguage: String,
        coverSource: BookSourcePreference,
    ) {
        val normLang = LanguageDetector.normalizeIsoLanguage(targetLanguage)
        if (normLang.isEmpty() || plan.items.isEmpty()) return

        val pending = ArrayList<EditionLocalizationRequest>(plan.items.size)
        for (item in plan.items) {
            if (item.isFromTbr) continue
            val alreadyTarget = item.language.equals(normLang, ignoreCase = true)
            val needsCover = coverSource != BookSourcePreference.NONE &&
                (item.coverUrl.isBlank() || EditionLocalizer.isForeignCoverUrl(item.coverUrl, normLang, allowEnglishFallback = (normLang == "en")))
            if (normLang == "en" && !needsCover) continue
            if (normLang != "en" && alreadyTarget && !needsCover) continue

            val req = EditionLocalizationRequest(
                title = item.title,
                author = item.author,
                workKey = item.workKey,
                targetLanguage = normLang,
                series = item.series,
                expectedSeriesPosition = item.seriesPosition,
                sourceTags = item.tags,
            )
            val cacheKey = "${req.requestKey()}|$normLang"
            if (cacheKey in _localizedOverlay.value) continue
            if (attemptedEnrichKeys.putIfAbsent(cacheKey, true) != null) continue
            pending.add(req)
        }
        if (pending.isEmpty()) return

        val hits = discoverySource.localizeEditionsBatch(pending, normLang)
        if (hits.isEmpty()) return

        val overlayUpdates = HashMap<String, LocalizedEdition>(hits.size * 2)
        for ((reqKey, ed) in hits) {
            overlayUpdates["$reqKey|$normLang"] = ed
        }
        _localizedOverlay.value = _localizedOverlay.value + overlayUpdates

        val updatedItems = plan.items.map { item ->
            if (item.isFromTbr) {
                item
            } else {
                val reqKey = BookTextMatcher.normalizeWorkKey(item.workKey)
                    .ifBlank { "${BookTextMatcher.normalizeDistinctTitleKey(item.title)}|${BookTextMatcher.authorSurname(item.author)}" }
                val ed = hits[reqKey]
                if (ed != null) {
                    val safeOldCover = if (item.coverUrl.isNotBlank() &&
                        item.language.equals(normLang, ignoreCase = true) &&
                        EditionLocalizer.isSafeCoverForLanguage(item.coverUrl, item.isbn, normLang, allowEnglishFallback = (normLang == "en"))
                    ) {
                        item.coverUrl
                    } else {
                        ""
                    }
                    item.copy(
                        title = ed.title.ifBlank { item.title },
                        author = ed.author.ifBlank { item.author },
                        isbn = ed.isbn.ifBlank { item.isbn },
                        coverUrl = if (coverSource == BookSourcePreference.NONE) "" else ed.coverUrl.ifBlank { safeOldCover },
                        language = ed.language.ifBlank { normLang },
                    )
                } else {
                    item
                }
            }
        }
        _readingPlan.value = plan.copy(items = updatedItems)
    }

    private fun applyOverlay(
        recs: List<DiscoveryRecommendation>,
        overlay: Map<String, LocalizedEdition>,
        targetLanguage: String,
        coverSource: BookSourcePreference,
    ): List<DiscoveryRecommendation> {
        if (overlay.isEmpty() && coverSource != BookSourcePreference.NONE) return recs
        return recs.map { rec ->
            val key = overlayKey(rec.workKey, rec.title, rec.author, targetLanguage)
            val ed = overlay[key]
            val applied = if (ed != null) {
                EditionLocalizer.applyLocalizedEdition(rec, ed, targetLanguage)
            } else {
                rec
            }
            if (coverSource == BookSourcePreference.NONE && applied.coverUrl.isNotEmpty()) {
                applied.copy(coverUrl = "")
            } else {
                applied
            }
        }
    }

    private fun recordOverlayFromRecommendations(
        recs: List<DiscoveryRecommendation>,
        targetLanguage: String,
    ) {
        val updates = HashMap<String, LocalizedEdition>()
        for (rec in recs) {
            if (!rec.isLiveSource) continue
            val recLang = LanguageDetector.normalizeIsoLanguage(rec.language)
            if (recLang == targetLanguage) {
                val key = overlayKey(rec.workKey, rec.title, rec.author, targetLanguage)
                updates[key] = LocalizedEdition(
                    title = rec.title,
                    author = rec.author,
                    isbn = rec.isbn,
                    workKey = rec.workKey,
                    coverUrl = rec.coverUrl,
                    language = recLang,
                    sourceLabel = rec.sourceLabel.substringAfter("·").trim().ifBlank { rec.sourceLabel },
                )
            }
        }
        if (updates.isNotEmpty()) {
            _localizedOverlay.value = _localizedOverlay.value + updates
        }
    }

    private fun extractOverlayForLanguage(
        overlay: Map<String, LocalizedEdition>,
        targetLanguage: String,
    ): Map<String, LocalizedEdition> {
        if (overlay.isEmpty()) return emptyMap()
        val suffix = "|$targetLanguage"
        val out = HashMap<String, LocalizedEdition>()
        for ((k, v) in overlay) {
            if (k.endsWith(suffix)) {
                out[k.removeSuffix(suffix)] = v
            }
        }
        return out
    }

    private fun overlayKey(
        workKey: String,
        title: String,
        author: String,
        targetLanguage: String,
    ): String {
        val normWk = BookTextMatcher.normalizeWorkKey(workKey)
        val base = normWk.ifBlank {
            "${BookTextMatcher.normalizeDistinctTitleKey(title)}|${BookTextMatcher.authorSurname(author)}"
        }
        return "$base|$targetLanguage"
    }
}
