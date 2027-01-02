package it.rfmariano.stet.domain.discovery

import it.rfmariano.stet.domain.graph.TasteGraph
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.ReadingStatus
import kotlin.math.floor

/**
 * Tracks a user's progress across book series so unread sequels are blocked until earlier
 * installments are read, while unlocking the exact next installment.
 *
 * General upgrade:
 * - Infers chronological positions `1, 2, 3...` from `firstPublishYear` for multi-book series
 *   whose nodes all have `seriesPosition == 0.0` (blocking unnumbered sequels until Book #1 is read
 *   and unlocking them once Book #1 IS read!).
 * - Treats `seriesPosition == 0.0` entries inside an already-numbered series as gated behind Book #1.
 */
class SeriesGuard private constructor(
    private val highestReadBySeries: Map<String, Double>,
    private val inferredPositionsByNode: Map<Int, Double> = emptyMap(),
    private val numberedSeriesKeys: Set<String> = emptySet(),
) {
    fun effectivePosition(position: Double, nodeIndex: Int = -1): Double {
        if (position > 0.0) return position
        if (nodeIndex >= 0) {
            inferredPositionsByNode[nodeIndex]?.let { return it }
        }
        return 0.0
    }

    /**
     * Returns true when a candidate at `(series, position)` is safe to recommend:
     * - Standalone books (`series` blank) -> allowed
     * - Unnumbered entry inside an already-numbered series -> allowed only once Book #1 is read
     * - First installment (`effectivePos <= 1.0`) -> allowed
     * - Sequels (`effectivePos > 1.0`) -> allowed only if the user has already read up to `pos - 1.5`
     */
    fun isAllowed(seriesName: String, position: Double, nodeIndex: Int = -1): Boolean {
        val key = normalizeSeriesKey(seriesName)
        if (key.isEmpty()) return true
        val effPos = effectivePosition(position, nodeIndex)
        if (effPos <= 0.0) {
            // Unnumbered entry inside a series that already has explicit numbered installments:
            // gate behind reading Book #1 so spin-offs/sequels don't leak to new readers.
            if (key in numberedSeriesKeys) {
                return (highestReadBySeries[key] ?: 0.0) >= 1.0
            }
            return true
        }
        if (effPos <= 1.0) return true
        val highest = highestReadBySeries[key] ?: 0.0
        if (highest <= 0.0) return false
        return effPos <= highest + 1.5
    }

    fun isNextInstallment(seriesName: String, position: Double, nodeIndex: Int = -1): Boolean {
        val key = normalizeSeriesKey(seriesName)
        if (key.isEmpty()) return false
        val effPos = effectivePosition(position, nodeIndex)
        if (effPos <= 1.0) return false
        val highest = highestReadBySeries[key] ?: return false
        return highest > 0.0 && effPos > highest && effPos <= highest + 1.5
    }

    companion object {
        fun fromLibrary(
            books: List<Book>,
            graph: TasteGraph?,
            matchedNodeByBookId: Map<String, Int> = emptyMap(),
        ): SeriesGuard {
            if (graph == null) return SeriesGuard(emptyMap())

            // Reuse cached O(1) chronological series metadata computed once per TasteGraph
            val meta = graph.seriesMetadata
            val inferredPositions = meta.inferredPositionsByNode
            val numberedSeries = meta.numberedSeriesKeys

            // Compute user's highest read/currently-reading position per series
            val progress = HashMap<String, Double>()
            for (book in books) {
                if (book.status != ReadingStatus.READ && book.status != ReadingStatus.CURRENTLY_READING) continue
                val nodeIdx = matchedNodeByBookId[book.id] ?: graph.matchBook(book)
                if (nodeIdx < 0) continue
                val node = graph.nodeAt(nodeIdx)
                val key = normalizeSeriesKey(node.series)
                if (key.isEmpty()) continue
                val pos = if (node.seriesPosition > 0.0) {
                    node.seriesPosition
                } else {
                    inferredPositions[nodeIdx] ?: 0.0
                }
                if (pos > 0.0) {
                    val prev = progress[key] ?: 0.0
                    if (pos > prev) {
                        progress[key] = pos
                    }
                }
            }
            return SeriesGuard(
                highestReadBySeries = progress,
                inferredPositionsByNode = inferredPositions,
                numberedSeriesKeys = numberedSeries,
            )
        }

        fun normalizeSeriesKey(series: String): String = BookTextMatcher.normalizeSpaceLower(series)

        fun formatBadge(series: String, position: Double): String {
            if (series.isBlank()) return ""
            if (position <= 0.0) return series
            val num = if (position == floor(position)) position.toInt().toString() else position.toString()
            return "$series #$num"
        }
    }
}
