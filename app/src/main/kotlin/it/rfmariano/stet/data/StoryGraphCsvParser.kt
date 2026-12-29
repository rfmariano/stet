package it.rfmariano.stet.data

import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.domain.text.LanguageDetector
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.ImportPriorMode
import it.rfmariano.stet.model.ReadingStatus
import java.util.UUID

data class StoryGraphRow(
    val title: String,
    val author: String,
    val isbn: String,
    val status: ReadingStatus,
    val starRating: Double?,
    val lastDateRead: String,
    val review: String,
    val moods: List<String>,
    val tags: List<String>,
    val owned: Boolean,
)

data class StoryGraphParseResult(
    val rows: List<StoryGraphRow>,
    val ownedCount: Int,
    val skippedRows: Int,
)

/**
 * RFC4180 StoryGraph CSV parser.
 * Fixes:
 * - Preserves paragraph breaks inside HTML reviews (does not collapse `\n` via `\s+`).
 * - Removes redundant identical `owned` branch for blank status.
 */
object StoryGraphCsvParser {

    fun parse(csvText: String): StoryGraphParseResult {
        val records = parseRfc4180(csvText)
        if (records.size <= 1) {
            return StoryGraphParseResult(emptyList(), ownedCount = 0, skippedRows = 0)
        }
        val headers = records.first().map { it.trim().removePrefix("\uFEFF").lowercase() }
        val col = headers.withIndex().associate { it.value to it.index }

        fun List<String>.field(vararg names: String): String {
            for (name in names) {
                val idx = col[name]
                if (idx != null && idx < size) return this[idx].trim()
            }
            return ""
        }

        val parsed = ArrayList<StoryGraphRow>(records.size - 1)
        var ownedCount = 0
        var skipped = 0

        for (i in 1 until records.size) {
            val row = records[i]
            if (row.all { it.isBlank() }) continue

            val title = cleanInlineField(row.field("title"))
            val author = cleanInlineField(row.field("authors", "author"))
            if (title.isBlank() || author.isBlank()) {
                skipped++
                continue
            }

            val isbn = BookTextMatcher.cleanIsbn(row.field("isbn/uid", "isbn", "isbn13"))
            val rawStatus = row.field("read status", "status").lowercase()
            val owned = row.field("owned?").lowercase() in setOf("yes", "true", "1")
            if (owned) ownedCount++

            val status = when (rawStatus) {
                "read" -> ReadingStatus.READ
                "currently-reading", "currently reading" -> ReadingStatus.CURRENTLY_READING
                "did-not-finish", "did not finish", "dnf" -> ReadingStatus.DID_NOT_FINISH
                else -> ReadingStatus.TO_READ
            }

            val starRating = row.field("star rating", "rating")
                .replace(',', '.')
                .toDoubleOrNull()
                ?.takeIf { it in 0.25..5.0 }
            val lastDateRead = BookTextMatcher.formatDateSortable(row.field("last date read", "date read"))
            val review = BookTextMatcher.stripHtmlPreservingParagraphs(row.field("review"))
            val moods = splitCsvList(row.field("moods"))
            val tags = splitCsvList(row.field("tags"))

            parsed.add(
                StoryGraphRow(
                    title = title,
                    author = author,
                    isbn = isbn,
                    status = status,
                    starRating = starRating,
                    lastDateRead = lastDateRead,
                    review = review,
                    moods = moods,
                    tags = tags,
                    owned = owned,
                ),
            )
        }
        return StoryGraphParseResult(
            rows = parsed,
            ownedCount = ownedCount,
            skippedRows = skipped,
        )
    }

    fun materialize(
        rows: List<StoryGraphRow>,
        priorMode: ImportPriorMode,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): List<Book> {
        return rows.mapIndexed { idx, row ->
            val (rating, rd) = when (priorMode) {
                ImportPriorMode.FRESH_SLATE -> 1500.0 to 350.0
                ImportPriorMode.SOFT_PRIOR -> {
                    val stars = row.starRating
                    if (row.status == ReadingStatus.READ && stars != null) {
                        // Gentle prior: spreads ratings across [1360..1640] while keeping high RD (280) so duels quickly override
                        val priorRating = 1500.0 + (stars - 3.0) * 70.0
                        priorRating to 280.0
                    } else {
                        1500.0 to 350.0
                    }
                }
            }
            val detectedLang = LanguageDetector.detectLanguageFromIsbn(row.isbn)
                .ifEmpty { LanguageDetector.detectLanguageFromText(row.title) }
            Book(
                id = UUID.randomUUID().toString(),
                title = row.title,
                author = row.author,
                isbn = row.isbn,
                status = row.status,
                rating = rating,
                ratingDeviation = rd,
                starRating = row.starRating,
                lastDateRead = row.lastDateRead,
                review = row.review,
                moods = row.moods,
                tags = row.tags,
                language = detectedLang,
                addedAtEpochMs = nowEpochMs - idx,
            )
        }
    }

    private fun cleanInlineField(raw: String): String =
        raw.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ').trim()

    private fun splitCsvList(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return raw.split(',')
            .map { cleanInlineField(it) }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    private fun parseRfc4180(input: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        val currentRow = ArrayList<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        val n = input.length

        while (i < n) {
            val c = input[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < n && input[i + 1] == '"') {
                        field.append('"')
                        i += 2
                    } else {
                        inQuotes = false
                        i++
                    }
                } else {
                    field.append(c)
                    i++
                }
            } else {
                when (c) {
                    '"' -> {
                        if (field.isEmpty()) {
                            inQuotes = true
                        } else {
                            field.append(c)
                        }
                        i++
                    }
                    ',' -> {
                        currentRow.add(field.toString())
                        field.setLength(0)
                        i++
                    }
                    '\r' -> {
                        currentRow.add(field.toString())
                        field.setLength(0)
                        rows.add(currentRow.toList())
                        currentRow.clear()
                        i += if (i + 1 < n && input[i + 1] == '\n') 2 else 1
                    }
                    '\n' -> {
                        currentRow.add(field.toString())
                        field.setLength(0)
                        rows.add(currentRow.toList())
                        currentRow.clear()
                        i++
                    }
                    else -> {
                        field.append(c)
                        i++
                    }
                }
            }
        }
        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(field.toString())
            rows.add(currentRow.toList())
        }
        return rows
    }
}
