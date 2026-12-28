package it.rfmariano.stet.navigation

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CompareArrows
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import it.rfmariano.stet.R
import it.rfmariano.stet.model.BookSourcePreference
import it.rfmariano.stet.model.ImportPriorMode
import it.rfmariano.stet.ui.components.LocalAllowRemoteCovers
import it.rfmariano.stet.ui.detail.BookDetailScreen
import it.rfmariano.stet.ui.detail.BookDetailViewModel
import it.rfmariano.stet.ui.discover.DiscoverScreen
import it.rfmariano.stet.ui.discover.DiscoverViewModel
import it.rfmariano.stet.ui.discover.LiveRefreshOutcome
import it.rfmariano.stet.ui.discover.ReadingPlanSheet
import it.rfmariano.stet.ui.duel.DuelScreen
import it.rfmariano.stet.ui.duel.DuelViewModel
import it.rfmariano.stet.ui.modals.AddBookSheet
import it.rfmariano.stet.ui.modals.StoryGraphImportSheet
import it.rfmariano.stet.ui.settings.SettingsScreen
import it.rfmariano.stet.ui.settings.SettingsViewModel
import it.rfmariano.stet.ui.shelf.ShelfScreen
import it.rfmariano.stet.ui.shelf.ShelfViewModel
import java.time.LocalDate
import kotlinx.coroutines.launch

/**
 * Root Navigation 3 host.
 *
 * Fixes:
 * - Bug #7: Root `SnackbarHost` mounted above ALL destinations so snackbars never drop/hang on Settings or BookDetail.
 * - Landscape Bug #3: Outer `Row(Modifier.fillMaxSize())` hosts `NavigationRail` OUTSIDE `Scaffold` so its
 *   `surfaceContainer` background fills edge-to-edge behind left display cutout, status bar, and bottom gesture bar,
 *   while inner rail items remain safely inset via `WindowInsets.safeDrawing.only(Vertical + Start)`.
 * - Guarded backStack (never empties below `Home`, pops cleanly on deleted books).
 */
@Composable
fun StetNavHost(
    shelfViewModel: ShelfViewModel,
    duelViewModel: DuelViewModel,
    discoverViewModel: DiscoverViewModel,
    detailViewModel: BookDetailViewModel,
    settingsViewModel: SettingsViewModel,
    initialTab: HomeTab = HomeTab.SHELF,
    initialDestination: StetNavKey = StetNavKey.Home,
    openPlanSheetInitially: Boolean = false,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val backStack = rememberSaveable(saver = StetBackStackSaver) {
        SnapshotStateList<StetNavKey>().apply {
            add(StetNavKey.Home)
            if (initialDestination != StetNavKey.Home) add(initialDestination)
        }
    }
    var activeTab by rememberSaveable { mutableStateOf(initialTab) }
    var showImportSheet by rememberSaveable { mutableStateOf(false) }
    var showAddBookSheet by rememberSaveable { mutableStateOf(false) }
    var showReadingPlanSheet by rememberSaveable { mutableStateOf(openPlanSheetInitially) }
    var pendingImportPrior by rememberSaveable { mutableStateOf(ImportPriorMode.SOFT_PRIOR) }

    val isLibraryLoaded by settingsViewModel.isLoaded.collectAsStateWithLifecycle()
    val appSettings by settingsViewModel.settings.collectAsStateWithLifecycle()
    val allowRemoteCovers = isLibraryLoaded && appSettings.coverSource != BookSourcePreference.NONE

    fun showMessage(msg: String) {
        scope.launch {
            snackbarHostState.showSnackbar(msg)
        }
    }

    fun openPreviewOrExplain(url: String?) {
        if (url.isNullOrBlank()) {
            val isOfflineOnly = appSettings.searchSource == BookSourcePreference.NONE
            showMessage(
                resources.getString(
                    if (isOfflineOnly) R.string.snack_preview_offline else R.string.snack_preview_unavailable,
                ),
            )
        } else if (!openExternalUrl(context, url)) {
            showMessage(resources.getString(R.string.snack_preview_unavailable))
        }
    }

    fun navigateTo(key: StetNavKey) {
        if (backStack.lastOrNull() != key) {
            backStack.add(key)
        }
    }

    fun navigateBack() {
        if (backStack.size > 1) {
            backStack.removeAt(backStack.lastIndex)
        }
    }

    val csvPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        settingsViewModel.importStoryGraphCsvFromUri(
            contentResolver = context.contentResolver,
            uri = uri,
            priorMode = pendingImportPrior,
            onSuccess = { summary ->
                showMessage(resources.getString(R.string.snack_imported, summary.addedCount, summary.updatedCount))
            },
            onError = {
                showMessage(resources.getString(R.string.snack_import_failed))
            },
        )
    }

    val backupExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        settingsViewModel.exportBackupToUri(
            contentResolver = context.contentResolver,
            uri = uri,
            onSuccess = { summary ->
                showMessage(
                    resources.getString(R.string.snack_backup_exported, summary.bookCount, summary.comparisonCount),
                )
            },
            onError = {
                showMessage(resources.getString(R.string.snack_backup_export_failed))
            },
        )
    }

    val backupImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        settingsViewModel.importBackupFromUri(
            contentResolver = context.contentResolver,
            uri = uri,
            onSuccess = { summary ->
                showMessage(
                    resources.getString(R.string.snack_backup_restored, summary.bookCount, summary.comparisonCount),
                )
            },
            onError = {
                showMessage(resources.getString(R.string.snack_backup_restore_failed))
            },
        )
    }

    CompositionLocalProvider(LocalAllowRemoteCovers provides allowRemoteCovers) {
        Box(modifier = Modifier.fillMaxSize()) {
            NavDisplay(
                backStack = backStack,
                onBack = { navigateBack() },
                entryProvider = entryProvider {
                    entry<StetNavKey.Home> {
                        HomeScaffold(
                            activeTab = activeTab,
                            onSelectTab = { activeTab = it },
                            shelfViewModel = shelfViewModel,
                            duelViewModel = duelViewModel,
                            discoverViewModel = discoverViewModel,
                            onOpenBookDetail = { bookId -> navigateTo(StetNavKey.BookDetail(bookId)) },
                            onOpenSettings = { navigateTo(StetNavKey.Settings) },
                            onOpenImportSheet = { showImportSheet = true },
                            onOpenAddBookSheet = { showAddBookSheet = true },
                            onOpenReadingPlan = {
                                discoverViewModel.regenerateReadingPlan(incrementSeed = false)
                                showReadingPlanSheet = true
                            },
                            onShowMessage = ::showMessage,
                            onOpenPreview = ::openPreviewOrExplain,
                        )
                    }

                    entry<StetNavKey.BookDetail> { key ->
                        val detailFlow = remember(key.bookId) { detailViewModel.observeBook(key.bookId) }
                        val detailState by detailFlow.collectAsStateWithLifecycle()
                        BookDetailScreen(
                            uiState = detailState,
                            onBack = { navigateBack() },
                            onQuickPlace = { bookId ->
                                duelViewModel.startQuickPlaceForBook(bookId)
                                activeTab = HomeTab.DUEL
                                while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
                            },
                            onStatusChange = { status -> detailViewModel.updateStatus(key.bookId, status) },
                            onSaveNotes = { notes -> detailViewModel.updateNotes(key.bookId, notes) },
                            onOpenPlayPreview = { book ->
                                detailViewModel.resolvePlayBooksPreview(book, ::openPreviewOrExplain)
                            },
                            onDeleteBook = {
                                val title = detailState.book?.title.orEmpty()
                                detailViewModel.deleteBook(key.bookId) {
                                    navigateBack()
                                    if (title.isNotBlank()) {
                                        showMessage(resources.getString(R.string.snack_book_deleted, title))
                                    }
                                }
                            },
                        )
                    }

                    entry<StetNavKey.Settings> {
                        val hasLibraryData by settingsViewModel.hasLibraryData.collectAsStateWithLifecycle()
                        val isSyncingCovers by settingsViewModel.isSyncingCovers.collectAsStateWithLifecycle()
                        val isTestingKey by settingsViewModel.isTestingKey.collectAsStateWithLifecycle()
                        val isTransferringBackup by settingsViewModel.isTransferringBackup.collectAsStateWithLifecycle()
                        SettingsScreen(
                            settings = appSettings,
                            hasLibraryData = hasLibraryData,
                            isSyncingCovers = isSyncingCovers,
                            isTestingKey = isTestingKey,
                            isTransferringBackup = isTransferringBackup,
                            onBack = { navigateBack() },
                            onOpenImportSheet = { showImportSheet = true },
                            onExportBackup = {
                                backupExportLauncher.launch("stet-backup-${LocalDate.now()}.json")
                            },
                            onImportBackup = {
                                backupImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                            },
                            onSyncMissingCovers = {
                                settingsViewModel.syncMissingCovers { count ->
                                    showMessage(resources.getString(R.string.snack_covers_synced, count))
                                }
                            },
                            onSearchSourceChange = settingsViewModel::setSearchSource,
                            onCoverSourceChange = settingsViewModel::setCoverSource,
                            onGoogleBooksKeySave = settingsViewModel::setGoogleBooksApiKey,
                            onTestGoogleBooksKey = { candidate ->
                                settingsViewModel.testGoogleBooksKey(candidate) { valid ->
                                    showMessage(
                                        resources.getString(
                                            if (valid) R.string.snack_key_valid else R.string.snack_key_invalid,
                                        ),
                                    )
                                }
                            },
                            onLiveDiscoveryToggle = settingsViewModel::setLiveDiscoveryEnabled,
                            onThemeModeChange = settingsViewModel::setThemeMode,
                            onDynamicColorToggle = settingsViewModel::setDynamicColor,
                            onLoadDemoShelf = {
                                settingsViewModel.loadDemoShelf {
                                    navigateBack()
                                }
                            },
                            onClearLibrary = {
                                settingsViewModel.clearLibrary {
                                    navigateBack()
                                }
                            },
                        )
                    }
                },
            )

            // Root SnackbarHost above all Navigation 3 destinations (Bug #7 fix!)
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(bottom = 16.dp),
            )
        }

        if (showImportSheet) {
            StoryGraphImportSheet(
                onPickCsvFile = { prior ->
                    pendingImportPrior = prior
                    showImportSheet = false
                    csvPickerLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "text/*", "*/*"))
                },
                onDismiss = { showImportSheet = false },
            )
        }

        if (showAddBookSheet) {
            val searchResults by shelfViewModel.onlineSearchResults.collectAsStateWithLifecycle()
            val isSearching by shelfViewModel.isSearchingOnline.collectAsStateWithLifecycle()
            val searchStatus by shelfViewModel.onlineSearchStatus.collectAsStateWithLifecycle()
            AddBookSheet(
                searchResults = searchResults,
                isSearching = isSearching,
                searchStatus = searchStatus,
                onSearchOnline = shelfViewModel::searchOnlineBooks,
                onAddBook = { title, author, isbn, status, coverUrl, workKey, year, tags ->
                    shelfViewModel.addManualBook(
                        title = title,
                        author = author,
                        isbn = isbn,
                        status = status,
                        coverUrl = coverUrl,
                        workKey = workKey,
                        firstPublishYear = year,
                        tags = tags,
                    ) { saved ->
                        showMessage(resources.getString(R.string.snack_book_added, saved.title))
                    }
                    shelfViewModel.clearOnlineSearch()
                    showAddBookSheet = false
                },
                onDismiss = {
                    shelfViewModel.clearOnlineSearch()
                    showAddBookSheet = false
                },
            )
        }

        if (showReadingPlanSheet) {
            val planConfig by discoverViewModel.planConfig.collectAsStateWithLifecycle()
            val plan by discoverViewModel.readingPlan.collectAsStateWithLifecycle()
            ReadingPlanSheet(
                config = planConfig,
                plan = plan,
                onConfigChange = discoverViewModel::updatePlanConfig,
                onRegenerate = { discoverViewModel.regenerateReadingPlan(incrementSeed = true) },
                onSaveAllToTbr = { items ->
                    discoverViewModel.savePlanItemsToTbr(items) { count ->
                        showReadingPlanSheet = false
                        if (count > 0) {
                            showMessage(resources.getString(R.string.snack_imported, count, 0))
                        }
                    }
                },
                onDismiss = { showReadingPlanSheet = false },
            )
        }
    }
}

@Composable
private fun HomeScaffold(
    activeTab: HomeTab,
    onSelectTab: (HomeTab) -> Unit,
    shelfViewModel: ShelfViewModel,
    duelViewModel: DuelViewModel,
    discoverViewModel: DiscoverViewModel,
    onOpenBookDetail: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenImportSheet: () -> Unit,
    onOpenAddBookSheet: () -> Unit,
    onOpenReadingPlan: () -> Unit,
    onShowMessage: (String) -> Unit,
    onOpenPreview: (String?) -> Unit,
) {
    val resources = LocalResources.current

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        if (useNavRail) {
            // Landscape Bug #3 fix: Outer Row places NavigationRail OUTSIDE Scaffold so its
            // surfaceContainer background fills edge-to-edge behind left cutout & gesture bar!
            Row(modifier = Modifier.fillMaxSize()) {
                NavigationRail(
                    modifier = Modifier.fillMaxHeight(),
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    windowInsets = WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Vertical + WindowInsetsSides.Start,
                    ),
                ) {
                    HomeTab.entries.forEach { tab ->
                        NavigationRailItem(
                            selected = activeTab == tab,
                            onClick = { onSelectTab(tab) },
                            icon = { Icon(tabIcon(tab), contentDescription = stringResource(tabLabelRes(tab))) },
                            label = { Text(stringResource(tabLabelRes(tab))) },
                        )
                    }
                }
                Scaffold(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentWindowInsets = WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Vertical + WindowInsetsSides.End,
                    ),
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding),
                    ) {
                        HomeTabContent(
                            activeTab = activeTab,
                            shelfViewModel = shelfViewModel,
                            duelViewModel = duelViewModel,
                            discoverViewModel = discoverViewModel,
                            onOpenBookDetail = onOpenBookDetail,
                            onOpenSettings = onOpenSettings,
                            onOpenImportSheet = onOpenImportSheet,
                            onOpenAddBookSheet = onOpenAddBookSheet,
                            onOpenReadingPlan = onOpenReadingPlan,
                            onShowMessage = onShowMessage,
                            onOpenPreview = onOpenPreview,
                            resources = resources,
                        )
                    }
                }
            }
        } else {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                contentWindowInsets = WindowInsets.safeDrawing,
                bottomBar = {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        HomeTab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = activeTab == tab,
                                onClick = { onSelectTab(tab) },
                                icon = { Icon(tabIcon(tab), contentDescription = stringResource(tabLabelRes(tab))) },
                                label = { Text(stringResource(tabLabelRes(tab))) },
                            )
                        }
                    }
                },
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding),
                ) {
                    HomeTabContent(
                        activeTab = activeTab,
                        shelfViewModel = shelfViewModel,
                        duelViewModel = duelViewModel,
                        discoverViewModel = discoverViewModel,
                        onOpenBookDetail = onOpenBookDetail,
                        onOpenSettings = onOpenSettings,
                        onOpenImportSheet = onOpenImportSheet,
                        onOpenAddBookSheet = onOpenAddBookSheet,
                        onOpenReadingPlan = onOpenReadingPlan,
                        onShowMessage = onShowMessage,
                        onOpenPreview = onOpenPreview,
                        resources = resources,
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeTabContent(
    activeTab: HomeTab,
    shelfViewModel: ShelfViewModel,
    duelViewModel: DuelViewModel,
    discoverViewModel: DiscoverViewModel,
    onOpenBookDetail: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenImportSheet: () -> Unit,
    onOpenAddBookSheet: () -> Unit,
    onOpenReadingPlan: () -> Unit,
    onShowMessage: (String) -> Unit,
    onOpenPreview: (String?) -> Unit,
    resources: Resources,
) {
    when (activeTab) {
        HomeTab.SHELF -> {
            val state by shelfViewModel.uiState.collectAsStateWithLifecycle()
            ShelfScreen(
                uiState = state,
                onSearchQueryChange = shelfViewModel::setSearchQuery,
                onStatusFilterChange = shelfViewModel::setStatusFilter,
                onSortChange = shelfViewModel::setSort,
                onBookClick = onOpenBookDetail,
                onOpenSettings = onOpenSettings,
                onOpenImportSheet = onOpenImportSheet,
                onOpenAddBookSheet = onOpenAddBookSheet,
            )
        }
        HomeTab.DUEL -> {
            val state by duelViewModel.uiState.collectAsStateWithLifecycle()
            DuelScreen(
                uiState = state,
                onModeChange = duelViewModel::setMode,
                onStartQuickPlace = duelViewModel::startQuickPlaceForBook,
                onChoose = { outcome ->
                    duelViewModel.submitChoice(outcome) { placedTitle ->
                        onShowMessage(resources.getString(R.string.duel_quick_place_done, placedTitle))
                    }
                },
                onUndo = {
                    duelViewModel.undoLastDuel {
                        onShowMessage(resources.getString(R.string.duel_undone))
                    }
                },
                onSkip = duelViewModel::skipCurrentPair,
                onOpenSettings = onOpenSettings,
            )
        }
        HomeTab.DISCOVER -> {
            val state by discoverViewModel.uiState.collectAsStateWithLifecycle()
            DiscoverScreen(
                uiState = state,
                onFilterChange = discoverViewModel::setFilter,
                onRefreshLive = {
                    discoverViewModel.refreshLiveDiscovery { outcome ->
                        when (outcome) {
                            LiveRefreshOutcome.OFFLINE_ONLY ->
                                onShowMessage(resources.getString(R.string.snack_live_refresh_offline))
                            LiveRefreshOutcome.FAILED ->
                                onShowMessage(resources.getString(R.string.snack_live_refresh_failed))
                            LiveRefreshOutcome.UPDATED -> Unit
                        }
                    }
                },
                onOpenReadingPlan = onOpenReadingPlan,
                onSaveToTbr = { rec ->
                    discoverViewModel.saveRecommendationToTbr(rec) { title ->
                        onShowMessage(resources.getString(R.string.snack_added_tbr, title))
                    }
                },
                onDismiss = discoverViewModel::dismissRecommendation,
                onPreview = { rec ->
                    discoverViewModel.resolvePreviewUrl(rec, onOpenPreview)
                },
                onOpenSettings = onOpenSettings,
            )
        }
    }
}

private fun tabIcon(tab: HomeTab) = when (tab) {
    HomeTab.SHELF -> Icons.Rounded.CollectionsBookmark
    HomeTab.DUEL -> Icons.AutoMirrored.Rounded.CompareArrows
    HomeTab.DISCOVER -> Icons.Rounded.AutoAwesome
}

private fun tabLabelRes(tab: HomeTab): Int = when (tab) {
    HomeTab.SHELF -> R.string.tab_shelf
    HomeTab.DUEL -> R.string.tab_duel
    HomeTab.DISCOVER -> R.string.tab_discover
}

private val StetBackStackSaver = listSaver<SnapshotStateList<StetNavKey>, String>(
    save = { stack ->
        stack.map { key ->
            when (key) {
                StetNavKey.Home -> "home"
                StetNavKey.Settings -> "settings"
                is StetNavKey.BookDetail -> "detail:${key.bookId}"
            }
        }
    },
    restore = { saved ->
        val restored = saved.mapNotNull { entry ->
            when {
                entry == "home" -> StetNavKey.Home
                entry == "settings" -> StetNavKey.Settings
                entry.startsWith("detail:") -> StetNavKey.BookDetail(entry.removePrefix("detail:"))
                else -> null
            }
        }
        SnapshotStateList<StetNavKey>().apply {
            if (restored.isEmpty()) add(StetNavKey.Home) else addAll(restored)
        }
    },
)

private fun openExternalUrl(context: Context, url: String): Boolean = try {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    context.startActivity(intent)
    true
} catch (_: Exception) {
    false
}
