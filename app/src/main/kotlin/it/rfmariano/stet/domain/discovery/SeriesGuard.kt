package it.rfmariano.stet.domain.discovery

import it.rfmariano.stet.domain.graph.TasteGraph
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.ReadingStatus
import kotlin.math.floor

/**
 * Tracks a user's progress across book series so unread sequels are blocked until earlier
 * installments are read, while unlocking the exact next installment.
 */
class SeriesGuard private constructor(
    private val highestReadBySeries: Map<String, Double>,
) {
    fun highestReadPosition(seriesName: String): Double {
        val key = normalizeSeriesKey(seriesName)
        if (key.isEmpty()) return 0.0
        return highestReadBySeries[key] ?: 0.0
    }

    /**
     * Returns true when a candidate at `(series, position)` is safe to recommend:
     * - Standalone books (`series` blank or `position <= 0`) -> allowed
     * - First installment (`position <= 1.0`) -> allowed
     * - Sequels (`position > 1.0`) -> allowed only if the user has already read up to `position - 1.5`
     *   (i.e. unlocks the next installment `highestRead + 1`, tolerating `.5` novellas).
     */
    fun isAllowed(seriesName: String, position: Double): Boolean {
        val key = normalizeSeriesKey(seriesName)
        if (key.isEmpty() || position <= 1.0) return true
        val highest = highestReadBySeries[key] ?: 0.0
        if (highest <= 0.0) return false
        return position <= highest + 1.5
    }

    fun isNextInstallment(seriesName: String, position: Double): Boolean {
        val key = normalizeSeriesKey(seriesName)
        if (key.isEmpty() || position <= 1.0) return false
        val highest = highestReadBySeries[key] ?: return false
        return highest > 0.0 && position > highest && position <= highest + 1.5
    }

    companion object {
        fun fromLibrary(
            books: List<Book>,
            graph: TasteGraph?,
            matchedNodeByBookId: Map<String, Int> = emptyMap(),
        ): SeriesGuard {
            if (graph == null) return SeriesGuard(emptyMap())
            val progress = HashMap<String, Double>()
            for (book in books) {
                if (book.status != ReadingStatus.READ && book.status != ReadingStatus.CURRENTLY_READING) continue
                val nodeIdx = matchedNodeByBookId[book.id] ?: graph.matchBook(book)
                if (nodeIdx < 0) continue
                val node = graph.nodeAt(nodeIdx)
                val key = normalizeSeriesKey(node.series)
                if (key.isNotEmpty() && node.seriesPosition > 0.0) {
                    val prev = progress[key] ?: 0.0
                    if (node.seriesPosition > prev) {
                        progress[key] = node.seriesPosition
                    }
                }
            }
            return SeriesGuard(progress)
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
