package it.rfmariano.stet.domain.ranking

import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.ComparisonOutcome
import it.rfmariano.stet.model.ComparisonRecord
import it.rfmariano.stet.model.QuickPlaceState
import it.rfmariano.stet.model.ReadingStatus
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

data class DuelUpdateResult(
    val updatedA: Book,
    val updatedB: Book,
    val winnerDelta: Double,
)

enum class EditorialTier(val minRating: Double) {
    MASTERPIECE(1650.0),
    STANDOUT(1560.0),
    GREAT(1480.0),
    GOOD(1400.0),
    MIXED(Double.NEGATIVE_INFINITY),
}

/**
 * Glicko-1 pairwise ranking engine, Swiss information-gain matchmaker,
 * binary-search Quick Place, and editorial tier classifier.
 */
object PairwiseRankingEngine {

    private const val Q = 0.005756462732485114 // ln(10) / 400
    private const val MIN_RD = 55.0
    private const val MAX_RD = 350.0

    fun recordDuel(bookA: Book, bookB: Book, outcome: ComparisonOutcome): DuelUpdateResult {
        val scoreA = when (outcome) {
            ComparisonOutcome.BOOK_A -> 1.0
            ComparisonOutcome.BOOK_B -> 0.0
            ComparisonOutcome.TIE -> 0.5
        }
        val scoreB = 1.0 - scoreA

        val (newRatingA, newRdA) = glicko1Update(bookA.rating, bookA.ratingDeviation, bookB.rating, bookB.ratingDeviation, scoreA)
        val (newRatingB, newRdB) = glicko1Update(bookB.rating, bookB.ratingDeviation, bookA.rating, bookA.ratingDeviation, scoreB)

        val updatedA = bookA.copy(
            rating = newRatingA,
            ratingDeviation = newRdA,
            comparisonCount = bookA.comparisonCount + 1,
            wins = bookA.wins + if (outcome == ComparisonOutcome.BOOK_A) 1 else 0,
            losses = bookA.losses + if (outcome == ComparisonOutcome.BOOK_B) 1 else 0,
            ties = bookA.ties + if (outcome == ComparisonOutcome.TIE) 1 else 0,
        )
        val updatedB = bookB.copy(
            rating = newRatingB,
            ratingDeviation = newRdB,
            comparisonCount = bookB.comparisonCount + 1,
            wins = bookB.wins + if (outcome == ComparisonOutcome.BOOK_B) 1 else 0,
            losses = bookB.losses + if (outcome == ComparisonOutcome.BOOK_A) 1 else 0,
            ties = bookB.ties + if (outcome == ComparisonOutcome.TIE) 1 else 0,
        )
        val winnerDelta = when (outcome) {
            ComparisonOutcome.BOOK_A -> newRatingA - bookA.rating
            ComparisonOutcome.BOOK_B -> newRatingB - bookB.rating
            ComparisonOutcome.TIE -> abs(newRatingA - bookA.rating)
        }
        return DuelUpdateResult(updatedA = updatedA, updatedB = updatedB, winnerDelta = winnerDelta)
    }

    private fun glicko1Update(
        rating: Double,
        rd: Double,
        oppRating: Double,
        oppRd: Double,
        score: Double,
    ): Pair<Double, Double> {
        val safeRd = rd.coerceIn(MIN_RD, MAX_RD)
        val safeOppRd = oppRd.coerceIn(MIN_RD, MAX_RD)
        val gOpp = 1.0 / sqrt(1.0 + 3.0 * Q * Q * safeOppRd * safeOppRd / (PI * PI))
        val expected = 1.0 / (1.0 + 10.0.pow(-gOpp * (rating - oppRating) / 400.0))
        val d2Inv = Q * Q * gOpp * gOpp * expected * (1.0 - expected)
        val rd2Inv = 1.0 / (safeRd * safeRd)
        val denom = rd2Inv + d2Inv
        val newRating = rating + (Q / denom) * gOpp * (score - expected)
        val newRd = sqrt(1.0 / denom).coerceIn(MIN_RD, MAX_RD)
        return newRating to newRd
    }

    /**
     * Ranks eligible shelf books (READ books) by Glicko rating descending, breaking ties by lower RD,
     * more comparisons, then title.
     */
    fun rankedBooks(books: List<Book>): List<Book> =
        books
            .filter { it.status == ReadingStatus.READ }
            .sortedWith(
                compareByDescending<Book> { it.rating }
                    .thenBy { it.ratingDeviation }
                    .thenByDescending { it.comparisonCount }
                    .thenBy { it.title.lowercase() },
            )

    fun tierFor(book: Book): EditorialTier = when {
        book.rating >= EditorialTier.MASTERPIECE.minRating -> EditorialTier.MASTERPIECE
        book.rating >= EditorialTier.STANDOUT.minRating -> EditorialTier.STANDOUT
        book.rating >= EditorialTier.GREAT.minRating -> EditorialTier.GREAT
        book.rating >= EditorialTier.GOOD.minRating -> EditorialTier.GOOD
        else -> EditorialTier.MIXED
    }

    /**
     * Swiss matchmaker: selects the highest information-gain pair among READ books,
     * preferring uncertain (high RD / low comparisons) contenders against close-rated opponents
     * and avoiding immediate rematches or skipped pairs.
     */
    fun pickSwissPair(
        books: List<Book>,
        comparisons: List<ComparisonRecord>,
        skippedPairs: Set<Pair<String, String>> = emptySet(),
    ): Pair<Book, Book>? {
        val readBooks = books.filter { it.status == ReadingStatus.READ }
        if (readBooks.size < 2) return null

        val pairCounts = HashMap<Pair<String, String>, Int>(comparisons.size)
        val recentOpponents = HashSet<Pair<String, String>>()
        val recentStart = (comparisons.size - 8).coerceAtLeast(0)
        for (i in comparisons.indices) {
            val c = comparisons[i]
            val key = canonicalPair(c.bookAId, c.bookBId)
            pairCounts[key] = (pairCounts[key] ?: 0) + 1
            if (i >= recentStart) recentOpponents.add(key)
        }

        // Anchor on the book with highest uncertainty (RD) & fewest comparisons
        val sortedByNeed = readBooks.sortedWith(
            compareByDescending<Book> { it.ratingDeviation }
                .thenBy { it.comparisonCount }
                .thenByDescending { it.addedAtEpochMs },
        )

        var bestPair: Pair<Book, Book>? = null
        var bestScore = Double.NEGATIVE_INFINITY

        val candidateLimit = minOf(sortedByNeed.size, 18)
        for (i in 0 until candidateLimit) {
            val a = sortedByNeed[i]
            for (j in i + 1 until sortedByNeed.size) {
                val b = sortedByNeed[j]
                if (a.id == b.id) continue
                val key = canonicalPair(a.id, b.id)
                if (key in skippedPairs) continue

                val priorMatches = pairCounts[key] ?: 0
                val ratingDiff = abs(a.rating - b.rating)
                // Closeness peaks when rating diff is small
                val closeness = 1.0 / (1.0 + (ratingDiff / 140.0).pow(2))
                val uncertainty = (a.ratingDeviation + b.ratingDeviation) / 700.0
                val freshBonus = if (a.comparisonCount == 0 || b.comparisonCount == 0) 0.35 else 0.0
                val repeatPenalty = priorMatches * 0.65 + if (key in recentOpponents) 0.90 else 0.0
                val score = uncertainty * 1.4 + closeness * 1.1 + freshBonus - repeatPenalty

                if (score > bestScore) {
                    bestScore = score
                    bestPair = a to b
                }
            }
        }
        if (bestPair != null) return bestPair
        // Fallback: prefer any non-skipped pair across the entire read list before wrapping around.
        for (i in 0 until sortedByNeed.size) {
            for (j in i + 1 until sortedByNeed.size) {
                val key = canonicalPair(sortedByNeed[i].id, sortedByNeed[j].id)
                if (key !in skippedPairs) return sortedByNeed[i] to sortedByNeed[j]
            }
        }
        return sortedByNeed[0] to sortedByNeed[1]
    }

    fun startQuickPlace(targetBook: Book, allBooks: List<Book>): QuickPlaceState {
        val anchors = rankedBooks(allBooks)
            .filter { it.id != targetBook.id }
            .map { it.id }
        val maxSteps = if (anchors.isEmpty()) 0 else ceil(ln((anchors.size + 1).toDouble()) / ln(2.0)).toInt().coerceAtLeast(1)
        return QuickPlaceState(
            targetBookId = targetBook.id,
            sortedAnchorIds = anchors,
            lowIndex = 0,
            highIndex = anchors.lastIndex,
            step = 1,
            maxSteps = maxSteps,
        )
    }

    /**
     * Advances binary-search Quick Place:
     * - `targetWon` (`BOOK_A` when target is A): target belongs ABOVE pivot -> `highIndex = pivot - 1`
     * - pivot won (`BOOK_B`): target belongs BELOW pivot -> `lowIndex = pivot + 1`
     * - `TIE`: converges immediately at pivot!
     */
    fun advanceQuickPlace(state: QuickPlaceState, outcomeForTargetAsA: ComparisonOutcome): QuickPlaceState {
        val pivot = state.pivotIndex
        return when (outcomeForTargetAsA) {
            ComparisonOutcome.BOOK_A -> state.copy(
                highIndex = pivot - 1,
                step = state.step + 1,
            )
            ComparisonOutcome.BOOK_B -> state.copy(
                lowIndex = pivot + 1,
                step = state.step + 1,
            )
            ComparisonOutcome.TIE -> state.copy(
                lowIndex = pivot,
                highIndex = pivot - 1,
                step = state.step + 1,
                tiedAtPivot = true,
            )
        }
    }

    /**
     * Computes an interpolated rating once Quick Place finishes so the book lands
     * cleanly at its binary-search insertion index `state.lowIndex` (or exactly at the
     * tied pivot anchor when the user chose TIE).
     */
    fun computePlacedRating(state: QuickPlaceState, booksById: Map<String, Book>): Double {
        val anchors = state.sortedAnchorIds
        if (anchors.isEmpty()) return 1500.0
        if (state.tiedAtPivot) {
            val pivotIdx = state.lowIndex.coerceIn(0, anchors.lastIndex)
            return booksById[anchors[pivotIdx]]?.rating ?: 1500.0
        }
        val insertIdx = state.lowIndex.coerceIn(0, anchors.size)
        val above = if (insertIdx > 0) booksById[anchors[insertIdx - 1]]?.rating else null
        val below = if (insertIdx < anchors.size) booksById[anchors[insertIdx]]?.rating else null
        return when {
            above != null && below != null -> (above + below) / 2.0
            above != null -> above - 35.0
            below != null -> below + 35.0
            else -> 1500.0
        }
    }

    fun canonicalPair(idA: String, idB: String): Pair<String, String> =
        if (idA <= idB) idA to idB else idB to idA
}
