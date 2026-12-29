package it.rfmariano.stet.data

import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.ComparisonRecord
import it.rfmariano.stet.model.LibrarySnapshot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

data class BackupRecordCounts(
    val bookCount: Int,
    val comparisonCount: Int,
) {
    val isEmpty: Boolean
        get() = bookCount == 0 && comparisonCount == 0
}

data class BackupInspection(
    val snapshot: LibrarySnapshot,
    val backupCounts: BackupRecordCounts,
    val currentCounts: BackupRecordCounts,
    val hasChanges: Boolean,
)

/**
 * Pure-JVM codec for Stet JSON library backups.
 * Redacts local API keys and ephemeral caches on export, strictly validates structure/schema version
 * on import, deduplicates book/comparison IDs, and sanitizes numeric invariants.
 */
object LibraryBackupCodec {

    const val CURRENT_VERSION = 1
    const val MAX_BACKUP_BYTES = 20 * 1024 * 1024

    private val prettyJson = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    fun encode(snapshot: LibrarySnapshot): String {
        val exportable = snapshot.copy(
            version = CURRENT_VERSION,
            cachedDiscovery = emptyList(),
            settings = snapshot.settings.copy(googleBooksApiKey = ""),
        )
        return prettyJson.encodeToString(LibrarySnapshot.serializer(), exportable)
    }

    fun decode(rawJson: String): LibrarySnapshot {
        require(rawJson.length <= MAX_BACKUP_BYTES) { "Backup JSON exceeds maximum supported size." }
        val trimmed = rawJson.trim().removePrefix("\uFEFF")
        require(trimmed.isNotEmpty()) { "Backup JSON is empty." }

        val element = prettyJson.parseToJsonElement(trimmed)
        require(element is JsonObject) { "Backup JSON must be an object." }
        val booksElement = element["books"]
        require(booksElement is JsonArray) {
            "Backup JSON does not match Stet library format (missing 'books' array)."
        }

        val decoded = prettyJson.decodeFromJsonElement(LibrarySnapshot.serializer(), element)
        require(decoded.version in 1..CURRENT_VERSION) {
            "Unsupported Stet backup version: ${decoded.version}."
        }

        val seenBookIds = HashSet<String>(decoded.books.size * 2)
        val sanitizedBooks = ArrayList<Book>(decoded.books.size)
        for (book in decoded.books) {
            val id = book.id.trim()
            val title = book.title.trim()
            val author = book.author.trim()
            if (id.isEmpty() || title.isEmpty() || author.isEmpty()) continue
            if (!seenBookIds.add(id)) continue
            sanitizedBooks.add(
                book.copy(
                    id = id,
                    title = title,
                    author = author,
                    rating = if (book.rating.isFinite()) book.rating else 1500.0,
                    ratingDeviation = if (book.ratingDeviation.isFinite()) {
                        book.ratingDeviation.coerceIn(55.0, 350.0)
                    } else {
                        350.0
                    },
                    comparisonCount = book.comparisonCount.coerceAtLeast(0),
                    wins = book.wins.coerceAtLeast(0),
                    losses = book.losses.coerceAtLeast(0),
                    ties = book.ties.coerceAtLeast(0),
                ),
            )
        }

        val seenCompIds = HashSet<String>(decoded.comparisons.size * 2)
        val validComparisons = ArrayList<ComparisonRecord>(decoded.comparisons.size)
        for (comp in decoded.comparisons) {
            if (comp.id.isBlank() || !seenCompIds.add(comp.id)) continue
            if (comp.bookAId in seenBookIds && comp.bookBId in seenBookIds && comp.bookAId != comp.bookBId) {
                validComparisons.add(comp)
            }
        }

        return decoded.copy(
            version = CURRENT_VERSION,
            books = sanitizedBooks,
            comparisons = validComparisons,
            cachedDiscovery = emptyList(),
            settings = decoded.settings.copy(demoModeEnabled = false),
        )
    }

    fun inspect(rawJson: String, current: LibrarySnapshot): BackupInspection {
        val decoded = decode(rawJson)
        val hasChanges = !sameLibraryData(decoded, current)
        return BackupInspection(
            snapshot = decoded,
            backupCounts = BackupRecordCounts(
                bookCount = decoded.books.size,
                comparisonCount = decoded.comparisons.size,
            ),
            currentCounts = BackupRecordCounts(
                bookCount = current.books.size,
                comparisonCount = current.comparisons.size,
            ),
            hasChanges = hasChanges,
        )
    }

    private fun sameLibraryData(a: LibrarySnapshot, b: LibrarySnapshot): Boolean =
        a.books.associateBy { it.id } == b.books.associateBy { it.id } &&
            a.comparisons.associateBy { it.id } == b.comparisons.associateBy { it.id } &&
            a.dismissedRecommendations.toSet() == b.dismissedRecommendations.toSet() &&
            a.settings.copy(demoModeEnabled = false, googleBooksApiKey = "") ==
                b.settings.copy(demoModeEnabled = false, googleBooksApiKey = "")
}
