package it.rfmariano.stet.domain.discovery

import it.rfmariano.stet.data.source.BookDiscoverySource
import it.rfmariano.stet.domain.graph.TasteBookNode
import it.rfmariano.stet.domain.graph.TasteGraph
import it.rfmariano.stet.domain.preference.SignedPreferenceModel
import it.rfmariano.stet.domain.preference.ThemeTaxonomy
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.domain.text.LanguageDetector
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.BookSearchResult
import it.rfmariano.stet.model.DiscoveryFilter
import it.rfmariano.stet.model.DiscoveryRecommendation
import it.rfmariano.stet.model.DismissedRecommendation
import it.rfmariano.stet.model.ReadingStatus
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

data class LiveRefreshResult(
    val recommendations: List<DiscoveryRecommendation>,
    val remoteUpdated: Boolean,
)

data class TbrRankedBook(
    val book: Book,
    val score: Double,
    val reason: String,
    val negativeReason: String = "",
)

/**
 * Clean-room on-device discovery engine powered exclusively by Stet's CC0 Taste Graph
 * plus optional live search/localization. Zero hardcoded `curatedCatalog` or Goodbooks biases.
 *
 * Optimizations & fixes:
 * - P2: Two-stage candidate funnel (`rawCf > 0.005` first; fallback to remaining nodes if
 *   `< max(3 * limit, 40)`), deferring `LibraryDeduplicator` & `DiscoveryRecommendation` creation
 *   past the top-K score cut.
 * - Bug #1: `rescoreCachedDiscovery` respects explicit `rec.language` before ISBN detection so
 *   Apple-Books-localized non-English cards are never rejected.
 * - Bug #10: Checks `avgRating > 0.0` before Bayesian prior and clamps uniformly in `[-0.22, 0.28]`
 *   in both initial scoring and `rescoreCachedDiscovery`.
 * - Bug B-08: `mergeCfAndLiveCandidates` deduplicates by `(titleKey, authorSurname)`, not title alone.
 */
object DiscoveryEngine {

    private const val PRIOR_MEAN = 3.92
    private const val PRIOR_STRENGTH = 25.0

    fun generateGraphRecommendations(
        books: List<Book>,
        graph: TasteGraph,
        cfResult: CfScoringResult,
        preferenceModel: SignedPreferenceModel,
        dismissals: List<DismissedRecommendation> = emptyList(),
        filter: DiscoveryFilter = DiscoveryFilter.ALL,
        limit: Int = 24,
    ): List<DiscoveryRecommendation> {
        val deduplicator = LibraryDeduplicator(books, dismissals, cfResult.matchedNodeByBookId)
        val seriesGuard = SeriesGuard.fromLibrary(books, graph, cfResult.matchedNodeByBookId)
        val allowChildrens = libraryShowsChildrensInterest(books, graph, cfResult.matchedNodeByBookId)

        val readAuthorSurnames = if (filter == DiscoveryFilter.NEW_AUTHORS) {
            books.filter { it.status != ReadingStatus.TO_READ }
                .flatMap { BookTextMatcher.authorSurnames(it.author) }
                .toHashSet()
        } else {
            emptySet()
        }

        val tagWeights = preferenceModel.precomputeTagWeights(graph.tagVocab)
        val targetPool = max(limit * 3, 40)
        val stage1 = ArrayList<ScoredNode>(targetPool * 2)
        val stage2Candidates = ArrayList<Int>()

        // Stage 1: strong CF signal nodes first
        for (i in 0 until graph.size) {
            val node = graph.nodeAt(i)
            if (node.isBoxSetOrNoise) continue
            if (node.isChildrensOrMg && !allowChildrens) continue
            if (!matchesNodeFilter(node, graph, i, filter, readAuthorSurnames, seriesGuard)) continue
            if (!seriesGuard.isAllowed(node.series, node.seriesPosition)) continue

            val rawCf = cfResult.scores[i]
            if (rawCf > 0.005) {
                val total = computeNodeScore(node, graph, i, rawCf, preferenceModel, tagWeights, seriesGuard)
                stage1.add(ScoredNode(i, total))
            } else {
                stage2Candidates.add(i)
            }
        }

        // Stage 2 fallback only when stage 1 pool is too small (cold-start or narrow filter like NON_FICTION)
        if (stage1.size < targetPool) {
            for (i in stage2Candidates) {
                val node = graph.nodeAt(i)
                val rawCf = cfResult.scores[i]
                val total = computeNodeScore(node, graph, i, rawCf, preferenceModel, tagWeights, seriesGuard)
                stage1.add(ScoredNode(i, total))
            }
        }

        stage1.sortByDescending { it.score }

        val topRecs = ArrayList<DiscoveryRecommendation>(targetPool)
        for (cand in stage1) {
            val node = graph.nodeAt(cand.index)
            if (deduplicator.isOwnedOrDismissed(node.title, node.author, node.isbn, node.workKey, cand.index)) {
                continue
            }
            val tags = graph.tagsOf(cand.index)
            val reason = buildReason(node, tags, cfResult.bestSeedTitle[cand.index], seriesGuard)
            val matchPct = scoreToMatchPercent(cand.score)
            val coverUrl = if (node.isbn.isNotBlank()) {
                "https://covers.openlibrary.org/b/isbn/${node.isbn}-L.jpg?default=false"
            } else {
                ""
            }
            topRecs.add(
                DiscoveryRecommendation(
                    id = "cf-${node.workKey.ifBlank { cand.index.toString() }}",
                    title = node.title,
                    author = node.author,
                    isbn = node.isbn,
                    workKey = node.workKey,
                    coverUrl = coverUrl,
                    firstPublishYear = node.firstPublishYear,
                    tags = tags,
                    reason = reason,
                    matchScore = matchPct,
                    rawScore = cand.score,
                    isNonFiction = node.isNonFiction,
                    isAwardWinner = node.isAwardWinner,
                    hasAdaptation = node.hasAdaptation,
                    country = node.country,
                    series = node.series,
                    seriesPosition = node.seriesPosition,
                    sourceLabel = "Taste Graph",
                    isLiveSource = false,
                    cfNodeIndex = cand.index,
                    language = "en",
                ),
            )
            if (topRecs.size >= targetPool) break
        }

        return DiversityReranker.selectDiverse(topRecs, limit = limit)
    }

    /**
     * Rescores cached discovery items when the user's shelf or preferences update.
     *
     * Fixes:
     * - Bug #1: Checks explicit `rec.language` BEFORE `detectLanguageFromIsbn`, preserving
     *   Apple-Books-localized non-English cards even when the underlying graph ISBN is English.
     * - Bug #10: Uses the same bounded Bayesian prior (`[-0.22, 0.28]`, guarded by `avgRating > 0.0`).
     */
    fun rescoreCachedDiscovery(
        cached: List<DiscoveryRecommendation>,
        books: List<Book>,
        graph: TasteGraph?,
        cfResult: CfScoringResult?,
        preferenceModel: SignedPreferenceModel,
        dismissals: List<DismissedRecommendation> = emptyList(),
        preferredLanguages: List<String> = emptyList(),
    ): List<DiscoveryRecommendation> {
        if (cached.isEmpty()) return emptyList()
        val deduplicator = LibraryDeduplicator(books, dismissals, cfResult?.matchedNodeByBookId.orEmpty())
        val seriesGuard = SeriesGuard.fromLibrary(books, graph, cfResult?.matchedNodeByBookId.orEmpty())
        val langSet = preferredLanguages.map { it.lowercase().take(2) }.toHashSet()

        val rescored = ArrayList<DiscoveryRecommendation>(cached.size)
        for (rec in cached) {
            if (deduplicator.isOwnedOrDismissed(rec.title, rec.author, rec.isbn, rec.workKey, rec.cfNodeIndex)) {
                continue
            }
            if (!seriesGuard.isAllowed(rec.series, rec.seriesPosition)) continue

            // Bug #1 fix: prefer explicit language metadata over English graph ISBN!
            val effectiveLang = rec.language.lowercase().take(2)
                .ifBlank { LanguageDetector.detectLanguageFromText(rec.title) }
                .ifBlank { LanguageDetector.detectLanguageFromIsbn(rec.isbn) }
            if (langSet.isNotEmpty() && effectiveLang.isNotEmpty() && effectiveLang !in langSet && rec.isLiveSource) {
                continue
            }

            val nodeIdx = rec.cfNodeIndex.takeIf { graph != null && it in 0 until graph.size } ?: -1
            val rawCf = if (nodeIdx >= 0 && cfResult != null) cfResult.scores[nodeIdx] else 0.0
            val pref = preferenceModel.scoreFeatures(
                tags = rec.tags,
                author = rec.author,
                isNonFiction = rec.isNonFiction,
                firstPublishYear = rec.firstPublishYear,
            )
            val bayes = if (nodeIdx >= 0 && graph != null) {
                val node = graph.nodeAt(nodeIdx)
                bayesianQualityPrior(node.avgRating, node.ratingsCount)
            } else {
                0.0
            }
            val awardBonus = if (rec.isAwardWinner) 0.08 else 0.0
            val nextBonus = if (seriesGuard.isNextInstallment(rec.series, rec.seriesPosition)) 0.35 else 0.0
            val newRaw = if (rec.isLiveSource && nodeIdx < 0) {
                pref * 0.85 + 0.15 + awardBonus + nextBonus
            } else {
                rawCf * 1.65 + pref * 0.72 + bayes + awardBonus + nextBonus
            }
            rescored.add(
                rec.copy(
                    rawScore = newRaw,
                    matchScore = scoreToMatchPercent(newRaw),
                    language = effectiveLang.ifBlank { rec.language },
                ),
            )
        }
        return rescored.sortedByDescending { it.rawScore }
    }

    /**
     * Merges on-device Taste Graph recommendations with live search results from external sources.
     *
     * Fixes Bug B-08: keys candidates by `(titleKey, authorSurname)` so books with identical titles
     * by different authors never overwrite each other.
     */
    fun mergeCfAndLiveCandidates(
        cfCandidates: List<DiscoveryRecommendation>,
        liveResults: List<BookSearchResult>,
        books: List<Book>,
        preferenceModel: SignedPreferenceModel,
        dismissals: List<DismissedRecommendation> = emptyList(),
        matchedNodeByBookId: Map<String, Int> = emptyMap(),
    ): List<DiscoveryRecommendation> {
        val deduplicator = LibraryDeduplicator(books, dismissals, matchedNodeByBookId)
        val merged = LinkedHashMap<String, DiscoveryRecommendation>(cfCandidates.size + liveResults.size)

        for (rec in cfCandidates) {
            if (deduplicator.isOwnedOrDismissed(rec.title, rec.author, rec.isbn, rec.workKey, rec.cfNodeIndex)) {
                continue
            }
            val key = canonicalDedupKey(rec.title, rec.author)
            merged[key] = rec
        }

        for (live in liveResults) {
            if (deduplicator.isOwnedOrDismissed(live.title, live.author, live.isbn, live.workKey)) continue
            val key = canonicalDedupKey(live.title, live.author)
            val existing = merged[key]
            if (existing != null) {
                merged[key] = existing.copy(
                    coverUrl = existing.coverUrl.ifBlank { live.coverUrl },
                    workKey = existing.workKey.ifBlank { live.workKey },
                    isbn = existing.isbn.ifBlank { live.isbn },
                    language = live.language.ifBlank { existing.language },
                    sourceLabel = if (live.sourceLabel.isNotBlank() && !existing.sourceLabel.contains(live.sourceLabel)) {
                        "${existing.sourceLabel} · ${live.sourceLabel}"
                    } else {
                        existing.sourceLabel
                    },
                )
            } else {
                val isNf = ThemeTaxonomy.inferIsNonFiction(live.tags, live.title)
                val pref = preferenceModel.scoreFeatures(live.tags, live.author, isNf, live.firstPublishYear)
                val raw = pref * 0.85 + 0.15
                merged[key] = DiscoveryRecommendation(
                    id = "live-$key",
                    title = live.title,
                    author = live.author,
                    isbn = live.isbn,
                    workKey = live.workKey,
                    coverUrl = live.coverUrl,
                    firstPublishYear = live.firstPublishYear,
                    tags = live.tags,
                    reason = live.tags.firstOrNull()?.let { "Matches ${ThemeTaxonomy.formatTagLabel(it)}" }
                        ?: "Fresh from ${live.sourceLabel}",
                    matchScore = scoreToMatchPercent(raw),
                    rawScore = raw,
                    isNonFiction = isNf,
                    sourceLabel = live.sourceLabel.ifBlank { "Live" },
                    isLiveSource = true,
                    cfNodeIndex = -1,
                    language = live.language,
                )
            }
        }
        return merged.values.sortedByDescending { it.rawScore }
    }

    /**
     * Fetches live subject picks from the active `BookDiscoverySource` and localizes graph picks
     * when the user's primary reading language is non-English.
     */
    suspend fun refreshLiveDiscovery(
        books: List<Book>,
        graph: TasteGraph?,
        cfResult: CfScoringResult?,
        preferenceModel: SignedPreferenceModel,
        topTags: List<String>,
        dismissals: List<DismissedRecommendation>,
        source: BookDiscoverySource,
        limit: Int = 24,
    ): List<DiscoveryRecommendation> = refreshLiveDiscoveryWithStatus(
        books = books,
        graph = graph,
        cfResult = cfResult,
        preferenceModel = preferenceModel,
        topTags = topTags,
        dismissals = dismissals,
        source = source,
        limit = limit,
    ).recommendations

    suspend fun refreshLiveDiscoveryWithStatus(
        books: List<Book>,
        graph: TasteGraph?,
        cfResult: CfScoringResult?,
        preferenceModel: SignedPreferenceModel,
        topTags: List<String>,
        dismissals: List<DismissedRecommendation>,
        source: BookDiscoverySource,
        limit: Int = 24,
    ): LiveRefreshResult = coroutineScope {
        val langProfile = LanguageDetector.inferUserProfile(books)
        val cfPicks = if (graph != null && cfResult != null) {
            generateGraphRecommendations(
                books = books,
                graph = graph,
                cfResult = cfResult,
                preferenceModel = preferenceModel,
                dismissals = dismissals,
                filter = DiscoveryFilter.ALL,
                limit = limit,
            )
        } else {
            emptyList()
        }

        val localizedDeferred = async {
            EditionLocalizer.localizeRecommendations(
                recommendations = cfPicks,
                targetLanguage = langProfile.primaryLanguage,
                source = source,
                maxToLocalize = 10,
            )
        }
        val subjectDeferreds = topTags.take(2).map { tag ->
            async {
                val subjectQuery = ThemeTaxonomy.formatTagLabel(tag)
                source.searchBySubject(subjectQuery, limit = 8, language = langProfile.primaryLanguage)
            }
        }

        val localizedCf = localizedDeferred.await()
        val liveResults = subjectDeferreds.awaitAll().flatten()
        val anyLocalized = localizedCf.indices.any { i ->
            i < cfPicks.size && localizedCf[i] !== cfPicks[i]
        }
        val remoteUpdated = liveResults.isNotEmpty() || anyLocalized

        val merged = mergeCfAndLiveCandidates(
            cfCandidates = localizedCf,
            liveResults = liveResults,
            books = books,
            preferenceModel = preferenceModel,
            dismissals = dismissals,
            matchedNodeByBookId = cfResult?.matchedNodeByBookId.orEmpty(),
        )
        LiveRefreshResult(
            recommendations = DiversityReranker.selectDiverse(merged, limit = limit),
            remoteUpdated = remoteUpdated,
        )
    }

    /**
     * Ranks the user's `TO_READ` backlog using both CF similarity and signed preference signals,
     * keeping `negativeReason` populated for books aligned with disliked traits.
     */
    fun rankToReadBacklog(
        books: List<Book>,
        graph: TasteGraph?,
        cfResult: CfScoringResult?,
        preferenceModel: SignedPreferenceModel,
    ): List<TbrRankedBook> {
        val tbrBooks = books.filter { it.status == ReadingStatus.TO_READ }
        if (tbrBooks.isEmpty()) return emptyList()

        return tbrBooks.map { book ->
            val nodeIdx = cfResult?.matchedNodeByBookId?.get(book.id) ?: graph?.matchBook(book) ?: -1
            val node = if (nodeIdx >= 0 && graph != null) graph.nodeAt(nodeIdx) else null
            val tags = LinkedHashSet<String>()
            book.tags.forEach { tags.add(ThemeTaxonomy.normalizeTag(it)) }
            if (nodeIdx >= 0 && graph != null) graph.forEachTag(nodeIdx) { tags.add(it) }
            val isNf = node?.isNonFiction ?: ThemeTaxonomy.inferIsNonFiction(tags, book.title)
            val year = book.firstPublishYear.takeIf { it != 0 } ?: (node?.firstPublishYear ?: 0)
            val rawCf = if (nodeIdx >= 0 && cfResult != null) cfResult.scores[nodeIdx] else 0.0
            val pref = preferenceModel.scoreFeatures(tags, book.author, isNf, year)
            val bayes = if (node != null) bayesianQualityPrior(node.avgRating, node.ratingsCount) else 0.0
            val awardBonus = if (node?.isAwardWinner == true) 0.08 else 0.0
            val score = rawCf * 1.65 + pref * 0.72 + bayes + awardBonus

            val bestSeed = if (nodeIdx >= 0 && cfResult != null) cfResult.bestSeedTitle[nodeIdx] else null
            val reason = when {
                !bestSeed.isNullOrBlank() -> "Similar to $bestSeed"
                tags.isNotEmpty() -> "Matches ${ThemeTaxonomy.formatTagLabel(tags.first())}"
                else -> "From your To Read shelf"
            }
            val negativeReason = if (pref < -0.25) {
                val badTag = tags.minByOrNull { preferenceModel.weightOf(SignedPreferenceModel.tagFeatureKey(it)) }
                if (badTag != null && preferenceModel.weightOf(SignedPreferenceModel.tagFeatureKey(badTag)) < -0.1) {
                    "Lower match for ${ThemeTaxonomy.formatTagLabel(badTag)}"
                } else {
                    "Lower match for your recent taste"
                }
            } else {
                ""
            }
            TbrRankedBook(book = book, score = score, reason = reason, negativeReason = negativeReason)
        }.sortedByDescending { it.score }
    }

    /**
     * Bug #10 fix: Only apply Bayesian prior when `avgRating > 0.0 && ratingsCount > 0`,
     * and always clamp to `[-0.22, 0.28]`.
     */
    internal fun bayesianQualityPrior(avgRating: Double, ratingsCount: Int): Double {
        if (avgRating <= 0.0 || ratingsCount <= 0) return 0.0
        val shrunk = (ratingsCount * avgRating + PRIOR_STRENGTH * PRIOR_MEAN) / (ratingsCount + PRIOR_STRENGTH)
        val delta = (shrunk - PRIOR_MEAN) * 0.45
        val popBoost = (ln(1.0 + ratingsCount) / 14.0).coerceAtMost(0.12)
        return (delta + popBoost).coerceIn(-0.22, 0.28)
    }

    private fun computeNodeScore(
        node: TasteBookNode,
        graph: TasteGraph,
        nodeIdx: Int,
        rawCf: Double,
        preferenceModel: SignedPreferenceModel,
        tagWeights: DoubleArray,
        seriesGuard: SeriesGuard,
    ): Double {
        val pref = preferenceModel.scoreGraphNode(
            graph = graph,
            nodeIdx = nodeIdx,
            tagWeights = tagWeights,
            author = node.author,
            isNonFiction = node.isNonFiction,
            firstPublishYear = node.firstPublishYear,
        )
        val bayes = bayesianQualityPrior(node.avgRating, node.ratingsCount)
        val awardBonus = if (node.isAwardWinner) 0.08 else 0.0
        val nextBonus = if (seriesGuard.isNextInstallment(node.series, node.seriesPosition)) 0.35 else 0.0
        return rawCf * 1.65 + pref * 0.72 + bayes + awardBonus + nextBonus
    }

    private fun matchesNodeFilter(
        node: TasteBookNode,
        graph: TasteGraph,
        nodeIdx: Int,
        filter: DiscoveryFilter,
        readAuthorSurnames: Set<String>,
        seriesGuard: SeriesGuard,
    ): Boolean = when (filter) {
        DiscoveryFilter.ALL -> true
        DiscoveryFilter.FICTION -> !node.isNonFiction
        DiscoveryFilter.NON_FICTION -> node.isNonFiction
        DiscoveryFilter.NEW_AUTHORS -> {
            val surnames = BookTextMatcher.authorSurnames(node.author)
            surnames.isEmpty() || surnames.none { it in readAuthorSurnames }
        }
        DiscoveryFilter.AWARD_WINNERS -> node.isAwardWinner
        DiscoveryFilter.CLASSICS -> {
            if (node.firstPublishYear != 0 && node.firstPublishYear <= 1975) return true
            var hasClassic = false
            graph.forEachTag(nodeIdx) { if (it == "classics") hasClassic = true }
            hasClassic
        }
        DiscoveryFilter.SERIES_NEXT -> seriesGuard.isNextInstallment(node.series, node.seriesPosition)
    }

    private fun libraryShowsChildrensInterest(
        books: List<Book>,
        graph: TasteGraph,
        matched: Map<String, Int>,
    ): Boolean {
        val read = books.filter { it.status == ReadingStatus.READ }
        if (read.isEmpty()) return false
        var chCount = 0
        for (b in read) {
            val idx = matched[b.id] ?: continue
            if (idx < 0) continue
            if (graph.nodeAt(idx).isChildrensOrMg) chCount++
        }
        return chCount >= 2 && chCount.toDouble() / read.size >= 0.25
    }

    private fun buildReason(
        node: TasteBookNode,
        tags: List<String>,
        bestSeedTitle: String?,
        seriesGuard: SeriesGuard,
    ): String {
        if (seriesGuard.isNextInstallment(node.series, node.seriesPosition)) {
            return "Next in ${SeriesGuard.formatBadge(node.series, node.seriesPosition)}"
        }
        if (!bestSeedTitle.isNullOrBlank()) {
            return "Because you liked $bestSeedTitle"
        }
        if (node.isAwardWinner && tags.isNotEmpty()) {
            return "Award-winning ${ThemeTaxonomy.formatTagLabel(tags.first())}"
        }
        if (tags.isNotEmpty()) {
            return "Fits your ${ThemeTaxonomy.formatTagLabel(tags.first())} taste"
        }
        return "Recommended by Taste Graph"
    }

    internal fun canonicalDedupKey(title: String, author: String): String {
        val surnames = BookTextMatcher.authorSurnames(author).sorted().joinToString(",")
        return "${BookTextMatcher.normalizeDistinctTitleKey(title)}|$surnames"
    }

    internal fun scoreToMatchPercent(rawScore: Double): Int {
        // Maps rawScore in [-0.35 .. 1.90] smoothly into [52 .. 99]
        val normalized = ((rawScore + 0.35) / 2.25).coerceIn(0.0, 1.0)
        return (52 + normalized * 47.0).roundToInt()
    }

    private data class ScoredNode(
        val index: Int,
        val score: Double,
    )
}
