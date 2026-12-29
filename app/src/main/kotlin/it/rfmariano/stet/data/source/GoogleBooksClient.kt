package it.rfmariano.stet.data.source

import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.domain.text.LanguageDetector
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.BookSearchResult
import it.rfmariano.stet.model.LocalizedEdition
import kotlinx.serialization.json.JsonObject

/**
 * Google Books API v1 client built on the shared cached `HttpJsonClient`.
 *
 * Optimizations & fixes:
 * - P8a: Full `fields=` projection mask to minimize response payloads.
 * - Fixes `lookupByIsbn` to preserve `firstPublishYear`.
 * - Supports optional user API key and key validation.
 */
class GoogleBooksClient(
    private val http: HttpJsonClient,
    private val apiKeyProvider: () -> String = { "" },
) : BookDiscoverySource {

    fun hasApiKey(): Boolean = apiKeyProvider().isNotBlank()

    override suspend fun searchBooks(query: String, limit: Int, language: String): List<BookSearchResult> =
        when (val outcome = searchBooksWithStatus(query, limit, language)) {
            is BookSearchOutcome.Success -> outcome.results
            else -> emptyList()
        }

    override suspend fun searchBooksWithStatus(query: String, limit: Int, language: String): BookSearchOutcome {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return BookSearchOutcome.Success(emptyList())
        if (!hasApiKey()) return BookSearchOutcome.Failed
        val url = buildUrl(q = trimmed, limit = limit.coerceIn(1, 20), language = language)
        val root = http.getJsonObject(url) ?: return BookSearchOutcome.Failed
        return BookSearchOutcome.Success(parseVolumes(root))
    }

    override suspend fun searchBySubject(subject: String, limit: Int, language: String): List<BookSearchResult> {
        val clean = subject.trim()
        if (clean.isEmpty() || !hasApiKey()) return emptyList()
        val url = buildUrl(q = "subject:\"$clean\"", limit = limit.coerceIn(1, 20), language = language)
        val root = http.getJsonObject(url) ?: return emptyList()
        return parseVolumes(root)
    }

    override suspend fun findCoverUrl(title: String, author: String, isbn: String): String? {
        if (!hasApiKey()) return null
        if (isbn.isNotBlank()) {
            val byIsbn = lookupByIsbn(isbn)
            if (byIsbn != null && byIsbn.coverUrl.isNotBlank()) return byIsbn.coverUrl
        }
        val query = buildString {
            append("intitle:")
            append(title.trim())
            if (author.isNotBlank()) {
                append("+inauthor:")
                append(author.trim())
            }
        }
        val results = searchBooks(query, limit = 5)
        return results.firstOrNull {
            it.coverUrl.isNotBlank() &&
                BookTextMatcher.isSameWorkTitle(title, it.title) &&
                (author.isBlank() || BookTextMatcher.isSameAuthor(author, it.author))
        }?.coverUrl
    }

    override suspend fun enrichBook(book: Book): BookSearchResult? {
        if (!hasApiKey()) return null
        if (book.isbn.isNotBlank()) {
            val byIsbn = lookupByIsbn(book.isbn)
            if (byIsbn != null) return byIsbn
        }
        val results = searchBooks("${book.title} ${book.author}", limit = 5, language = book.language)
        return results.firstOrNull {
            BookTextMatcher.isSameWorkTitle(book.title, it.title) &&
                BookTextMatcher.isSameAuthor(book.author, it.author)
        }
    }

    suspend fun lookupByIsbn(isbn: String): BookSearchResult? {
        if (!hasApiKey()) return null
        val clean = BookTextMatcher.cleanIsbn(isbn)
        if (clean.isEmpty()) return null
        val url = buildUrl(q = "isbn:$clean", limit = 3, language = "")
        val root = http.getJsonObject(url) ?: return null
        return parseVolumes(root).firstOrNull()
    }

    override suspend fun localizeEdition(
        title: String,
        author: String,
        workKey: String,
        targetLanguage: String,
    ): LocalizedEdition? {
        if (!hasApiKey()) return null
        val lang = targetLanguage.lowercase().take(2)
        val q = listOf(title, author).filter { it.isNotBlank() }.joinToString(" ")
        if (q.isBlank()) return null
        val url = buildUrl(q = q, limit = 5, language = lang)
        val root = http.getJsonObject(url) ?: return null
        val match = parseVolumes(root).firstOrNull {
            author.isBlank() || BookTextMatcher.isSameAuthor(author, it.author)
        } ?: return null
        return LocalizedEdition(
            title = match.title,
            author = match.author.ifBlank { author },
            isbn = match.isbn,
            workKey = BookTextMatcher.normalizeWorkKey(workKey),
            coverUrl = match.coverUrl,
            language = match.language.ifBlank { lang },
            sourceLabel = SOURCE_LABEL,
        )
    }

    suspend fun validateApiKey(candidateKey: String): Boolean {
        val trimmed = candidateKey.trim()
        if (trimmed.isEmpty()) return false
        val url = "$BASE_URL?q=book&maxResults=1&fields=items(volumeInfo(title))&key=${HttpJsonClient.encodeQuery(trimmed)}"
        val root = http.getJsonObject(url) ?: return false
        return root.arr("items")?.isNotEmpty() == true
    }

    internal fun parseVolumes(root: JsonObject): List<BookSearchResult> {
        val items = root.arr("items") ?: return emptyList()
        val out = ArrayList<BookSearchResult>(items.size)
        for (el in items) {
            val item = el as? JsonObject ?: continue
            val info = item.obj("volumeInfo") ?: continue
            val title = info.str("title")
            val author = info.arr("authors")?.firstOrNull()?.asStr().orEmpty()
            if (title.isBlank() || author.isBlank()) continue
            if (BookTextMatcher.isSpamOrBoxSetTitle(title)) continue

            val year = HttpJsonClient.extractYear(info.str("publishedDate"))
            val isbn = extractBestIsbn(info)
            val cover = extractCover(info)
            val lang = LanguageDetector.normalizeIsoLanguage(info.str("language"))
            val tags = info.arr("categories")?.mapNotNull { c ->
                val cat = c.asStr().lowercase()
                if (cat.isNotEmpty()) cat else null
            }?.distinct()?.take(6).orEmpty()

            out.add(
                BookSearchResult(
                    title = title,
                    author = author,
                    isbn = isbn,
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

    private fun buildUrl(q: String, limit: Int, language: String): String {
        val sb = StringBuilder(BASE_URL)
        sb.append("?q=").append(HttpJsonClient.encodeQuery(q))
        sb.append("&maxResults=").append(limit)
        sb.append("&printType=books")
        sb.append("&fields=").append(HttpJsonClient.encodeQuery(VOLUME_FIELDS))
        val lang = language.lowercase().take(2)
        if (lang.isNotEmpty()) {
            sb.append("&langRestrict=").append(lang)
        }
        val key = apiKeyProvider().trim()
        if (key.isNotEmpty()) {
            sb.append("&key=").append(HttpJsonClient.encodeQuery(key))
        }
        return sb.toString()
    }

    private fun extractBestIsbn(info: JsonObject): String {
        val ids = info.arr("industryIdentifiers") ?: return ""
        var isbn10 = ""
        for (el in ids) {
            val idObj = el as? JsonObject ?: continue
            val type = idObj.str("type")
            val value = idObj.str("identifier")
            if (type == "ISBN_13" && value.length == 13) return value
            if (type == "ISBN_10" && value.length == 10) isbn10 = value
        }
        return isbn10
    }

    private fun extractCover(info: JsonObject): String {
        val links = info.obj("imageLinks") ?: return ""
        val raw = links.str("thumbnail").ifBlank { links.str("smallThumbnail") }
        if (raw.isBlank()) return ""
        return raw.replace("http://", "https://").replace("&edge=curl", "")
    }

    companion object {
        const val SOURCE_LABEL = "Google Books"
        private const val BASE_URL = "https://www.googleapis.com/books/v1/volumes"
        private const val VOLUME_FIELDS =
            "items(volumeInfo(title,authors,publishedDate,industryIdentifiers,categories,imageLinks,language))"
    }
}
