package it.rfmariano.stet.data.source

import it.rfmariano.stet.domain.discovery.EditionLocalizationRequest
import it.rfmariano.stet.model.BookSearchResult
import it.rfmariano.stet.model.LocalizedEdition
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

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

    suspend fun localizeEdition(
        request: EditionLocalizationRequest,
    ): LocalizedEdition? = localizeEdition(
        title = request.title,
        author = request.author,
        workKey = request.workKey,
        targetLanguage = request.targetLanguage,
    )

    /**
     * Batch-localizes multiple works into [targetLanguage], returning verified [LocalizedEdition]s
     * keyed by [EditionLocalizationRequest.requestKey]. Implementations may issue batched HTTP calls.
     */
    suspend fun localizeEditionsBatch(
        requests: List<EditionLocalizationRequest>,
        targetLanguage: String,
    ): Map<String, LocalizedEdition> = coroutineScope {
        if (requests.isEmpty()) return@coroutineScope emptyMap()
        val semaphore = Semaphore(4)
        requests.map { req ->
            async {
                val localized = semaphore.withPermit {
                    localizeEdition(req.copy(targetLanguage = targetLanguage))
                }
                if (localized != null) req.requestKey() to localized else null
            }
        }.awaitAll().filterNotNull().toMap()
    }
}
