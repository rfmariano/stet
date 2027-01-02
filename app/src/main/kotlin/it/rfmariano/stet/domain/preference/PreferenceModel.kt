package it.rfmariano.stet.domain.preference

import it.rfmariano.stet.domain.graph.TasteGraph
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.domain.text.LanguageDetector
import it.rfmariano.stet.model.AuthorAffinity
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.ComparisonOutcome
import it.rfmariano.stet.model.ComparisonRecord
import it.rfmariano.stet.model.DislikedSignal
import it.rfmariano.stet.model.DislikedSignalKind
import it.rfmariano.stet.model.EraBucket
import it.rfmariano.stet.model.ReadingStatus
import it.rfmariano.stet.model.TasteProfile
import it.rfmariano.stet.model.TasteSummary
import it.rfmariano.stet.model.ThemeAffinity
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Signed ridge-regularized preference model trained with primitive arrays (pure JVM).
 *
 * General algorithmic upgrades:
 * - General narrator/translator/co-author resolution (`resolveBookAuthors`).
 * - Raw BISAC/OL/Apple tag canonicalization strictly into the 43 canonical graph slugs.
 * - Tri-state `inferIsNonFictionOrNull` + zero-sum `cat:contrast` (`reg=0.45`) + scalar `bias` (`reg=0.01`).
 * - Sublinear `1/sqrt(k)` positive tag length normalization + un-diluted `1.45x` negative tag repulsion.
 * - Explicit `(READ+ > DNF)` BPR margin pairs alongside recorded pairwise duels.
 * - Conditional `dnfRejectedAuthors` separating rejected DNF authors from loved authors with 1 DNF.
 */
class SignedPreferenceModel private constructor(
    private val bias: Double,
    private val featureIndex: HashMap<String, Int>,
    private val weights: DoubleArray,
) {
    fun scoreFeatures(
        tags: Collection<String>,
        author: String,
        isNonFiction: Boolean,
        firstPublishYear: Int,
    ): Double {
        var sum = bias
        featureIndex[KEY_CAT_CONTRAST]?.let { idx ->
            sum += weights[idx] * if (isNonFiction) 1.0 else -1.0
        }

        val authorSegs = BookTextMatcher.splitAuthors(author)
        if (authorSegs.isNotEmpty()) {
            val invA = 1.0 / sqrt(authorSegs.size.toDouble())
            for (seg in authorSegs) {
                val ak = authorFeatureKey(seg)
                if (ak.isNotEmpty()) {
                    featureIndex[ak]?.let { sum += weights[it] * invA }
                }
            }
        }

        val era = ThemeTaxonomy.eraBucket(firstPublishYear)
        if (era.isNotEmpty()) {
            featureIndex["era:$era"]?.let { sum += weights[it] }
        }

        val canonicalTags = ThemeTaxonomy.canonicalizeTags(tags)
        if (canonicalTags.isNotEmpty()) {
            var posSum = 0.0
            var negSum = 0.0
            for (tag in canonicalTags) {
                val w = featureIndex[tagFeatureKey(tag)]?.let { weights[it] } ?: 0.0
                if (w > 0.0) posSum += w else if (w < 0.0) negSum += w
            }
            sum += posSum / sqrt(canonicalTags.size.toDouble())
            sum += negSum * NEGATIVE_TAG_AMPLIFIER
        }
        return sum
    }

    fun precomputeTagWeights(tagVocab: Array<String>): DoubleArray =
        DoubleArray(tagVocab.size) { i -> weightOf(tagFeatureKey(tagVocab[i])) }

    fun scoreGraphNode(
        graph: TasteGraph,
        nodeIdx: Int,
        tagWeights: DoubleArray,
        author: String,
        isNonFiction: Boolean,
        firstPublishYear: Int,
    ): Double {
        var sum = bias
        featureIndex[KEY_CAT_CONTRAST]?.let { idx ->
            sum += weights[idx] * if (isNonFiction) 1.0 else -1.0
        }

        val authorKey = authorFeatureKey(author)
        if (authorKey.isNotEmpty()) {
            featureIndex[authorKey]?.let { sum += weights[it] }
        }

        val era = ThemeTaxonomy.eraBucket(firstPublishYear)
        if (era.isNotEmpty()) {
            featureIndex["era:$era"]?.let { sum += weights[it] }
        }

        val start = graph.tagOffsets[nodeIdx]
        val end = graph.tagOffsets[nodeIdx + 1]
        val k = end - start
        if (k > 0) {
            var posSum = 0.0
            var negSum = 0.0
            for (p in start until end) {
                val tagId = graph.tagIds[p].toInt() and 0xFF
                if (tagId < tagWeights.size) {
                    val w = tagWeights[tagId]
                    if (w > 0.0) posSum += w else if (w < 0.0) negSum += w
                }
            }
            sum += posSum / sqrt(k.toDouble())
            sum += negSum * NEGATIVE_TAG_AMPLIFIER
        }
        return sum
    }

    fun weightOf(featureKey: String): Double {
        if (featureKey == KEY_NON_FICTION) {
            return featureIndex[KEY_CAT_CONTRAST]?.let { weights[it] } ?: 0.0
        }
        if (featureKey == KEY_FICTION) {
            return featureIndex[KEY_CAT_CONTRAST]?.let { -weights[it] } ?: 0.0
        }
        val idx = featureIndex[featureKey] ?: return 0.0
        return weights[idx]
    }

    companion object {
        const val KEY_FICTION = "cat:fiction"
        const val KEY_NON_FICTION = "cat:non-fiction"
        const val KEY_CAT_CONTRAST = "cat:contrast"
        private const val NEGATIVE_TAG_AMPLIFIER = 1.45

        fun tagFeatureKey(tag: String): String = "tag:${ThemeTaxonomy.normalizeTag(tag)}"

        fun authorFeatureKey(author: String): String {
            val norm = BookTextMatcher.normalizeAuthorKey(author)
            return if (norm.isEmpty()) "" else "author:$norm"
        }

        /**
         * General narrator/translator/co-author resolution (zero hardcoded names):
         * 1. Split multi-author strings cleanly (handling cautious "Last, First" inversion).
         * 2. If matched graph node's author matches a strict subset of segments via `isSameAuthor`,
         *    drop audiobook narrators / translators automatically.
         * 3. Else if exactly 1 segment matches a solo author elsewhere on the shelf, attribute to it.
         * 4. Otherwise retain all co-authors.
         */
        fun resolveBookAuthors(
            books: List<Book>,
            graph: TasteGraph? = null,
            matchedNodeByBookId: Map<String, Int> = emptyMap(),
        ): Map<String, List<String>> {
            val soloAuthors = ArrayList<String>(books.size)
            for (b in books) {
                val segs = BookTextMatcher.splitAuthors(b.author)
                if (segs.size == 1) soloAuthors.add(segs[0])
            }
            val resolved = HashMap<String, List<String>>(books.size * 2)
            for (book in books) {
                val segs = BookTextMatcher.splitAuthors(book.author)
                if (segs.size <= 1) {
                    resolved[book.id] = segs
                    continue
                }
                val nodeIdx = matchedNodeByBookId[book.id] ?: graph?.matchBook(book) ?: -1
                val nodeAuthor = if (nodeIdx >= 0 && graph != null) graph.nodeAt(nodeIdx).author else ""
                if (nodeAuthor.isNotBlank()) {
                    val matchedSegs = segs.filter { BookTextMatcher.isSameAuthor(it, nodeAuthor) }
                    if (matchedSegs.isNotEmpty() && matchedSegs.size < segs.size) {
                        resolved[book.id] = listOf(nodeAuthor)
                        continue
                    }
                }
                val shelfMatches = segs.filter { seg ->
                    soloAuthors.any { solo -> BookTextMatcher.isSameAuthor(seg, solo) }
                }
                if (shelfMatches.size == 1) {
                    resolved[book.id] = shelfMatches
                } else {
                    resolved[book.id] = segs
                }
            }
            return resolved
        }

        /**
         * Returns canonical authors who should be hard-excluded from discovery and Reading Plan CF:
         * authors with >= 1 `DID_NOT_FINISH` book and 0 positively-rated `READ` books.
         * (Preserves loved authors when the user merely DNF'd one title by them.)
         */
        fun dnfRejectedAuthors(
            books: List<Book>,
            resolvedAuthors: Map<String, List<String>>,
        ): List<String> {
            val dnfBooks = books.filter { it.status == ReadingStatus.DID_NOT_FINISH }
            if (dnfBooks.isEmpty()) return emptyList()

            val readBooks = books.filter { it.status == ReadingStatus.READ }
            val meanRating = if (readBooks.isNotEmpty()) readBooks.map { it.rating }.average() else 1500.0
            val stdDev = computeStdDev(readBooks.map { it.rating }, meanRating)
            val differentiated = readBooks.any { it.comparisonCount > 0 } && stdDev >= 25.0

            val positivelyReadAuthors = ArrayList<String>()
            for (rb in readBooks) {
                val isPositive = when {
                    differentiated && rb.comparisonCount > 0 -> rb.rating >= meanRating - 40.0
                    rb.starRating != null -> rb.starRating >= 3.5
                    else -> true // Cold-start / FRESH_SLATE READ book counts as positive
                }
                if (isPositive) {
                    val authors = resolvedAuthors[rb.id] ?: BookTextMatcher.splitAuthors(rb.author)
                    positivelyReadAuthors.addAll(authors)
                }
            }

            val rejected = ArrayList<String>()
            for (dnf in dnfBooks) {
                val authors = resolvedAuthors[dnf.id] ?: BookTextMatcher.splitAuthors(dnf.author)
                for (a in authors) {
                    if (a.isBlank()) continue
                    val hasPositiveRead = positivelyReadAuthors.any { pos -> BookTextMatcher.isSameAuthor(a, pos) }
                    if (!hasPositiveRead && rejected.none { BookTextMatcher.isSameAuthor(a, it) }) {
                        rejected.add(a)
                    }
                }
            }
            return rejected
        }

        fun isAuthorRejected(candidateAuthor: String, rejectedAuthors: Collection<String>): Boolean {
            if (candidateAuthor.isBlank() || rejectedAuthors.isEmpty()) return false
            return rejectedAuthors.any { rej -> BookTextMatcher.isSameAuthor(candidateAuthor, rej) }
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

        fun fit(
            books: List<Book>,
            comparisons: List<ComparisonRecord>,
            graph: TasteGraph? = null,
            matchedNodeByBookId: Map<String, Int> = emptyMap(),
        ): SignedPreferenceModel {
            val signalBooks = books.filter {
                it.status == ReadingStatus.READ || it.status == ReadingStatus.DID_NOT_FINISH
            }
            if (signalBooks.isEmpty()) {
                return SignedPreferenceModel(0.0, HashMap(), DoubleArray(0))
            }

            val resolvedAuthors = resolveBookAuthors(books, graph, matchedNodeByBookId)

            val featureToId = HashMap<String, Int>(256)
            val featureReg = ArrayList<Double>(256)
            fun intern(key: String, reg: Double = 0.14): Int =
                featureToId.getOrPut(key) {
                    featureReg.add(reg)
                    featureToId.size
                }

            val bookFeatureOffsets = IntArray(signalBooks.size + 1)
            val rawFeatureIds = ArrayList<Int>(signalBooks.size * 6)
            val rawFeatureVals = ArrayList<Double>(signalBooks.size * 6)
            val bookTarget = DoubleArray(signalBooks.size)
            val bookSampleWeight = DoubleArray(signalBooks.size)
            val idToLocalIdx = HashMap<String, Int>(signalBooks.size * 2)

            val readBooks = signalBooks.filter { it.status == ReadingStatus.READ }
            val readRatings = readBooks.map { it.rating }
            val meanRating = if (readRatings.isNotEmpty()) readRatings.average() else 1500.0
            val stdDev = computeStdDev(readRatings, meanRating)
            val hasDifferentiated = readBooks.any { it.comparisonCount > 0 } && stdDev >= 25.0

            val positiveReadLocalIndices = ArrayList<Int>()
            val dnfLocalIndices = ArrayList<Int>()

            for (i in signalBooks.indices) {
                val book = signalBooks[i]
                idToLocalIdx[book.id] = i
                bookFeatureOffsets[i] = rawFeatureIds.size

                val nodeIdx = matchedNodeByBookId[book.id] ?: graph?.matchBook(book) ?: -1
                val node = if (nodeIdx >= 0 && graph != null) graph.nodeAt(nodeIdx) else null

                val tags = LinkedHashSet<String>()
                for (ct in ThemeTaxonomy.canonicalizeTags(book.tags)) tags.add(ct)
                if (node != null && graph != null) {
                    graph.forEachTag(nodeIdx) { tags.add(it) }
                }

                // Tri-state macro-genre contrast (omitted when unknown so untagged books don't bias Fiction)
                val isNf: Boolean? = node?.isNonFiction ?: ThemeTaxonomy.inferIsNonFictionOrNull(book.tags, book.title)
                if (isNf != null) {
                    rawFeatureIds.add(intern(KEY_CAT_CONTRAST, reg = 0.45))
                    rawFeatureVals.add(if (isNf) 1.0 else -1.0)
                }

                val authors = resolvedAuthors[book.id].orEmpty().ifEmpty { BookTextMatcher.splitAuthors(book.author) }
                if (authors.isNotEmpty()) {
                    val invA = 1.0 / sqrt(authors.size.toDouble())
                    for (a in authors) {
                        val ak = authorFeatureKey(a)
                        if (ak.isNotEmpty()) {
                            rawFeatureIds.add(intern(ak, reg = 0.14))
                            rawFeatureVals.add(invA)
                        }
                    }
                }

                val year = book.firstPublishYear.takeIf { it != 0 } ?: (node?.firstPublishYear ?: 0)
                val era = ThemeTaxonomy.eraBucket(year)
                if (era.isNotEmpty()) {
                    rawFeatureIds.add(intern("era:$era", reg = 0.18))
                    rawFeatureVals.add(1.0)
                }

                if (tags.isNotEmpty()) {
                    val invT = 1.0 / sqrt(tags.size.toDouble())
                    for (t in tags) {
                        rawFeatureIds.add(intern(tagFeatureKey(t), reg = 0.14))
                        rawFeatureVals.add(invT)
                    }
                }

                if (book.status == ReadingStatus.DID_NOT_FINISH) {
                    bookTarget[i] = -1.25
                    bookSampleWeight[i] = 1.30
                    dnfLocalIndices.add(i)
                } else {
                    if (hasDifferentiated && book.comparisonCount > 0) {
                        val z = ((book.rating - meanRating) / max(stdDev, 110.0)).coerceIn(-2.0, 2.0)
                        val confidence = (1.0 - (book.ratingDeviation / 420.0)).coerceIn(0.25, 1.0)
                        bookTarget[i] = z
                        bookSampleWeight[i] = 0.5 + confidence
                        if (z >= 0.0) positiveReadLocalIndices.add(i)
                    } else if (book.starRating != null) {
                        val starTarget = ((book.starRating - 3.0) * 0.45).coerceIn(-1.2, 1.2)
                        bookTarget[i] = starTarget
                        bookSampleWeight[i] = 0.85
                        if (book.starRating >= 3.5) positiveReadLocalIndices.add(i)
                    } else {
                        // FRESH_SLATE / unduelled cold-start READ book keeps mild positive target
                        bookTarget[i] = 0.45
                        bookSampleWeight[i] = 0.75
                        positiveReadLocalIndices.add(i)
                    }
                }
            }
            bookFeatureOffsets[signalBooks.size] = rawFeatureIds.size

            val featureIds = IntArray(rawFeatureIds.size) { rawFeatureIds[it] }
            val featureVals = DoubleArray(rawFeatureVals.size) { rawFeatureVals[it] }
            val numFeatures = featureToId.size
            if (numFeatures == 0) {
                return SignedPreferenceModel(0.0, featureToId, DoubleArray(0))
            }

            // Encode explicit pairwise duels
            var duelCount = 0
            val duelA = IntArray(comparisons.size)
            val duelB = IntArray(comparisons.size)
            val duelY = DoubleArray(comparisons.size)
            for (comp in comparisons) {
                if (comp.outcome == ComparisonOutcome.TIE) continue
                val ia = idToLocalIdx[comp.bookAId] ?: continue
                val ib = idToLocalIdx[comp.bookBId] ?: continue
                if (ia == ib) continue
                duelA[duelCount] = ia
                duelB[duelCount] = ib
                duelY[duelCount] = if (comp.outcome == ComparisonOutcome.BOOK_A) 1.0 else 0.0
                duelCount++
            }

            // Encode explicit (READ+ > DNF) BPR margin pairs (bounded for O(ms) mobile speed)
            val topPosForBpr = if (positiveReadLocalIndices.size <= 20) {
                positiveReadLocalIndices
            } else {
                positiveReadLocalIndices.sortedByDescending { bookTarget[it] }.take(20)
            }
            val bprMax = topPosForBpr.size * dnfLocalIndices.size
            val bprPos = IntArray(bprMax)
            val bprNeg = IntArray(bprMax)
            var bprCount = 0
            for (pIdx in topPosForBpr) {
                for (dIdx in dnfLocalIndices) {
                    bprPos[bprCount] = pIdx
                    bprNeg[bprCount] = dIdx
                    bprCount++
                }
            }

            var bias = 0.0
            val weights = DoubleArray(numFeatures)
            val grads = DoubleArray(numFeatures)
            val bookPreds = DoubleArray(signalBooks.size)
            val regArr = DoubleArray(numFeatures) { featureReg[it] }
            val regBias = 0.01
            val lr = 0.24
            val invBooks = 1.0 / max(1, signalBooks.size).toDouble()
            val invDuels = if (duelCount > 0) 1.0 / duelCount.toDouble() else 0.0
            val invBpr = if (bprCount > 0) 1.0 / bprCount.toDouble() else 0.0
            val iterations = 85

            for (iter in 0 until iterations) {
                grads.fill(0.0)
                var biasGrad = 0.0

                for (i in signalBooks.indices) {
                    val start = bookFeatureOffsets[i]
                    val end = bookFeatureOffsets[i + 1]
                    var pred = bias
                    for (p in start until end) {
                        pred += weights[featureIds[p]] * featureVals[p]
                    }
                    bookPreds[i] = pred
                    val err = (pred - bookTarget[i]) * bookSampleWeight[i] * invBooks
                    biasGrad += err
                    for (p in start until end) {
                        grads[featureIds[p]] += err * featureVals[p]
                    }
                }

                // Pairwise logistic loss on recorded duels
                if (duelCount > 0) {
                    for (k in 0 until duelCount) {
                        val ia = duelA[k]
                        val ib = duelB[k]
                        val diff = (bookPreds[ia] - bookPreds[ib]).coerceIn(-12.0, 12.0)
                        val prob = 1.0 / (1.0 + exp(-diff))
                        val g = (prob - duelY[k]) * 0.75 * invDuels
                        for (p in bookFeatureOffsets[ia] until bookFeatureOffsets[ia + 1]) {
                            grads[featureIds[p]] += g * featureVals[p]
                        }
                        for (p in bookFeatureOffsets[ib] until bookFeatureOffsets[ib + 1]) {
                            grads[featureIds[p]] -= g * featureVals[p]
                        }
                    }
                }

                // Explicit (READ+ > DNF) BPR margin loss (target margin 0.6)
                if (bprCount > 0) {
                    for (k in 0 until bprCount) {
                        val ip = bprPos[k]
                        val id = bprNeg[k]
                        val diff = (bookPreds[ip] - bookPreds[id] - 0.6).coerceIn(-12.0, 12.0)
                        val prob = 1.0 / (1.0 + exp(-diff))
                        val g = (prob - 1.0) * 0.55 * invBpr
                        for (p in bookFeatureOffsets[ip] until bookFeatureOffsets[ip + 1]) {
                            grads[featureIds[p]] += g * featureVals[p]
                        }
                        for (p in bookFeatureOffsets[id] until bookFeatureOffsets[id + 1]) {
                            grads[featureIds[p]] -= g * featureVals[p]
                        }
                    }
                }

                val stepLr = lr / (1.0 + iter * 0.015)
                bias = (bias - stepLr * (biasGrad + regBias * bias)).coerceIn(-1.5, 1.5)
                for (f in 0 until numFeatures) {
                    weights[f] = (weights[f] - stepLr * (grads[f] + regArr[f] * weights[f])).coerceIn(-2.5, 2.5)
                }
            }

            return SignedPreferenceModel(bias, featureToId, weights)
        }

        fun buildTasteProfile(
            books: List<Book>,
            model: SignedPreferenceModel,
            graph: TasteGraph? = null,
            matchedNodeByBookId: Map<String, Int> = emptyMap(),
        ): TasteProfile {
            val langProfile = LanguageDetector.inferUserProfile(books)
            val signalBooks = books.filter {
                it.status == ReadingStatus.READ || it.status == ReadingStatus.DID_NOT_FINISH
            }
            if (signalBooks.isEmpty()) {
                return TasteProfile(
                    preferredLanguages = langProfile.preferredLanguages,
                    summary = "Duel a few books you've read to unlock your Taste DNA.",
                    summaryDetail = TasteSummary.Empty,
                )
            }

            val resolvedAuthors = resolveBookAuthors(books, graph, matchedNodeByBookId)
            val tagCounts = HashMap<String, Int>()
            val posReadTagCounts = HashMap<String, Int>()
            val tagExampleBook = HashMap<String, String>()
            val eraCounts = HashMap<EraBucket, Int>()
            var fictionCount = 0
            var totalCategorized = 0

            val readBooks = signalBooks.filter { it.status == ReadingStatus.READ }
            val dnfBooks = signalBooks.filter { it.status == ReadingStatus.DID_NOT_FINISH }
            val meanReadRating = if (readBooks.isNotEmpty()) readBooks.map { it.rating }.average() else 1500.0
            val stdRead = computeStdDev(readBooks.map { it.rating }, meanReadRating)
            val hasDifferentiated = readBooks.any { it.comparisonCount > 0 } && stdRead >= 25.0

            for (book in signalBooks) {
                val nodeIdx = matchedNodeByBookId[book.id] ?: graph?.matchBook(book) ?: -1
                val node = if (nodeIdx >= 0 && graph != null) graph.nodeAt(nodeIdx) else null
                val tags = LinkedHashSet<String>()
                for (ct in ThemeTaxonomy.canonicalizeTags(book.tags)) tags.add(ct)
                if (node != null && graph != null) {
                    graph.forEachTag(nodeIdx) { tags.add(it) }
                }
                val isPositiveRead = book.status == ReadingStatus.READ && (
                    !hasDifferentiated ||
                        (book.comparisonCount > 0 && book.rating >= meanReadRating - 20.0) ||
                        (book.comparisonCount == 0 && (book.starRating == null || book.starRating >= 3.5))
                    )
                for (t in tags) {
                    if (t in ThemeTaxonomy.CANONICAL_TAGS) {
                        tagCounts[t] = (tagCounts[t] ?: 0) + 1
                        if (isPositiveRead) {
                            posReadTagCounts[t] = (posReadTagCounts[t] ?: 0) + 1
                        }
                        if (book.status == ReadingStatus.DID_NOT_FINISH || (hasDifferentiated && book.rating < meanReadRating - 40.0)) {
                            tagExampleBook.putIfAbsent(t, book.title)
                        }
                    }
                }
                val isNf: Boolean? = node?.isNonFiction ?: ThemeTaxonomy.inferIsNonFictionOrNull(book.tags, book.title)
                if (book.status == ReadingStatus.READ && isNf != null) {
                    if (!isNf) fictionCount++
                    totalCategorized++
                }
                val year = book.firstPublishYear.takeIf { it != 0 } ?: (node?.firstPublishYear ?: 0)
                val era = ThemeTaxonomy.eraBucketEnum(year)
                if (era != null && book.status == ReadingStatus.READ) {
                    eraCounts[era] = (eraCounts[era] ?: 0) + 1
                }
            }

            val totalReads = max(1, readBooks.size).toDouble()
            val topThemes = tagCounts.entries
                .mapNotNull { (tag, count) ->
                    val w = model.weightOf(tagFeatureKey(tag))
                    val posCount = posReadTagCounts[tag] ?: 0
                    // Exclude disliked tags; blend positive model contrast with shelf prevalence so
                    // single-genre shelves still surface their true dominant genres instead of 1-book quirks.
                    if (posCount == 0 || w < -0.04) return@mapNotNull null
                    val combined = (w.coerceAtLeast(0.0) + 0.35 * ln(1.0 + posCount)) *
                        (1.0 + 0.30 * (posCount / totalReads))
                    ThemeAffinity(
                        tag = tag,
                        label = ThemeTaxonomy.formatTagLabel(tag),
                        score = combined,
                        sampleCount = count,
                    )
                }
                .sortedByDescending { it.score }
                .take(6)

            // Group top authors using resolved canonical authors (merges narrators/translators & transliterations)
            data class AuthorCluster(
                var displayName: String,
                val ratings: MutableList<Double> = ArrayList(),
            )
            val clusters = ArrayList<AuthorCluster>()
            for (rb in readBooks) {
                val authors = resolvedAuthors[rb.id].orEmpty().ifEmpty { BookTextMatcher.splitAuthors(rb.author) }
                for (a in authors) {
                    if (a.isBlank()) continue
                    val existing = clusters.firstOrNull { BookTextMatcher.isSameAuthor(it.displayName, a) }
                    if (existing != null) {
                        existing.ratings.add(rb.rating)
                        // Prefer cleaner non-comma, longer Latin display name
                        if (',' in existing.displayName && ',' !in a) {
                            existing.displayName = a
                        }
                    } else {
                        clusters.add(AuthorCluster(displayName = a, ratings = mutableListOf(rb.rating)))
                    }
                }
            }
            val topAuthors = clusters
                .map { c ->
                    AuthorAffinity(
                        author = c.displayName,
                        averageRating = c.ratings.average(),
                        readCount = c.ratings.size,
                    )
                }
                .filter { !hasDifferentiated || readBooks.size < 6 || it.averageRating >= meanReadRating - 30.0 }
                .sortedWith(compareByDescending<AuthorAffinity> { it.averageRating + (it.readCount - 1) * 18.0 })
                .take(5)

            // Disliked signals (negative canonical tag weights + DNF-rejected authors, with structured kind)
            val disliked = ArrayList<DislikedSignal>()
            for ((tag, _) in tagCounts) {
                val w = model.weightOf(tagFeatureKey(tag))
                if (w < -0.06) {
                    val exampleTitle = tagExampleBook[tag].orEmpty()
                    val ref = if (exampleTitle.isNotEmpty()) "e.g. $exampleTitle" else ""
                    disliked.add(
                        DislikedSignal(
                            label = ThemeTaxonomy.formatTagLabel(tag),
                            score = abs(w),
                            referenceNote = ref,
                            kind = DislikedSignalKind.Theme(tag = tag, exampleBookTitle = exampleTitle),
                        ),
                    )
                }
            }
            val rejectedAuthors = dnfRejectedAuthors(books, resolvedAuthors)
            for (dnf in dnfBooks) {
                val authors = resolvedAuthors[dnf.id].orEmpty().ifEmpty { BookTextMatcher.splitAuthors(dnf.author) }
                for (a in authors) {
                    if (!isAuthorRejected(a, rejectedAuthors)) continue
                    val aw = model.weightOf(authorFeatureKey(a))
                    if (disliked.none { BookTextMatcher.isSameAuthor(it.label, a) }) {
                        disliked.add(
                            DislikedSignal(
                                label = a,
                                score = abs(aw) + 0.12,
                                referenceNote = "DNF: ${dnf.title}",
                                kind = DislikedSignalKind.Author(authorName = a, dnfBookTitle = dnf.title),
                            ),
                        )
                    }
                }
            }
            val topDisliked = disliked.sortedByDescending { it.score }.take(4)

            val fictionShare = if (totalCategorized > 0) fictionCount.toDouble() / totalCategorized else 0.5
            val dominantEraBucket = eraCounts.maxByOrNull { it.value }?.key
            val dominantEra = dominantEraBucket?.key.orEmpty()
            val summaryDetail = if (topThemes.isNotEmpty()) {
                TasteSummary.ThemesAndEra(
                    topThemeTags = topThemes.take(3).map { it.tag },
                    dominantEra = dominantEraBucket,
                )
            } else {
                TasteSummary.RankedShelfCount(readCount = readBooks.size)
            }
            val summary = buildString {
                if (topThemes.isNotEmpty()) {
                    append("Drawn to ")
                    append(topThemes.take(3).joinToString(", ") { it.label })
                    if (dominantEra.isNotEmpty()) {
                        append(" · mostly ")
                        append(dominantEra)
                    }
                } else {
                    append("${readBooks.size} ranked books on your shelf")
                }
            }

            return TasteProfile(
                topThemes = topThemes,
                topAuthors = topAuthors,
                dislikedSignals = topDisliked,
                fictionShare = fictionShare,
                dominantEra = dominantEra,
                dominantEraBucket = dominantEraBucket,
                preferredLanguages = langProfile.preferredLanguages,
                summary = summary,
                summaryDetail = summaryDetail,
            )
        }
    }
}
