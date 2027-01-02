package it.rfmariano.stet.ui

import it.rfmariano.stet.data.BookRepository
import it.rfmariano.stet.data.InMemoryLibraryStorage
import it.rfmariano.stet.data.InMemoryUiPreferences
import it.rfmariano.stet.data.TasteGraphState
import it.rfmariano.stet.data.TasteGraphStore
import it.rfmariano.stet.data.UiPreferences
import it.rfmariano.stet.data.source.BookDiscoverySource
import it.rfmariano.stet.data.source.BookSearchOutcome
import it.rfmariano.stet.data.source.HttpJsonClient
import it.rfmariano.stet.data.source.PlayBooksPreviewResolver
import it.rfmariano.stet.domain.discovery.EditionLocalizationRequest
import it.rfmariano.stet.domain.graph.TasteBookNode
import it.rfmariano.stet.domain.graph.TasteGraph
import it.rfmariano.stet.model.AppSettings
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.BookSearchResult
import it.rfmariano.stet.model.BookSourcePreference
import it.rfmariano.stet.model.DiscoveryFilter
import it.rfmariano.stet.model.DiscoveryRecommendation
import it.rfmariano.stet.model.LanguageOption
import it.rfmariano.stet.model.LibrarySnapshot
import it.rfmariano.stet.model.LocalizedEdition
import it.rfmariano.stet.model.ReadingStatus
import it.rfmariano.stet.ui.discover.DiscoverViewModel
import it.rfmariano.stet.ui.discover.LiveRefreshOutcome
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DiscoverViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun testGraph(): TasteGraph {
        val nodes = listOf(
            TasteBookNode(0, "Dune", "Frank Herbert", "9780441172719", "OL1W", 1965, 4.3, 5000, "US", "Dune", 1.0, TasteBookNode.FLAG_AWARD_WINNER),
            TasteBookNode(1, "Dune Messiah", "Frank Herbert", "9780593098233", "OL2W", 1969, 4.1, 2500, "US", "Dune", 2.0, 0),
            TasteBookNode(2, "Hyperion", "Dan Simmons", "9780553283686", "OL3W", 1989, 4.25, 3000, "US", "Hyperion", 1.0, TasteBookNode.FLAG_AWARD_WINNER),
            TasteBookNode(3, "Sapiens", "Yuval Noah Harari", "9783499613401", "OL4W", 2011, 4.2, 6000, "Israel", "", 0.0, TasteBookNode.FLAG_NON_FICTION),
            TasteBookNode(4, "The Left Hand of Darkness", "Ursula K. Le Guin", "9780441478125", "OL5W", 1969, 4.2, 4000, "US", "", 0.0, TasteBookNode.FLAG_AWARD_WINNER),
        )
        val tags = listOf(
            listOf("science-fiction", "classics"),
            listOf("science-fiction"),
            listOf("science-fiction", "space-opera"),
            listOf("history", "popular-science"),
            listOf("science-fiction", "classics"),
        )
        val edges = listOf(
            listOf(1 to 0.95, 2 to 0.88, 3 to 0.72, 4 to 0.85),
            listOf(0 to 0.95, 2 to 0.75),
            listOf(0 to 0.88, 4 to 0.80),
            listOf(0 to 0.72),
            listOf(0 to 0.85, 2 to 0.80),
        )
        return TasteGraph.fromSynthetic(nodes, tags, edges)
    }

    private fun readyGraphStore(graph: TasteGraph): TasteGraphStore =
        TasteGraphStore.fromPreloaded(graph, testDispatcher)

    private val offlinePreviewResolver = PlayBooksPreviewResolver(
        http = HttpJsonClient(
            OkHttpClient.Builder().addInterceptor { throw AssertionError("Unexpected HTTP") }.build(),
        ),
        allowNetworkProvider = { false },
    )

    @Test
    fun languageSwitch_immediatelyScopesCacheAndLazyEnrichmentLocalizesTabsAndReadingPlan() = runTest(testDispatcher) {
        val batchCalls = AtomicInteger(0)
        val localizedSource = object : BookDiscoverySource {
            override suspend fun searchBooksWithStatus(query: String, limit: Int, language: String) =
                BookSearchOutcome.Success(emptyList())
            override suspend fun searchBySubject(subject: String, limit: Int, language: String) = emptyList<BookSearchResult>()
            override suspend fun findCoverUrl(title: String, author: String, isbn: String) = null
            override suspend fun localizeEditionsBatch(
                requests: List<EditionLocalizationRequest>,
                targetLanguage: String,
            ): Map<String, LocalizedEdition> {
                batchCalls.incrementAndGet()
                return requests.associate { req ->
                    req.requestKey() to LocalizedEdition(
                        title = "${req.title} [${targetLanguage.uppercase()}]",
                        author = req.author,
                        workKey = req.workKey,
                        coverUrl = "https://covers.openlibrary.org/b/id/999-L.jpg?default=false",
                        language = targetLanguage,
                        sourceLabel = "Open Library",
                    )
                }
            }
        }

        val shelf = listOf(
            Book("b1", "Dune", "Frank Herbert", "9780441172719", "OL1W", status = ReadingStatus.READ, rating = 1720.0, comparisonCount = 5),
        )
        val staleItalianCache = listOf(
            DiscoveryRecommendation(
                id = "cf-OL3W",
                title = "Hyperion [STALE IT]",
                author = "Dan Simmons",
                workKey = "OL3W",
                tags = listOf("science-fiction"),
                sourceLabel = "Taste Graph · Open Library",
                isLiveSource = true,
                cfNodeIndex = 2,
                language = "it",
            ),
        )
        val repo = BookRepository(
            InMemoryLibraryStorage(
                LibrarySnapshot(
                    books = shelf,
                    cachedDiscovery = staleItalianCache,
                    settings = AppSettings(
                        searchSource = BookSourcePreference.OPEN_LIBRARY,
                        coverSource = BookSourcePreference.OPEN_LIBRARY,
                        liveDiscoveryEnabled = true,
                    ),
                ),
            ),
            testDispatcher,
            backgroundScope,
        )
        val uiPrefs = InMemoryUiPreferences(UiPreferences(language = LanguageOption.SPANISH))
        val vm = DiscoverViewModel(
            repository = repo,
            graphStore = readyGraphStore(testGraph()),
            discoverySource = localizedSource,
            previewResolver = offlinePreviewResolver,
            uiPreferencesPort = uiPrefs,
            systemLocaleProvider = { "en" },
            computeDispatcher = testDispatcher,
        )

        val stateEs = vm.uiState.first { !it.isGraphLoading && it.recommendations.any { r -> r.title.endsWith("[ES]") } }
        assertEquals("es", stateEs.editionTargetLanguage)
        assertTrue(
            "Stale IT cached card must be filtered out after switching to ES!",
            stateEs.recommendations.none { it.title.contains("[STALE IT]") },
        )
        assertTrue(stateEs.recommendations.any { it.title == "Hyperion [ES]" })

        // Category-aware refresh covers NON_FICTION too (Sapiens -> Sapiens [ES])
        var outcome: LiveRefreshOutcome? = null
        vm.refreshLiveDiscovery { outcome = it }
        assertEquals(LiveRefreshOutcome.UPDATED, outcome)
        assertTrue(repo.snapshot.value.cachedDiscovery.any { it.workKey == "OL4W" && it.title == "Sapiens [ES]" })

        // Reading Plan enriches non-TBR items into ES
        vm.regenerateReadingPlan(incrementSeed = false)
        val plan = vm.readingPlan.first { it != null && it.items.any { item -> item.title.endsWith("[ES]") } }
        assertTrue(plan!!.items.any { it.title.endsWith("[ES]") })
        assertTrue(batchCalls.get() >= 1)
    }

    @Test
    fun offlineMode_makesZeroNetworkRequestsAndStripsCoversWhenCoverSourceIsNone() = runTest(testDispatcher) {
        val networkCalls = AtomicInteger(0)
        val failingSource = object : BookDiscoverySource {
            override suspend fun searchBooksWithStatus(query: String, limit: Int, language: String): BookSearchOutcome {
                networkCalls.incrementAndGet()
                throw AssertionError("Network must not be called in offline mode")
            }
            override suspend fun searchBySubject(subject: String, limit: Int, language: String): List<BookSearchResult> {
                networkCalls.incrementAndGet()
                throw AssertionError("Network must not be called in offline mode")
            }
            override suspend fun findCoverUrl(title: String, author: String, isbn: String): String? {
                networkCalls.incrementAndGet()
                throw AssertionError("Network must not be called in offline mode")
            }
            override suspend fun localizeEditionsBatch(
                requests: List<EditionLocalizationRequest>,
                targetLanguage: String,
            ): Map<String, LocalizedEdition> {
                networkCalls.incrementAndGet()
                throw AssertionError("Network must not be called in offline mode")
            }
        }

        val shelf = listOf(
            Book("b1", "Dune", "Frank Herbert", "9780441172719", "OL1W", status = ReadingStatus.READ, rating = 1720.0),
        )
        val repo = BookRepository(
            InMemoryLibraryStorage(
                LibrarySnapshot(
                    books = shelf,
                    settings = AppSettings(
                        searchSource = BookSourcePreference.NONE,
                        coverSource = BookSourcePreference.NONE,
                        liveDiscoveryEnabled = true,
                    ),
                ),
            ),
            testDispatcher,
            backgroundScope,
        )
        val vm = DiscoverViewModel(
            repository = repo,
            graphStore = readyGraphStore(testGraph()),
            discoverySource = failingSource,
            previewResolver = offlinePreviewResolver,
            uiPreferencesPort = InMemoryUiPreferences(UiPreferences(language = LanguageOption.ITALIAN)),
            systemLocaleProvider = { "it" },
            computeDispatcher = testDispatcher,
        )

        val state = vm.uiState.first { !it.isGraphLoading && it.recommendations.isNotEmpty() }
        assertTrue("All covers must be blank when coverSource == NONE", state.recommendations.all { it.coverUrl.isEmpty() })

        vm.setFilter(DiscoveryFilter.NON_FICTION)
        val nfState = vm.uiState.first { it.selectedFilter == DiscoveryFilter.NON_FICTION }
        assertTrue(nfState.recommendations.all { it.coverUrl.isEmpty() })

        var refreshOutcome: LiveRefreshOutcome? = null
        vm.refreshLiveDiscovery { refreshOutcome = it }
        assertEquals(LiveRefreshOutcome.OFFLINE_ONLY, refreshOutcome)

        vm.recoverMissingCover(state.recommendations.first())
        vm.regenerateReadingPlan(incrementSeed = false)
        assertEquals(0, networkCalls.get())
    }
}
