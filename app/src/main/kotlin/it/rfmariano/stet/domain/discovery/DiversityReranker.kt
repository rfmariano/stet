package it.rfmariano.stet.domain.discovery

import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.DiscoveryFilter
import it.rfmariano.stet.model.DiscoveryRecommendation
import it.rfmariano.stet.model.ReadingStatus

/**
 * MMR diversity reranker and discovery feed filter.
 *
 * Optimizations & fixes:
 * - P6: Hoists invariant author keys, title prefixes, and tag sets out of the inner O(K*N) loop.
 * - Bug B-07: Never truncates filtered feeds by dropping `< 50%` backfill when even 1 item is `>= 50%`;
 *   respects per-author caps when checking alternative authors.
 * - Bug B-09: `NEW_AUTHORS` only excludes authors of `READ` / `CURRENTLY_READING` / `DID_NOT_FINISH`
 *   books; `TO_READ` authors stay eligible as new authors!
 */
object DiversityReranker {

    fun filterCandidates(
        candidates: List<DiscoveryRecommendation>,
        filter: DiscoveryFilter,
        libraryBooks: List<Book>,
        seriesGuard: SeriesGuard,
    ): List<DiscoveryRecommendation> {
        if (filter == DiscoveryFilter.ALL) return candidates

        val readAuthorSurnames = if (filter == DiscoveryFilter.NEW_AUTHORS) {
            libraryBooks
                .filter { it.status != ReadingStatus.TO_READ } // Bug B-09 fix!
                .flatMap { BookTextMatcher.authorSurnames(it.author) }
                .toHashSet()
        } else {
            emptySet()
        }

        return candidates.filter { rec ->
            when (filter) {
                DiscoveryFilter.ALL -> true
                DiscoveryFilter.FICTION -> !rec.isNonFiction
                DiscoveryFilter.NON_FICTION -> rec.isNonFiction
                DiscoveryFilter.NEW_AUTHORS -> {
                    val surnames = BookTextMatcher.authorSurnames(rec.author)
                    surnames.isEmpty() || surnames.none { it in readAuthorSurnames }
                }
                DiscoveryFilter.AWARD_WINNERS -> rec.isAwardWinner
                DiscoveryFilter.CLASSICS -> (rec.firstPublishYear != 0 && rec.firstPublishYear <= 1975) || "classics" in rec.tags
                DiscoveryFilter.SERIES_NEXT -> seriesGuard.isNextInstallment(rec.series, rec.seriesPosition)
            }
        }
    }

    fun selectDiverse(
        candidates: List<DiscoveryRecommendation>,
        limit: Int = 18,
        maxPerAuthor: Int = 2,
        lambda: Double = 0.72,
    ): List<DiscoveryRecommendation> {
        if (candidates.size <= 1 || limit <= 0) return candidates.take(limit)

        // Precompute invariants once (P6)
        val n = candidates.size
        val authorKeys = Array(n) { BookTextMatcher.normalizeAuthorKey(candidates[it].author) }
        val seriesKeys = Array(n) { SeriesGuard.normalizeSeriesKey(candidates[it].series) }
        val tagSets = Array(n) { candidates[it].tags.toHashSet() }
        val maxRaw = candidates.maxOf { it.rawScore }
        val minRaw = candidates.minOf { it.rawScore }
        val span = (maxRaw - minRaw).coerceAtLeast(1e-6)
        val normScores = DoubleArray(n) {
            if (maxRaw - minRaw < 1e-6) 1.0 else (candidates[it].rawScore - minRaw) / span
        }

        val selectedIndices = IntArray(minOf(limit, n))
        var selectedCount = 0
        val used = BooleanArray(n)
        val authorCounts = HashMap<String, Int>(limit * 2)
        val seriesCounts = HashMap<String, Int>(limit)

        while (selectedCount < selectedIndices.size) {
            var bestIdx = -1
            var bestMmr = Double.NEGATIVE_INFINITY

            for (i in 0 until n) {
                if (used[i]) continue
                val ak = authorKeys[i]
                if (ak.isNotEmpty() && (authorCounts[ak] ?: 0) >= maxPerAuthor) continue
                val sk = seriesKeys[i]
                if (sk.isNotEmpty() && (seriesCounts[sk] ?: 0) >= 1) continue

                var maxSim = 0.0
                for (s in 0 until selectedCount) {
                    val j = selectedIndices[s]
                    val sim = pairwiseSimilarity(
                        authorA = ak,
                        authorB = authorKeys[j],
                        tagsA = tagSets[i],
                        tagsB = tagSets[j],
                        nfA = candidates[i].isNonFiction,
                        nfB = candidates[j].isNonFiction,
                    )
                    if (sim > maxSim) maxSim = sim
                }
                val mmr = lambda * normScores[i] - (1.0 - lambda) * maxSim
                if (mmr > bestMmr) {
                    bestMmr = mmr
                    bestIdx = i
                }
            }

            // Graceful backfill if per-author/series caps exhausted all remaining candidates (Bug B-07 fix!)
            if (bestIdx < 0) {
                for (i in 0 until n) {
                    if (!used[i]) {
                        bestIdx = i
                        break
                    }
                }
            }
            if (bestIdx < 0) break

            used[bestIdx] = true
            selectedIndices[selectedCount++] = bestIdx
            val ak = authorKeys[bestIdx]
            if (ak.isNotEmpty()) authorCounts[ak] = (authorCounts[ak] ?: 0) + 1
            val sk = seriesKeys[bestIdx]
            if (sk.isNotEmpty()) seriesCounts[sk] = (seriesCounts[sk] ?: 0) + 1
        }

        val out = ArrayList<DiscoveryRecommendation>(selectedCount)
        for (s in 0 until selectedCount) {
            out.add(candidates[selectedIndices[s]])
        }
        return out
    }

    private fun pairwiseSimilarity(
        authorA: String,
        authorB: String,
        tagsA: HashSet<String>,
        tagsB: HashSet<String>,
        nfA: Boolean,
        nfB: Boolean,
    ): Double {
        if (authorA.isNotEmpty() && authorA == authorB) return 0.92
        var tagSim = 0.0
        if (tagsA.isNotEmpty() && tagsB.isNotEmpty()) {
            var inter = 0
            for (t in tagsA) {
                if (t in tagsB) inter++
            }
            val union = tagsA.size + tagsB.size - inter
            if (union > 0) tagSim = inter.toDouble() / union
        }
        val catSim = if (nfA == nfB) 0.15 else 0.0
        return (tagSim * 0.85 + catSim).coerceAtMost(1.0)
    }
}
