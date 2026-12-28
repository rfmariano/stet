package it.rfmariano.stet.data.source

import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.domain.text.LanguageDetector
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.BookSearchResult
import it.rfmariano.stet.model.LocalizedEdition
import kotlinx.serialization.json.JsonObject

/**
 * Open Library client built on the shared cached `HttpJsonClient`.
 *
 * Optimizations & fixes:
 * - P8a: Drops `isbn` array from multi-doc `searchBooks` / `searchBySubject` (`fields=` mask reduces
 *   payload by ~86–96% and eliminates timeouts).
 * - Keeps `isbn` on `localizeEdition` and keeps the `HEAD` cover check (`headReturnsOk`) so
 *   `coverUrlOverride` is never poisoned with 404s.
 * - Fixes `lookupByIsbn` / `enrichBook` to preserve `workKey` and `firstPublishYear`.
 */
class OpenLibraryClient(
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
        val langParam = toOlLanguageCode(language)
        val langClause = if (langParam.isNotEmpty()) "&language=$langParam" else ""
        val url = "$BASE_URL/search.json?q=${HttpJsonClient.encodeQuery(trimmed)}" +
            "&fields=$SEARCH_FIELDS&limit=${limit.coerceIn(1, 25)}$langClause"
        val root = http.getJsonObject(url) ?: return BookSearchOutcome.Failed
        return BookSearchOutcome.Success(parseSearchDocs(root))
    }

    override suspend fun searchBySubject(subject: String, limit: Int, language: String): List<BookSearchResult> {
        val clean = subject.trim().lowercase().replace(' ', '_')
        if (clean.isEmpty()) return emptyList()
        val langParam = toOlLanguageCode(language)
        val langClause = if (langParam.isNotEmpty()) "+language:$langParam" else ""
        val url = "$BASE_URL/search.json?q=subject:${HttpJsonClient.encodeQuery(clean)}$langClause" +
            "&sort=rating&fields=$SEARCH_FIELDS&limit=${limit.coerceIn(1, 20)}"
        val root = http.getJsonObject(url) ?: return emptyList()
        return parseSearchDocs(root)
    }

    override suspend fun findCoverUrl(title: String, author: String, isbn: String): String? {
        val cleanIsbn = isbn.filter { it in '0'..'9' || it == 'X' || it == 'x' }.uppercase()
        if (cleanIsbn.length == 10 || cleanIsbn.length == 13) {
            val isbnCover = "https://covers.openlibrary.org/b/isbn/$cleanIsbn-L.jpg?default=false"
            if (http.headReturnsOk(isbnCover)) return isbnCover
        }
        val query = listOf(title, author).filter { it.isNotBlank() }.joinToString(" ")
        if (query.isBlank()) return null
        val url = "$BASE_URL/search.json?title=${HttpJsonClient.encodeQuery(title)}" +
            "&author=${HttpJsonClient.encodeQuery(author)}&fields=title,author_name,cover_i&limit=5"
        val root = http.getJsonObject(url) ?: return null
        val docs = root.arr("docs") ?: return null
        for (el in docs) {
            val doc = el as? JsonObject ?: continue
            val docTitle = doc.str("title")
            val docAuthor = doc.arr("author_name")?.firstOrNull()?.asStr().orEmpty()
            val coverId = doc.intVal("cover_i")
            if (coverId > 0 && BookTextMatcher.isSameWorkTitle(title, docTitle) &&
                (author.isBlank() || BookTextMatcher.isSameAuthor(author, docAuthor))
            ) {
                val candidate = "https://covers.openlibrary.org/b/id/$coverId-L.jpg?default=false"
                if (http.headReturnsOk(candidate)) return candidate
            }
        }
        return null
    }

    override suspend fun enrichBook(book: Book): BookSearchResult? {
        if (book.isbn.isNotBlank()) {
            val byIsbn = lookupByIsbn(book.isbn)
            if (byIsbn != null) return byIsbn
        }
        val results = searchBooks("${book.title} ${book.author}", limit = 5)
        return results.firstOrNull {
            BookTextMatcher.isSameWorkTitle(book.title, it.title) &&
                BookTextMatcher.isSameAuthor(book.author, it.author)
        }
    }

    suspend fun lookupByIsbn(isbn: String): BookSearchResult? {
        val clean = isbn.filter { it in '0'..'9' || it == 'X' || it == 'x' }.uppercase()
        if (clean.length != 10 && clean.length != 13) return null
        val url = "$BASE_URL/isbn/$clean.json"
        val edition = http.getJsonObject(url) ?: return null
        val title = edition.str("title")
        if (title.isBlank()) return null

        val workKey = edition.arr("works")?.firstOrNull()
            ?.let { it as? JsonObject }?.str("key")
            ?.let { BookTextMatcher.normalizeWorkKey(it) }
            .orEmpty()
        var firstYear = HttpJsonClient.extractYear(edition.str("publish_date"))
        var author = ""
        val tags = mutableListOf<String>()

        if (workKey.isNotEmpty()) {
            val workObj = http.getJsonObject("$BASE_URL/works/$workKey.json")
            if (workObj != null) {
                val workYear = HttpJsonClient.extractYear(workObj.str("first_publish_date"))
                if (workYear > 0) firstYear = workYear
                workObj.arr("subjects")?.take(10)?.forEach { s ->
                    val subj = s.asStr()
                    if (subj.length in 3..32) tags.add(subj.lowercase())
                }
            }
        }

        val authorKey = edition.arr("authors")?.firstOrNull()
            ?.let { it as? JsonObject }?.str("key").orEmpty()
        if (authorKey.isNotEmpty()) {
            val authorObj = http.getJsonObject("$BASE_URL$authorKey.json")
            author = authorObj?.str("name").orEmpty()
        }

        val coverId = edition.arr("covers")?.firstOrNull()?.asStr()?.toIntOrNull() ?: 0
        val coverUrl = if (coverId > 0) "https://covers.openlibrary.org/b/id/$coverId-L.jpg" else ""
        val lang = edition.arr("languages")?.firstOrNull()
            ?.let { it as? JsonObject }?.str("key")
            ?.substringAfterLast('/')
            ?.let { LanguageDetector.normalizeIsoLanguage(it) }
            .orEmpty()
            .ifEmpty { LanguageDetector.detectLanguageFromIsbn(clean) }

        return BookSearchResult(
            title = title,
            author = author,
            isbn = clean,
            workKey = workKey,
            coverUrl = coverUrl,
            firstPublishYear = firstYear,
            tags = tags.distinct().take(6),
            language = lang,
            sourceLabel = SOURCE_LABEL,
        )
    }

    override suspend fun localizeEdition(
        title: String,
        author: String,
        workKey: String,
        targetLanguage: String,
    ): LocalizedEdition? {
        val olLang = toOlLanguageCode(targetLanguage)
        if (olLang.isEmpty()) return null
        val normWorkKey = BookTextMatcher.normalizeWorkKey(workKey)
        if (normWorkKey.isNotEmpty()) {
            val edUrl = "$BASE_URL/works/$normWorkKey/editions.json?limit=40"
            val edObj = http.getJsonObject(edUrl)
            val entries = edObj?.arr("entries")
            if (entries != null) {
                for (el in entries) {
                    val entry = el as? JsonObject ?: continue
                    val langs = entry.arr("languages") ?: continue
                    val matchesLang = langs.any { l ->
                        val key = (l as? JsonObject)?.str("key").orEmpty().substringAfterLast('/')
                        key.equals(olLang, ignoreCase = true)
                    }
                    if (!matchesLang) continue
                    val locTitle = entry.str("title")
                    if (locTitle.isBlank()) continue
                    val isbn = entry.arr("isbn_13")?.firstOrNull()?.asStr().orEmpty()
                        .ifBlank { entry.arr("isbn_10")?.firstOrNull()?.asStr().orEmpty() }
                    val coverId = entry.arr("covers")?.firstOrNull()?.asStr()?.toIntOrNull() ?: 0
                    val coverUrl = if (coverId > 0) "https://covers.openlibrary.org/b/id/$coverId-L.jpg" else ""
                    return LocalizedEdition(
                        title = locTitle,
                        author = author,
                        isbn = isbn,
                        workKey = normWorkKey,
                        coverUrl = coverUrl,
                        language = targetLanguage.lowercase().take(2),
                        sourceLabel = SOURCE_LABEL,
                    )
                }
            }
        }
        // Fallback: search by title + author + language (keeps isbn here for localization!)
        val searchUrl = "$BASE_URL/search.json?title=${HttpJsonClient.encodeQuery(title)}" +
            "&author=${HttpJsonClient.encodeQuery(author)}&language=$olLang" +
            "&fields=key,title,author_name,cover_i,isbn,language&limit=5"
        val root = http.getJsonObject(searchUrl) ?: return null
        val docs = root.arr("docs") ?: return null
        for (el in docs) {
            val doc = el as? JsonObject ?: continue
            val docTitle = doc.str("title")
            val docAuthor = doc.arr("author_name")?.firstOrNull()?.asStr().orEmpty()
            if (docTitle.isBlank()) continue
            if (author.isNotBlank() && !BookTextMatcher.isSameAuthor(author, docAuthor)) continue
            val coverId = doc.intVal("cover_i")
            val isbn = doc.arr("isbn")?.firstOrNull()?.asStr().orEmpty()
            val wk = BookTextMatcher.normalizeWorkKey(doc.str("key"))
            return LocalizedEdition(
                title = docTitle,
                author = docAuthor.ifBlank { author },
                isbn = isbn,
                workKey = wk.ifBlank { normWorkKey },
                coverUrl = if (coverId > 0) "https://covers.openlibrary.org/b/id/$coverId-L.jpg" else "",
                language = targetLanguage.lowercase().take(2),
                sourceLabel = SOURCE_LABEL,
            )
        }
        return null
    }

    internal fun parseSearchDocs(root: JsonObject): List<BookSearchResult> {
        val docs = root.arr("docs") ?: return emptyList()
        val results = ArrayList<BookSearchResult>(docs.size)
        for (el in docs) {
            val doc = el as? JsonObject ?: continue
            val title = doc.str("title")
            val author = doc.arr("author_name")?.firstOrNull()?.asStr().orEmpty()
            if (title.isBlank() || author.isBlank()) continue
            if (BookTextMatcher.isSpamOrBoxSetTitle(title)) continue

            val coverId = doc.intVal("cover_i")
            val coverUrl = if (coverId > 0) "https://covers.openlibrary.org/b/id/$coverId-L.jpg" else ""
            val workKey = BookTextMatcher.normalizeWorkKey(doc.str("key"))
            val year = doc.intVal("first_publish_year")
            val lang = doc.arr("language")?.firstOrNull()?.asStr()
                ?.let { LanguageDetector.normalizeIsoLanguage(it) }
                .orEmpty()
            val tags = doc.arr("subject")?.mapNotNull { s ->
                val text = s.asStr()
                if (text.length in 3..32) text.lowercase() else null
            }?.distinct()?.take(6).orEmpty()

            results.add(
                BookSearchResult(
                    title = title,
                    author = author,
                    workKey = workKey,
                    coverUrl = coverUrl,
                    firstPublishYear = year,
                    tags = tags,
                    language = lang,
                    sourceLabel = SOURCE_LABEL,
                ),
            )
        }
        return results
    }

    companion object {
        const val SOURCE_LABEL = "Open Library"
        private const val BASE_URL = "https://openlibrary.org"
        private const val SEARCH_FIELDS = "key,title,author_name,first_publish_year,cover_i,subject,language"

        private fun toOlLanguageCode(iso2: String): String = when (iso2.lowercase().take(2)) {
            "en" -> "eng"
            "it" -> "ita"
            "es" -> "spa"
            "fr" -> "fre"
            "de" -> "ger"
            "pt" -> "por"
            else -> ""
        }
    }
}
