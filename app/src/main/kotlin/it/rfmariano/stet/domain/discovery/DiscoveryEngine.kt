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
import it.rfmariano.stet.model.BookSourcePreference
import it.rfmariano.stet.model.DiscoveryFilter
import it.rfmariano.stet.model.DiscoveryRecommendation
import it.rfmariano.stet.model.DismissedRecommendation
import it.rfmariano.stet.model.ReadingStatus
import it.rfmariano.stet.model.RecommendationReasonSpec
import it.rfmariano.stet.model.TbrNegativeReason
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
    val reasonSpec: RecommendationReasonSpec? = null,
    val negativeReasonDetail: TbrNegativeReason? = null,
)

/**
 * Clean-room on-device discovery engine powered exclusively by Stet's CC0 Taste Graph
 * plus optional live search/localization (pure JVM).
 *
 * General algorithmic upgrades:
 * - Runtime multi-slash box-set + non-Latin title safety net + conditional DNF-author hard exclusion.
 * - Exempts `SERIES_NEXT` from `isChildrensOrMg` so adult shelves reading Book #1 still unlock #2.
 * - Strict `CLASSICS` `year <= 1975` gate (`"classics"` tag never overrides `year > 1975`).
 * - `NEW_AUTHORS` resolved canonical `isSameAuthor` check (`maxPerAuthor = 1`).
 * - `AWARD_WINNERS` prestige-author attenuation on v3 + `maxPerAuthor = 1` + stratified Fiction/NF balance.
 * - Stratified Fiction/NF pools + Steck (RecSys 2018) KL-calibrated reranker + within-domain display
 *   calibration + monotonic `matchScore` presentation (0 percentage inversions).
 * - v4 offline `coverId` and `localizedTitle` support + foreign-ISBN cover guard.
 */
object DiscoveryEngine {

    private const val PRIOR_MEAN = 3.92
    private const val PRIOR_STRENGTH = 25.0
    private val V4_LOCALIZED_LANGS = setOf("it", "es", "fr", "de", "pt")

    fun generateGraphRecommendations(
        books: List<Book>,
        graph: TasteGraph,
        cfResult: CfScoringResult,
        preferenceModel: SignedPreferenceModel,
        dismissals: List<DismissedRecommendation> = emptyList(),
        filter: DiscoveryFilter = DiscoveryFilter.ALL,
        limit: Int = 24,
        targetLanguage: String = "en",
        coverSource: BookSourcePreference = BookSourcePreference.OPEN_LIBRARY,
    ): List<DiscoveryRecommendation> {
        val deduplicator = LibraryDeduplicator(books, dismissals, cfResult.matchedNodeByBookId)
        val seriesGuard = SeriesGuard.fromLibrary(books, graph, cfResult.matchedNodeByBookId)
        val allowChildrens = libraryShowsChildrensInterest(books, graph, cfResult.matchedNodeByBookId)
        val resolvedAuthors = SignedPreferenceModel.resolveBookAuthors(books, graph, cfResult.matchedNodeByBookId)
        val rejectedAuthors = SignedPreferenceModel.dnfRejectedAuthors(books, resolvedAuthors)
        val langProfile = LanguageDetector.inferUserProfile(books)
        val preferLatinTitles = libraryIsPredominantlyLatin(books)
        val preferredLangs = langProfile.preferredLanguages.map { it.lowercase().take(2) }.toHashSet()
        val userNfShare = computeUserNonFictionShare(books, graph, cfResult.matchedNodeByBookId)

        val readAuthorMask = if (filter == DiscoveryFilter.NEW_AUTHORS) {
            val readAuthors = books.filter { it.status != ReadingStatus.TO_READ }
                .flatMap { resolvedAuthors[it.id].orEmpty().ifEmpty { BookTextMatcher.splitAuthors(it.author) } }
                .filter { it.isNotBlank() }
            graph.nodesMatchingAuthors(readAuthors)
        } else {
            null
        }
        val rejectedAuthorMask = graph.nodesMatchingAuthors(rejectedAuthors)

        val maxPerAuthor = when (filter) {
            DiscoveryFilter.NEW_AUTHORS,
            DiscoveryFilter.AWARD_WINNERS,
            DiscoveryFilter.CLASSICS,
            -> 1
            else -> 2
        }

        val tagWeights = preferenceModel.precomputeTagWeights(graph.tagVocab)
        val isMixedFilter = filter == DiscoveryFilter.ALL ||
            filter == DiscoveryFilter.NEW_AUTHORS ||
            filter == DiscoveryFilter.AWARD_WINNERS

        val stage1Fic = ArrayList<ScoredNode>(limit * 4)
        val stage1Nf = ArrayList<ScoredNode>(limit * 4)
        val stage2Fic = ArrayList<Int>()
        val stage2Nf = ArrayList<Int>()

        // Stage 1: O(1) precomputed masks + strong CF signal nodes first
        for (i in 0 until graph.size) {
            if (graph.isRuntimeSpamOrBoxSet(i)) continue
            if (preferLatinTitles && !graph.isPredominantlyLatinTitle(i)) continue
            if (rejectedAuthorMask[i]) continue
            if (readAuthorMask != null && readAuthorMask[i]) continue
            val node = graph.nodeAt(i)
            val isNext = seriesGuard.isNextInstallment(node.series, node.seriesPosition, i)
            if (node.isChildrensOrMg && !allowChildrens && !isNext) continue
            if (!matchesNodeFilter(node, graph, i, filter, seriesGuard)) continue
            if (!seriesGuard.isAllowed(node.series, node.seriesPosition, i)) continue

            val rawCf = cfResult.scores[i]
            if (rawCf > 0.01) {
                val total = computeNodeScore(node, graph, i, rawCf, preferenceModel, tagWeights, seriesGuard, filter, isStage2Backfill = false)
                if (node.isNonFiction) stage1Nf.add(ScoredNode(i, total)) else stage1Fic.add(ScoredNode(i, total))
            } else {
                if (node.isNonFiction) stage2Nf.add(i) else stage2Fic.add(i)
            }
        }

        val stratumTarget = max(limit * 2, 36)
        // Stage 2 fallback per stratum when Stage 1 is sparse (cold-start, narrow filter, or sparse NF)
        if (filter != DiscoveryFilter.NON_FICTION && stage1Fic.size < stratumTarget) {
            for (i in stage2Fic) {
                val node = graph.nodeAt(i)
                val total = computeNodeScore(node, graph, i, cfResult.scores[i], preferenceModel, tagWeights, seriesGuard, filter, isStage2Backfill = true)
                stage1Fic.add(ScoredNode(i, total))
            }
        }
        if (filter != DiscoveryFilter.FICTION && stage1Nf.size < stratumTarget) {
            for (i in stage2Nf) {
                val node = graph.nodeAt(i)
                val total = computeNodeScore(node, graph, i, cfResult.scores[i], preferenceModel, tagWeights, seriesGuard, filter, isStage2Backfill = true)
                stage1Nf.add(ScoredNode(i, total))
            }
        }

        stage1Fic.sortByDescending { it.score }
        stage1Nf.sortByDescending { it.score }

        val preCap = maxPerAuthor + 1
        val resolvedTargetLang = LanguageDetector.normalizeIsoLanguage(targetLanguage)
            .ifBlank { langProfile.primaryLanguage }
        fun collectStratum(sorted: List<ScoredNode>, maxCount: Int): ArrayList<DiscoveryRecommendation> {
            val out = ArrayList<DiscoveryRecommendation>(minOf(maxCount, sorted.size))
            val authorPoolCounts = HashMap<String, Int>(maxCount * 2)
            for (cand in sorted) {
                val node = graph.nodeAt(cand.index)
                if (deduplicator.isOwnedOrDismissed(node.title, node.author, node.isbn, node.workKey, cand.index)) {
                    continue
                }
                val ak = BookTextMatcher.normalizeAuthorKey(node.author)
                if (ak.isNotEmpty() && (authorPoolCounts[ak] ?: 0) >= preCap) continue

                val rec = buildRecommendation(
                    node = node,
                    nodeIdx = cand.index,
                    rawScore = cand.score,
                    displayRawScore = cand.score,
                    graph = graph,
                    cfResult = cfResult,
                    seriesGuard = seriesGuard,
                    targetLanguage = resolvedTargetLang,
                    coverSource = coverSource,
                )
                out.add(rec)
                if (ak.isNotEmpty()) authorPoolCounts[ak] = (authorPoolCounts[ak] ?: 0) + 1
                if (out.size >= maxCount) break
            }
            return out
        }

        val ficRecs = if (filter == DiscoveryFilter.NON_FICTION) ArrayList() else collectStratum(stage1Fic, stratumTarget)
        val nfRecs = if (filter == DiscoveryFilter.FICTION) ArrayList() else collectStratum(stage1Nf, stratumTarget)

        // Calibrate display raw scores onto truthful scale (fixes NF 64-67% collapse & aligns mixed slates)
        val calibratedPool: List<DiscoveryRecommendation> = when {
            filter == DiscoveryFilter.NON_FICTION -> calibrateSingleStratumDisplay(nfRecs, isNonFictionStratum = true)
            isMixedFilter && ficRecs.isNotEmpty() && nfRecs.isNotEmpty() -> {
                alignMixedStrataForDisplay(ficRecs, nfRecs, userNfShare)
            }
            else -> ficRecs + nfRecs
        }

        val targetNfForCalibration = if (isMixedFilter) userNfShare else null
        val calWeight = if (isMixedFilter) {
            if (userNfShare in 0.12..0.88) 0.34 else 0.42
        } else {
            0.0
        }

        return DiversityReranker.selectDiverse(
            candidates = calibratedPool,
            limit = limit,
            maxPerAuthor = maxPerAuthor,
            targetNonFictionShare = targetNfForCalibration,
            calWeight = calWeight,
            topKSingleAuthor = if (maxPerAuthor == 1) limit else 5,
            enforceMonotonicPresentation = true,
        )
    }

    /**
     * Rescores cached discovery items when the user's shelf or preferences update.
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
        val matched = cfResult?.matchedNodeByBookId.orEmpty()
        val deduplicator = LibraryDeduplicator(books, dismissals, matched)
        val seriesGuard = SeriesGuard.fromLibrary(books, graph, matched)
        val resolvedAuthors = SignedPreferenceModel.resolveBookAuthors(books, graph, matched)
        val rejectedAuthors = SignedPreferenceModel.dnfRejectedAuthors(books, resolvedAuthors)
        val preferLatinTitles = libraryIsPredominantlyLatin(books)
        val langSet = preferredLanguages.map { it.lowercase().take(2) }.toHashSet()

        val rescored = ArrayList<DiscoveryRecommendation>(cached.size)
        for (rec in cached) {
            if (BookTextMatcher.isSpamOrBoxSetTitle(rec.title)) continue
            if (preferLatinTitles && !BookTextMatcher.isPredominantlyLatin(rec.title)) continue
            if (SignedPreferenceModel.isAuthorRejected(rec.author, rejectedAuthors)) continue
            if (deduplicator.isOwnedOrDismissed(rec.title, rec.author, rec.isbn, rec.workKey, rec.cfNodeIndex)) {
                continue
            }
            if (!seriesGuard.isAllowed(rec.series, rec.seriesPosition, rec.cfNodeIndex)) continue

            // Prefer explicit language metadata over English graph ISBN
            val effectiveLang = LanguageDetector.normalizeIsoLanguage(rec.language)
                .ifBlank { LanguageDetector.detectLanguageFromText(rec.title) }
                .ifBlank { LanguageDetector.detectLanguageFromIsbnExtended(rec.isbn) }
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
            val nextBonus = if (seriesGuard.isNextInstallment(rec.series, rec.seriesPosition, nodeIdx)) 0.35 else 0.0
            val newRaw = if (rec.isLiveSource && nodeIdx < 0) {
                pref * 0.85 + 0.15 + awardBonus + nextBonus
            } else {
                rawCf * 1.65 + pref * 0.72 + bayes + awardBonus + nextBonus
            }
            val backfilledSpec = rec.reasonSpec ?: if (nodeIdx >= 0 && graph != null) {
                val node = graph.nodeAt(nodeIdx)
                val tags = rec.tags.ifEmpty { graph.tagsOf(nodeIdx) }
                val effPos = seriesGuard.effectivePosition(node.seriesPosition, nodeIdx)
                buildReasonAndSpec(node, nodeIdx, effPos, tags, cfResult?.bestSeedTitle?.getOrNull(nodeIdx), seriesGuard).second
            } else {
                inferReasonSpecFromLegacy(rec)
            }
            val targetForCover = preferredLanguages.firstOrNull().orEmpty().ifBlank { effectiveLang.ifBlank { "en" } }
            val safeCoverUrl = if (rec.coverUrl.isNotBlank() &&
                EditionLocalizer.isForeignCoverUrl(
                    coverUrl = rec.coverUrl,
                    targetLanguage = targetForCover,
                    allowEnglishFallback = (effectiveLang == "en" || effectiveLang.isEmpty()),
                )
            ) {
                ""
            } else {
                rec.coverUrl
            }
            rescored.add(
                rec.copy(
                    coverUrl = safeCoverUrl,
                    reasonSpec = backfilledSpec,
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
        val resolvedAuthors = SignedPreferenceModel.resolveBookAuthors(books, null, matchedNodeByBookId)
        val rejectedAuthors = SignedPreferenceModel.dnfRejectedAuthors(books, resolvedAuthors)
        val merged = LinkedHashMap<String, DiscoveryRecommendation>(cfCandidates.size + liveResults.size)

        for (rec in cfCandidates) {
            if (deduplicator.isOwnedOrDismissed(rec.title, rec.author, rec.isbn, rec.workKey, rec.cfNodeIndex)) {
                continue
            }
            if (SignedPreferenceModel.isAuthorRejected(rec.author, rejectedAuthors)) continue
            val key = canonicalDedupKey(rec.title, rec.author)
            merged[key] = rec
        }

        for (live in liveResults) {
            if (BookTextMatcher.isSpamOrBoxSetTitle(live.title)) continue
            if (SignedPreferenceModel.isAuthorRejected(live.author, rejectedAuthors)) continue
            if (deduplicator.isOwnedOrDismissed(live.title, live.author, live.isbn, live.workKey)) continue
            val key = canonicalDedupKey(live.title, live.author)
            val existing = merged[key]
            val normLiveLang = LanguageDetector.normalizeIsoLanguage(live.language)
            if (existing != null) {
                // Never overwrite existing.language when existing.title wasn't localized (fixes lang="ch" bug!)
                val mergedLang = if (existing.language.isBlank()) normLiveLang else existing.language
                val safeLiveCover = if (live.coverUrl.isNotBlank() &&
                    !EditionLocalizer.isForeignCoverUrl(
                        coverUrl = live.coverUrl,
                        targetLanguage = mergedLang.ifBlank { "en" },
                        allowEnglishFallback = (mergedLang.isBlank() || mergedLang == "en"),
                    )
                ) {
                    live.coverUrl
                } else {
                    ""
                }
                merged[key] = existing.copy(
                    coverUrl = existing.coverUrl.ifBlank { safeLiveCover },
                    workKey = existing.workKey.ifBlank { live.workKey },
                    isbn = existing.isbn.ifBlank { live.isbn },
                    language = mergedLang,
                    sourceLabel = if (live.sourceLabel.isNotBlank() && !existing.sourceLabel.contains(live.sourceLabel)) {
                        "${existing.sourceLabel} · ${live.sourceLabel}"
                    } else {
                        existing.sourceLabel
                    },
                )
            } else {
                val canonicalTags = ThemeTaxonomy.canonicalizeTags(live.tags)
                val effectiveTags = canonicalTags.ifEmpty { live.tags }
                val isNf = ThemeTaxonomy.inferIsNonFiction(live.tags, live.title)
                val pref = preferenceModel.scoreFeatures(live.tags, live.author, isNf, live.firstPublishYear)
                val raw = pref * 0.85 + 0.15
                val firstTag = effectiveTags.firstOrNull()
                val liveSourceLabel = live.sourceLabel.ifBlank { "Live" }
                val reasonText = firstTag?.let { "Matches ${ThemeTaxonomy.formatTagLabel(it)}" }
                    ?: "Fresh from $liveSourceLabel"
                val reasonSpec = if (firstTag != null) {
                    RecommendationReasonSpec(
                        kind = RecommendationReasonSpec.KIND_MATCHES_THEME,
                        arg = ThemeTaxonomy.normalizeTag(firstTag),
                    )
                } else {
                    RecommendationReasonSpec(
                        kind = RecommendationReasonSpec.KIND_FRESH_FROM_SOURCE,
                        arg = liveSourceLabel,
                    )
                }
                merged[key] = DiscoveryRecommendation(
                    id = "live-$key",
                    title = live.title,
                    author = live.author,
                    isbn = live.isbn,
                    workKey = live.workKey,
                    coverUrl = live.coverUrl,
                    firstPublishYear = live.firstPublishYear,
                    tags = effectiveTags,
                    reason = reasonText,
                    reasonSpec = reasonSpec,
                    matchScore = scoreToMatchPercent(raw),
                    rawScore = raw,
                    isNonFiction = isNf,
                    sourceLabel = liveSourceLabel,
                    isLiveSource = true,
                    cfNodeIndex = -1,
                    language = normLiveLang,
                )
            }
        }
        return merged.values.sortedByDescending { it.rawScore }
    }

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
        targetLanguage: String = "",
        coverSource: BookSourcePreference = BookSourcePreference.OPEN_LIBRARY,
    ): LiveRefreshResult = coroutineScope {
        val resolvedLang = LanguageDetector.normalizeIsoLanguage(targetLanguage)
            .ifBlank { LanguageDetector.inferUserProfile(books).primaryLanguage }

        // Category-aware refresh: collect top picks across ALL 7 filters (deduplicated -> ~30-42 works,
        // resolved in just 2 batched OL Solr calls!) so Non-Fiction, Classics, Award Winners,
        // Next in Series, and New Authors are never starved.
        val categoryPicks = LinkedHashMap<String, DiscoveryRecommendation>()
        val titleHints = HashMap<String, String>()
        val canonicalTitles = HashMap<String, String>()
        if (graph != null && cfResult != null) {
            val perFilterLimits = listOf(
                DiscoveryFilter.ALL to minOf(limit, 14),
                DiscoveryFilter.NON_FICTION to 6,
                DiscoveryFilter.CLASSICS to 6,
                DiscoveryFilter.AWARD_WINNERS to 6,
                DiscoveryFilter.SERIES_NEXT to 6,
                DiscoveryFilter.NEW_AUTHORS to 6,
                DiscoveryFilter.FICTION to 6,
            )
            for ((catFilter, catLimit) in perFilterLimits) {
                val picks = generateGraphRecommendations(
                    books = books,
                    graph = graph,
                    cfResult = cfResult,
                    preferenceModel = preferenceModel,
                    dismissals = dismissals,
                    filter = catFilter,
                    limit = catLimit,
                    targetLanguage = resolvedLang,
                    coverSource = coverSource,
                )
                for (rec in picks) {
                    categoryPicks.putIfAbsent(rec.id, rec)
                    if (rec.cfNodeIndex in 0 until graph.size) {
                        val normWk = BookTextMatcher.normalizeWorkKey(rec.workKey)
                        if (normWk.isNotEmpty()) {
                            canonicalTitles.putIfAbsent(normWk, graph.nodeAt(rec.cfNodeIndex).title)
                            val hint = graph.localizedTitleOf(rec.cfNodeIndex, resolvedLang)
                            if (!hint.isNullOrBlank()) titleHints.putIfAbsent(normWk, hint)
                        }
                    }
                }
            }
        }
        val cfPicks = categoryPicks.values.toList()

        val localizedDeferred = async {
            EditionLocalizer.localizeRecommendations(
                recommendations = cfPicks,
                targetLanguage = resolvedLang,
                source = source,
                maxToLocalize = minOf(cfPicks.size, 42),
                includeEnglishCoverHealing = (coverSource != BookSourcePreference.NONE),
                titleHintsByWorkKey = titleHints,
                canonicalTitlesByWorkKey = canonicalTitles,
            )
        }
        val subjectDeferreds = topTags.take(2).map { tag ->
            async {
                val subjectQuery = ThemeTaxonomy.formatTagLabel(tag)
                source.searchBySubject(subjectQuery, limit = 8, language = resolvedLang)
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
            recommendations = merged.take(maxOf(limit, 48)),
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
            ThemeTaxonomy.canonicalizeTags(book.tags).forEach { tags.add(it) }
            if (nodeIdx >= 0 && graph != null) graph.forEachTag(nodeIdx) { tags.add(it) }
            val isNf = node?.isNonFiction ?: ThemeTaxonomy.inferIsNonFiction(book.tags, book.title)
            val year = book.firstPublishYear.takeIf { it != 0 } ?: (node?.firstPublishYear ?: 0)
            val rawCf = if (nodeIdx >= 0 && cfResult != null) cfResult.scores[nodeIdx] else 0.0
            val pref = preferenceModel.scoreFeatures(tags, book.author, isNf, year)
            val bayes = if (node != null) bayesianQualityPrior(node.avgRating, node.ratingsCount) else 0.0
            val awardBonus = if (node?.isAwardWinner == true) 0.08 else 0.0
            val score = rawCf * 1.65 + pref * 0.72 + bayes + awardBonus

            val bestSeed = if (nodeIdx >= 0 && cfResult != null) cfResult.bestSeedTitle[nodeIdx] else null
            val (reason, reasonSpec) = when {
                !bestSeed.isNullOrBlank() -> "Similar to $bestSeed" to RecommendationReasonSpec(
                    kind = RecommendationReasonSpec.KIND_SIMILAR_TO_SEED,
                    arg = bestSeed,
                )
                tags.isNotEmpty() -> {
                    val firstTag = tags.first()
                    "Matches ${ThemeTaxonomy.formatTagLabel(firstTag)}" to RecommendationReasonSpec(
                        kind = RecommendationReasonSpec.KIND_MATCHES_THEME,
                        arg = firstTag,
                    )
                }
                else -> "From your To Read shelf" to RecommendationReasonSpec(
                    kind = RecommendationReasonSpec.KIND_FROM_TBR,
                )
            }
            val (negativeReason, negativeReasonDetail) = if (pref < -0.25) {
                val badTag = tags.minByOrNull { preferenceModel.weightOf(SignedPreferenceModel.tagFeatureKey(it)) }
                if (badTag != null && preferenceModel.weightOf(SignedPreferenceModel.tagFeatureKey(badTag)) < -0.1) {
                    "Lower match for ${ThemeTaxonomy.formatTagLabel(badTag)}" to TbrNegativeReason.LowerMatchForTheme(badTag)
                } else {
                    "Lower match for your recent taste" to TbrNegativeReason.LowerMatchRecentTaste
                }
            } else {
                "" to null
            }
            TbrRankedBook(
                book = book,
                score = score,
                reason = reason,
                negativeReason = negativeReason,
                reasonSpec = reasonSpec,
                negativeReasonDetail = negativeReasonDetail,
            )
        }.sortedByDescending { it.score }
    }

    internal fun computeUserNonFictionShare(
        books: List<Book>,
        graph: TasteGraph?,
        matchedNodeByBookId: Map<String, Int>,
    ): Double {
        val readBooks = books.filter { it.status == ReadingStatus.READ }
        if (readBooks.isEmpty()) return 0.35
        var nfCount = 0
        var totalCategorized = 0
        for (book in readBooks) {
            val idx = matchedNodeByBookId[book.id] ?: -1
            val isNf: Boolean? = if (idx >= 0 && graph != null) {
                graph.nodeAt(idx).isNonFiction
            } else {
                ThemeTaxonomy.inferIsNonFictionOrNull(book.tags, book.title)
            }
            if (isNf != null) {
                if (isNf) nfCount++
                totalCategorized++
            }
        }
        return if (totalCategorized > 0) nfCount.toDouble() / totalCategorized else 0.35
    }

    internal fun bayesianQualityPrior(avgRating: Double, ratingsCount: Int): Double {
        if (avgRating <= 0.0 || ratingsCount <= 0) return 0.0
        val shrunk = (ratingsCount * avgRating + PRIOR_STRENGTH * PRIOR_MEAN) / (ratingsCount + PRIOR_STRENGTH)
        val delta = (shrunk - PRIOR_MEAN) * 0.45
        val popBoost = (ln(1.0 + ratingsCount) / 14.0).coerceAtMost(0.12)
        return (delta + popBoost).coerceIn(-0.22, 0.28)
    }

    private fun buildRecommendation(
        node: TasteBookNode,
        nodeIdx: Int,
        rawScore: Double,
        displayRawScore: Double,
        graph: TasteGraph,
        cfResult: CfScoringResult,
        seriesGuard: SeriesGuard,
        targetLanguage: String,
        coverSource: BookSourcePreference,
    ): DiscoveryRecommendation {
        val tags = graph.tagsOf(nodeIdx)
        val effPos = seriesGuard.effectivePosition(node.seriesPosition, nodeIdx)
        val (reason, reasonSpec) = buildReasonAndSpec(node, nodeIdx, effPos, tags, cfResult.bestSeedTitle[nodeIdx], seriesGuard)
        val matchPct = scoreToMatchPercent(displayRawScore)

        val langNorm = LanguageDetector.normalizeIsoLanguage(targetLanguage).ifBlank { "en" }
        val coverUrl = initialGraphCoverUrl(
            isbn = node.isbn,
            targetLanguage = langNorm,
            coverSource = coverSource,
            coverId = node.coverId,
        )

        // Instant offline localized display title on v4 graphs for non-English target readers
        val v4LocTitle = if (graph.formatVersion >= 4 && langNorm in V4_LOCALIZED_LANGS) {
            graph.localizedTitleOf(nodeIdx, langNorm)?.takeIf { !BookTextMatcher.isSpamOrBoxSetTitle(it) }
        } else {
            null
        }
        val displayTitle = v4LocTitle ?: node.title
        val displayLang = if (v4LocTitle != null) langNorm else "en"

        return DiscoveryRecommendation(
            id = "cf-${node.workKey.ifBlank { nodeIdx.toString() }}",
            title = displayTitle,
            author = node.author,
            isbn = node.isbn,
            workKey = node.workKey,
            coverUrl = coverUrl,
            firstPublishYear = node.firstPublishYear,
            tags = tags,
            reason = reason,
            reasonSpec = reasonSpec,
            matchScore = matchPct,
            rawScore = rawScore,
            isNonFiction = node.isNonFiction,
            isAwardWinner = node.isAwardWinner,
            hasAdaptation = node.hasAdaptation,
            country = node.country,
            series = node.series,
            seriesPosition = effPos,
            sourceLabel = "Taste Graph",
            isLiveSource = false,
            cfNodeIndex = nodeIdx,
            language = displayLang,
        )
    }

    /**
     * Aligns Non-Fiction and Fiction display scores onto a shared calibrated scale when both
     * macro-genres are present so balanced shelves don't display artificially depressed NF scores.
     */
    private fun alignMixedStrataForDisplay(
        ficRecs: List<DiscoveryRecommendation>,
        nfRecs: List<DiscoveryRecommendation>,
        userNfShare: Double,
    ): List<DiscoveryRecommendation> {
        // Pure single-genre shelves keep their raw scores untouched (never artificially lifting the unread genre)
        if (userNfShare < 0.15 || userNfShare > 0.85) {
            return ficRecs + nfRecs
        }
        val ficTop5 = ficRecs.take(5).map { it.rawScore }.average()
        val nfTop5 = nfRecs.take(5).map { it.rawScore }.average()

        // Gently center the weaker stratum toward the stronger stratum's top-5 level so sorting
        // monotonically by rawScore naturally interleaves Fiction & NF near the user's true ratio.
        val diff = ficTop5 - nfTop5
        if (kotlin.math.abs(diff) < 0.03) return ficRecs + nfRecs

        val alignedNf = if (diff > 0.0 && nfTop5 > -0.15) {
            val shift = (diff * 0.85).coerceIn(0.0, 0.55)
            nfRecs.map { rec ->
                val adjusted = rec.rawScore + shift
                rec.copy(rawScore = adjusted, matchScore = scoreToMatchPercent(adjusted))
            }
        } else {
            nfRecs
        }

        val alignedFic = if (diff < 0.0 && ficTop5 > -0.15) {
            val shift = ((-diff) * 0.85).coerceIn(0.0, 0.55)
            ficRecs.map { rec ->
                val adjusted = rec.rawScore + shift
                rec.copy(rawScore = adjusted, matchScore = scoreToMatchPercent(adjusted))
            }
        } else {
            ficRecs
        }

        return alignedFic + alignedNf
    }

    /**
     * Calibrates standalone Non-Fiction category display percentages so strong NF matches land
     * cleanly in `74–95%` instead of collapsing to `64–67%` due to lower NF graph density.
     */
    private fun calibrateSingleStratumDisplay(
        recs: List<DiscoveryRecommendation>,
        isNonFictionStratum: Boolean,
    ): List<DiscoveryRecommendation> {
        if (!isNonFictionStratum || recs.isEmpty()) return recs
        val top5Mean = recs.take(5).map { it.rawScore }.average()
        if (top5Mean <= 0.05 || top5Mean >= 1.15) return recs
        // Smoothly lift sparse-graph positive NF scores toward the standard [0.95..1.35] top-5 band
        val lift = (1.10 - top5Mean).coerceIn(0.0, 0.55)
        return recs.map { rec ->
            val adjusted = rec.rawScore + lift
            rec.copy(rawScore = adjusted, matchScore = scoreToMatchPercent(adjusted))
        }
    }

    private fun computeNodeScore(
        node: TasteBookNode,
        graph: TasteGraph,
        nodeIdx: Int,
        rawCf: Double,
        preferenceModel: SignedPreferenceModel,
        tagWeights: DoubleArray,
        seriesGuard: SeriesGuard,
        filter: DiscoveryFilter,
        isStage2Backfill: Boolean,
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
        val nextBonus = if (seriesGuard.isNextInstallment(node.series, node.seriesPosition, nodeIdx)) 0.35 else 0.0
        val backfillPenalty = if (isStage2Backfill && rawCf <= 0.01) -0.15 else 0.0
        // On v3 graphs where FLAG_PRESTIGE_AUTHOR inflated isAwardWinner, attenuate prestige-author bias
        val prestigeAttenuation = if (filter == DiscoveryFilter.AWARD_WINNERS &&
            graph.formatVersion <= 3 &&
            node.isPrestigeAuthor
        ) {
            -0.20
        } else {
            0.0
        }
        val classicsBonus = if (filter == DiscoveryFilter.CLASSICS) {
            var hasClassic = false
            graph.forEachTag(nodeIdx) { if (it == "classics") hasClassic = true }
            if (hasClassic) 0.12 else 0.0
        } else {
            0.0
        }
        return rawCf * 1.65 + pref * 0.72 + bayes + awardBonus + nextBonus + backfillPenalty + prestigeAttenuation + classicsBonus
    }

    private fun matchesNodeFilter(
        node: TasteBookNode,
        graph: TasteGraph,
        nodeIdx: Int,
        filter: DiscoveryFilter,
        seriesGuard: SeriesGuard,
    ): Boolean = when (filter) {
        DiscoveryFilter.ALL -> true
        DiscoveryFilter.FICTION -> !node.isNonFiction
        DiscoveryFilter.NON_FICTION -> node.isNonFiction
        DiscoveryFilter.NEW_AUTHORS -> true // Handled via O(1) CSR readAuthorMask
        DiscoveryFilter.AWARD_WINNERS -> node.isAwardWinner
        DiscoveryFilter.CLASSICS -> {
            if (node.firstPublishYear != 0) {
                node.firstPublishYear <= DiversityReranker.CLASSICS_MAX_YEAR
            } else {
                var hasClassic = false
                graph.forEachTag(nodeIdx) { if (it == "classics") hasClassic = true }
                hasClassic && node.avgRating >= 3.8
            }
        }
        DiscoveryFilter.SERIES_NEXT -> seriesGuard.isNextInstallment(node.series, node.seriesPosition, nodeIdx)
    }

    private fun libraryIsPredominantlyLatin(books: List<Book>): Boolean {
        if (books.isEmpty()) return true
        val latinCount = books.count { BookTextMatcher.isPredominantlyLatin(it.title) }
        return latinCount.toDouble() / books.size >= 0.5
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

    private fun buildReasonAndSpec(
        node: TasteBookNode,
        nodeIdx: Int,
        effectiveSeriesPos: Double,
        tags: List<String>,
        bestSeedTitle: String?,
        seriesGuard: SeriesGuard,
    ): Pair<String, RecommendationReasonSpec> {
        if (seriesGuard.isNextInstallment(node.series, node.seriesPosition, nodeIdx)) {
            return "Next in ${SeriesGuard.formatBadge(node.series, effectiveSeriesPos)}" to
                RecommendationReasonSpec(
                    kind = RecommendationReasonSpec.KIND_NEXT_IN_SERIES,
                    arg = node.series,
                    position = effectiveSeriesPos,
                )
        }
        if (!bestSeedTitle.isNullOrBlank()) {
            return "Because you liked $bestSeedTitle" to
                RecommendationReasonSpec(
                    kind = RecommendationReasonSpec.KIND_BECAUSE_YOU_LIKED,
                    arg = bestSeedTitle,
                )
        }
        if (node.isAwardWinner && tags.isNotEmpty()) {
            val tag = ThemeTaxonomy.normalizeTag(tags.first())
            return "Award-winning ${ThemeTaxonomy.formatTagLabel(tag)}" to
                RecommendationReasonSpec(
                    kind = RecommendationReasonSpec.KIND_AWARD_WINNING_THEME,
                    arg = tag,
                )
        }
        if (tags.isNotEmpty()) {
            val tag = ThemeTaxonomy.normalizeTag(tags.first())
            return "Fits your ${ThemeTaxonomy.formatTagLabel(tag)} taste" to
                RecommendationReasonSpec(
                    kind = RecommendationReasonSpec.KIND_FITS_THEME,
                    arg = tag,
                )
        }
        return "Recommended by Taste Graph" to
            RecommendationReasonSpec(kind = RecommendationReasonSpec.KIND_TASTE_GRAPH_PICK)
    }

    private fun inferReasonSpecFromLegacy(rec: DiscoveryRecommendation): RecommendationReasonSpec? {
        val raw = rec.reason.trim()
        if (raw.isEmpty()) return null
        return when {
            raw.startsWith("Because you liked ") -> RecommendationReasonSpec(
                kind = RecommendationReasonSpec.KIND_BECAUSE_YOU_LIKED,
                arg = raw.removePrefix("Because you liked ").trim(),
            )
            raw.startsWith("Next in ") && rec.series.isNotBlank() -> RecommendationReasonSpec(
                kind = RecommendationReasonSpec.KIND_NEXT_IN_SERIES,
                arg = rec.series,
                position = rec.seriesPosition,
            )
            raw.startsWith("Award-winning ") && rec.tags.isNotEmpty() -> RecommendationReasonSpec(
                kind = RecommendationReasonSpec.KIND_AWARD_WINNING_THEME,
                arg = ThemeTaxonomy.normalizeTag(rec.tags.first()),
            )
            raw.startsWith("Fits your ") && rec.tags.isNotEmpty() -> RecommendationReasonSpec(
                kind = RecommendationReasonSpec.KIND_FITS_THEME,
                arg = ThemeTaxonomy.normalizeTag(rec.tags.first()),
            )
            raw.startsWith("Matches ") && rec.tags.isNotEmpty() -> RecommendationReasonSpec(
                kind = RecommendationReasonSpec.KIND_MATCHES_THEME,
                arg = ThemeTaxonomy.normalizeTag(rec.tags.first()),
            )
            raw.startsWith("Fresh from ") -> RecommendationReasonSpec(
                kind = RecommendationReasonSpec.KIND_FRESH_FROM_SOURCE,
                arg = raw.removePrefix("Fresh from ").trim(),
            )
            raw == "Recommended by Taste Graph" -> RecommendationReasonSpec(
                kind = RecommendationReasonSpec.KIND_TASTE_GRAPH_PICK,
            )
            else -> null
        }
    }

    internal fun initialGraphCoverUrl(
        isbn: String,
        targetLanguage: String,
        coverSource: BookSourcePreference,
        coverId: Int = -1,
    ): String {
        if (coverSource != BookSourcePreference.OPEN_LIBRARY) return ""
        if (coverId > 0) {
            return "https://covers.openlibrary.org/b/id/$coverId-L.jpg?default=false"
        }
        val clean = BookTextMatcher.cleanIsbn(isbn)
        if (clean.isEmpty()) return ""
        val candidateUrl = "https://covers.openlibrary.org/b/isbn/$clean-L.jpg?default=false"
        return if (EditionLocalizer.isSafeCoverForLanguage(
                coverUrl = candidateUrl,
                isbn = clean,
                targetLanguage = targetLanguage,
                allowEnglishFallback = true,
            )
        ) {
            candidateUrl
        } else {
            ""
        }
    }

    internal fun canonicalDedupKey(title: String, author: String): String {
        val surnames = BookTextMatcher.authorSurnames(author).sorted().joinToString(",")
        return "${BookTextMatcher.normalizeDistinctTitleKey(title)}|$surnames"
    }

    internal fun scoreToMatchPercent(rawScore: Double): Int {
        val normalized = ((rawScore + 0.35) / 2.25).coerceIn(0.0, 1.0)
        return (52 + normalized * 47.0).roundToInt()
    }

    private data class ScoredNode(
        val index: Int,
        val score: Double,
    )
}
