package it.rfmariano.stet.ui

import it.rfmariano.stet.data.BookRepository
import it.rfmariano.stet.data.InMemoryLibraryStorage
import it.rfmariano.stet.data.InMemoryUiPreferences
import it.rfmariano.stet.data.LibraryBackupCodec
import it.rfmariano.stet.data.source.BookDiscoverySource
import it.rfmariano.stet.data.source.BookSearchOutcome
import it.rfmariano.stet.data.source.GoogleBooksClient
import it.rfmariano.stet.data.source.HttpJsonClient
import it.rfmariano.stet.data.source.PlayBooksPreviewResolver
import it.rfmariano.stet.model.AppSettings
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.BookSearchResult
import it.rfmariano.stet.model.BookSourcePreference
import it.rfmariano.stet.model.ComparisonOutcome
import it.rfmariano.stet.model.DefaultStartTab
import it.rfmariano.stet.model.LanguageOption
import it.rfmariano.stet.model.LibrarySnapshot
import it.rfmariano.stet.model.ReadingStatus
import it.rfmariano.stet.model.ShelfSort
import it.rfmariano.stet.model.ThemeMode
import it.rfmariano.stet.ui.detail.BookDetailViewModel
import it.rfmariano.stet.ui.duel.DuelMode
import it.rfmariano.stet.ui.duel.DuelViewModel
import it.rfmariano.stet.ui.settings.BackupEvent
import it.rfmariano.stet.ui.settings.SettingsViewModel
import it.rfmariano.stet.ui.shelf.OnlineSearchStatus
import it.rfmariano.stet.ui.shelf.ShelfViewModel
import okhttp3.OkHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelsTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val noopSource = object : BookDiscoverySource {
        override suspend fun searchBooksWithStatus(query: String, limit: Int, language: String) =
            BookSearchOutcome.Success(emptyList())
        override suspend fun searchBySubject(subject: String, limit: Int, language: String) = emptyList<BookSearchResult>()
        override suspend fun findCoverUrl(title: String, author: String, isbn: String) = null
    }

    @Test
    fun shelfViewModel_caseInsensitiveMoodSearchAndNormalizedDateSort() = runTest(testDispatcher) {
        val books = listOf(
            Book("1", "Dune", "Frank Herbert", status = ReadingStatus.READ, lastDateRead = "2025/11/01", moods = listOf("Adventurous")),
            Book("2", "Piranesi", "Susanna Clarke", status = ReadingStatus.READ, lastDateRead = "2025-12-05", moods = listOf("Mysterious")),
            Book("3", "Hyperion", "Dan Simmons", status = ReadingStatus.READ, lastDateRead = "2026/01/10", moods = listOf("Tense")),
        )
        val repo = BookRepository(InMemoryLibraryStorage(LibrarySnapshot(books = books)), testDispatcher, backgroundScope)
        val vm = ShelfViewModel(repo, noopSource, testDispatcher)

        // Case-insensitive mood search
        vm.setSearchQuery("MYSTERIOUS")
        val moodState = vm.uiState.first { it.isLoaded && it.searchQuery == "MYSTERIOUS" }
        assertEquals(listOf("Piranesi"), moodState.filteredItems.map { it.book.title })

        // Mixed YYYY/MM/DD vs YYYY-MM-DD sort
        vm.setSearchQuery("")
        vm.setSort(ShelfSort.RECENTLY_READ)
        val sortedState = vm.uiState.first { it.isLoaded && it.searchQuery.isEmpty() && it.sort == ShelfSort.RECENTLY_READ }
        assertEquals(listOf("Hyperion", "Piranesi", "Dune"), sortedState.filteredItems.map { it.book.title })
    }

    @Test
    fun shelfViewModel_podiumDoesNotDuplicateTop3InRankedList() = runTest(testDispatcher) {
        val books = listOf(
            Book("1", "Dune", "Frank Herbert", status = ReadingStatus.READ, rating = 1750.0),
            Book("2", "Left Hand", "Ursula K. Le Guin", status = ReadingStatus.READ, rating = 1700.0),
            Book("3", "Piranesi", "Susanna Clarke", status = ReadingStatus.READ, rating = 1650.0),
            Book("4", "Hyperion", "Dan Simmons", status = ReadingStatus.READ, rating = 1600.0),
            Book("5", "Solaris", "Stanislaw Lem", status = ReadingStatus.READ, rating = 1550.0),
            Book("6", "Neuromancer", "William Gibson", status = ReadingStatus.TO_READ),
        )
        val repo = BookRepository(InMemoryLibraryStorage(LibrarySnapshot(books = books)), testDispatcher, backgroundScope)
        val vm = ShelfViewModel(repo, noopSource, testDispatcher)

        val rankedAll = vm.uiState.first { it.isLoaded && it.sort == ShelfSort.RANK }
        assertEquals(listOf("Dune", "Left Hand", "Piranesi"), rankedAll.podiumBooks.map { it.book.title })
        assertEquals(listOf("Hyperion", "Solaris", "Neuromancer"), rankedAll.filteredItems.map { it.book.title })

        vm.setStatusFilter(ReadingStatus.READ)
        val rankedRead = vm.uiState.first { it.selectedStatus == ReadingStatus.READ }
        assertEquals(listOf("Dune", "Left Hand", "Piranesi"), rankedRead.podiumBooks.map { it.book.title })
        assertEquals(listOf("Hyperion", "Solaris"), rankedRead.filteredItems.map { it.book.title })

        vm.setStatusFilter(null)
        vm.setSort(ShelfSort.TITLE)
        val byTitle = vm.uiState.first { it.selectedStatus == null && it.sort == ShelfSort.TITLE }
        assertEquals(emptyList<String>(), byTitle.podiumBooks.map { it.book.title })
        assertEquals(6, byTitle.filteredItems.size)

        vm.setSort(ShelfSort.RANK)
        vm.setSearchQuery("Dune")
        val searched = vm.uiState.first { it.sort == ShelfSort.RANK && it.searchQuery == "Dune" }
        assertEquals(emptyList<String>(), searched.podiumBooks.map { it.book.title })
        assertEquals(listOf("Dune"), searched.filteredItems.map { it.book.title })
    }

    @Test
    fun duelViewModel_quickPlaceUndoRestoresQuickPlaceState() = runTest(testDispatcher) {
        val books = listOf(
            Book("1", "Dune", "Frank Herbert", status = ReadingStatus.READ, rating = 1700.0),
            Book("2", "Piranesi", "Susanna Clarke", status = ReadingStatus.READ, rating = 1600.0),
            Book("3", "New Book", "Author", status = ReadingStatus.READ, rating = 1500.0),
        )
        val repo = BookRepository(InMemoryLibraryStorage(LibrarySnapshot(books = books)), testDispatcher, backgroundScope)
        val vm = DuelViewModel(repo, testDispatcher)

        vm.startQuickPlaceForBook("3")
        val initialQp = vm.uiState.first { it.mode == DuelMode.QUICK_PLACE && it.quickPlaceState != null }
        assertNotNull(initialQp.bookA)
        assertNotNull(initialQp.bookB)
        assertEquals(1, initialQp.quickPlaceState!!.step)

        vm.submitChoice(ComparisonOutcome.BOOK_A)
        assertEquals(1, repo.snapshot.value.comparisons.size)
        vm.undoLastDuel()

        val restored = vm.uiState.first { it.mode == DuelMode.QUICK_PLACE && it.quickPlaceState?.step == 1 }
        assertEquals("3", restored.quickPlaceState?.targetBookId)
        assertEquals(0, repo.snapshot.value.comparisons.size)
    }

    @Test
    fun shelfViewModel_onlineSearchStatusReportsOfflineFailedAndEmpty() = runTest(testDispatcher) {
        var nextOutcome: BookSearchOutcome = BookSearchOutcome.OfflineDisabled
        val controllableSource = object : BookDiscoverySource {
            override suspend fun searchBooksWithStatus(query: String, limit: Int, language: String) = nextOutcome
            override suspend fun searchBySubject(subject: String, limit: Int, language: String) = emptyList<BookSearchResult>()
            override suspend fun findCoverUrl(title: String, author: String, isbn: String) = null
        }
        val repo = BookRepository(InMemoryLibraryStorage(LibrarySnapshot()), testDispatcher, backgroundScope)
        val vm = ShelfViewModel(repo, controllableSource, testDispatcher)

        vm.searchOnlineBooks("Dune")
        assertEquals(OnlineSearchStatus.OFFLINE_ONLY, vm.onlineSearchStatus.value)

        nextOutcome = BookSearchOutcome.Failed
        vm.searchOnlineBooks("Dune")
        assertEquals(OnlineSearchStatus.FAILED, vm.onlineSearchStatus.value)

        nextOutcome = BookSearchOutcome.Success(emptyList())
        vm.searchOnlineBooks("Dune")
        assertEquals(OnlineSearchStatus.NO_RESULTS, vm.onlineSearchStatus.value)

        nextOutcome = BookSearchOutcome.Success(listOf(BookSearchResult("Dune", "Frank Herbert")))
        vm.searchOnlineBooks("Dune")
        assertEquals(OnlineSearchStatus.RESULTS, vm.onlineSearchStatus.value)
        assertEquals(1, vm.onlineSearchResults.value.size)

        vm.clearOnlineSearch()
        assertEquals(OnlineSearchStatus.IDLE, vm.onlineSearchStatus.value)
        assertEquals(0, vm.onlineSearchResults.value.size)
    }

    @Test
    fun bookDetailViewModel_cachesFlowPerBookIdAndStartsPopulated() = runTest(testDispatcher) {
        val books = listOf(
            Book("b1", "Alpha", "Author A", status = ReadingStatus.READ, rating = 1680.0),
            Book("b2", "Beta", "Author B", status = ReadingStatus.READ, rating = 1520.0),
        )
        val repo = BookRepository(InMemoryLibraryStorage(LibrarySnapshot(books = books)), testDispatcher, backgroundScope)
        val noNetHttp = HttpJsonClient(
            OkHttpClient.Builder().addInterceptor { throw AssertionError("Unexpected HTTP") }.build(),
        )
        val detailVm = BookDetailViewModel(
            repository = repo,
            previewResolver = PlayBooksPreviewResolver(noNetHttp, allowNetworkProvider = { false }),
            computeDispatcher = testDispatcher,
        )

        val flow1 = detailVm.observeBook("b1")
        val flow2 = detailVm.observeBook("b1")
        assertEquals(flow1, flow2)
        // Must start populated immediately without flashing null book state on rotation
        assertEquals("Alpha", flow1.value.book?.title)
        assertEquals(1, flow1.value.rank)
        assertEquals(2, flow1.value.totalRead)
    }

    @Test
    fun settingsViewModel_testGoogleBooksKeyBlockedWhenFullyOffline() = runTest(testDispatcher) {
        val repo = BookRepository(
            InMemoryLibraryStorage(
                LibrarySnapshot(
                    settings = AppSettings(
                        searchSource = BookSourcePreference.NONE,
                        coverSource = BookSourcePreference.NONE,
                    ),
                ),
            ),
            testDispatcher,
            backgroundScope,
        )
        val noNetHttp = HttpJsonClient(
            OkHttpClient.Builder().addInterceptor { throw AssertionError("Unexpected HTTP in offline mode") }.build(),
        )
        val settingsVm = SettingsViewModel(
            repository = repo,
            uiPreferencesPort = InMemoryUiPreferences(),
            discoverySource = noopSource,
            googleBooksClient = GoogleBooksClient(noNetHttp),
            ioDispatcher = testDispatcher,
            computeDispatcher = testDispatcher,
        )

        var result: Boolean? = null
        settingsVm.testGoogleBooksKey("fake-key") { result = it }
        assertEquals(false, result)
    }

    @Test
    fun settingsViewModel_preferencesInspectRestoreEraseAndDemoMode() = runTest(testDispatcher) {
        val initialBook = Book("1", "Dune", "Frank Herbert", status = ReadingStatus.READ)
        val repo = BookRepository(
            InMemoryLibraryStorage(LibrarySnapshot(books = listOf(initialBook))),
            testDispatcher,
            backgroundScope,
        )
        val uiPrefs = InMemoryUiPreferences()
        val noNetHttp = HttpJsonClient(
            OkHttpClient.Builder().addInterceptor { throw AssertionError("Unexpected HTTP") }.build(),
        )
        val vm = SettingsViewModel(
            repository = repo,
            uiPreferencesPort = uiPrefs,
            discoverySource = noopSource,
            googleBooksClient = GoogleBooksClient(noNetHttp),
            ioDispatcher = testDispatcher,
            computeDispatcher = testDispatcher,
        )

        vm.setThemeMode(ThemeMode.DARK)
        vm.setAmoledBlack(true)
        vm.setDynamicColor(true)
        vm.setLanguage(LanguageOption.ITALIAN)
        vm.setDefaultTab(DefaultStartTab.DISCOVER)

        assertEquals(ThemeMode.DARK, uiPrefs.state.value.themeMode)
        assertEquals(true, uiPrefs.state.value.amoledBlack)
        assertEquals(true, uiPrefs.state.value.dynamicColor)
        assertEquals(LanguageOption.ITALIAN, uiPrefs.state.value.language)
        assertEquals(DefaultStartTab.DISCOVER, uiPrefs.state.value.defaultTab)
        assertEquals(true, repo.snapshot.value.settings.amoledBlack)
        assertEquals(DefaultStartTab.DISCOVER, repo.snapshot.value.settings.defaultTab)

        val sameJson = LibraryBackupCodec.encode(repo.exportSnapshot())
        vm.inspectBackupJsonForTest(sameJson)
        assertEquals(BackupEvent.AlreadyCurrent, vm.backupUiState.value.event)
        vm.consumeBackupEvent(BackupEvent.AlreadyCurrent)

        val backupSnap = LibrarySnapshot(
            books = listOf(Book("r1", "Piranesi", "Susanna Clarke", status = ReadingStatus.READ)),
            settings = AppSettings(themeMode = ThemeMode.LIGHT, amoledBlack = false, defaultTab = DefaultStartTab.DUEL),
        )
        vm.inspectBackupJsonForTest(LibraryBackupCodec.encode(backupSnap))
        assertNotNull(vm.backupUiState.value.pendingRestore)
        assertEquals(1, vm.backupUiState.value.pendingRestore?.backupCounts?.bookCount)

        vm.confirmRestore()
        assertEquals(listOf("Piranesi"), repo.snapshot.value.books.map { it.title })
        assertEquals(ThemeMode.LIGHT, uiPrefs.state.value.themeMode)
        assertEquals(DefaultStartTab.DUEL, uiPrefs.state.value.defaultTab)
        assertEquals(LanguageOption.ITALIAN, uiPrefs.state.value.language)

        vm.setDemoMode(true)
        assertEquals(true, vm.isDemoMode.value)
        assertEquals(true, repo.snapshot.value.books.size > 1)
        vm.setDemoMode(false)
        assertEquals(false, vm.isDemoMode.value)
        assertEquals(listOf("Piranesi"), repo.snapshot.value.books.map { it.title })

        vm.requestEraseLibrary()
        assertEquals(true, vm.backupUiState.value.showEraseConfirm)
        vm.confirmEraseLibrary()
        assertEquals(0, repo.snapshot.value.books.size)
        assertEquals(BackupEvent.Erased, vm.backupUiState.value.event)
    }
}
