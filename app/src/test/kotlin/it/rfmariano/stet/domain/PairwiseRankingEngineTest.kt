package it.rfmariano.stet.domain

import it.rfmariano.stet.domain.ranking.EditorialTier
import it.rfmariano.stet.domain.ranking.PairwiseRankingEngine
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.ComparisonOutcome
import it.rfmariano.stet.model.ReadingStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairwiseRankingEngineTest {

    @Test
    fun recordDuel_updatesRatingsAndReducesDeviation() {
        val a = Book(id = "a", title = "Dune", author = "Frank Herbert")
        val b = Book(id = "b", title = "Foundation", author = "Isaac Asimov")
        val res = PairwiseRankingEngine.recordDuel(a, b, ComparisonOutcome.BOOK_A)

        assertTrue(res.updatedA.rating > 1500.0)
        assertTrue(res.updatedB.rating < 1500.0)
        assertTrue(res.updatedA.ratingDeviation < a.ratingDeviation)
        assertEquals(1, res.updatedA.wins)
        assertEquals(1, res.updatedB.losses)
        assertTrue(res.winnerDelta > 0.0)
    }

    @Test
    fun quickPlace_convergesInLogNStepsAndInterpolatesRating() {
        val anchors = (1..7).map { i ->
            Book(id = "b$i", title = "Book $i", author = "Author", rating = 1800.0 - i * 50.0, ratingDeviation = 120.0)
        }
        val target = Book(id = "target", title = "New Book", author = "Author", rating = 1500.0)
        val all = anchors + target

        var state = PairwiseRankingEngine.startQuickPlace(target, all)
        assertEquals(3, state.maxSteps)

        // Target beats every anchor -> should land above #1 (1750.0)
        var steps = 0
        while (!state.isComplete) {
            state = PairwiseRankingEngine.advanceQuickPlace(state, ComparisonOutcome.BOOK_A)
            steps++
        }
        assertTrue(steps <= 3)
        val placed = PairwiseRankingEngine.computePlacedRating(state, all.associateBy { it.id })
        assertTrue(placed > anchors.first().rating)
    }

    @Test
    fun swissMatchmaker_skipsSkippedPairsAndPicksReadBooksOnly() {
        val b1 = Book(id = "1", title = "A", author = "X", status = ReadingStatus.READ, rating = 1520.0)
        val b2 = Book(id = "2", title = "B", author = "Y", status = ReadingStatus.READ, rating = 1510.0)
        val b3 = Book(id = "3", title = "C", author = "Z", status = ReadingStatus.READ, rating = 1505.0)
        val tbr = Book(id = "4", title = "D", author = "W", status = ReadingStatus.TO_READ)

        val skipped = setOf(PairwiseRankingEngine.canonicalPair("1", "2"))
        val pair = PairwiseRankingEngine.pickSwissPair(listOf(b1, b2, b3, tbr), emptyList(), skipped)
        assertNotNull(pair)
        assertTrue(pair!!.first.status == ReadingStatus.READ && pair.second.status == ReadingStatus.READ)
        assertTrue(PairwiseRankingEngine.canonicalPair(pair.first.id, pair.second.id) != PairwiseRankingEngine.canonicalPair("1", "2"))
    }

    @Test
    fun editorialTiers_classifyRatingsProperly() {
        assertEquals(EditorialTier.MASTERPIECE, PairwiseRankingEngine.tierFor(Book("1", "T", "A", rating = 1660.0)))
        assertEquals(EditorialTier.STANDOUT, PairwiseRankingEngine.tierFor(Book("2", "T", "A", rating = 1580.0)))
        assertEquals(EditorialTier.GREAT, PairwiseRankingEngine.tierFor(Book("3", "T", "A", rating = 1495.0)))
        assertEquals(EditorialTier.GOOD, PairwiseRankingEngine.tierFor(Book("4", "T", "A", rating = 1420.0)))
        assertEquals(EditorialTier.MIXED, PairwiseRankingEngine.tierFor(Book("5", "T", "A", rating = 1320.0)))
    }
}
