package it.rfmariano.stet.domain.graph

import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.model.Book
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.util.Arrays
import java.util.zip.GZIPInputStream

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
 * Compact, primitive-array CSR collaborative taste graph (.fcfg v2 and v3).
 */
class TasteGraph private constructor(
    val nodes: Array<TasteBookNode>,
    @PublishedApi internal val tagVocab: Array<String>,
    @PublishedApi internal val tagOffsets: IntArray,
    @PublishedApi internal val tagIds: ByteArray,
    @PublishedApi internal val edgeOffsets: IntArray,
    @PublishedApi internal val edgeTargets: ShortArray,
    @PublishedApi internal val edgeWeights: ShortArray,
    @PublishedApi internal val aliasOffsets: IntArray,
    @PublishedApi internal val aliasKeys: Array<String>,
    private val isbnKeys: LongArray,
    private val isbnBookIds: ShortArray,
    private val surnameRanges: HashMap<String, Long>,
    private val surnameBookIds: ShortArray,
    private val byWorkKey: HashMap<String, Int>,
) {
    val size: Int get() = nodes.size
    val totalEdges: Int get() = edgeTargets.size

    private val byTitleLazy: HashMap<String, IntArray> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val grouped = HashMap<String, MutableList<Int>>(nodes.size * 2)
        for (i in nodes.indices) {
            val primary = BookTextMatcher.normalizeTitleKey(nodes[i].title)
            if (primary.isNotEmpty()) {
                val list = grouped.getOrPut(primary) { ArrayList(2) }
                if (list.isEmpty() || list.last() != i) list.add(i)
            }
            val aStart = aliasOffsets[i]
            val aEnd = aliasOffsets[i + 1]
            for (p in aStart until aEnd) {
                val ak = aliasKeys[p]
                if (ak.isNotEmpty()) {
                    val list = grouped.getOrPut(ak) { ArrayList(2) }
                    if (list.isEmpty() || list.last() != i) list.add(i)
                }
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

    private fun hasAliasKey(index: Int, targetTitleKey: String): Boolean {
        val start = aliasOffsets[index]
        val end = aliasOffsets[index + 1]
        if (start == end) return false
        // Compatibility fallback for v3 alias tables generated with Italian "i " / German "die " stripped
        val altI = if (targetTitleKey.length >= 6 && targetTitleKey.startsWith("i")) targetTitleKey.substring(1) else null
        val altDie = if (targetTitleKey.length >= 8 && targetTitleKey.startsWith("die")) targetTitleKey.substring(3) else null
        for (p in start until end) {
            val ak = aliasKeys[p]
            if (ak == targetTitleKey || (altI != null && ak == altI) || (altDie != null && ak == altDie)) {
                return true
            }
        }
        return false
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
     * Lookup order: exact workKey -> exact ISBN core -> author-surname CSR scan -> lazy title-only fallback.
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
        val surnames = BookTextMatcher.authorSurnames(author)
        val targetTitleKey = BookTextMatcher.normalizeTitleKey(title)
        if (surnames.isNotEmpty() && targetTitleKey.isNotEmpty()) {
            var fuzzyMatch = -1
            for (surname in surnames) {
                val range = surnameRanges[surname] ?: continue
                val start = (range ushr 32).toInt()
                val end = (range and 0xFFFFFFFFL).toInt()
                for (p in start until end) {
                    val idx = surnameBookIds[p].toInt() and 0xFFFF
                    val node = nodes[idx]
                    if (!BookTextMatcher.isSameAuthor(author, node.author)) continue
                    val nodeTitleKey = BookTextMatcher.normalizeTitleKey(node.title)
                    if (BookTextMatcher.hasConflictingSubtitles(title, node.title)) continue
                    if (nodeTitleKey == targetTitleKey || hasAliasKey(idx, targetTitleKey)) {
                        return idx
                    }
                    if (fuzzyMatch < 0 && BookTextMatcher.isSameWorkTitle(title, node.title)) {
                        fuzzyMatch = idx
                    }
                }
            }
            if (fuzzyMatch >= 0) return fuzzyMatch
        }
        // Lazy title-only fallback only when author is blank or transliterated differently
        if (targetTitleKey.length >= 6) {
            val candidates = byTitleLazy[targetTitleKey]
            if (candidates != null && candidates.size == 1) {
                val candidate = nodes[candidates[0]]
                if (!BookTextMatcher.hasConflictingSubtitles(title, candidate.title) &&
                    (author.isBlank() || BookTextMatcher.isSameAuthor(author, candidate.author))
                ) {
                    return candidates[0]
                }
            }
        }
        return -1
    }

    companion object {
        private const val MAGIC = 0x46434647 // "FCFG"
        private const val VERSION_2 = 2
        private const val VERSION_3 = 3

        /**
         * Loads a gzip-compressed `.fcfg` v2 or v3 stream using reusable byte buffers and primitive arrays.
         * Version 3 appends a compact CC0 multilingual title-alias CSR table after the edge list.
         */
        fun loadFromStream(rawStream: InputStream): TasteGraph {
            val dis = DataInputStream(BufferedInputStream(GZIPInputStream(BufferedInputStream(rawStream, 32_768), 32_768), 32_768))
            val magic = dis.readInt()
            if (magic != MAGIC) {
                throw IllegalArgumentException("Invalid taste graph magic: 0x${magic.toString(16)}")
            }
            val version = dis.readUnsignedByte()
            if (version != VERSION_2 && version != VERSION_3) {
                throw IllegalArgumentException("Unsupported taste graph version: $version (expected $VERSION_2 or $VERSION_3)")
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

            val byWorkKey = HashMap<String, Int>(numBooks)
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

            val (sortedIsbnKeys, sortedIsbnIds) = sortIsbnIndex(rawIsbnKeys, rawIsbnIds, isbnCount)
            val (surnameRanges, surnameBookIds) = buildSurnameCsr(nodes)

            return TasteGraph(
                nodes = nodes,
                tagVocab = tagVocab,
                tagOffsets = tagOffsets,
                tagIds = finalTagIds,
                edgeOffsets = edgeOffsets,
                edgeTargets = edgeTargets,
                edgeWeights = edgeWeights,
                aliasOffsets = aliasOffsets,
                aliasKeys = aliasKeys,
                isbnKeys = sortedIsbnKeys,
                isbnBookIds = sortedIsbnIds,
                surnameRanges = surnameRanges,
                surnameBookIds = surnameBookIds,
                byWorkKey = byWorkKey,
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

            val (sortedKeys, sortedIds) = sortIsbnIndex(rawKeys, rawIds, ic)
            val (surnameRanges, surnameBookIds) = buildSurnameCsr(nodeArray)
            return TasteGraph(
                nodes = nodeArray,
                tagVocab = tagVocabList.toTypedArray(),
                tagOffsets = tagOffsets,
                tagIds = tagIds,
                edgeOffsets = edgeOffsets,
                edgeTargets = edgeTargets,
                edgeWeights = edgeWeights,
                aliasOffsets = aliasOffsets,
                aliasKeys = aliasKeys,
                isbnKeys = sortedKeys,
                isbnBookIds = sortedIds,
                surnameRanges = surnameRanges,
                surnameBookIds = surnameBookIds,
                byWorkKey = byWorkKey,
            )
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

        private fun buildSurnameCsr(nodes: Array<TasteBookNode>): Pair<HashMap<String, Long>, ShortArray> {
            val grouped = HashMap<String, MutableList<Int>>(nodes.size / 2)
            var total = 0
            for (i in nodes.indices) {
                for (sur in BookTextMatcher.authorSurnames(nodes[i].author)) {
                    grouped.getOrPut(sur) { ArrayList(2) }.add(i)
                    total++
                }
            }
            val ranges = HashMap<String, Long>(grouped.size)
            val ids = ShortArray(total)
            var pos = 0
            for ((sur, list) in grouped) {
                val start = pos
                for (idx in list) {
                    ids[pos++] = idx.toShort()
                }
                ranges[sur] = (start.toLong() shl 32) or (pos.toLong() and 0xFFFFFFFFL)
            }
            return ranges to ids
        }
    }
}
