package it.rfmariano.stet.domain.discovery

import it.rfmariano.stet.domain.preference.SignedPreferenceModel
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.DiscoveryFilter
import it.rfmariano.stet.model.DiscoveryRecommendation
import it.rfmariano.stet.model.ReadingStatus
import kotlin.math.ln

/**
 * Steck (RecSys 2018) KL-calibrated MMR diversity reranker and discovery feed filter (pure JVM).
 *
 * General upgrades:
 * - `NEW_AUTHORS` checks resolved canonical authors via `BookTextMatcher.isSameAuthor` (never bare
 *   surnames or narrator prefixes).
 * - `CLASSICS` enforces strict `firstPublishYear <= 1975` gate (`"classics"` tag never overrides
 *   post-1975 publication years).
 * - Steck KL-divergence calibration over user's macro-genre share (`targetNonFictionShare`) with
 *   within-domain score normalization (Wang et al., RecSys 2023) so balanced shelves get proportional
 *   Fiction/NF while single-genre shelves remain pure.
 * - Strict `maxPerAuthor` enforcement (including `topKSingleAuthor=1` in top 5 and safe backfill
 *   never ignoring `maxPerAuthor` unless distinct authors are exhausted).
 * - Guaranteed monotonic `matchScore` presentation (0 percentage inversions).
 */
object DiversityReranker {

    const val CLASSICS_MAX_YEAR = 1975

    fun filterCandidates(
        candidates: List<DiscoveryRecommendation>,
        filter: DiscoveryFilter,
        libraryBooks: List<Book>,
        seriesGuard: SeriesGuard,
    ): List<DiscoveryRecommendation> {
        if (filter == DiscoveryFilter.ALL) return candidates

        val readAuthors = if (filter == DiscoveryFilter.NEW_AUTHORS) {
            val resolved = SignedPreferenceModel.resolveBookAuthors(libraryBooks)
            libraryBooks
                .filter { it.status != ReadingStatus.TO_READ }
                .flatMap { resolved[it.id].orEmpty().ifEmpty { BookTextMatcher.splitAuthors(it.author) } }
                .filter { it.isNotBlank() }
        } else {
            emptyList()
        }

        return candidates.filter { rec ->
            when (filter) {
                DiscoveryFilter.ALL -> true
                DiscoveryFilter.FICTION -> !rec.isNonFiction
                DiscoveryFilter.NON_FICTION -> rec.isNonFiction
                DiscoveryFilter.NEW_AUTHORS -> {
                    rec.author.isBlank() || readAuthors.none { ra -> BookTextMatcher.isSameAuthor(rec.author, ra) }
                }
                DiscoveryFilter.AWARD_WINNERS -> rec.isAwardWinner
                DiscoveryFilter.CLASSICS -> {
                    if (rec.firstPublishYear != 0) {
                        rec.firstPublishYear <= CLASSICS_MAX_YEAR
                    } else {
                        "classics" in rec.tags
                    }
                }
                DiscoveryFilter.SERIES_NEXT -> seriesGuard.isNextInstallment(rec.series, rec.seriesPosition, rec.cfNodeIndex)
            }
        }
    }

    fun selectDiverse(
        candidates: List<DiscoveryRecommendation>,
        limit: Int = 18,
        maxPerAuthor: Int = 2,
        lambda: Double = 0.70,
        targetNonFictionShare: Double? = null,
        calWeight: Double = 0.34,
        topKSingleAuthor: Int = 5,
        enforceMonotonicPresentation: Boolean = true,
    ): List<DiscoveryRecommendation> {
        if (candidates.isEmpty() || limit <= 0) return emptyList()
        if (candidates.size == 1) return candidates.take(limit)

        val n = candidates.size
        val authorKeys = Array(n) { BookTextMatcher.normalizeAuthorKey(candidates[it].author) }
        val seriesKeys = Array(n) { SeriesGuard.normalizeSeriesKey(candidates[it].series) }
        val tagSets = Array(n) { candidates[it].tags.toHashSet() }

        // Within-domain score normalization (Wang et al. 2023) when macro-genre calibration is active
        val normScores = computeNormalizedUtilities(candidates, targetNonFictionShare)
        val hasBothGenres = targetNonFictionShare != null &&
            candidates.any { it.isNonFiction } &&
            candidates.any { !it.isNonFiction }
        val useCal = hasBothGenres && calWeight > 0.0
        val pNf = (targetNonFictionShare ?: 0.5).coerceIn(0.02, 0.98)
        val pFic = 1.0 - pNf
        val effectiveCalWeight = if (useCal) calWeight else 0.0
        val effectiveRelWeight = 1.0 - effectiveCalWeight

        val targetCount = minOf(limit, n)
        val selectedIndices = IntArray(targetCount)
        var selectedCount = 0
        var selectedNfCount = 0
        val used = BooleanArray(n)
        val authorCounts = HashMap<String, Int>(limit * 2)
        val seriesCounts = HashMap<String, Int>(limit)

        fun pickBest(strictTopK: Boolean, strictSeries: Boolean, strictAuthorCap: Boolean): Int {
            var bestIdx = -1
            var bestObj = Double.NEGATIVE_INFINITY
            val nextTotal = (selectedCount + 1).toDouble()
            val authorCap = if (strictTopK && selectedCount < topKSingleAuthor) 1 else maxPerAuthor

            for (i in 0 until n) {
                if (used[i]) continue
                val ak = authorKeys[i]
                if (strictAuthorCap && ak.isNotEmpty() && (authorCounts[ak] ?: 0) >= authorCap) continue
                val sk = seriesKeys[i]
                if (strictSeries && sk.isNotEmpty() && (seriesCounts[sk] ?: 0) >= 1) continue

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

                val mmrTerm = lambda * normScores[i] - (1.0 - lambda) * maxSim
                val klPenalty = if (useCal) {
                    val nextNf = selectedNfCount + if (candidates[i].isNonFiction) 1 else 0
                    val qNf = nextNf / nextTotal
                    val qFic = 1.0 - qNf
                    // Steck (RecSys 2018) smoothed KL: q_tilde = (1 - alpha) * q + alpha * p
                    val alpha = 0.01
                    val qtNf = (1.0 - alpha) * qNf + alpha * pNf
                    val qtFic = (1.0 - alpha) * qFic + alpha * pFic
                    (pNf * ln(pNf / qtNf) + pFic * ln(pFic / qtFic)).coerceAtLeast(0.0)
                } else {
                    0.0
                }

                val obj = effectiveRelWeight * mmrTerm - effectiveCalWeight * klPenalty
                if (obj > bestObj) {
                    bestObj = obj
                    bestIdx = i
                }
            }
            return bestIdx
        }

        while (selectedCount < targetCount) {
            // Cascading constraint relaxation: NEVER ignore maxPerAuthor unless all distinct authors are exhausted
            var bestIdx = pickBest(strictTopK = true, strictSeries = true, strictAuthorCap = true)
            if (bestIdx < 0) bestIdx = pickBest(strictTopK = false, strictSeries = true, strictAuthorCap = true)
            if (bestIdx < 0) bestIdx = pickBest(strictTopK = false, strictSeries = false, strictAuthorCap = true)
            if (bestIdx < 0) bestIdx = pickBest(strictTopK = false, strictSeries = false, strictAuthorCap = false)
            if (bestIdx < 0) break

            used[bestIdx] = true
            selectedIndices[selectedCount++] = bestIdx
            if (candidates[bestIdx].isNonFiction) selectedNfCount++
            val ak = authorKeys[bestIdx]
            if (ak.isNotEmpty()) authorCounts[ak] = (authorCounts[ak] ?: 0) + 1
            val sk = seriesKeys[bestIdx]
            if (sk.isNotEmpty()) seriesCounts[sk] = (seriesCounts[sk] ?: 0) + 1
        }

        val chosen = ArrayList<DiscoveryRecommendation>(selectedCount)
        for (s in 0 until selectedCount) {
            chosen.add(candidates[selectedIndices[s]])
        }
        if (!enforceMonotonicPresentation || chosen.size <= 1) {
            return chosen
        }
        return orderMonotonically(chosen, topKSingleAuthor = minOf(topKSingleAuthor, chosen.size))
    }

    /**
     * Sorts the selected diverse slate monotonically by `rawScore` descending while keeping
     * top-K single-author diversity intact, and guarantees `rec[i].matchScore >= rec[i+1].matchScore`.
     */
    private fun orderMonotonically(
        chosen: List<DiscoveryRecommendation>,
        topKSingleAuthor: Int,
    ): List<DiscoveryRecommendation> {
        val sorted = chosen.sortedWith(
            compareByDescending<DiscoveryRecommendation> { it.rawScore }
                .thenByDescending { it.matchScore },
        ).toMutableList()

        // Preserve top-K distinct authors without breaking relevance order
        if (topKSingleAuthor > 1 && sorted.size > topKSingleAuthor) {
            val seenTop = HashSet<String>(topKSingleAuthor * 2)
            var i = 0
            while (i < topKSingleAuthor && i < sorted.size) {
                val ak = BookTextMatcher.normalizeAuthorKey(sorted[i].author)
                if (ak.isNotEmpty() && !seenTop.add(ak)) {
                    // Find earliest item at or after topKSingleAuthor with an unseen author
                    val swapIdx = (topKSingleAuthor until sorted.size).firstOrNull { j ->
                        val jak = BookTextMatcher.normalizeAuthorKey(sorted[j].author)
                        jak.isEmpty() || jak !in seenTop
                    }
                    if (swapIdx != null) {
                        val deferred = sorted.removeAt(i)
                        sorted.add(swapIdx, deferred)
                        continue
                    }
                }
                i++
            }
        }

        // Enforce strict non-increasing matchScore (eliminates any 1-2 pt bump from top-K author deferral)
        val out = ArrayList<DiscoveryRecommendation>(sorted.size)
        var ceiling = 99
        for (rec in sorted) {
            val clamped = minOf(rec.matchScore, ceiling)
            out.add(if (clamped == rec.matchScore) rec else rec.copy(matchScore = clamped))
            ceiling = clamped
        }
        return out
    }

    private fun computeNormalizedUtilities(
        candidates: List<DiscoveryRecommendation>,
        targetNonFictionShare: Double?,
    ): DoubleArray {
        val n = candidates.size
        val out = DoubleArray(n)
        // Only normalize within each macro-genre separately for mixed-genre shelves (0.15..0.85);
        // pure single-genre shelves use global normalization so the unread macro-genre is never lifted to 1.0!
        if (targetNonFictionShare == null || targetNonFictionShare !in 0.15..0.85) {
            normalizeSubset(candidates, out) { true }
            return out
        }
        val hasFic = candidates.any { !it.isNonFiction }
        val hasNf = candidates.any { it.isNonFiction }
        if (!hasFic || !hasNf) {
            normalizeSubset(candidates, out) { true }
            return out
        }
        normalizeSubset(candidates, out) { !it.isNonFiction }
        normalizeSubset(candidates, out) { it.isNonFiction }

        // Quality floor (Wang et al., RecSys 2023): if one macro-genre has genuinely poor max raw score,
        // dampen its normalized utility so terrible matches never override strong picks.
        val maxFic = candidates.filter { !it.isNonFiction }.maxOf { it.rawScore }
        val maxNf = candidates.filter { it.isNonFiction }.maxOf { it.rawScore }
        if (maxNf < 0.0 && maxFic > 0.25) {
            for (i in 0 until n) if (candidates[i].isNonFiction) out[i] *= 0.45
        } else if (maxFic < 0.0 && maxNf > 0.25) {
            for (i in 0 until n) if (!candidates[i].isNonFiction) out[i] *= 0.45
        }
        return out
    }

    private inline fun normalizeSubset(
        candidates: List<DiscoveryRecommendation>,
        out: DoubleArray,
        predicate: (DiscoveryRecommendation) -> Boolean,
    ) {
        var minRaw = Double.POSITIVE_INFINITY
        var maxRaw = Double.NEGATIVE_INFINITY
        for (c in candidates) {
            if (!predicate(c)) continue
            if (c.rawScore < minRaw) minRaw = c.rawScore
            if (c.rawScore > maxRaw) maxRaw = c.rawScore
        }
        if (maxRaw == Double.NEGATIVE_INFINITY) return
        val span = maxRaw - minRaw
        for (i in candidates.indices) {
            if (!predicate(candidates[i])) continue
            out[i] = if (span < 1e-6) 1.0 else ((candidates[i].rawScore - minRaw) / span).coerceIn(0.0, 1.0)
        }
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
