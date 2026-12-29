package it.rfmariano.stet.domain.planner

import it.rfmariano.stet.domain.discovery.CfScoringResult
import it.rfmariano.stet.domain.discovery.DiscoveryEngine
import it.rfmariano.stet.domain.discovery.SeriesGuard
import it.rfmariano.stet.domain.graph.TasteGraph
import it.rfmariano.stet.domain.preference.SignedPreferenceModel
import it.rfmariano.stet.domain.preference.ThemeTaxonomy
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.DiscoveryFilter
import it.rfmariano.stet.model.DismissedRecommendation
import it.rfmariano.stet.model.ReadingPlan
import it.rfmariano.stet.model.ReadingPlanConfig
import it.rfmariano.stet.model.ReadingPlanItem
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * CSP + Simulated Annealing Reading Plan Builder.
 *
 * Fixes:
 * - Bug B-10: Normalizes TBR and CF candidate affinities onto the exact same `[0.0, 1.0]` scale
 *   before Simulated Annealing so TBR shelf books compete fairly against CF picks.
 * - S5: Eliminates redundant triple re-filtering.
 * - S1: Pruned unused ReadingPlanItem/ReadingPlan fields.
 * - Reuses `SeriesGuard` and `ThemeTaxonomy`.
 */
object ReadingPlanBuilder {

    fun buildPlan(
        config: ReadingPlanConfig,
        books: List<Book>,
        graph: TasteGraph?,
        cfResult: CfScoringResult?,
        preferenceModel: SignedPreferenceModel,
        dismissals: List<DismissedRecommendation> = emptyList(),
        seed: Long = 42L,
    ): ReadingPlan {
        val targetCount = config.count.coerceIn(1, 20)
        val seriesGuard = SeriesGuard.fromLibrary(books, graph, cfResult?.matchedNodeByBookId.orEmpty())

        val pool = ArrayList<ReadingPlanItem>()
        val seenKeys = HashSet<String>()

        // 1. Collect TBR and CF candidates on their shared raw score scale, then normalize jointly
        // onto a single unified [0.35 .. 1.0] affinity scale (Bug B-10 fix!).
        val rawPool = ArrayList<Pair<ReadingPlanItem, Double>>()

        if (config.includeTbr) {
            val tbrRanked = DiscoveryEngine.rankToReadBacklog(books, graph, cfResult, preferenceModel)
            for (entry in tbrRanked) {
                val b = entry.book
                val nodeIdx = cfResult?.matchedNodeByBookId?.get(b.id) ?: graph?.matchBook(b) ?: -1
                val node = if (nodeIdx >= 0 && graph != null) graph.nodeAt(nodeIdx) else null
                val series = node?.series.orEmpty()
                val seriesPos = node?.seriesPosition ?: 0.0
                if (config.enforceSeriesOrder && !seriesGuard.isAllowed(series, seriesPos)) continue

                val key = DiscoveryEngine.canonicalDedupKey(b.title, b.author)
                if (!seenKeys.add(key)) continue

                val tags = LinkedHashSet<String>()
                b.tags.forEach { tags.add(ThemeTaxonomy.normalizeTag(it)) }
                if (nodeIdx >= 0 && graph != null) graph.forEachTag(nodeIdx) { tags.add(it) }
                val isNf = node?.isNonFiction ?: ThemeTaxonomy.inferIsNonFiction(tags, b.title)
                val year = b.firstPublishYear.takeIf { it != 0 } ?: (node?.firstPublishYear ?: 0)
                val nextBonus = if (seriesGuard.isNextInstallment(series, seriesPos)) 0.35 else 0.0
                val cover = b.coverUrlOverride.ifBlank {
                    if (b.isbn.isNotBlank()) "https://covers.openlibrary.org/b/isbn/${b.isbn}-L.jpg?default=false" else ""
                }

                rawPool.add(
                    ReadingPlanItem(
                        title = b.title,
                        author = b.author,
                        isbn = b.isbn,
                        coverUrl = cover,
                        isFromTbr = true,
                        bookId = b.id,
                        isNonFiction = isNf,
                        isAwardWinner = node?.isAwardWinner ?: false,
                        country = node?.country.orEmpty(),
                        firstPublishYear = year,
                        series = series,
                        seriesPosition = seriesPos,
                        tags = tags.toList(),
                        affinityScore = 0.0,
                        reason = entry.reason,
                    ) to (entry.score + nextBonus),
                )
            }
        }

        if (graph != null && cfResult != null) {
            val ficPicks = DiscoveryEngine.generateGraphRecommendations(
                books = books,
                graph = graph,
                cfResult = cfResult,
                preferenceModel = preferenceModel,
                dismissals = dismissals,
                filter = DiscoveryFilter.FICTION,
                limit = maxOf(targetCount * 3, 24),
            )
            val nfPicks = DiscoveryEngine.generateGraphRecommendations(
                books = books,
                graph = graph,
                cfResult = cfResult,
                preferenceModel = preferenceModel,
                dismissals = dismissals,
                filter = DiscoveryFilter.NON_FICTION,
                limit = maxOf(targetCount * 3, 24),
            )
            val allGraphPicks = (ficPicks + nfPicks).distinctBy { it.id }

            for (rec in allGraphPicks) {
                if (config.enforceSeriesOrder && !seriesGuard.isAllowed(rec.series, rec.seriesPosition)) continue
                val key = DiscoveryEngine.canonicalDedupKey(rec.title, rec.author)
                if (!seenKeys.add(key)) continue
                rawPool.add(
                    ReadingPlanItem(
                        title = rec.title,
                        author = rec.author,
                        isbn = rec.isbn,
                        coverUrl = rec.coverUrl,
                        isFromTbr = false,
                        bookId = null,
                        isNonFiction = rec.isNonFiction,
                        isAwardWinner = rec.isAwardWinner,
                        country = rec.country,
                        firstPublishYear = rec.firstPublishYear,
                        series = rec.series,
                        seriesPosition = rec.seriesPosition,
                        tags = rec.tags,
                        affinityScore = 0.0,
                        reason = rec.reason,
                    ) to rec.rawScore,
                )
            }
        }

        if (rawPool.isNotEmpty()) {
            val globalMin = rawPool.minOf { it.second }
            val globalMax = rawPool.maxOf { it.second }
            val span = (globalMax - globalMin).coerceAtLeast(1e-6)
            for ((item, rawScore) in rawPool) {
                val baseNorm = if (globalMax - globalMin < 1e-6) {
                    0.75
                } else {
                    0.35 + 0.65 * ((rawScore - globalMin) / span).coerceIn(0.0, 1.0)
                }
                val unified = (baseNorm + if (item.isFromTbr) 0.05 else 0.0).coerceAtMost(1.0)
                pool.add(item.copy(affinityScore = unified))
            }
        }

        if (pool.isEmpty()) {
            return ReadingPlan(
                items = emptyList(),
                fictionCount = 0,
                nonFictionCount = 0,
                tbrCount = 0,
                awardWinnerCount = 0,
                distinctCountries = 0,
                distinctEras = 0,
            )
        }

        val k = minOf(targetCount, pool.size)
        val poolArray = pool.sortedByDescending { it.affinityScore }.take(maxOf(k * 6, 48)).toTypedArray()
        val m = poolArray.size
        val authorKeys = Array(m) { BookTextMatcher.normalizeAuthorKey(poolArray[it].author) }
        val seriesKeys = Array(m) { SeriesGuard.normalizeSeriesKey(poolArray[it].series) }
        val eras = Array(m) { ThemeTaxonomy.eraBucket(poolArray[it].firstPublishYear) }
        val targetFictionCount = (k * config.targetFictionRatio).roundToInt().coerceIn(0, k)

        // Greedy CSP-aware initialization
        val current = IntArray(k)
        val inPlan = BooleanArray(m)
        val initAuthors = HashMap<String, Int>()
        var filled = 0
        for (idx in 0 until m) {
            if (filled == k) break
            val ak = authorKeys[idx]
            if (ak.isNotEmpty() && (initAuthors[ak] ?: 0) >= config.maxPerAuthor) continue
            current[filled++] = idx
            inPlan[idx] = true
            if (ak.isNotEmpty()) initAuthors[ak] = (initAuthors[ak] ?: 0) + 1
        }
        // Fallback fill if maxPerAuthor prevented reaching k
        for (idx in 0 until m) {
            if (filled == k) break
            if (!inPlan[idx]) {
                current[filled++] = idx
                inPlan[idx] = true
            }
        }

        // Reusable scratch structures to avoid 2,250+ collection allocations during SA
        val authors = HashMap<String, Int>(k * 2)
        val seriesSet = HashSet<String>(k * 2)
        val countries = HashSet<String>(k * 2)
        val eraSet = HashSet<String>(k * 2)
        val tagSet = HashSet<String>(k * 4)

        fun evaluate(indices: IntArray): Double {
            var affinitySum = 0.0
            var fictionCount = 0
            var awardCount = 0
            var tbrCount = 0
            authors.clear()
            seriesSet.clear()
            countries.clear()
            eraSet.clear()
            tagSet.clear()
            var authorViolation = 0
            var seriesViolation = 0

            for (pos in 0 until k) {
                val i = indices[pos]
                val item = poolArray[i]
                affinitySum += item.affinityScore
                if (!item.isNonFiction) fictionCount++
                if (item.isAwardWinner) awardCount++
                if (item.isFromTbr) tbrCount++

                val ak = authorKeys[i]
                if (ak.isNotEmpty()) {
                    val c = (authors[ak] ?: 0) + 1
                    authors[ak] = c
                    if (c > config.maxPerAuthor) authorViolation++
                }
                val sk = seriesKeys[i]
                if (sk.isNotEmpty() && !seriesSet.add(sk)) seriesViolation++
                if (item.country.isNotEmpty()) countries.add(item.country)
                if (eras[i].isNotEmpty()) eraSet.add(eras[i])
                for (t in item.tags) tagSet.add(t)
            }

            val avgAffinity = affinitySum / k
            val ficPenalty = abs(fictionCount - targetFictionCount) * 0.45
            val awardPenalty = (config.minAwardWinners - awardCount).coerceAtLeast(0) * 0.42
            val constraintPenalty = authorViolation * 2.5 + seriesViolation * 1.2
            val countryBonus = if (config.preferDiverseCountries) (countries.size.toDouble() / k) * 0.25 else 0.0
            val eraBonus = if (config.preferDiverseEras) (eraSet.size.toDouble() / k) * 0.20 else 0.0
            val tagBonus = (tagSet.size.toDouble() / (k * 2.5)).coerceAtMost(1.0) * 0.18
            val tbrBonus = if (config.includeTbr && tbrCount > 0) 0.06 else 0.0

            return avgAffinity + countryBonus + eraBonus + tagBonus + tbrBonus - ficPenalty - awardPenalty - constraintPenalty
        }

        // Simulated Annealing refinement
        var best = current.copyOf()
        var currentScore = evaluate(current)
        var bestScore = currentScore
        if (m > k) {
            val rng = Random(seed)
            val steps = 450
            for (step in 0 until steps) {
                val temp = 0.35 * (1.0 - step.toDouble() / steps).coerceAtLeast(0.02)
                val slot = rng.nextInt(k)
                var candidateIdx = rng.nextInt(m)
                var tries = 0
                while (inPlan[candidateIdx] && tries < 8) {
                    candidateIdx = rng.nextInt(m)
                    tries++
                }
                if (inPlan[candidateIdx]) continue

                val removedIdx = current[slot]
                current[slot] = candidateIdx
                val nextScore = evaluate(current)
                val delta = nextScore - currentScore
                if (delta >= 0.0 || rng.nextDouble() < exp(delta / temp)) {
                    inPlan[removedIdx] = false
                    inPlan[candidateIdx] = true
                    currentScore = nextScore
                    if (nextScore > bestScore) {
                        bestScore = nextScore
                        best = current.copyOf()
                    }
                } else {
                    current[slot] = removedIdx
                }
            }
        }

        // Order chosen items by affinity descending
        val chosen = best.map { poolArray[it] }.sortedByDescending { it.affinityScore }
        return ReadingPlan(
            items = chosen,
            fictionCount = chosen.count { !it.isNonFiction },
            nonFictionCount = chosen.count { it.isNonFiction },
            tbrCount = chosen.count { it.isFromTbr },
            awardWinnerCount = chosen.count { it.isAwardWinner },
            distinctCountries = chosen.mapNotNull { it.country.takeIf(String::isNotBlank) }.toSet().size,
            distinctEras = chosen.mapNotNull { ThemeTaxonomy.eraBucket(it.firstPublishYear).takeIf(String::isNotBlank) }.toSet().size,
        )
    }
}
