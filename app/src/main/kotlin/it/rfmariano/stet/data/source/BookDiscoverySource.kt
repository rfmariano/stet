package it.rfmariano.stet.data.source

import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.BookSearchResult
import it.rfmariano.stet.model.LocalizedEdition

sealed interface BookSearchOutcome {
    data class Success(val results: List<BookSearchResult>) : BookSearchOutcome
    data object OfflineDisabled : BookSearchOutcome
    data object Failed : BookSearchOutcome
}

/**
 * Clean contract for remote book search, subject discovery, cover lookup, enrichment, and edition localization.
 * Dead `enrichByIsbn` and Play Books preview methods are omitted.
 */
interface BookDiscoverySource {
    suspend fun searchBooks(query: String, limit: Int = 12, language: String = ""): List<BookSearchResult>

    suspend fun searchBooksWithStatus(query: String, limit: Int = 12, language: String = ""): BookSearchOutcome =
        BookSearchOutcome.Success(searchBooks(query, limit, language))

    suspend fun searchBySubject(subject: String, limit: Int = 12, language: String = ""): List<BookSearchResult>

    suspend fun findCoverUrl(title: String, author: String, isbn: String = ""): String?

    suspend fun enrichBook(book: Book): BookSearchResult? = null

    suspend fun localizeEdition(
        title: String,
        author: String,
        workKey: String = "",
        targetLanguage: String,
    ): LocalizedEdition? = null
}
