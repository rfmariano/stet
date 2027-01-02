package it.rfmariano.stet.domain.planner

import it.rfmariano.stet.domain.discovery.CfScoringResult
import it.rfmariano.stet.domain.discovery.DiscoveryEngine
import it.rfmariano.stet.domain.discovery.EditionLocalizer
import it.rfmariano.stet.domain.discovery.SeriesGuard
import it.rfmariano.stet.domain.graph.TasteGraph
import it.rfmariano.stet.domain.preference.SignedPreferenceModel
import it.rfmariano.stet.domain.preference.ThemeTaxonomy
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.domain.text.LanguageDetector
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.BookSourcePreference
import it.rfmariano.stet.model.DiscoveryFilter
import it.rfmariano.stet.model.DismissedRecommendation
import it.rfmariano.stet.model.LocalizedEdition
import it.rfmariano.stet.model.ReadingPlan
import it.rfmariano.stet.model.ReadingPlanConfig
import it.rfmariano.stet.model.ReadingPlanItem
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Hard-Constrained Partition-Quota Greedy + Constrained 1-Swap Local Search Reading Plan Builder.
 *
 * General upgrades:
 * - Hard DNF-author exclusion (`dnfRejectedAuthors`) on CF pool.
 * - Deduplicates TBR and CF works by BOTH `nodeIdx` AND `(title, author)` so multilingual duplicate
 *   TBR entries (e.g. two language editions of the same work) never appear twice.
 * - Stratified TBR / Fiction CF / Non-Fiction CF normalization onto calibrated affinity scales,
 *   guaranteeing balanced pool retention (never dropping TBR via a global `take(48)`).
 * - Partition-Quota Greedy initialization + Constrained 1-Swap Local Search (deterministic at
 *   `seed == 42L`; seeded `±0.04` affinity jitter when `seed != 42L` for fresh Regenerate plans).
 * - Metadata-aware diversity denominators so unmatched TBR items aren't penalized for empty country/year.
 */
object ReadingPlanBuilder {

    const val DEFAULT_SEED = 42L
    private const val REGENERATE_JITTER_AMPLITUDE = 0.04

    private data class CandidateEntry(
        val item: ReadingPlanItem,
        val rawScore: Double,
        val nodeIdx: Int,
    )

    fun buildPlan(
        config: ReadingPlanConfig,
        books: List<Book>,
        graph: TasteGraph?,
        cfResult: CfScoringResult?,
        preferenceModel: SignedPreferenceModel,
        dismissals: List<DismissedRecommendation> = emptyList(),
        seed: Long = DEFAULT_SEED,
        targetLanguage: String = "en",
        coverSource: BookSourcePreference = BookSourcePreference.OPEN_LIBRARY,
        localizedOverlay: Map<String, LocalizedEdition> = emptyMap(),
    ): ReadingPlan {
        val targetCount = config.count.coerceIn(1, 20)
        val matched = cfResult?.matchedNodeByBookId.orEmpty()
        val seriesGuard = SeriesGuard.fromLibrary(books, graph, matched)
        val resolvedAuthors = SignedPreferenceModel.resolveBookAuthors(books, graph, matched)
        val rejectedAuthors = SignedPreferenceModel.dnfRejectedAuthors(books, resolvedAuthors)
        val preferredLangs = LanguageDetector.inferUserProfile(books).preferredLanguages
            .map { it.lowercase().take(2) }.toHashSet()

        val seenKeys = HashSet<String>()
        val seenNodeIndices = HashSet<Int>()
        val seenTitleAuthors = ArrayList<Pair<String, String>>()

        fun tryMarkUnique(title: String, author: String, nodeIdx: Int): Boolean {
            if (nodeIdx >= 0 && nodeIdx in seenNodeIndices) return false
            val key = DiscoveryEngine.canonicalDedupKey(title, author)
            if (key in seenKeys) return false
            if (seenTitleAuthors.any { (t, a) ->
                    BookTextMatcher.isSameAuthor(a, author) && BookTextMatcher.isSameWorkTitle(t, title)
                }
            ) {
                return false
            }
            if (nodeIdx >= 0) seenNodeIndices.add(nodeIdx)
            seenKeys.add(key)
            seenTitleAuthors.add(title to author)
            return true
        }

        val tbrStratum = ArrayList<CandidateEntry>()
        val ficStratum = ArrayList<CandidateEntry>()
        val nfStratum = ArrayList<CandidateEntry>()

        // 1. Collect TBR candidates (with nodeIdx + title/author dedup!)
        if (config.includeTbr) {
            val tbrRanked = DiscoveryEngine.rankToReadBacklog(books, graph, cfResult, preferenceModel)
            for (entry in tbrRanked) {
                val b = entry.book
                val nodeIdx = matched[b.id] ?: graph?.matchBook(b) ?: -1
                val node = if (nodeIdx >= 0 && graph != null) graph.nodeAt(nodeIdx) else null
                val series = node?.series.orEmpty()
                val seriesPos = node?.seriesPosition ?: 0.0
                if (config.enforceSeriesOrder && !seriesGuard.isAllowed(series, seriesPos, nodeIdx)) continue
                if (!tryMarkUnique(b.title, b.author, nodeIdx)) continue

                val tags = LinkedHashSet<String>()
                ThemeTaxonomy.canonicalizeTags(b.tags).forEach { tags.add(it) }
                if (nodeIdx >= 0 && graph != null) graph.forEachTag(nodeIdx) { tags.add(it) }
                val isNf = node?.isNonFiction ?: ThemeTaxonomy.inferIsNonFiction(b.tags, b.title)
                val year = b.firstPublishYear.takeIf { it != 0 } ?: (node?.firstPublishYear ?: 0)
                val nextBonus = if (seriesGuard.isNextInstallment(series, seriesPos, nodeIdx)) 0.35 else 0.0
                val cover = if (coverSource == BookSourcePreference.NONE) {
                    ""
                } else {
                    b.coverUrlOverride.ifBlank {
                        DiscoveryEngine.initialGraphCoverUrl(
                            isbn = b.isbn,
                            targetLanguage = b.language.ifBlank { targetLanguage },
                            coverSource = coverSource,
                            coverId = node?.coverId ?: -1,
                        )
                    }
                }
                val effPos = seriesGuard.effectivePosition(seriesPos, nodeIdx)
                val canonicalAuthor = resolvedAuthors[b.id]?.firstOrNull()?.takeIf { it.isNotBlank() } ?: b.author

                tbrStratum.add(
                    CandidateEntry(
                        item = ReadingPlanItem(
                            title = b.title,
                            author = canonicalAuthor,
                            isbn = b.isbn,
                            coverUrl = cover,
                            isFromTbr = true,
                            bookId = b.id,
                            isNonFiction = isNf,
                            isAwardWinner = node?.isAwardWinner ?: false,
                            country = node?.country.orEmpty(),
                            firstPublishYear = year,
                            series = series,
                            seriesPosition = effPos,
                            tags = tags.toList(),
                            affinityScore = 0.0,
                            reason = entry.reason,
                            reasonSpec = entry.reasonSpec,
                            workKey = b.workKey.ifBlank { node?.workKey.orEmpty() },
                            language = b.language,
                        ),
                        rawScore = entry.score + nextBonus,
                        nodeIdx = nodeIdx,
                    ),
                )
            }
        }

        // 2. Collect Fiction & Non-Fiction CF candidates (hard DNF-author veto!)
        if (graph != null && cfResult != null) {
            val perStratumFetch = maxOf(targetCount * 4, 28)
            val ficPicks = DiscoveryEngine.generateGraphRecommendations(
                books = books,
                graph = graph,
                cfResult = cfResult,
                preferenceModel = preferenceModel,
                dismissals = dismissals,
                filter = DiscoveryFilter.FICTION,
                limit = perStratumFetch,
                targetLanguage = targetLanguage,
                coverSource = coverSource,
            )
            val nfPicks = DiscoveryEngine.generateGraphRecommendations(
                books = books,
                graph = graph,
                cfResult = cfResult,
                preferenceModel = preferenceModel,
                dismissals = dismissals,
                filter = DiscoveryFilter.NON_FICTION,
                limit = perStratumFetch,
                targetLanguage = targetLanguage,
                coverSource = coverSource,
            )

            fun addCfPick(rawRec: it.rfmariano.stet.model.DiscoveryRecommendation, isNf: Boolean, dest: ArrayList<CandidateEntry>) {
                val wkKey = BookTextMatcher.normalizeWorkKey(rawRec.workKey)
                val overlay = localizedOverlay[wkKey]
                    ?: localizedOverlay[DiscoveryEngine.canonicalDedupKey(rawRec.title, rawRec.author)]
                val rec = if (overlay != null) {
                    EditionLocalizer.applyLocalizedEdition(rawRec, overlay, targetLanguage)
                } else {
                    rawRec
                }
                if (SignedPreferenceModel.isAuthorRejected(rec.author, rejectedAuthors)) return
                if (config.enforceSeriesOrder && !seriesGuard.isAllowed(rec.series, rec.seriesPosition, rec.cfNodeIndex)) return
                if (!tryMarkUnique(rec.title, rec.author, rec.cfNodeIndex)) return
                val cover = if (coverSource == BookSourcePreference.NONE) "" else rec.coverUrl
                dest.add(
                    CandidateEntry(
                        item = ReadingPlanItem(
                            title = rec.title,
                            author = rec.author,
                            isbn = rec.isbn,
                            coverUrl = cover,
                            isFromTbr = false,
                            bookId = null,
                            isNonFiction = isNf,
                            isAwardWinner = rec.isAwardWinner,
                            country = rec.country,
                            firstPublishYear = rec.firstPublishYear,
                            series = rec.series,
                            seriesPosition = rec.seriesPosition,
                            tags = rec.tags,
                            affinityScore = 0.0,
                            reason = rec.reason,
                            reasonSpec = rec.reasonSpec,
                            workKey = rec.workKey,
                            language = rec.language,
                        ),
                        rawScore = rec.rawScore,
                        nodeIdx = rec.cfNodeIndex,
                    ),
                )
            }

            for (rec in ficPicks) addCfPick(rec, isNf = false, dest = ficStratum)
            for (rec in nfPicks) addCfPick(rec, isNf = true, dest = nfStratum)
        }

        // 3. Stratified affinity normalization + guaranteed per-stratum pool retention
        val poolLimitPerStratum = maxOf(targetCount * 3, 24)
        val normalizedPool = ArrayList<ReadingPlanItem>(poolLimitPerStratum * 3)
        normalizedPool.addAll(normalizeStratum(tbrStratum, minOut = 0.58, maxOut = 0.94, cap = poolLimitPerStratum))
        normalizedPool.addAll(normalizeStratum(ficStratum, minOut = 0.50, maxOut = 0.96, cap = poolLimitPerStratum))
        normalizedPool.addAll(normalizeStratum(nfStratum, minOut = 0.50, maxOut = 0.96, cap = poolLimitPerStratum))

        if (normalizedPool.isEmpty()) {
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

        val k = minOf(targetCount, normalizedPool.size)
        val poolArray = normalizedPool.toTypedArray()
        val m = poolArray.size

        // Seeded ±0.04 affinity jitter ONLY when seed != 42L (preserves Regenerate plan while keeping default deterministic!)
        val workingAffinity = DoubleArray(m) { poolArray[it].affinityScore }
        if (seed != DEFAULT_SEED) {
            val rng = Random(seed)
            for (i in 0 until m) {
                val delta = (rng.nextDouble() * 2.0 - 1.0) * REGENERATE_JITTER_AMPLITUDE
                workingAffinity[i] = (workingAffinity[i] + delta).coerceIn(0.30, 1.0)
            }
        }

        val authorKeys = Array(m) { BookTextMatcher.normalizeAuthorKey(poolArray[it].author) }
        val seriesKeys = Array(m) { SeriesGuard.normalizeSeriesKey(poolArray[it].series) }
        val eras = Array(m) { ThemeTaxonomy.eraBucket(poolArray[it].firstPublishYear) }

        val availFic = poolArray.count { !it.isNonFiction }
        val availNf = poolArray.count { it.isNonFiction }
        val availTbr = poolArray.count { it.isFromTbr }
        val availAwards = poolArray.count { it.isAwardWinner }

        val rawTargetFic = (k * config.targetFictionRatio).roundToInt().coerceIn(0, k)
        val targetFictionCount = rawTargetFic.coerceIn(maxOf(0, k - availNf), minOf(k, availFic))
        val targetNfCount = k - targetFictionCount
        val targetTbrCount = if (config.includeTbr && availTbr > 0) {
            minOf(availTbr, maxOf(1, (k / 3.0).roundToInt()))
        } else {
            0
        }
        val targetAwardCount = minOf(config.minAwardWinners.coerceAtLeast(0), availAwards)

        // 4. Partition-Quota Greedy Initialization
        val current = IntArray(k)
        val inPlan = BooleanArray(m)
        val initAuthors = HashMap<String, Int>(k * 2)
        val initSeries = HashSet<String>(k * 2)
        var filled = 0
        var initFic = 0
        var initNf = 0
        var initTbr = 0
        var initAwards = 0

        val orderByWorkAff = (0 until m).sortedByDescending { workingAffinity[it] }

        fun canAdd(idx: Int, enforceCaps: Boolean): Boolean {
            if (inPlan[idx]) return false
            if (!enforceCaps) return true
            val ak = authorKeys[idx]
            if (ak.isNotEmpty() && (initAuthors[ak] ?: 0) >= config.maxPerAuthor) return false
            val sk = seriesKeys[idx]
            if (sk.isNotEmpty() && sk in initSeries) return false
            return true
        }

        fun addIdx(idx: Int) {
            current[filled++] = idx
            inPlan[idx] = true
            val item = poolArray[idx]
            if (item.isNonFiction) initNf++ else initFic++
            if (item.isFromTbr) initTbr++
            if (item.isAwardWinner) initAwards++
            val ak = authorKeys[idx]
            if (ak.isNotEmpty()) initAuthors[ak] = (initAuthors[ak] ?: 0) + 1
            val sk = seriesKeys[idx]
            if (sk.isNotEmpty()) initSeries.add(sk)
        }

        // Phase A: Fill TBR quota respecting macro-genre quotas
        if (targetTbrCount > 0) {
            for (idx in orderByWorkAff) {
                if (filled == k || initTbr >= targetTbrCount) break
                val item = poolArray[idx]
                if (!item.isFromTbr || !canAdd(idx, enforceCaps = true)) continue
                val fitsMacro = if (item.isNonFiction) initNf < targetNfCount else initFic < targetFictionCount
                if (fitsMacro) addIdx(idx)
            }
            // If macro-genre mismatch prevented reaching at least 1 TBR, pick best TBR unconditionally
            for (idx in orderByWorkAff) {
                if (filled == k || initTbr >= targetTbrCount) break
                val item = poolArray[idx]
                if (!item.isFromTbr || !canAdd(idx, enforceCaps = true)) continue
                addIdx(idx)
            }
        }

        // Phase B: Satisfy award quota within macro-genre quotas
        if (initAwards < targetAwardCount) {
            for (idx in orderByWorkAff) {
                if (filled == k || initAwards >= targetAwardCount) break
                val item = poolArray[idx]
                if (!item.isAwardWinner || !canAdd(idx, enforceCaps = true)) continue
                val fitsMacro = if (item.isNonFiction) initNf < targetNfCount else initFic < targetFictionCount
                if (fitsMacro) addIdx(idx)
            }
        }

        // Phase C: Fill Fiction quota
        for (idx in orderByWorkAff) {
            if (filled == k || initFic >= targetFictionCount) break
            if (!poolArray[idx].isNonFiction && canAdd(idx, enforceCaps = true)) addIdx(idx)
        }

        // Phase D: Fill Non-Fiction quota
        for (idx in orderByWorkAff) {
            if (filled == k || initNf >= targetNfCount) break
            if (poolArray[idx].isNonFiction && canAdd(idx, enforceCaps = true)) addIdx(idx)
        }

        // Phase E: Backfill remaining slots cleanly
        for (idx in orderByWorkAff) {
            if (filled == k) break
            if (canAdd(idx, enforceCaps = true)) addIdx(idx)
        }
        for (idx in orderByWorkAff) {
            if (filled == k) break
            if (canAdd(idx, enforceCaps = false)) addIdx(idx)
        }

        // 5. Constrained 1-Swap Local Search (deterministic best-improvement, < 2ms mobile CPU)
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
            var knownCountries = 0
            var knownEras = 0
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
                affinitySum += workingAffinity[i]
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
                if (item.country.isNotEmpty()) {
                    knownCountries++
                    countries.add(item.country)
                }
                if (eras[i].isNotEmpty()) {
                    knownEras++
                    eraSet.add(eras[i])
                }
                for (t in item.tags) tagSet.add(t)
            }

            val avgAffinity = affinitySum / k
            val ficPenalty = abs(fictionCount - targetFictionCount) * 0.55
            val awardPenalty = (targetAwardCount - awardCount).coerceAtLeast(0) * 0.50
            val tbrPenalty = if (targetTbrCount > 0) {
                (if (tbrCount == 0) 0.65 else 0.0) + abs(tbrCount - targetTbrCount) * 0.16
            } else {
                0.0
            }
            val constraintPenalty = authorViolation * 3.0 + seriesViolation * 1.5

            // Rebalanced metadata-aware diversity bonuses (never overpower affinity or TBR/DNF/quota constraints)
            val countryBonus = if (config.preferDiverseCountries && knownCountries > 0) {
                (countries.size.toDouble() / knownCountries) * 0.08
            } else {
                0.0
            }
            val eraBonus = if (config.preferDiverseEras && knownEras > 0) {
                (eraSet.size.toDouble() / knownEras) * 0.06
            } else {
                0.0
            }
            val tagBonus = (tagSet.size.toDouble() / (k * 2.5)).coerceAtMost(1.0) * 0.08

            return avgAffinity * 1.5 + countryBonus + eraBonus + tagBonus - ficPenalty - awardPenalty - tbrPenalty - constraintPenalty
        }

        if (m > k) {
            var currentScore = evaluate(current)
            val maxPasses = 6
            for (pass in 0 until maxPasses) {
                var bestSlot = -1
                var bestCand = -1
                var bestGain = 1e-6

                for (slot in 0 until k) {
                    val removedIdx = current[slot]
                    for (candIdx in 0 until m) {
                        if (inPlan[candIdx]) continue
                        current[slot] = candIdx
                        val nextScore = evaluate(current)
                        val gain = nextScore - currentScore
                        if (gain > bestGain) {
                            bestGain = gain
                            bestSlot = slot
                            bestCand = candIdx
                        }
                    }
                    current[slot] = removedIdx
                }

                if (bestSlot < 0) break
                val oldIdx = current[bestSlot]
                current[bestSlot] = bestCand
                inPlan[oldIdx] = false
                inPlan[bestCand] = true
                currentScore += bestGain
            }

            // For Regenerate (seed != 42L), ensure a genuine near-optimal constrained swap explores
            // fresh alternatives even when top items have a wide score margin.
            if (seed != DEFAULT_SEED) {
                val rng = Random(seed xor 0x517CC1B727220A95L)
                val nearOptimalSwaps = ArrayList<Pair<Int, Int>>()
                for (slot in 0 until k) {
                    val removedIdx = current[slot]
                    for (candIdx in 0 until m) {
                        if (inPlan[candIdx]) continue
                        current[slot] = candIdx
                        val nextScore = evaluate(current)
                        if (currentScore - nextScore <= 0.14) {
                            nearOptimalSwaps.add(slot to candIdx)
                        }
                    }
                    current[slot] = removedIdx
                }
                if (nearOptimalSwaps.isNotEmpty()) {
                    val (swapSlot, swapCand) = nearOptimalSwaps[rng.nextInt(nearOptimalSwaps.size)]
                    val oldIdx = current[swapSlot]
                    current[swapSlot] = swapCand
                    inPlan[oldIdx] = false
                    inPlan[swapCand] = true
                }
            }
        }

        val chosen = current.map { poolArray[it] }.sortedByDescending { it.affinityScore }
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

    private fun normalizeStratum(
        entries: List<CandidateEntry>,
        minOut: Double,
        maxOut: Double,
        cap: Int,
    ): List<ReadingPlanItem> {
        if (entries.isEmpty()) return emptyList()
        val sorted = entries.sortedByDescending { it.rawScore }.take(cap)
        val lo = sorted.minOf { it.rawScore }
        val hi = sorted.maxOf { it.rawScore }
        val span = hi - lo
        val mid = (minOut + maxOut) * 0.5
        return sorted.map { entry ->
            val norm = if (span < 1e-6) {
                mid
            } else {
                minOut + (maxOut - minOut) * ((entry.rawScore - lo) / span).coerceIn(0.0, 1.0)
            }
            entry.item.copy(affinityScore = norm)
        }
    }
}
