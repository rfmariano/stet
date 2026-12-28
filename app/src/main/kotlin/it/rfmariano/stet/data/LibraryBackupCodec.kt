package it.rfmariano.stet.data

import it.rfmariano.stet.model.LibrarySnapshot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Pure-JVM codec for Stet JSON library backups.
 * Validates that the incoming document is a Stet snapshot object and strips
 * stale discovery cache entries or dangling comparison references on restore.
 */
object LibraryBackupCodec {

    private val prettyJson = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val EXPECTED_ROOT_KEYS = setOf(
        "version",
        "books",
        "comparisons",
        "dismissedRecommendations",
        "cachedDiscovery",
        "settings",
    )

    fun encode(snapshot: LibrarySnapshot): String =
        prettyJson.encodeToString(LibrarySnapshot.serializer(), snapshot)

    fun decode(rawJson: String): LibrarySnapshot {
        val trimmed = rawJson.trim().removePrefix("\uFEFF")
        require(trimmed.isNotEmpty()) { "Backup JSON is empty." }

        val element = prettyJson.parseToJsonElement(trimmed)
        require(element is JsonObject) { "Backup JSON must be an object." }
        require(element.keys.any { it in EXPECTED_ROOT_KEYS }) {
            "Backup JSON does not match Stet library format."
        }

        val decoded = prettyJson.decodeFromJsonElement(LibrarySnapshot.serializer(), element)
        val validBookIds = decoded.books.mapTo(HashSet(decoded.books.size * 2)) { it.id }
        val validComparisons = decoded.comparisons.filter {
            it.bookAId in validBookIds && it.bookBId in validBookIds && it.bookAId != it.bookBId
        }
        return decoded.copy(
            version = decoded.version.coerceAtLeast(1),
            comparisons = validComparisons,
            cachedDiscovery = emptyList(),
        )
    }
}
