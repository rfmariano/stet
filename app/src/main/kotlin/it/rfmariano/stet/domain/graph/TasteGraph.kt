package it.rfmariano.stet.domain.graph

import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.model.Book
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.util.Arrays
import java.util.zip.GZIPInputStream
import kotlin.math.pow

data class SeriesInferenceMetadata(
    val inferredPositionsByNode: Map<Int, Double>,
    val numberedSeriesKeys: Set<String>,
)

data class TasteBookNode(
    val index: Int,
    val title: String,
    val author: String,
    val isbn: String,
    val workKey: String,
    val firstPublishYear: Int,
    val avgRating: Double,
    val ratingsCount: Int,
    val country: String,
    val series: String,
    val seriesPosition: Double,
    val flags: Int,
    val coverId: Int = -1,
) {
    val isNonFiction: Boolean get() = (flags and FLAG_NON_FICTION) != 0
    val isChildrensOrMg: Boolean get() = (flags and FLAG_CHILDRENS_OR_MG) != 0
    val isAwardWinner: Boolean get() = (flags and FLAG_AWARD_WINNER) != 0
    val hasAdaptation: Boolean get() = (flags and FLAG_HAS_ADAPTATION) != 0
    val isBoxSetOrNoise: Boolean get() = (flags and FLAG_BOX_SET_OR_NOISE) != 0
    val isPrestigeAuthor: Boolean get() = (flags and FLAG_PRESTIGE_AUTHOR) != 0

    companion object {
        const val FLAG_NON_FICTION = 0x01
        const val FLAG_CHILDRENS_OR_MG = 0x02
        const val FLAG_AWARD_WINNER = 0x04
        const val FLAG_HAS_ADAPTATION = 0x08
        const val FLAG_BOX_SET_OR_NOISE = 0x10
        const val FLAG_PRESTIGE_AUTHOR = 0x20
    }
}

/**
 * Compact, primitive-array CSR collaborative taste graph (.fcfg v2, v3, and v4).
 *
 * v4 backward-compatible trailing blocks (per locked spec):
 * - Unsigned UInt16 `edgeWeights` (unchanged across v2/v3/v4)
 * - `coverIds: Int32[numBooks]` (`-1` if absent)
 * - `localizedTitles` CSR (`langId: u8` in `0=it,1=es,2=fr,3=de,4=pt` + `str_u16`)
 * - `secondaryWorkKeys`: `(workKey: str_u8, nodeIdx: u16)` merged into `byWorkKey`
 */
class TasteGraph private constructor(
    val formatVersion: Int,
    val nodes: Array<TasteBookNode>,
    @PublishedApi internal val tagVocab: Array<String>,
    @PublishedApi internal val tagOffsets: IntArray,
    @PublishedApi internal val tagIds: ByteArray,
    @PublishedApi internal val edgeOffsets: IntArray,
    @PublishedApi internal val edgeTargets: ShortArray,
    @PublishedApi internal val edgeWeights: ShortArray,
    @PublishedApi internal val aliasOffsets: IntArray,
    @PublishedApi internal val aliasKeys: Array<String>,
    private val localizedOffsets: IntArray,
    private val localizedLangIds: ByteArray,
    private val localizedTitles: Array<String>,
    private val localizedTitleKeys: Array<String>,
    private val isbnKeys: LongArray,
    private val isbnBookIds: ShortArray,
    private val surnameRanges: HashMap<String, Long>,
    private val surnameBookIds: ShortArray,
    private val phoneticSurnameRanges: HashMap<String, Long>,
    private val phoneticSurnameBookIds: ShortArray,
    private val byWorkKey: HashMap<String, Int>,
    private val hubDamping: DoubleArray,
    private val runtimeSpamMask: BooleanArray,
    private val latinTitleMask: BooleanArray,
) {
    val size: Int get() = nodes.size
    val totalEdges: Int get() = edgeTargets.size

    /** Cached chronological series inference (computed at most once per TasteGraph instance). */
    internal val seriesMetadata: SeriesInferenceMetadata by lazy(LazyThreadSafetyMode.PUBLICATION) {
        computeSeriesInference(nodes)
    }

    fun isRuntimeSpamOrBoxSet(index: Int): Boolean = runtimeSpamMask[index]

    fun isPredominantlyLatinTitle(index: Int): Boolean = latinTitleMask[index]

    /**
     * O(|authors| * avgBooksPerAuthor) bitmask of all graph nodes matching any author in [authors]
     * via exact or Slavic/European phonetic surname CSR lookup + `isSameAuthor` verification.
     */
    fun nodesMatchingAuthors(authors: Collection<String>): BooleanArray {
        val mask = BooleanArray(nodes.size)
        if (authors.isEmpty()) return mask
        val visited = HashSet<Int>(authors.size * 4)
        for (author in authors) {
            if (author.isBlank()) continue
            for (sur in BookTextMatcher.authorSurnames(author)) {
                val range = surnameRanges[sur] ?: continue
                val start = (range ushr 32).toInt()
                val end = (range and 0xFFFFFFFFL).toInt()
                for (p in start until end) {
                    val idx = surnameBookIds[p].toInt() and 0xFFFF
                    if (!mask[idx] && BookTextMatcher.isSameAuthor(author, nodes[idx].author)) {
                        mask[idx] = true
                        visited.add(idx)
                    }
                }
            }
            for (ph in BookTextMatcher.phoneticSurnames(author)) {
                val range = phoneticSurnameRanges[ph] ?: continue
                val start = (range ushr 32).toInt()
                val end = (range and 0xFFFFFFFFL).toInt()
                for (p in start until end) {
                    val idx = phoneticSurnameBookIds[p].toInt() and 0xFFFF
                    if (!mask[idx] && idx !in visited && BookTextMatcher.isSameAuthor(author, nodes[idx].author)) {
                        mask[idx] = true
                        visited.add(idx)
                    }
                }
            }
        }
        return mask
    }

    private val byTitleLazy: HashMap<String, IntArray> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val grouped = HashMap<String, MutableList<Int>>(nodes.size * 2)
        fun addKey(key: String, idx: Int) {
            if (key.isEmpty()) return
            val list = grouped.getOrPut(key) { ArrayList(2) }
            if (list.isEmpty() || list.last() != idx) list.add(idx)
        }
        for (i in nodes.indices) {
            addKey(BookTextMatcher.normalizeTitleKey(nodes[i].title), i)
            val aStart = aliasOffsets[i]
            val aEnd = aliasOffsets[i + 1]
            for (p in aStart until aEnd) {
                addKey(aliasKeys[p], i)
            }
            val lStart = localizedOffsets[i]
            val lEnd = localizedOffsets[i + 1]
            for (p in lStart until lEnd) {
                addKey(localizedTitleKeys[p], i)
            }
        }
        val compact = HashMap<String, IntArray>(grouped.size)
        for ((k, list) in grouped) {
            compact[k] = list.toIntArray()
        }
        compact
    }

    fun nodeAt(index: Int): TasteBookNode = nodes[index]

    fun degreeOf(index: Int): Int = edgeOffsets[index + 1] - edgeOffsets[index]

    fun hubDampingOf(index: Int): Double = hubDamping[index]

    fun localizedTitleOf(index: Int, language: String): String? {
        val langId = languageToId(language)
        if (langId < 0) return null
        val start = localizedOffsets[index]
        val end = localizedOffsets[index + 1]
        for (p in start until end) {
            if ((localizedLangIds[p].toInt() and 0xFF) == langId) {
                val t = localizedTitles[p]
                if (t.isNotBlank()) return t
            }
        }
        return null
    }

    inline fun forEachNeighbor(index: Int, action: (neighborIndex: Int, weight: Double) -> Unit) {
        val start = edgeOffsets[index]
        val end = edgeOffsets[index + 1]
        for (p in start until end) {
            val target = edgeTargets[p].toInt() and 0xFFFF
            val weight = (edgeWeights[p].toInt() and 0xFFFF) / 65535.0
            action(target, weight)
        }
    }

    inline fun forEachTag(index: Int, action: (tag: String) -> Unit) {
        val start = tagOffsets[index]
        val end = tagOffsets[index + 1]
        for (p in start until end) {
            action(tagVocab[tagIds[p].toInt() and 0xFF])
        }
    }

    fun tagsOf(index: Int): List<String> {
        val start = tagOffsets[index]
        val end = tagOffsets[index + 1]
        if (start == end) return emptyList()
        val out = ArrayList<String>(end - start)
        for (p in start until end) {
            out.add(tagVocab[tagIds[p].toInt() and 0xFF])
        }
        return out
    }

    fun aliasesOf(index: Int): List<String> {
        val start = aliasOffsets[index]
        val end = aliasOffsets[index + 1]
        if (start == end) return emptyList()
        val out = ArrayList<String>(end - start)
        for (p in start until end) {
            out.add(aliasKeys[p])
        }
        return out
    }

    private fun hasAliasKey(index: Int, targetTitleKey: String, legacyAlts: List<String>): Boolean {
        val altI = if (targetTitleKey.length >= 6 && targetTitleKey.startsWith("i")) targetTitleKey.substring(1) else null
        val altDie = if (targetTitleKey.length >= 8 && targetTitleKey.startsWith("die")) targetTitleKey.substring(3) else null

        val aStart = aliasOffsets[index]
        val aEnd = aliasOffsets[index + 1]
        for (p in aStart until aEnd) {
            val ak = aliasKeys[p]
            if (ak == targetTitleKey ||
                (altI != null && ak == altI) ||
                (altDie != null && ak == altDie) ||
                (legacyAlts.isNotEmpty() && ak in legacyAlts)
            ) {
                return true
            }
        }
        val lStart = localizedOffsets[index]
        val lEnd = localizedOffsets[index + 1]
        for (p in lStart until lEnd) {
            val lk = localizedTitleKeys[p]
            if (lk == targetTitleKey ||
                (altI != null && lk == altI) ||
                (altDie != null && lk == altDie) ||
                (legacyAlts.isNotEmpty() && lk in legacyAlts)
            ) {
                return true
            }
        }
        return false
    }

    private fun hasCloseAliasKey(index: Int, targetTitleKey: String): Boolean {
        if (targetTitleKey.length < 6) return false
        val aStart = aliasOffsets[index]
        val aEnd = aliasOffsets[index + 1]
        for (p in aStart until aEnd) {
            val ak = aliasKeys[p]
            if (ak.length >= 6 && BookTextMatcher.isCloseTitleSpell(targetTitleKey, ak)) {
                return true
            }
        }
        val lStart = localizedOffsets[index]
        val lEnd = localizedOffsets[index + 1]
        for (p in lStart until lEnd) {
            val lk = localizedTitleKeys[p]
            if (lk.length >= 6 && BookTextMatcher.isCloseTitleSpell(targetTitleKey, lk)) {
                return true
            }
        }
        return false
    }

    private fun hasConflictingOrdinals(titleA: String, titleB: String): Boolean {
        val ordA = BookTextMatcher.extractOrdinalSignature(titleA)
        val ordB = BookTextMatcher.extractOrdinalSignature(titleB)
        return ordA.isNotEmpty() && ordB.isNotEmpty() && ordA != ordB
    }

    fun findByIsbn(rawIsbn: String): Int {
        val packed = BookTextMatcher.isbnCoreToLong(rawIsbn)
        if (packed < 0L || isbnKeys.isEmpty()) return -1
        val pos = Arrays.binarySearch(isbnKeys, packed)
        return if (pos >= 0) isbnBookIds[pos].toInt() and 0xFFFF else -1
    }

    fun findByWorkKey(workKey: String): Int {
        val norm = BookTextMatcher.normalizeWorkKey(workKey)
        if (norm.isEmpty()) return -1
        return byWorkKey[norm] ?: -1
    }

    /**
     * Matches a library book to a node index in the taste graph, or -1 if unmatched.
     * Lookup order: exact workKey (incl. v4 secondaryWorkKeys) -> exact ISBN core ->
     * exact author-surname CSR scan -> Slavic/European phonetic surname CSR scan ->
     * unique-title fallback (including non-Latin graph authors).
     */
    fun matchBook(book: Book): Int = matchBook(book.title, book.author, book.isbn, book.workKey)

    fun matchBook(title: String, author: String, isbn: String = "", workKey: String = ""): Int {
        if (workKey.isNotBlank()) {
            val byWk = findByWorkKey(workKey)
            if (byWk >= 0) return byWk
        }
        if (isbn.isNotBlank()) {
            val byIsbn = findByIsbn(isbn)
            if (byIsbn >= 0) return byIsbn
        }
        val targetTitleKey = BookTextMatcher.normalizeTitleKey(title)
        if (targetTitleKey.isEmpty()) return -1
        val legacyAlts = BookTextMatcher.legacyV3TitleKeys(title)

        // 1. Exact surname CSR scan
        val surnames = BookTextMatcher.authorSurnames(author)
        if (surnames.isNotEmpty()) {
            val exactHit = scanAuthorBlock(
                keys = surnames,
                ranges = surnameRanges,
                bookIds = surnameBookIds,
                title = title,
                author = author,
                targetTitleKey = targetTitleKey,
                legacyAlts = legacyAlts,
            )
            if (exactHit >= 0) return exactHit
        }

        // 2. Slavic/European phonetic surname CSR fallback (e.g. Dostoevsky <-> Dostoievski)
        val phoneticSurnames = BookTextMatcher.phoneticSurnames(author)
        if (phoneticSurnames.isNotEmpty()) {
            val phoneticHit = scanAuthorBlock(
                keys = phoneticSurnames,
                ranges = phoneticSurnameRanges,
                bookIds = phoneticSurnameBookIds,
                title = title,
                author = author,
                targetTitleKey = targetTitleKey,
                legacyAlts = legacyAlts,
            )
            if (phoneticHit >= 0) return phoneticHit
        }

        // 3. Unique title/alias fallback (when author is blank, transliterated, or non-Latin in graph)
        if (targetTitleKey.length >= 6) {
            val candidates = byTitleLazy[targetTitleKey]
                ?: legacyAlts.firstNotNullOfOrNull { byTitleLazy[it] }
            if (candidates != null && candidates.size == 1) {
                val idx = candidates[0]
                val candidate = nodes[idx]
                val authorCompatible = author.isBlank() ||
                    BookTextMatcher.isSameAuthor(author, candidate.author) ||
                    !BookTextMatcher.hasLatinLetters(candidate.author) ||
                    !BookTextMatcher.hasLatinLetters(author)
                if (authorCompatible && !hasConflictingOrdinals(title, candidate.title)) {
                    val aliasMatch = hasAliasKey(idx, targetTitleKey, legacyAlts)
                    if (aliasMatch || !BookTextMatcher.hasConflictingSubtitles(title, candidate.title)) {
                        return idx
                    }
                }
            }
        }
        return -1
    }

    private fun scanAuthorBlock(
        keys: List<String>,
        ranges: HashMap<String, Long>,
        bookIds: ShortArray,
        title: String,
        author: String,
        targetTitleKey: String,
        legacyAlts: List<String>,
    ): Int {
        var fuzzyMatch = -1
        for (key in keys) {
            val range = ranges[key] ?: continue
            val start = (range ushr 32).toInt()
            val end = (range and 0xFFFFFFFFL).toInt()
            for (p in start until end) {
                val idx = bookIds[p].toInt() and 0xFFFF
                val node = nodes[idx]
                if (!BookTextMatcher.isSameAuthor(author, node.author)) continue

                // Check alias/localized-title match FIRST so cross-lingual subtitles or European ordinals never block it!
                if (hasAliasKey(idx, targetTitleKey, legacyAlts)) {
                    return idx
                }

                val nodeTitleKey = BookTextMatcher.normalizeTitleKey(node.title)
                if (nodeTitleKey == targetTitleKey) {
                    if (!BookTextMatcher.hasConflictingSubtitles(title, node.title) &&
                        !hasConflictingOrdinals(title, node.title)
                    ) {
                        return idx
                    }
                }

                if (fuzzyMatch < 0) {
                    if (!BookTextMatcher.hasConflictingSubtitles(title, node.title) &&
                        BookTextMatcher.isSameWorkTitle(title, node.title)
                    ) {
                        fuzzyMatch = idx
                    } else if (!hasConflictingOrdinals(title, node.title) &&
                        hasCloseAliasKey(idx, targetTitleKey)
                    ) {
                        fuzzyMatch = idx
                    }
                }
            }
        }
        return fuzzyMatch
    }

    companion object {
        private const val MAGIC = 0x46434647 // "FCFG"
        private const val VERSION_2 = 2
        private const val VERSION_3 = 3
        private const val VERSION_4 = 4

        private val LOC_LANG_CODES = arrayOf("it", "es", "fr", "de", "pt")

        private fun languageToId(language: String): Int {
            val code = language.trim().lowercase().take(2)
            for (i in LOC_LANG_CODES.indices) {
                if (LOC_LANG_CODES[i] == code) return i
            }
            return -1
        }

        /**
         * Loads a gzip-compressed `.fcfg` v2, v3, or v4 stream using reusable byte buffers
         * and primitive arrays.
         */
        fun loadFromStream(rawStream: InputStream): TasteGraph {
            val dis = DataInputStream(BufferedInputStream(GZIPInputStream(BufferedInputStream(rawStream, 32_768), 32_768), 32_768))
            val magic = dis.readInt()
            if (magic != MAGIC) {
                throw IllegalArgumentException("Invalid taste graph magic: 0x${magic.toString(16)}")
            }
            val version = dis.readUnsignedByte()
            if (version !in VERSION_2..VERSION_4) {
                throw IllegalArgumentException(
                    "Unsupported taste graph version: $version (expected $VERSION_2..$VERSION_4)",
                )
            }

            val numBooks = dis.readUnsignedShort()
            val numTags = dis.readUnsignedByte()
            val numCountries = dis.readUnsignedByte()
            val numSeries = dis.readUnsignedShort()
            val numEdges = dis.readInt()
            if (numBooks == 0 || numEdges < 0) {
                throw IllegalArgumentException("Invalid graph counts: books=$numBooks edges=$numEdges")
            }

            var scratch = ByteArray(1024)
            fun readUtf(len: Int): String {
                if (len == 0) return ""
                if (len > scratch.size) {
                    scratch = ByteArray(maxOf(len, scratch.size * 2))
                }
                dis.readFully(scratch, 0, len)
                return String(scratch, 0, len, Charsets.UTF_8)
            }
            fun readStrU16(): String = readUtf(dis.readUnsignedShort())
            fun readStrU8(): String = readUtf(dis.readUnsignedByte())

            val tagVocab = Array(numTags) { readStrU16() }
            val countryVocab = Array(numCountries) { readStrU16() }
            val seriesVocab = Array(numSeries) { readStrU16() }

            val numAuthors = dis.readUnsignedShort()
            val authorVocab = Array(numAuthors) { readStrU16() }

            val tagOffsets = IntArray(numBooks + 1)
            var tagCap = numBooks * 4
            var tagIds = ByteArray(tagCap)
            var tagPos = 0

            val byWorkKey = HashMap<String, Int>(numBooks * 2)
            var isbnCap = numBooks
            var rawIsbnKeys = LongArray(isbnCap)
            var rawIsbnIds = ShortArray(isbnCap)
            var isbnCount = 0

            val nodes = Array(numBooks) { idx ->
                val title = readStrU16()
                val authorId = dis.readUnsignedShort()
                val author = if (authorId < authorVocab.size) authorVocab[authorId] else ""
                val isbn = readStrU8()
                val workKey = readStrU8()
                val year = dis.readShort().toInt()
                val avgRatingX100 = dis.readUnsignedShort()
                val ratingsCount = dis.readInt()
                val countryId = dis.readUnsignedByte()
                val seriesId = dis.readUnsignedShort()
                val seriesPosX10 = dis.readUnsignedByte()
                val flags = dis.readUnsignedByte()

                val tCount = dis.readUnsignedByte()
                tagOffsets[idx] = tagPos
                if (tagPos + tCount > tagCap) {
                    tagCap = maxOf(tagCap * 2, tagPos + tCount)
                    tagIds = tagIds.copyOf(tagCap)
                }
                for (t in 0 until tCount) {
                    val tagId = dis.readUnsignedByte()
                    if (tagId >= tagVocab.size) {
                        throw IllegalArgumentException("Tag index out of bounds at book $idx: $tagId >= ${tagVocab.size}")
                    }
                    tagIds[tagPos++] = tagId.toByte()
                }

                val normWk = BookTextMatcher.normalizeWorkKey(workKey)
                if (normWk.isNotEmpty()) {
                    byWorkKey[normWk] = idx
                }
                val packedIsbn = BookTextMatcher.isbnCoreToLong(isbn)
                if (packedIsbn >= 0L) {
                    if (isbnCount == isbnCap) {
                        isbnCap *= 2
                        rawIsbnKeys = rawIsbnKeys.copyOf(isbnCap)
                        rawIsbnIds = rawIsbnIds.copyOf(isbnCap)
                    }
                    rawIsbnKeys[isbnCount] = packedIsbn
                    rawIsbnIds[isbnCount] = idx.toShort()
                    isbnCount++
                }

                TasteBookNode(
                    index = idx,
                    title = title,
                    author = author,
                    isbn = isbn,
                    workKey = workKey,
                    firstPublishYear = year,
                    avgRating = avgRatingX100 / 100.0,
                    ratingsCount = ratingsCount,
                    country = if (countryId < countryVocab.size) countryVocab[countryId] else "",
                    series = if (seriesId < seriesVocab.size) seriesVocab[seriesId] else "",
                    seriesPosition = seriesPosX10 / 10.0,
                    flags = flags,
                )
            }
            tagOffsets[numBooks] = tagPos
            val finalTagIds = if (tagPos == tagIds.size) tagIds else tagIds.copyOf(tagPos)

            val edgeOffsets = IntArray(numBooks + 1)
            val edgeTargets = ShortArray(numEdges)
            val edgeWeights = ShortArray(numEdges)
            var edgePos = 0
            for (i in 0 until numBooks) {
                edgeOffsets[i] = edgePos
                val deg = dis.readUnsignedByte()
                if (edgePos + deg > numEdges) {
                    throw EOFException("Edge count overflow at book $i")
                }
                for (e in 0 until deg) {
                    val target = dis.readUnsignedShort()
                    if (target >= numBooks) {
                        throw IllegalArgumentException("Edge target out of bounds at book $i: $target >= $numBooks")
                    }
                    edgeTargets[edgePos] = target.toShort()
                    edgeWeights[edgePos] = dis.readShort()
                    edgePos++
                }
            }
            edgeOffsets[numBooks] = edgePos

            val aliasOffsets = IntArray(numBooks + 1)
            val aliasKeys: Array<String>
            if (version >= VERSION_3) {
                val totalAliases = dis.readInt()
                if (totalAliases < 0) {
                    throw IllegalArgumentException("Invalid alias count: $totalAliases")
                }
                aliasKeys = Array(totalAliases) { "" }
                var aliasPos = 0
                for (i in 0 until numBooks) {
                    aliasOffsets[i] = aliasPos
                    val aCount = dis.readUnsignedByte()
                    if (aliasPos + aCount > totalAliases) {
                        throw EOFException("Alias count overflow at book $i")
                    }
                    for (a in 0 until aCount) {
                        aliasKeys[aliasPos++] = readStrU8()
                    }
                }
                aliasOffsets[numBooks] = aliasPos
            } else {
                aliasKeys = emptyArray()
            }

            // v4 trailing blocks (per locked spec #20)
            val localizedOffsets = IntArray(numBooks + 1)
            var localizedLangIds = ByteArray(0)
            var localizedTitles = emptyArray<String>()
            var localizedTitleKeys = emptyArray<String>()

            if (version >= VERSION_4) {
                // Block 1: coverIds: Int32[numBooks] (-1 if absent)
                for (i in 0 until numBooks) {
                    val coverId = dis.readInt()
                    if (coverId > 0) {
                        nodes[i] = nodes[i].copy(coverId = coverId)
                    }
                }

                // Block 2: localizedTitles CSR (totalLocalized: Int32; per book count: u8 x (langId: u8, str_u16))
                val totalLocalized = dis.readInt()
                if (totalLocalized < 0) {
                    throw IllegalArgumentException("Invalid localized titles count: $totalLocalized")
                }
                val rawLocLangs = ByteArray(totalLocalized)
                val rawLocTitles = Array(totalLocalized) { "" }
                val rawLocKeys = Array(totalLocalized) { "" }
                var locPos = 0
                for (i in 0 until numBooks) {
                    localizedOffsets[i] = locPos
                    val cnt = dis.readUnsignedByte()
                    if (locPos + cnt > totalLocalized) {
                        throw EOFException("Localized title count overflow at book $i")
                    }
                    for (k in 0 until cnt) {
                        val langId = dis.readUnsignedByte()
                        val locTitle = readStrU16()
                        if (langId in LOC_LANG_CODES.indices && locTitle.isNotBlank()) {
                            rawLocLangs[locPos] = langId.toByte()
                            rawLocTitles[locPos] = locTitle
                            rawLocKeys[locPos] = BookTextMatcher.normalizeTitleKey(locTitle)
                            locPos++
                        }
                    }
                }
                localizedOffsets[numBooks] = locPos
                localizedLangIds = if (locPos == rawLocLangs.size) rawLocLangs else rawLocLangs.copyOf(locPos)
                localizedTitles = if (locPos == rawLocTitles.size) rawLocTitles else Array(locPos) { rawLocTitles[it] }
                localizedTitleKeys = if (locPos == rawLocKeys.size) rawLocKeys else Array(locPos) { rawLocKeys[it] }

                // Block 3: secondaryWorkKeys (numSecondary: Int32; numSecondary x (wk: str_u8, nodeIdx: u16))
                val numSecondary = dis.readInt()
                if (numSecondary < 0) {
                    throw IllegalArgumentException("Invalid secondary workKey count: $numSecondary")
                }
                for (s in 0 until numSecondary) {
                    val wk = readStrU8()
                    val nodeIdx = dis.readUnsignedShort()
                    if (nodeIdx < numBooks) {
                        val normWk = BookTextMatcher.normalizeWorkKey(wk)
                        if (normWk.isNotEmpty()) {
                            byWorkKey.putIfAbsent(normWk, nodeIdx)
                        }
                    }
                }
            }

            val (sortedIsbnKeys, sortedIsbnIds) = sortIsbnIndex(rawIsbnKeys, rawIsbnIds, isbnCount)
            val (surnameRanges, surnameBookIds) = buildAuthorKeyCsr(nodes) { BookTextMatcher.authorSurnames(it) }
            val (phoneticRanges, phoneticIds) = buildAuthorKeyCsr(nodes) { BookTextMatcher.phoneticSurnames(it) }
            val hubDamping = computeHubDamping(numBooks, edgeTargets, edgeWeights)
            val runtimeSpamMask = BooleanArray(numBooks) { i ->
                nodes[i].isBoxSetOrNoise || BookTextMatcher.isSpamOrBoxSetTitle(nodes[i].title)
            }
            val latinTitleMask = BooleanArray(numBooks) { i ->
                BookTextMatcher.isPredominantlyLatin(nodes[i].title)
            }

            return TasteGraph(
                formatVersion = version,
                nodes = nodes,
                tagVocab = tagVocab,
                tagOffsets = tagOffsets,
                tagIds = finalTagIds,
                edgeOffsets = edgeOffsets,
                edgeTargets = edgeTargets,
                edgeWeights = edgeWeights,
                aliasOffsets = aliasOffsets,
                aliasKeys = aliasKeys,
                localizedOffsets = localizedOffsets,
                localizedLangIds = localizedLangIds,
                localizedTitles = localizedTitles,
                localizedTitleKeys = localizedTitleKeys,
                isbnKeys = sortedIsbnKeys,
                isbnBookIds = sortedIsbnIds,
                surnameRanges = surnameRanges,
                surnameBookIds = surnameBookIds,
                phoneticSurnameRanges = phoneticRanges,
                phoneticSurnameBookIds = phoneticIds,
                byWorkKey = byWorkKey,
                hubDamping = hubDamping,
                runtimeSpamMask = runtimeSpamMask,
                latinTitleMask = latinTitleMask,
            )
        }

        /**
         * In-memory constructor for fast synthetic unit tests without needing gzip serialization.
         */
        fun fromSynthetic(
            nodes: List<TasteBookNode>,
            tagsPerNode: List<List<String>>,
            edgesPerNode: List<List<Pair<Int, Double>>>,
            aliasesPerNode: List<List<String>> = emptyList(),
            localizedTitlesPerNode: List<Map<String, String>> = emptyList(),
            secondaryWorkKeys: Map<String, Int> = emptyMap(),
            formatVersion: Int = VERSION_3,
        ): TasteGraph {
            val tagVocabList = tagsPerNode.flatten().distinct().sorted()
            val tagIdMap = tagVocabList.withIndex().associate { it.value to it.index }
            val tagOffsets = IntArray(nodes.size + 1)
            val totalTags = tagsPerNode.sumOf { it.size }
            val tagIds = ByteArray(totalTags)
            var tp = 0
            for (i in nodes.indices) {
                tagOffsets[i] = tp
                for (t in tagsPerNode[i]) {
                    tagIds[tp++] = (tagIdMap[t] ?: 0).toByte()
                }
            }
            tagOffsets[nodes.size] = tp

            val totalEdges = edgesPerNode.sumOf { it.size }
            val edgeOffsets = IntArray(nodes.size + 1)
            val edgeTargets = ShortArray(totalEdges)
            val edgeWeights = ShortArray(totalEdges)
            var ep = 0
            for (i in nodes.indices) {
                edgeOffsets[i] = ep
                for ((t, w) in edgesPerNode[i]) {
                    edgeTargets[ep] = t.toShort()
                    edgeWeights[ep] = (w.coerceIn(0.0, 1.0) * 65535.0).toInt().toShort()
                    ep++
                }
            }
            edgeOffsets[nodes.size] = ep

            val nodeArray = nodes.toTypedArray()
            val byWorkKey = HashMap<String, Int>()
            val rawKeys = LongArray(nodes.size)
            val rawIds = ShortArray(nodes.size)
            var ic = 0
            for (i in nodeArray.indices) {
                val wk = BookTextMatcher.normalizeWorkKey(nodeArray[i].workKey)
                if (wk.isNotEmpty()) byWorkKey[wk] = i
                val packed = BookTextMatcher.isbnCoreToLong(nodeArray[i].isbn)
                if (packed >= 0L) {
                    rawKeys[ic] = packed
                    rawIds[ic] = i.toShort()
                    ic++
                }
            }
            for ((secWk, idx) in secondaryWorkKeys) {
                if (idx in nodeArray.indices) {
                    val norm = BookTextMatcher.normalizeWorkKey(secWk)
                    if (norm.isNotEmpty()) byWorkKey.putIfAbsent(norm, idx)
                }
            }

            val aliasOffsets = IntArray(nodes.size + 1)
            val totalAliases = if (aliasesPerNode.size == nodes.size) aliasesPerNode.sumOf { it.size } else 0
            val aliasKeys = Array(totalAliases) { "" }
            if (totalAliases > 0) {
                var ap = 0
                for (i in nodes.indices) {
                    aliasOffsets[i] = ap
                    for (rawAlias in aliasesPerNode[i]) {
                        aliasKeys[ap++] = BookTextMatcher.normalizeTitleKey(rawAlias)
                    }
                }
                aliasOffsets[nodes.size] = ap
            }

            val locOffsets = IntArray(nodes.size + 1)
            val totalLoc = if (localizedTitlesPerNode.size == nodes.size) localizedTitlesPerNode.sumOf { it.size } else 0
            val locLangIds = ByteArray(totalLoc)
            val locTitles = Array(totalLoc) { "" }
            val locKeys = Array(totalLoc) { "" }
            var lp = 0
            if (totalLoc > 0) {
                for (i in nodes.indices) {
                    locOffsets[i] = lp
                    for ((lang, locTitle) in localizedTitlesPerNode[i]) {
                        val lid = languageToId(lang)
                        if (lid >= 0 && locTitle.isNotBlank()) {
                            locLangIds[lp] = lid.toByte()
                            locTitles[lp] = locTitle
                            locKeys[lp] = BookTextMatcher.normalizeTitleKey(locTitle)
                            lp++
                        }
                    }
                }
                locOffsets[nodes.size] = lp
            }

            val (sortedKeys, sortedIds) = sortIsbnIndex(rawKeys, rawIds, ic)
            val (surnameRanges, surnameBookIds) = buildAuthorKeyCsr(nodeArray) { BookTextMatcher.authorSurnames(it) }
            val (phoneticRanges, phoneticIds) = buildAuthorKeyCsr(nodeArray) { BookTextMatcher.phoneticSurnames(it) }
            val hubDamping = computeHubDamping(nodeArray.size, edgeTargets, edgeWeights)
            val runtimeSpamMask = BooleanArray(nodeArray.size) { i ->
                nodeArray[i].isBoxSetOrNoise || BookTextMatcher.isSpamOrBoxSetTitle(nodeArray[i].title)
            }
            val latinTitleMask = BooleanArray(nodeArray.size) { i ->
                BookTextMatcher.isPredominantlyLatin(nodeArray[i].title)
            }
            return TasteGraph(
                formatVersion = formatVersion,
                nodes = nodeArray,
                tagVocab = tagVocabList.toTypedArray(),
                tagOffsets = tagOffsets,
                tagIds = tagIds,
                edgeOffsets = edgeOffsets,
                edgeTargets = edgeTargets,
                edgeWeights = edgeWeights,
                aliasOffsets = aliasOffsets,
                aliasKeys = aliasKeys,
                localizedOffsets = locOffsets,
                localizedLangIds = locLangIds.copyOf(lp),
                localizedTitles = if (lp == locTitles.size) locTitles else Array(lp) { locTitles[it] },
                localizedTitleKeys = if (lp == locKeys.size) locKeys else Array(lp) { locKeys[it] },
                isbnKeys = sortedKeys,
                isbnBookIds = sortedIds,
                surnameRanges = surnameRanges,
                surnameBookIds = surnameBookIds,
                phoneticSurnameRanges = phoneticRanges,
                phoneticSurnameBookIds = phoneticIds,
                byWorkKey = byWorkKey,
                hubDamping = hubDamping,
                runtimeSpamMask = runtimeSpamMask,
                latinTitleMask = latinTitleMask,
            )
        }

        private fun computeHubDamping(
            numBooks: Int,
            edgeTargets: ShortArray,
            edgeWeights: ShortArray,
        ): DoubleArray {
            val damp = DoubleArray(numBooks) { 1.0 }
            if (numBooks < 50 || edgeTargets.isEmpty()) return damp
            val inWeight = DoubleArray(numBooks)
            for (p in edgeTargets.indices) {
                val target = edgeTargets[p].toInt() and 0xFFFF
                if (target < numBooks) {
                    inWeight[target] += (edgeWeights[p].toInt() and 0xFFFF) / 65535.0
                }
            }
            val positive = inWeight.filter { it > 0.0 }.sorted()
            if (positive.isEmpty()) return damp
            val p75 = positive[(positive.size * 3) / 4].coerceAtLeast(1.0)
            for (i in 0 until numBooks) {
                val w = inWeight[i]
                if (w > p75) {
                    damp[i] = (p75 / w).pow(0.35).coerceIn(0.25, 1.0)
                }
            }
            return damp
        }

        private fun sortIsbnIndex(
            keys: LongArray,
            ids: ShortArray,
            count: Int,
        ): Pair<LongArray, ShortArray> {
            if (count == 0) return LongArray(0) to ShortArray(0)
            val order = Array(count) { it }
            order.sortWith(Comparator { a, b -> keys[a].compareTo(keys[b]) })
            val outKeys = LongArray(count)
            val outIds = ShortArray(count)
            for (i in 0 until count) {
                val src = order[i]
                outKeys[i] = keys[src]
                outIds[i] = ids[src]
            }
            return outKeys to outIds
        }

        private fun computeSeriesInference(nodes: Array<TasteBookNode>): SeriesInferenceMetadata {
            val bySeries = HashMap<String, MutableList<Int>>()
            for (i in nodes.indices) {
                val node = nodes[i]
                if (node.series.isBlank() || node.isBoxSetOrNoise) continue
                val key = BookTextMatcher.normalizeSpaceLower(node.series)
                if (key.isNotEmpty()) {
                    bySeries.getOrPut(key) { ArrayList(4) }.add(i)
                }
            }
            val inferredPositions = HashMap<Int, Double>()
            val numberedSeries = HashSet<String>()
            for ((seriesKey, indices) in bySeries) {
                val hasExplicit = indices.any { nodes[it].seriesPosition > 0.0 }
                if (hasExplicit) {
                    numberedSeries.add(seriesKey)
                    val book1Year = indices
                        .filter { nodes[it].seriesPosition in 0.5..1.5 && nodes[it].firstPublishYear != 0 }
                        .minOfOrNull { nodes[it].firstPublishYear }
                    if (book1Year != null) {
                        for (idx in indices) {
                            val node = nodes[idx]
                            if (node.seriesPosition == 0.0 && node.firstPublishYear > book1Year) {
                                inferredPositions[idx] = 2.0
                            }
                        }
                    }
                } else if (indices.size >= 2) {
                    val dated = indices.filter { nodes[it].firstPublishYear != 0 }
                    val distinctSurnames = dated.mapNotNull {
                        BookTextMatcher.authorSurnames(nodes[it].author).firstOrNull()
                    }.toSet()
                    if (dated.size >= 2 && (distinctSurnames.size <= 2 || indices.size <= 12)) {
                        val sorted = dated.sortedWith(
                            compareBy<Int> { nodes[it].firstPublishYear }.thenBy { it },
                        )
                        var currentOrdinal = 0
                        var prevYear = Int.MIN_VALUE
                        for (idx in sorted) {
                            val yr = nodes[idx].firstPublishYear
                            if (yr > prevYear) {
                                currentOrdinal++
                                prevYear = yr
                            }
                            inferredPositions[idx] = currentOrdinal.toDouble()
                        }
                        if (currentOrdinal >= 2) {
                            numberedSeries.add(seriesKey)
                        }
                    }
                }
            }
            return SeriesInferenceMetadata(inferredPositions, numberedSeries)
        }

        private inline fun buildAuthorKeyCsr(
            nodes: Array<TasteBookNode>,
            extractor: (String) -> List<String>,
        ): Pair<HashMap<String, Long>, ShortArray> {
            val grouped = HashMap<String, MutableList<Int>>(nodes.size / 2)
            var total = 0
            for (i in nodes.indices) {
                for (k in extractor(nodes[i].author)) {
                    val list = grouped.getOrPut(k) { ArrayList(2) }
                    if (list.isEmpty() || list.last() != i) {
                        list.add(i)
                        total++
                    }
                }
            }
            val ranges = HashMap<String, Long>(grouped.size)
            val ids = ShortArray(total)
            var pos = 0
            for ((k, list) in grouped) {
                val start = pos
                for (idx in list) {
                    ids[pos++] = idx.toShort()
                }
                ranges[k] = (start.toLong() shl 32) or (pos.toLong() and 0xFFFFFFFFL)
            }
            return ranges to ids
        }
    }
}
