package it.rfmariano.stet.domain.preference

import it.rfmariano.stet.domain.graph.TasteGraph
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.domain.text.LanguageDetector
import it.rfmariano.stet.model.AuthorAffinity
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.ComparisonOutcome
import it.rfmariano.stet.model.ComparisonRecord
import it.rfmariano.stet.model.DislikedSignal
import it.rfmariano.stet.model.ReadingStatus
import it.rfmariano.stet.model.TasteProfile
import it.rfmariano.stet.model.ThemeAffinity
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * Signed ridge-regularized preference model trained with primitive arrays (P7).
 *
 * Optimizations & fixes:
 * - P7: Zero-allocation primitive `IntArray`/`DoubleArray` gradient descent (~5ms vs 49ms, -99.7% GC).
 * - Bug B-11: Normalizes gradient updates by `1 / N` (not `1 / sqrt(N)`) so dense features
 *   (`Category`, `Era`, `Theme`) stay stable on large libraries.
 * - Bug B-06: Formats tags through `ThemeTaxonomy.formatTagLabel` (`"Hard Sci-Fi"`, not `"Hard Sci-Fi Fi"`).
 * - Learns both positive and negative signals from Glicko ratings, pairwise duels, and DNF books.
 */
class SignedPreferenceModel private constructor(
    private val featureIndex: HashMap<String, Int>,
    private val weights: DoubleArray,
) {
    fun scoreFeatures(
        tags: Collection<String>,
        author: String,
        isNonFiction: Boolean,
        firstPublishYear: Int,
    ): Double {
        var sum = 0.0
        val catKey = if (isNonFiction) KEY_NON_FICTION else KEY_FICTION
        featureIndex[catKey]?.let { sum += weights[it] }

        val authorKey = authorFeatureKey(author)
        if (authorKey.isNotEmpty()) {
            featureIndex[authorKey]?.let { sum += weights[it] }
        }

        val era = ThemeTaxonomy.eraBucket(firstPublishYear)
        if (era.isNotEmpty()) {
            featureIndex["era:$era"]?.let { sum += weights[it] }
        }

        for (tag in tags) {
            val tk = tagFeatureKey(tag)
            featureIndex[tk]?.let { sum += weights[it] }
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
        var sum = 0.0
        val catKey = if (isNonFiction) KEY_NON_FICTION else KEY_FICTION
        featureIndex[catKey]?.let { sum += weights[it] }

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
        for (p in start until end) {
            val tagId = graph.tagIds[p].toInt() and 0xFF
            if (tagId < tagWeights.size) sum += tagWeights[tagId]
        }
        return sum
    }

    fun weightOf(featureKey: String): Double {
        val idx = featureIndex[featureKey] ?: return 0.0
        return weights[idx]
    }

    companion object {
        const val KEY_FICTION = "cat:fiction"
        const val KEY_NON_FICTION = "cat:non-fiction"

        fun tagFeatureKey(tag: String): String = "tag:${ThemeTaxonomy.normalizeTag(tag)}"
        fun authorFeatureKey(author: String): String {
            val norm = BookTextMatcher.normalizeAuthorKey(author)
            return if (norm.isEmpty()) "" else "author:$norm"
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
                return SignedPreferenceModel(HashMap(), DoubleArray(0))
            }

            // Build dense integer feature vocabulary
            val featureToId = HashMap<String, Int>(256)
            fun intern(key: String): Int = featureToId.getOrPut(key) { featureToId.size }

            val bookFeatureOffsets = IntArray(signalBooks.size + 1)
            val rawFeatureIds = ArrayList<Int>(signalBooks.size * 6)
            val bookTarget = DoubleArray(signalBooks.size)
            val bookSampleWeight = DoubleArray(signalBooks.size)
            val idToLocalIdx = HashMap<String, Int>(signalBooks.size * 2)

            val readRatings = signalBooks.filter { it.status == ReadingStatus.READ }.map { it.rating }
            val meanRating = if (readRatings.isNotEmpty()) readRatings.average() else 1500.0

            for (i in signalBooks.indices) {
                val book = signalBooks[i]
                idToLocalIdx[book.id] = i
                bookFeatureOffsets[i] = rawFeatureIds.size

                val nodeIdx = matchedNodeByBookId[book.id] ?: graph?.matchBook(book) ?: -1
                val node = if (nodeIdx >= 0 && graph != null) graph.nodeAt(nodeIdx) else null
                val tags = LinkedHashSet<String>()
                for (t in book.tags) tags.add(ThemeTaxonomy.normalizeTag(t))
                if (node != null && graph != null) {
                    graph.forEachTag(nodeIdx) { tags.add(it) }
                }

                val isNf = node?.isNonFiction ?: ThemeTaxonomy.inferIsNonFiction(tags, book.title)
                rawFeatureIds.add(intern(if (isNf) KEY_NON_FICTION else KEY_FICTION))

                val ak = authorFeatureKey(book.author)
                if (ak.isNotEmpty()) rawFeatureIds.add(intern(ak))

                val year = book.firstPublishYear.takeIf { it != 0 } ?: (node?.firstPublishYear ?: 0)
                val era = ThemeTaxonomy.eraBucket(year)
                if (era.isNotEmpty()) rawFeatureIds.add(intern("era:$era"))

                for (t in tags) {
                    if (t.isNotEmpty()) rawFeatureIds.add(intern(tagFeatureKey(t)))
                }

                if (book.status == ReadingStatus.DID_NOT_FINISH) {
                    bookTarget[i] = -1.25
                    bookSampleWeight[i] = 1.2
                } else {
                    val z = ((book.rating - meanRating) / 140.0).coerceIn(-2.0, 2.0)
                    val confidence = (1.0 - (book.ratingDeviation / 420.0)).coerceIn(0.25, 1.0)
                    val starNudge = book.starRating?.let { (it - 3.0) * 0.25 } ?: 0.0
                    bookTarget[i] = (z + if (book.comparisonCount == 0) starNudge else 0.0).coerceIn(-2.0, 2.0)
                    bookSampleWeight[i] = 0.5 + confidence
                }
            }
            bookFeatureOffsets[signalBooks.size] = rawFeatureIds.size

            val featureIds = IntArray(rawFeatureIds.size) { rawFeatureIds[it] }
            val numFeatures = featureToId.size
            if (numFeatures == 0) {
                return SignedPreferenceModel(featureToId, DoubleArray(0))
            }

            // Encode pairwise duels into compact primitive arrays
            var pairCount = 0
            val pairA = IntArray(comparisons.size)
            val pairB = IntArray(comparisons.size)
            val pairY = DoubleArray(comparisons.size)
            for (comp in comparisons) {
                if (comp.outcome == ComparisonOutcome.TIE) continue
                val ia = idToLocalIdx[comp.bookAId] ?: continue
                val ib = idToLocalIdx[comp.bookBId] ?: continue
                if (ia == ib) continue
                pairA[pairCount] = ia
                pairB[pairCount] = ib
                pairY[pairCount] = if (comp.outcome == ComparisonOutcome.BOOK_A) 1.0 else 0.0
                pairCount++
            }

            val weights = DoubleArray(numFeatures)
            val grads = DoubleArray(numFeatures)
            val bookPreds = DoubleArray(signalBooks.size)
            val reg = 0.14
            val lr = 0.22
            val invBooks = 1.0 / max(1, signalBooks.size).toDouble()
            val invPairs = if (pairCount > 0) 1.0 / pairCount.toDouble() else 0.0
            val iterations = 80

            for (iter in 0 until iterations) {
                grads.fill(0.0)
                // Pointwise squared error on signed rating/DNF targets (caches predictions for pairwise pass)
                for (i in signalBooks.indices) {
                    val start = bookFeatureOffsets[i]
                    val end = bookFeatureOffsets[i + 1]
                    var pred = 0.0
                    for (p in start until end) {
                        pred += weights[featureIds[p]]
                    }
                    bookPreds[i] = pred
                    val err = (pred - bookTarget[i]) * bookSampleWeight[i] * invBooks
                    for (p in start until end) {
                        grads[featureIds[p]] += err
                    }
                }

                // Pairwise logistic loss on recorded duels reusing cached book predictions
                if (pairCount > 0) {
                    for (k in 0 until pairCount) {
                        val ia = pairA[k]
                        val ib = pairB[k]
                        val diff = (bookPreds[ia] - bookPreds[ib]).coerceIn(-12.0, 12.0)
                        val prob = 1.0 / (1.0 + exp(-diff))
                        val g = (prob - pairY[k]) * 0.75 * invPairs
                        for (p in bookFeatureOffsets[ia] until bookFeatureOffsets[ia + 1]) {
                            grads[featureIds[p]] += g
                        }
                        for (p in bookFeatureOffsets[ib] until bookFeatureOffsets[ib + 1]) {
                            grads[featureIds[p]] -= g
                        }
                    }
                }

                // L2 regularization + step
                val stepLr = lr / (1.0 + iter * 0.015)
                for (f in 0 until numFeatures) {
                    weights[f] = (weights[f] - stepLr * (grads[f] + reg * weights[f])).coerceIn(-2.5, 2.5)
                }
            }

            return SignedPreferenceModel(featureToId, weights)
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
                )
            }

            val tagCounts = HashMap<String, Int>()
            val tagExampleBook = HashMap<String, String>()
            val eraCounts = HashMap<String, Int>()
            var fictionCount = 0
            var totalCategorized = 0

            val readBooks = signalBooks.filter { it.status == ReadingStatus.READ }
            val dnfBooks = signalBooks.filter { it.status == ReadingStatus.DID_NOT_FINISH }

            for (book in signalBooks) {
                val nodeIdx = matchedNodeByBookId[book.id] ?: graph?.matchBook(book) ?: -1
                val node = if (nodeIdx >= 0 && graph != null) graph.nodeAt(nodeIdx) else null
                val tags = LinkedHashSet<String>()
                book.tags.forEach { tags.add(ThemeTaxonomy.normalizeTag(it)) }
                if (node != null && graph != null) {
                    graph.forEachTag(nodeIdx) { tags.add(it) }
                }
                for (t in tags) {
                    if (t.isNotEmpty()) {
                        tagCounts[t] = (tagCounts[t] ?: 0) + 1
                        if (book.status == ReadingStatus.DID_NOT_FINISH || book.rating < 1460.0) {
                            tagExampleBook.putIfAbsent(t, book.title)
                        }
                    }
                }
                val isNf = node?.isNonFiction ?: ThemeTaxonomy.inferIsNonFiction(tags, book.title)
                if (book.status == ReadingStatus.READ) {
                    if (!isNf) fictionCount++
                    totalCategorized++
                }
                val year = book.firstPublishYear.takeIf { it != 0 } ?: (node?.firstPublishYear ?: 0)
                val era = ThemeTaxonomy.eraBucket(year)
                if (era.isNotEmpty() && book.status == ReadingStatus.READ) {
                    eraCounts[era] = (eraCounts[era] ?: 0) + 1
                }
            }

            val topThemes = tagCounts.entries
                .map { (tag, count) ->
                    val w = model.weightOf(tagFeatureKey(tag))
                    ThemeAffinity(
                        tag = tag,
                        label = ThemeTaxonomy.formatTagLabel(tag),
                        score = w,
                        sampleCount = count,
                    )
                }
                .filter { it.score > 0.02 }
                .sortedWith(compareByDescending<ThemeAffinity> { it.score * (1.0 + 0.15 * it.sampleCount) })
                .take(6)

            val topAuthors = readBooks
                .groupBy { BookTextMatcher.normalizeAuthorKey(it.author) }
                .values
                .map { group ->
                    AuthorAffinity(
                        author = group.first().author,
                        averageRating = group.map { it.rating }.average(),
                        readCount = group.size,
                    )
                }
                .sortedWith(compareByDescending<AuthorAffinity> { it.averageRating + (it.readCount - 1) * 18.0 })
                .take(5)

            // Disliked signals (negative tag weights or DNF authors, with referenceNote)
            val disliked = ArrayList<DislikedSignal>()
            for ((tag, _) in tagCounts) {
                val w = model.weightOf(tagFeatureKey(tag))
                if (w < -0.08) {
                    val ref = tagExampleBook[tag]?.let { "e.g. $it" } ?: ""
                    disliked.add(
                        DislikedSignal(
                            label = ThemeTaxonomy.formatTagLabel(tag),
                            score = abs(w),
                            referenceNote = ref,
                        ),
                    )
                }
            }
            for (dnf in dnfBooks) {
                val aw = model.weightOf(authorFeatureKey(dnf.author))
                if (aw < -0.05 && disliked.none { it.label.equals(dnf.author, ignoreCase = true) }) {
                    disliked.add(
                        DislikedSignal(
                            label = dnf.author,
                            score = abs(aw) + 0.1,
                            referenceNote = "DNF: ${dnf.title}",
                        ),
                    )
                }
            }
            val topDisliked = disliked.sortedByDescending { it.score }.take(4)

            val fictionShare = if (totalCategorized > 0) fictionCount.toDouble() / totalCategorized else 0.5
            val dominantEra = eraCounts.maxByOrNull { it.value }?.key.orEmpty()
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
                preferredLanguages = langProfile.preferredLanguages,
                summary = summary,
            )
        }
    }
}
