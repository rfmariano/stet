package it.rfmariano.stet.data.source

import it.rfmariano.stet.domain.discovery.EditionCandidate
import it.rfmariano.stet.domain.discovery.EditionLocalizationRequest
import it.rfmariano.stet.domain.discovery.EditionVerifier
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.domain.text.LanguageDetector
import it.rfmariano.stet.model.BookSearchResult
import it.rfmariano.stet.model.LocalizedEdition
import kotlinx.serialization.json.JsonObject

/**
 * Google Books API v1 client built on the shared cached [HttpJsonClient].
 *
 * Strictly verifies localized editions via [EditionVerifier] across BOTH `title` and `subtitle`
 * (preventing wrong-volume swaps like "Libro quinto" for Book #1 and multilingual box sets like
 * "La trilogia" for Book #4).
 */
class GoogleBooksClient(
    private val http: HttpJsonClient,
    private val apiKeyProvider: () -> String = { "" },
) : BookDiscoverySource {

    fun hasApiKey(): Boolean = apiKeyProvider().isNotBlank()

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
                !BookTextMatcher.isSpamOrBoxSetTitle(it.title) &&
                EditionVerifier.matchesExpectedInstallment(title, 0.0, it.title) &&
                BookTextMatcher.isSameWorkTitle(title, it.title) &&
                (author.isBlank() || BookTextMatcher.isSameAuthor(author, it.author))
        }?.coverUrl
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
    ): LocalizedEdition? = localizeEdition(
        EditionLocalizationRequest(
            title = title,
            author = author,
            workKey = workKey,
            targetLanguage = targetLanguage,
        ),
    )

    override suspend fun localizeEdition(
        request: EditionLocalizationRequest,
    ): LocalizedEdition? {
        if (!hasApiKey()) return null
        val lang = LanguageDetector.normalizeIsoLanguage(request.targetLanguage)
        if (lang.isEmpty()) return null
        val normalizedReq = request.copy(targetLanguage = lang)
        val searchTitle = normalizedReq.localizedTitleHint.ifBlank { normalizedReq.title }
        val q = listOf(searchTitle, normalizedReq.author).filter { it.isNotBlank() }.joinToString(" ")
        if (q.isBlank()) return null

        val url = buildUrl(
            q = q,
            limit = 10,
            language = lang,
            fields = LOCALIZE_VOLUME_FIELDS,
        )
        val root = http.getJsonObject(url) ?: return null
        val items = root.arr("items") ?: return null

        var bestEdition: LocalizedEdition? = null
        var bestScore = Int.MIN_VALUE

        for (el in items) {
            val item = el as? JsonObject ?: continue
            val info = item.obj("volumeInfo") ?: continue
            val itemTitle = info.str("title")
            val itemSubtitle = info.str("subtitle")
            val itemAuthor = info.arr("authors")?.firstOrNull()?.asStr().orEmpty()
            if (itemTitle.isBlank()) continue

            val allIsbns = extractAllIsbns(info)
            val bestIsbn = extractBestIsbn(info)
            val cover = extractCover(info)
            val itemLang = LanguageDetector.normalizeIsoLanguage(info.str("language"))
            val description = info.str("description")

            val candidate = EditionCandidate(
                title = itemTitle,
                subtitle = itemSubtitle,
                author = itemAuthor.ifBlank { normalizedReq.author },
                isbn = bestIsbn,
                allIsbns = allIsbns,
                workKey = BookTextMatcher.normalizeWorkKey(normalizedReq.workKey),
                coverUrl = cover,
                language = itemLang,
                allLanguages = if (itemLang.isNotEmpty()) listOf(itemLang) else emptyList(),
                description = description,
                sourceLabel = SOURCE_LABEL,
                hasWorkKeyAnchor = false,
            )
            if (!EditionVerifier.verify(normalizedReq, candidate)) continue

            val score = EditionVerifier.scoreVerifiedCandidate(normalizedReq, candidate)
            if (score > bestScore) {
                bestScore = score
                bestEdition = LocalizedEdition(
                    title = itemTitle,
                    author = itemAuthor.ifBlank { normalizedReq.author },
                    isbn = bestIsbn,
                    workKey = BookTextMatcher.normalizeWorkKey(normalizedReq.workKey),
                    coverUrl = cover,
                    language = itemLang.ifBlank { lang },
                    sourceLabel = SOURCE_LABEL,
                )
            }
        }
        return bestEdition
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
            val subtitle = info.str("subtitle")
            val combinedTitle = if (subtitle.isBlank()) title else "$title: $subtitle"
            val author = info.arr("authors")?.firstOrNull()?.asStr().orEmpty()
            if (title.isBlank() || author.isBlank()) continue
            if (BookTextMatcher.isSpamOrBoxSetTitle(combinedTitle)) continue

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

    private fun buildUrl(
        q: String,
        limit: Int,
        language: String,
        fields: String = VOLUME_FIELDS,
    ): String {
        val sb = StringBuilder(BASE_URL)
        sb.append("?q=").append(HttpJsonClient.encodeQuery(q))
        sb.append("&maxResults=").append(limit)
        sb.append("&printType=books")
        sb.append("&fields=").append(HttpJsonClient.encodeQuery(fields))
        val lang = LanguageDetector.normalizeIsoLanguage(language)
        if (lang.isNotEmpty()) {
            sb.append("&langRestrict=").append(lang)
        }
        val key = apiKeyProvider().trim()
        if (key.isNotEmpty()) {
            sb.append("&key=").append(HttpJsonClient.encodeQuery(key))
        }
        return sb.toString()
    }

    private fun extractAllIsbns(info: JsonObject): List<String> {
        val ids = info.arr("industryIdentifiers") ?: return emptyList()
        val out = ArrayList<String>(ids.size)
        for (el in ids) {
            val idObj = el as? JsonObject ?: continue
            val clean = BookTextMatcher.cleanIsbn(idObj.str("identifier"))
            if (clean.isNotEmpty() && clean !in out) out.add(clean)
        }
        return out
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
            "items(volumeInfo(title,subtitle,authors,publishedDate,industryIdentifiers,categories,imageLinks,language))"
        private const val LOCALIZE_VOLUME_FIELDS =
            "items(volumeInfo(title,subtitle,authors,publishedDate,industryIdentifiers,categories,imageLinks,language,description))"
    }
}
