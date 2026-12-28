package it.rfmariano.stet.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import it.rfmariano.stet.R
import it.rfmariano.stet.data.StarterShelfSeed
import it.rfmariano.stet.domain.ranking.PairwiseRankingEngine
import it.rfmariano.stet.ui.duel.DuelMode
import it.rfmariano.stet.ui.duel.DuelScreen
import it.rfmariano.stet.ui.duel.DuelUiState
import it.rfmariano.stet.ui.shelf.RankedShelfItem
import it.rfmariano.stet.ui.shelf.ShelfScreen
import it.rfmariano.stet.ui.shelf.ShelfUiState
import it.rfmariano.stet.ui.theme.StetTheme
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
}
