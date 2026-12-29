package it.rfmariano.stet.data.source

import it.rfmariano.stet.model.BookSearchResult
import it.rfmariano.stet.model.LocalizedEdition

sealed interface BookSearchOutcome {
    data class Success(val results: List<BookSearchResult>) : BookSearchOutcome
    data object OfflineDisabled : BookSearchOutcome
    data object Failed : BookSearchOutcome
}

/**
 * Contract for remote book search, subject discovery, cover lookup, and edition localization.
 */
interface BookDiscoverySource {
    suspend fun searchBooksWithStatus(query: String, limit: Int = 12, language: String = ""): BookSearchOutcome

    suspend fun searchBooks(query: String, limit: Int = 12, language: String = ""): List<BookSearchResult> =
        when (val outcome = searchBooksWithStatus(query, limit, language)) {
            is BookSearchOutcome.Success -> outcome.results
            else -> emptyList()
        }

    suspend fun searchBySubject(subject: String, limit: Int = 12, language: String = ""): List<BookSearchResult>

    suspend fun findCoverUrl(title: String, author: String, isbn: String = ""): String?

    suspend fun localizeEdition(
        title: String,
        author: String,
        workKey: String = "",
        targetLanguage: String,
    ): LocalizedEdition? = null
}
