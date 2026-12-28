package it.rfmariano.stet.data.source

import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.BookSearchResult
import it.rfmariano.stet.model.LocalizedEdition
import kotlinx.serialization.json.JsonObject

/**
 * Apple Books (iTunes Search API) client built on the shared cached `HttpJsonClient`.
 *
 * Fixes:
 * - Never falls back to an unrelated book by the same author in `findCoverUrl`.
 * - Explicitly tags `language` on localized editions so `rescoreCachedDiscovery` retains
 *   non-English localized picks (Bug #1).
 */
class AppleBooksClient(
    private val http: HttpJsonClient,
) : BookDiscoverySource {

    override suspend fun searchBooks(query: String, limit: Int, language: String): List<BookSearchResult> =
        when (val outcome = searchBooksWithStatus(query, limit, language)) {
            is BookSearchOutcome.Success -> outcome.results
            else -> emptyList()
        }

    override suspend fun searchBooksWithStatus(query: String, limit: Int, language: String): BookSearchOutcome {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return BookSearchOutcome.Success(emptyList())
        val country = countryForLanguage(language)
        val url = "$BASE_URL?term=${HttpJsonClient.encodeQuery(trimmed)}&media=ebook&entity=ebook" +
            "&country=$country&limit=${limit.coerceIn(1, 25)}"
        val root = http.getJsonObject(url) ?: return BookSearchOutcome.Failed
        return BookSearchOutcome.Success(parseResults(root, language))
    }

    override suspend fun searchBySubject(subject: String, limit: Int, language: String): List<BookSearchResult> =
        searchBooks(subject, limit, language)

    override suspend fun findCoverUrl(title: String, author: String, isbn: String): String? {
        val term = listOf(title, author).filter { it.isNotBlank() }.joinToString(" ")
        if (term.isBlank()) return null
        val url = "$BASE_URL?term=${HttpJsonClient.encodeQuery(term)}&media=ebook&entity=ebook&limit=8"
        val root = http.getJsonObject(url) ?: return null
        val results = root.arr("results") ?: return null
        for (el in results) {
            val item = el as? JsonObject ?: continue
            val itemTitle = item.str("trackName")
            val itemAuthor = item.str("artistName")
            // Require BOTH title and author match (fixes author-only wrong-cover fallback bug!)
            if (BookTextMatcher.isSameWorkTitle(title, itemTitle) &&
                (author.isBlank() || BookTextMatcher.isSameAuthor(author, itemAuthor))
            ) {
                val art = highResArtwork(item.str("artworkUrl100"))
                if (art.isNotEmpty()) return art
            }
        }
        return null
    }

    override suspend fun enrichBook(book: Book): BookSearchResult? {
        val results = searchBooks("${book.title} ${book.author}", limit = 5, language = book.language)
        return results.firstOrNull {
            BookTextMatcher.isSameWorkTitle(book.title, it.title) &&
                BookTextMatcher.isSameAuthor(book.author, it.author)
        }
    }

    override suspend fun localizeEdition(
        title: String,
        author: String,
        workKey: String,
        targetLanguage: String,
    ): LocalizedEdition? {
        val lang = targetLanguage.lowercase().take(2)
        val country = countryForLanguage(lang)
        val term = listOf(title, author).filter { it.isNotBlank() }.joinToString(" ")
        if (term.isBlank()) return null
        val url = "$BASE_URL?term=${HttpJsonClient.encodeQuery(term)}&media=ebook&entity=ebook" +
            "&country=$country&limit=8"
        val root = http.getJsonObject(url) ?: return null
        val results = root.arr("results") ?: return null
        for (el in results) {
            val item = el as? JsonObject ?: continue
            val itemTitle = item.str("trackName")
            val itemAuthor = item.str("artistName")
            if (itemTitle.isBlank()) continue
            if (author.isNotBlank() && !BookTextMatcher.isSameAuthor(author, itemAuthor)) continue
            val art = highResArtwork(item.str("artworkUrl100"))
            return LocalizedEdition(
                title = itemTitle,
                author = itemAuthor.ifBlank { author },
                isbn = "",
                workKey = BookTextMatcher.normalizeWorkKey(workKey),
                coverUrl = art,
                language = lang,
                sourceLabel = SOURCE_LABEL,
            )
        }
        return null
    }

    internal fun parseResults(root: JsonObject, languageHint: String): List<BookSearchResult> {
        val results = root.arr("results") ?: return emptyList()
        val lang = languageHint.lowercase().take(2).ifBlank { "en" }
        val out = ArrayList<BookSearchResult>(results.size)
        for (el in results) {
            val item = el as? JsonObject ?: continue
            val title = item.str("trackName")
            val author = item.str("artistName")
            if (title.isBlank() || author.isBlank()) continue
            if (BookTextMatcher.isSpamOrBoxSetTitle(title)) continue
            val year = HttpJsonClient.extractYear(item.str("releaseDate"))
            val cover = highResArtwork(item.str("artworkUrl100"))
            val tags = item.arr("genres")?.mapNotNull { g ->
                val text = g.asStr().lowercase()
                if (text.isNotEmpty() && text != "books") text else null
            }?.distinct()?.take(6).orEmpty()
            out.add(
                BookSearchResult(
                    title = title,
                    author = author,
                    coverUrl = cover,
                    firstPublishYear = year,
                    tags = tags,
                    language = lang,
                    sourceLabel = SOURCE_LABEL,
                ),
            )
        }
        return out
    }

    companion object {
        const val SOURCE_LABEL = "Apple Books"
        private const val BASE_URL = "https://itunes.apple.com/search"

        private fun highResArtwork(url100: String): String {
            if (url100.isBlank()) return ""
            return url100.replace("100x100bb", "600x900bb")
                .replace("http://", "https://")
        }

        private fun countryForLanguage(language: String): String = when (language.lowercase().take(2)) {
            "it" -> "IT"
            "es" -> "ES"
            "fr" -> "FR"
            "de" -> "DE"
            "pt" -> "PT"
            else -> "US"
        }
    }
}
