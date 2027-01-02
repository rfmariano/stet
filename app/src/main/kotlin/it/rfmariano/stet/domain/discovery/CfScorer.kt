package it.rfmariano.stet.domain.discovery

import it.rfmariano.stet.domain.graph.TasteGraph
import it.rfmariano.stet.domain.preference.SignedPreferenceModel
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.ReadingStatus
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

data class CfScoringResult(
    val matchedNodeByBookId: Map<String, Int>,
    val scores: DoubleArray,
    val bestSeedTitle: Array<String?>,
    val matchedReadCount: Int,
    val positiveFictionSeedCount: Int = 0,
    val positiveNonFictionSeedCount: Int = 0,
)

/**
 * Shared collaborative-filtering scorer computed once per library state (pure JVM).
 *
 * General algorithmic upgrades:
 * - Centered Glicko z-score deadzone with `FRESH_SLATE` cold-start guard (`comparisonCount == 0`
 *   or `stdDev < 25` retains mild positive `0.35` weight so unduelled shelves never collapse).
 * - `CURRENTLY_READING` cold-start fallback only (`< 5` READ books) and NEVER eligible for
 *   `"Because you liked"` reasons.
 * - Strict reason attribution gate: same macro-genre, strong rating, `edgeWeight >= 0.25`,
 *   and minimum contribution threshold.
 * - Sublinear per-author seed saturation (`m^(-0.75)`) using resolved canonical authors.
 * - Per-macro-genre L2 seed normalization + positive-only CF scale calibration.
 * - Runtime hubness damping (`TasteGraph.hubDampingOf`) + cross-macro-genre damping (`0.25x`).
 * - LSGRec high-precision negative propagation along top-12 neighbors of DNF/low-rated seeds.
 */
object CfScorer {

    private const val CROSS_MACRO_DAMP = 0.25
    private const val MIN_REASON_EDGE_WEIGHT = 0.25
    private const val NEGATIVE_TOP_K_NEIGHBORS = 12
    private const val MIN_NEGATIVE_EDGE_WEIGHT = 0.20

    private data class PositiveSeed(
        val nodeIdx: Int,
        var weight: Double,
        val title: String,
        val canonicalAuthorKey: String,
        val isNonFiction: Boolean,
        val eligibleForReason: Boolean,
    )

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
        val ownedIndices = HashSet<Int>(books.size * 2)

        for (book in books) {
            val nodeIdx = cachedMatches[book.id] ?: graph.matchBook(book)
            matched[book.id] = nodeIdx
            if (nodeIdx >= 0) ownedIndices.add(nodeIdx)
        }

        val resolvedAuthors = SignedPreferenceModel.resolveBookAuthors(books, graph, matched)
        val readBooks = books.filter { it.status == ReadingStatus.READ }
        val rankedReadCount = readBooks.count { it.comparisonCount > 0 }
        val meanRating = if (readBooks.isNotEmpty()) readBooks.map { it.rating }.average() else 1500.0
        val stdDev = computeStdDev(readBooks.map { it.rating }, meanRating)
        // FRESH_SLATE cold-start guard: only enable centered z-deadzone when differentiated ratings exist
        val hasDifferentiatedRatings = rankedReadCount > 0 && stdDev >= 25.0

        val positiveSeeds = ArrayList<PositiveSeed>()
        val negativeSeeds = ArrayList<Pair<Int, Double>>()
        val currentlyReadingMatched = ArrayList<Pair<Book, Int>>()
        var matchedReadBookCount = 0

        for (book in books) {
            val nodeIdx = matched[book.id] ?: -1
            if (nodeIdx < 0) continue
            val node = graph.nodeAt(nodeIdx)
            val resolved = resolvedAuthors[book.id].orEmpty().ifEmpty { BookTextMatcher.splitAuthors(book.author) }
            val primaryAuthorKey = resolved.firstOrNull()?.let { BookTextMatcher.normalizeAuthorKey(it) }
                ?: BookTextMatcher.normalizeAuthorKey(node.author)

            when (book.status) {
                ReadingStatus.READ -> {
                    matchedReadBookCount++
                    var posWeight = 0.0
                    var negWeight = 0.0
                    var reasonEligible = false

                    if (hasDifferentiatedRatings) {
                        if (book.comparisonCount > 0) {
                            val z = ((book.rating - meanRating) / 130.0).coerceIn(-2.0, 2.2)
                            val confidence = (1.0 - (book.ratingDeviation / 420.0)).coerceIn(0.35, 1.0)
                            when {
                                z >= 0.05 -> {
                                    posWeight = (0.25 + 0.75 * z) * confidence
                                    reasonEligible = book.rating >= meanRating + 30.0
                                }
                                z <= -0.45 -> {
                                    negWeight = abs(z) * 0.45 * confidence
                                }
                            }
                        } else if (book.starRating != null) {
                            val starZ = (book.starRating - 3.0) * 0.5
                            when {
                                starZ >= 0.05 -> {
                                    posWeight = (0.25 + 0.55 * starZ) * 0.70
                                    reasonEligible = book.starRating >= 4.0 && rankedReadCount < 3
                                }
                                starZ <= -0.5 -> {
                                    negWeight = abs(starZ) * 0.45
                                }
                            }
                        } else {
                            // Unduelled READ book on an otherwise duelled shelf: mild positive, no reason attribution
                            posWeight = 0.25
                            reasonEligible = rankedReadCount < 3
                        }
                    } else {
                        // FRESH_SLATE / cold-start / single-book shelf: keep positive seeds alive!
                        if (book.starRating != null) {
                            val starZ = (book.starRating - 3.0) * 0.5
                            when {
                                book.starRating >= 3.5 -> {
                                    posWeight = 0.35 + 0.35 * starZ
                                    reasonEligible = book.starRating >= 4.0 || rankedReadCount < 3
                                }
                                book.starRating <= 2.0 -> {
                                    negWeight = 0.40
                                }
                                else -> {
                                    posWeight = 0.35
                                    reasonEligible = rankedReadCount < 3
                                }
                            }
                        } else {
                            posWeight = 0.35
                            reasonEligible = rankedReadCount < 3
                        }
                    }

                    if (posWeight > 0.0) {
                        positiveSeeds.add(
                            PositiveSeed(
                                nodeIdx = nodeIdx,
                                weight = posWeight,
                                title = book.title,
                                canonicalAuthorKey = primaryAuthorKey,
                                isNonFiction = node.isNonFiction,
                                eligibleForReason = reasonEligible,
                            ),
                        )
                    } else if (negWeight > 0.0) {
                        negativeSeeds.add(nodeIdx to negWeight)
                    }
                }
                ReadingStatus.DID_NOT_FINISH -> {
                    negativeSeeds.add(nodeIdx to 0.85)
                }
                ReadingStatus.CURRENTLY_READING -> {
                    currentlyReadingMatched.add(book to nodeIdx)
                }
                ReadingStatus.TO_READ -> Unit
            }
        }

        // CURRENTLY_READING cold-start fallback ONLY (< 5 READ books or 0 positive READ seeds), NEVER for reasons
        if (readBooks.size < 5 || positiveSeeds.isEmpty()) {
            for ((book, nodeIdx) in currentlyReadingMatched) {
                val node = graph.nodeAt(nodeIdx)
                val resolved = resolvedAuthors[book.id].orEmpty().ifEmpty { BookTextMatcher.splitAuthors(book.author) }
                val primaryAuthorKey = resolved.firstOrNull()?.let { BookTextMatcher.normalizeAuthorKey(it) }
                    ?: BookTextMatcher.normalizeAuthorKey(node.author)
                positiveSeeds.add(
                    PositiveSeed(
                        nodeIdx = nodeIdx,
                        weight = 0.15,
                        title = book.title,
                        canonicalAuthorKey = primaryAuthorKey,
                        isNonFiction = node.isNonFiction,
                        eligibleForReason = false,
                    ),
                )
            }
        }

        // Sublinear per-author seed saturation: m^(-0.75)
        if (positiveSeeds.size > 1) {
            val byAuthor = HashMap<String, MutableList<PositiveSeed>>(positiveSeeds.size)
            for (seed in positiveSeeds) {
                val key = seed.canonicalAuthorKey.ifBlank { "node:${seed.nodeIdx}" }
                byAuthor.getOrPut(key) { ArrayList(2) }.add(seed)
            }
            for (group in byAuthor.values) {
                if (group.size > 1) {
                    group.sortByDescending { it.weight }
                    for (rank in group.indices) {
                        val m = (rank + 1).toDouble()
                        group[rank].weight *= m.pow(-0.75)
                    }
                }
            }
        }

        // Per-macro-genre L2 seed normalization (prevents dense Fiction shelves from swamping NF seeds)
        val ficSeeds = positiveSeeds.filter { !it.isNonFiction }
        val nfSeeds = positiveSeeds.filter { it.isNonFiction }

        fun normalizeStratum(stratum: List<PositiveSeed>) {
            if (stratum.isEmpty()) return
            var sqSum = 0.0
            for (s in stratum) sqSum += s.weight * s.weight
            val l2 = sqrt(sqSum).coerceAtLeast(1e-6)
            val confidence = sqrt(stratum.size.toDouble() / (stratum.size.toDouble() + 1.5))
            // Keep scale aligned with DiscoveryEngine's CF weight (~1.65x) across both small and large shelves
            val targetEnergy = confidence * 1.65
            val factor = targetEnergy / l2
            for (s in stratum) s.weight *= factor
        }
        normalizeStratum(ficSeeds)
        normalizeStratum(nfSeeds)

        val minReasonContrib = if (n < 50) 0.04 else 0.08

        for (seed in positiveSeeds) {
            val w = seed.weight
            graph.forEachNeighbor(seed.nodeIdx) { target, edgeWeight ->
                val targetIsNf = graph.nodeAt(target).isNonFiction
                val crossDamp = if (seed.isNonFiction != targetIsNf) CROSS_MACRO_DAMP else 1.0
                val hubDamp = graph.hubDampingOf(target)
                val contrib = w * edgeWeight * crossDamp * hubDamp
                scores[target] += contrib
                if (seed.eligibleForReason &&
                    seed.isNonFiction == targetIsNf &&
                    edgeWeight >= MIN_REASON_EDGE_WEIGHT &&
                    contrib >= minReasonContrib &&
                    contrib > bestSeedContrib[target]
                ) {
                    bestSeedContrib[target] = contrib
                    bestSeedTitle[target] = seed.title
                }
            }
        }

        // Positive-only CF macro-genre scale calibration when both macro-genres have >= 2 positive seeds
        if (ficSeeds.size >= 2 && nfSeeds.size >= 2 && n >= 50) {
            val ficTop = topPositiveMean(scores, graph, ownedIndices, wantNonFiction = false, topK = 12)
            val nfTop = topPositiveMean(scores, graph, ownedIndices, wantNonFiction = true, topK = 12)
            if (ficTop > 0.05 && nfTop > 0.02 && ficTop > nfTop) {
                val gate = (nfSeeds.size / 3.0).coerceIn(0.0, 1.0)
                val scale = (1.0 + gate * ((ficTop / nfTop) - 1.0)).coerceIn(1.0, 2.0)
                for (i in 0 until n) {
                    if (scores[i] > 0.0 && graph.nodeAt(i).isNonFiction) {
                        scores[i] *= scale
                    }
                }
            } else if (nfTop > 0.05 && ficTop > 0.02 && nfTop > ficTop) {
                val gate = (ficSeeds.size / 3.0).coerceIn(0.0, 1.0)
                val scale = (1.0 + gate * ((nfTop / ficTop) - 1.0)).coerceIn(1.0, 2.0)
                for (i in 0 until n) {
                    if (scores[i] > 0.0 && !graph.nodeAt(i).isNonFiction) {
                        scores[i] *= scale
                    }
                }
            }
        }

        // LSGRec high-precision negative propagation (top-12 strongest neighbors of each DNF/low-rated seed)
        if (negativeSeeds.isNotEmpty()) {
            val negNorm = 1.0 / sqrt(negativeSeeds.size.toDouble())
            val scratchTargets = IntArray(NEGATIVE_TOP_K_NEIGHBORS)
            val scratchWeights = DoubleArray(NEGATIVE_TOP_K_NEIGHBORS)
            for ((seedIdx, rawPenalty) in negativeSeeds) {
                val p = rawPenalty * negNorm
                var count = 0
                graph.forEachNeighbor(seedIdx) { target, edgeWeight ->
                    if (edgeWeight < MIN_NEGATIVE_EDGE_WEIGHT) return@forEachNeighbor
                    if (count < NEGATIVE_TOP_K_NEIGHBORS) {
                        scratchTargets[count] = target
                        scratchWeights[count] = edgeWeight
                        count++
                    } else {
                        // Replace minimum if larger
                        var minIdx = 0
                        for (k in 1 until NEGATIVE_TOP_K_NEIGHBORS) {
                            if (scratchWeights[k] < scratchWeights[minIdx]) minIdx = k
                        }
                        if (edgeWeight > scratchWeights[minIdx]) {
                            scratchTargets[minIdx] = target
                            scratchWeights[minIdx] = edgeWeight
                        }
                    }
                }
                for (k in 0 until count) {
                    val target = scratchTargets[k]
                    scores[target] -= p * scratchWeights[k]
                }
            }
        }

        return CfScoringResult(
            matchedNodeByBookId = matched,
            scores = scores,
            bestSeedTitle = bestSeedTitle,
            matchedReadCount = matchedReadBookCount,
            positiveFictionSeedCount = ficSeeds.size,
            positiveNonFictionSeedCount = nfSeeds.size,
        )
    }

    private fun topPositiveMean(
        scores: DoubleArray,
        graph: TasteGraph,
        ownedIndices: HashSet<Int>,
        wantNonFiction: Boolean,
        topK: Int,
    ): Double {
        val top = DoubleArray(topK)
        var filled = 0
        var minPos = 0
        for (i in scores.indices) {
            val s = scores[i]
            if (s <= 0.0 || i in ownedIndices) continue
            val node = graph.nodeAt(i)
            if (node.isNonFiction != wantNonFiction || node.isBoxSetOrNoise) continue
            if (filled < topK) {
                top[filled++] = s
                if (filled == topK) {
                    minPos = 0
                    for (k in 1 until topK) if (top[k] < top[minPos]) minPos = k
                }
            } else if (s > top[minPos]) {
                top[minPos] = s
                minPos = 0
                for (k in 1 until topK) if (top[k] < top[minPos]) minPos = k
            }
        }
        if (filled == 0) return 0.0
        var sum = 0.0
        for (k in 0 until filled) sum += top[k]
        return sum / filled
    }

    private fun computeStdDev(values: List<Double>, mean: Double): Double {
        if (values.size <= 1) return 0.0
        var acc = 0.0
        for (v in values) {
            val d = v - mean
            acc += d * d
        }
        return sqrt(acc / values.size)
    }
}
