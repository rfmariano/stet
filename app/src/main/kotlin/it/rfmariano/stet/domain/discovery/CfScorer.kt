package it.rfmariano.stet.domain.discovery

import it.rfmariano.stet.domain.graph.TasteGraph
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.ReadingStatus
import kotlin.math.abs
import kotlin.math.sqrt

data class CfScoringResult(
    val matchedNodeByBookId: Map<String, Int>,
    val scores: DoubleArray,
    val bestSeedTitle: Array<String?>,
    val bestSeedContribution: DoubleArray,
    val matchedReadCount: Int,
)

/**
 * Shared collaborative-filtering scorer computed once per library state (P1).
 *
 * Includes anti-volume bias (normalizes total positive seed energy) and negative repulsion
 * from DNF / low-ranked shelf books.
 */
object CfScorer {

    fun score(
        books: List<Book>,
        graph: TasteGraph,
        cachedMatches: Map<String, Int> = emptyMap(),
    ): CfScoringResult {
        val n = graph.size
        val scores = DoubleArray(n)
        val bestSeedTitle = arrayOfNulls<String>(n)
        val bestSeedContrib = DoubleArray(n)
        val matched = HashMap<String, Int>(books.size * 2)

        val readBooks = books.filter { it.status == ReadingStatus.READ }
        val meanRating = if (readBooks.isNotEmpty()) readBooks.map { it.rating }.average() else 1500.0

        val positiveSeeds = ArrayList<Triple<Int, Double, String>>()
        val negativeSeeds = ArrayList<Pair<Int, Double>>()

        for (book in books) {
            val nodeIdx = cachedMatches[book.id] ?: graph.matchBook(book)
            if (nodeIdx >= 0) {
                matched[book.id] = nodeIdx
            }
            if (nodeIdx < 0) continue

            when (book.status) {
                ReadingStatus.READ -> {
                    val z = ((book.rating - meanRating) / 130.0).coerceIn(-2.0, 2.2)
                    val confidence = (1.0 - (book.ratingDeviation / 420.0)).coerceIn(0.35, 1.0)
                    val baseWeight = when {
                        book.comparisonCount > 0 -> (0.55 + z * 0.55) * confidence
                        book.starRating != null -> (0.55 + (book.starRating - 3.0) * 0.30) * 0.65
                        else -> 0.55
                    }
                    if (baseWeight > 0.08) {
                        positiveSeeds.add(Triple(nodeIdx, baseWeight, book.title))
                    } else if (baseWeight < -0.15) {
                        negativeSeeds.add(nodeIdx to abs(baseWeight) * 0.45)
                    }
                }
                ReadingStatus.DID_NOT_FINISH -> {
                    negativeSeeds.add(nodeIdx to 0.70)
                }
                ReadingStatus.CURRENTLY_READING -> {
                    positiveSeeds.add(Triple(nodeIdx, 0.25, book.title))
                }
                ReadingStatus.TO_READ -> Unit
            }
        }

        // Anti-volume normalization so high-count libraries don't saturate CF vs preference score
        val normFactor = if (positiveSeeds.isEmpty()) 1.0 else 1.0 / sqrt(positiveSeeds.size.toDouble())

        for ((seedIdx, rawWeight, seedTitle) in positiveSeeds) {
            val w = rawWeight * normFactor
            graph.forEachNeighbor(seedIdx) { target, edgeWeight ->
                val contrib = w * edgeWeight
                scores[target] += contrib
                if (contrib > bestSeedContrib[target]) {
                    bestSeedContrib[target] = contrib
                    bestSeedTitle[target] = seedTitle
                }
            }
        }

        val negNorm = if (negativeSeeds.isEmpty()) 1.0 else 1.0 / sqrt(negativeSeeds.size.toDouble())
        for ((seedIdx, rawPenalty) in negativeSeeds) {
            val p = rawPenalty * negNorm
            graph.forEachNeighbor(seedIdx) { target, edgeWeight ->
                scores[target] -= p * edgeWeight
            }
        }

        return CfScoringResult(
            matchedNodeByBookId = matched,
            scores = scores,
            bestSeedTitle = bestSeedTitle,
            bestSeedContribution = bestSeedContrib,
            matchedReadCount = positiveSeeds.size,
        )
    }
}
