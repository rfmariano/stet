package it.rfmariano.stet.ui

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import it.rfmariano.stet.R
import it.rfmariano.stet.data.StarterShelfSeed
import it.rfmariano.stet.data.UiPreferences
import it.rfmariano.stet.domain.ranking.PairwiseRankingEngine
import it.rfmariano.stet.model.AppSettings
import it.rfmariano.stet.model.DiscoveryRecommendation
import it.rfmariano.stet.model.DislikedSignal
import it.rfmariano.stet.model.DislikedSignalKind
import it.rfmariano.stet.model.EraBucket
import it.rfmariano.stet.model.RecommendationReasonSpec
import it.rfmariano.stet.model.TasteProfile
import it.rfmariano.stet.model.TasteSummary
import it.rfmariano.stet.model.ThemeAffinity
import it.rfmariano.stet.model.ThemeMode
import it.rfmariano.stet.ui.discover.DiscoverScreen
import it.rfmariano.stet.ui.discover.DiscoverUiState
import it.rfmariano.stet.ui.duel.DuelMode
import it.rfmariano.stet.ui.duel.DuelScreen
import it.rfmariano.stet.ui.duel.DuelUiState
import it.rfmariano.stet.ui.settings.BackupUiState
import it.rfmariano.stet.ui.settings.SettingsScreen
import it.rfmariano.stet.ui.shelf.RankedShelfItem
import it.rfmariano.stet.ui.shelf.ShelfScreen
import it.rfmariano.stet.ui.shelf.ShelfUiState
import it.rfmariano.stet.ui.theme.StetTheme
import java.util.Locale
import org.junit.Rule
import org.junit.Test

class StetUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun emptyLibrary_showsImportStoryGraphCta() {
        composeRule.setContent {
            StetTheme {
                ShelfScreen(
                    uiState = ShelfUiState(isLoaded = true, totalBookCount = 0),
                    onSearchQueryChange = {},
                    onStatusFilterChange = {},
                    onSortChange = {},
                    onBookClick = {},
                    onOpenSettings = {},
                    onOpenImportSheet = {},
                    onOpenAddBookSheet = {},
                )
            }
        }
        val cta = composeRule.activity.getString(R.string.shelf_cta_import)
        composeRule.onNodeWithText(cta).assertIsDisplayed()
    }

    @Test
    fun populatedShelf_displaysPodiumAndRankedBooks() {
        val books = StarterShelfSeed.createDemoSnapshot().books
        val ranked = PairwiseRankingEngine.rankedBooks(books)
        val podium = ranked.take(3).mapIndexed { i, b ->
            RankedShelfItem(b, i + 1, PairwiseRankingEngine.tierFor(b))
        }
        val remaining = ranked.drop(3).mapIndexed { i, b ->
            RankedShelfItem(b, i + 4, PairwiseRankingEngine.tierFor(b))
        }
        composeRule.setContent {
            StetTheme {
                ShelfScreen(
                    uiState = ShelfUiState(
                        isLoaded = true,
                        totalBookCount = books.size,
                        podiumBooks = podium,
                        filteredItems = remaining,
                    ),
                    onSearchQueryChange = {},
                    onStatusFilterChange = {},
                    onSortChange = {},
                    onBookClick = {},
                    onOpenSettings = {},
                    onOpenImportSheet = {},
                    onOpenAddBookSheet = {},
                )
            }
        }
        val podiumHeader = composeRule.activity.getString(R.string.shelf_top_podium)
        composeRule.onNodeWithText(podiumHeader).assertIsDisplayed()
        composeRule.onAllNodesWithText("Dune").assertCountEquals(1)
        composeRule.onNodeWithText(remaining.first().book.title).assertIsDisplayed()
    }

    @Test
    fun duelScreen_displaysBothContendersAndDockedActions() {
        val books = StarterShelfSeed.createDemoSnapshot().books
        composeRule.setContent {
            StetTheme {
                DuelScreen(
                    uiState = DuelUiState(
                        mode = DuelMode.SWISS,
                        bookA = books[0],
                        bookB = books[1],
                        readCount = 10,
                        canUndo = true,
                        rankByBookId = mapOf(books[0].id to 1, books[1].id to 2),
                    ),
                    onModeChange = {},
                    onStartQuickPlace = {},
                    onChoose = {},
                    onUndo = {},
                    onSkip = {},
                    onOpenSettings = {},
                )
            }
        }
        composeRule.onNodeWithText("Dune").assertIsDisplayed()
        composeRule.onNodeWithText("The Left Hand of Darkness").assertIsDisplayed()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.duel_action_tie)).assertIsDisplayed()
    }

    @Test
    fun settingsScreen_rendersThemePreviewAndDisablesAmoledInLightMode() {
        composeRule.setContent {
            StetTheme(themeMode = ThemeMode.LIGHT) {
                SettingsScreen(
                    settings = AppSettings(themeMode = ThemeMode.LIGHT),
                    uiPreferences = UiPreferences(themeMode = ThemeMode.LIGHT),
                    hasLibraryData = true,
                    isDemoMode = false,
                    isSyncingCovers = false,
                    isTestingKey = false,
                    backupUiState = BackupUiState(),
                    onBack = {},
                    onThemeModeChange = {},
                    onAmoledBlackToggle = {},
                    onDynamicColorToggle = {},
                    onLanguageChange = {},
                    onDefaultTabChange = {},
                    onSearchSourceChange = {},
                    onCoverSourceChange = {},
                    onLiveDiscoveryToggle = {},
                    onGoogleBooksKeySave = {},
                    onTestGoogleBooksKey = {},
                    onOpenImportSheet = {},
                    onSyncMissingCovers = {},
                    onExportBackup = {},
                    onImportBackup = {},
                    onConfirmRestore = {},
                    onDismissRestore = {},
                    onRequestEraseLibrary = {},
                    onConfirmEraseLibrary = {},
                    onDismissEraseLibrary = {},
                    onDemoModeToggle = {},
                )
            }
        }
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.settings_theme_system)).assertIsDisplayed()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.settings_theme_light)).assertIsDisplayed()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.settings_theme_dark)).assertIsDisplayed()
        composeRule.onNodeWithTag("settings_amoled_black").assertIsNotEnabled()
        composeRule.onNodeWithTag("settings_language").performClick()
        composeRule.onNodeWithText("Italiano").assertIsDisplayed()
    }

    @Test
    fun discoverScreen_italianLocaleLocalizesTasteDnaThemesAndReasons() {
        val itConfig = Configuration(composeRule.activity.resources.configuration).apply {
            setLocale(Locale.forLanguageTag("it"))
        }
        val itCtx = composeRule.activity.createConfigurationContext(itConfig)
        val profile = TasteProfile(
            topThemes = listOf(ThemeAffinity("space-opera", "Space Opera", 0.9, 3)),
            dislikedSignals = listOf(
                DislikedSignal(
                    label = "Self-Help",
                    score = 0.5,
                    referenceNote = "e.g. Demo",
                    kind = DislikedSignalKind.Theme("self-help", "Demo"),
                ),
            ),
            dominantEraBucket = EraBucket.PRE_1900,
            summaryDetail = TasteSummary.ThemesAndEra(listOf("space-opera"), EraBucket.PRE_1900),
        )
        val rec = DiscoveryRecommendation(
            id = "r1",
            title = "Hyperion",
            author = "Dan Simmons",
            matchScore = 92,
            reason = "Because you liked Dune",
            reasonSpec = RecommendationReasonSpec(RecommendationReasonSpec.KIND_BECAUSE_YOU_LIKED, "Dune"),
        )
        composeRule.setContent {
            CompositionLocalProvider(
                LocalResources provides itCtx.resources,
                LocalConfiguration provides itConfig,
            ) {
                StetTheme {
                    DiscoverScreen(
                        uiState = DiscoverUiState(
                            isGraphLoading = false,
                            tasteProfile = profile,
                            recommendations = listOf(rec),
                        ),
                        onFilterChange = {},
                        onRefreshLive = {},
                        onOpenReadingPlan = {},
                        onSaveToTbr = {},
                        onDismiss = {},
                        onPreview = {},
                        onOpenSettings = {},
                    )
                }
            }
        }
        composeRule.onNodeWithText("Epopea spaziale").assertIsDisplayed()
        composeRule.onNodeWithText("Perché ti è piaciuto Dune").assertIsDisplayed()
        composeRule.onAllNodesWithText("Space Opera", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("Because you liked", substring = true).assertCountEquals(0)
    }
}
