package it.rfmariano.stet.data.source

import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.BookSearchResult
import it.rfmariano.stet.model.BookSourcePreference
import it.rfmariano.stet.model.LocalizedEdition

/**
 * Coordinates Open Library, Apple Books, and Google Books according to user preferences.
 *
 * Fixes:
 * - Honors `searchSource` / `coverSource` including `BookSourcePreference.NONE` on all operations
 *   (including `searchBySubject`).
 * - Never calls Open Library twice on a miss in `localizeEdition`.
 */
class CompositeBookDiscoverySource(
    private val openLibrary: OpenLibraryClient,
    private val appleBooks: AppleBooksClient,
    private val googleBooks: GoogleBooksClient,
    private val searchSourceProvider: () -> BookSourcePreference,
    private val coverSourceProvider: () -> BookSourcePreference,
) : BookDiscoverySource {

    override suspend fun searchBooks(query: String, limit: Int, language: String): List<BookSearchResult> =
        when (val outcome = searchBooksWithStatus(query, limit, language)) {
            is BookSearchOutcome.Success -> outcome.results
            else -> emptyList()
        }

    override suspend fun searchBooksWithStatus(query: String, limit: Int, language: String): BookSearchOutcome {
        val pref = searchSourceProvider()
        if (pref == BookSourcePreference.NONE) return BookSearchOutcome.OfflineDisabled
        val order = orderedSources(pref)
        var anySucceeded = false
        for (source in order) {
            when (val outcome = source.searchBooksWithStatus(query, limit, language)) {
                is BookSearchOutcome.Success -> {
                    anySucceeded = true
                    if (outcome.results.isNotEmpty()) return outcome
                }
                BookSearchOutcome.OfflineDisabled -> Unit
                BookSearchOutcome.Failed -> Unit
            }
        }
        return if (anySucceeded) BookSearchOutcome.Success(emptyList()) else BookSearchOutcome.Failed
    }

    override suspend fun searchBySubject(subject: String, limit: Int, language: String): List<BookSearchResult> {
        val order = orderedSources(searchSourceProvider())
        for (source in order) {
            val results = source.searchBySubject(subject, limit, language)
            if (results.isNotEmpty()) return results
        }
        return emptyList()
    }

    override suspend fun findCoverUrl(title: String, author: String, isbn: String): String? {
        val order = orderedSources(coverSourceProvider())
        for (source in order) {
            val cover = source.findCoverUrl(title, author, isbn)
            if (!cover.isNullOrBlank()) return cover
        }
        return null
    }

    override suspend fun enrichBook(book: Book): BookSearchResult? {
        val order = orderedSources(searchSourceProvider())
        for (source in order) {
            val enriched = source.enrichBook(book)
            if (enriched != null) return enriched
        }
        return null
    }

    override suspend fun localizeEdition(
        title: String,
        author: String,
        workKey: String,
        targetLanguage: String,
    ): LocalizedEdition? {
        val order = orderedSources(searchSourceProvider())
        // Each source is tried at most once (fixes duplicate Open Library miss bug!)
        for (source in order) {
            val localized = source.localizeEdition(title, author, workKey, targetLanguage)
            if (localized != null) return localized
        }
        return null
    }

    private fun orderedSources(primary: BookSourcePreference): List<BookDiscoverySource> = when (primary) {
        BookSourcePreference.NONE -> emptyList()
        BookSourcePreference.OPEN_LIBRARY -> buildList {
            add(openLibrary)
            add(appleBooks)
            if (googleBooks.hasApiKey()) add(googleBooks)
        }
        BookSourcePreference.APPLE_BOOKS -> buildList {
            add(appleBooks)
            add(openLibrary)
            if (googleBooks.hasApiKey()) add(googleBooks)
        }
        BookSourcePreference.GOOGLE_BOOKS -> buildList {
            if (googleBooks.hasApiKey()) add(googleBooks)
            add(openLibrary)
            add(appleBooks)
        }
    }
}
