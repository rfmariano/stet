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
 * Apple Books (iTunes Search API) client built on the shared cached [HttpJsonClient].
 *
 * Strictly verifies candidate editions through [EditionVerifier]:
 * - Never matches on author alone (requires title/series-prefixed identity anchor).
 * - Verifies edition language via Apple's `description` synopsis field (blocking EN/DE ebooks
 *   sold in IT/ES storefronts from being stamped as the target language).
 * - Filters multilingual box sets, study guides, graphic novel adaptations, and wrong volumes.
 */
class AppleBooksClient(
    private val http: HttpJsonClient,
) : BookDiscoverySource {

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
            if (itemTitle.isBlank()) continue
            if (!BookTextMatcher.isSpamOrBoxSetTitle(title) && BookTextMatcher.isSpamOrBoxSetTitle(itemTitle)) {
                continue
            }
            if (BookTextMatcher.isAdaptationMismatch(title, emptyList(), itemTitle)) continue
            if (!EditionVerifier.matchesExpectedInstallment(title, 0.0, itemTitle)) continue
            if (BookTextMatcher.isSameWorkTitle(title, itemTitle) &&
                (author.isBlank() || BookTextMatcher.isSameAuthor(author, itemAuthor))
            ) {
                val art = highResArtwork(item.str("artworkUrl100"))
                if (art.isNotEmpty()) return art
            }
        }
        return null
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
        val lang = LanguageDetector.normalizeIsoLanguage(request.targetLanguage)
        if (lang.isEmpty()) return null
        val normalizedReq = request.copy(targetLanguage = lang)
        val country = countryForLanguage(lang)
        val searchTitle = normalizedReq.localizedTitleHint.ifBlank { normalizedReq.title }
        val term = listOf(searchTitle, normalizedReq.author).filter { it.isNotBlank() }.joinToString(" ")
        if (term.isBlank()) return null

        val url = "$BASE_URL?term=${HttpJsonClient.encodeQuery(term)}&media=ebook&entity=ebook" +
            "&country=$country&limit=10"
        val root = http.getJsonObject(url) ?: return null
        val results = root.arr("results") ?: return null

        var bestEdition: LocalizedEdition? = null
        var bestScore = Int.MIN_VALUE

        for (el in results) {
            val item = el as? JsonObject ?: continue
            val itemTitle = item.str("trackName")
            val itemAuthor = item.str("artistName")
            if (itemTitle.isBlank()) continue
            val description = item.str("description")
            val art = highResArtwork(item.str("artworkUrl100"))

            val candidate = EditionCandidate(
                title = itemTitle,
                author = itemAuthor.ifBlank { normalizedReq.author },
                workKey = BookTextMatcher.normalizeWorkKey(normalizedReq.workKey),
                coverUrl = art,
                description = description,
                sourceLabel = SOURCE_LABEL,
                hasWorkKeyAnchor = false,
            )
            // Apple Books storefronts sell English/German ebooks in IT/ES stores:
            // require positive language confirmation via synopsis/title for non-English targets!
            if (!EditionVerifier.verify(
                    request = normalizedReq,
                    candidate = candidate,
                    requirePositiveLanguageEvidence = (lang != "en"),
                )
            ) {
                continue
            }

            val score = EditionVerifier.scoreVerifiedCandidate(normalizedReq, candidate)
            if (score > bestScore) {
                bestScore = score
                bestEdition = LocalizedEdition(
                    title = itemTitle,
                    author = itemAuthor.ifBlank { normalizedReq.author },
                    isbn = "",
                    workKey = BookTextMatcher.normalizeWorkKey(normalizedReq.workKey),
                    coverUrl = art,
                    language = lang,
                    sourceLabel = SOURCE_LABEL,
                )
            }
        }
        return bestEdition
    }

    internal fun parseResults(root: JsonObject, languageHint: String): List<BookSearchResult> {
        val results = root.arr("results") ?: return emptyList()
        val hintLang = LanguageDetector.normalizeIsoLanguage(languageHint).ifBlank { "en" }
        val out = ArrayList<BookSearchResult>(results.size)
        for (el in results) {
            val item = el as? JsonObject ?: continue
            val title = item.str("trackName")
            val author = item.str("artistName")
            if (title.isBlank() || author.isBlank()) continue
            if (BookTextMatcher.isSpamOrBoxSetTitle(title)) continue
            val year = HttpJsonClient.extractYear(item.str("releaseDate"))
            val cover = highResArtwork(item.str("artworkUrl100"))
            val descLang = LanguageDetector.detectLanguageFromSynopsis(item.str("description"))
            val resolvedLang = descLang.ifBlank { hintLang }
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
                    language = resolvedLang,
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

        private fun countryForLanguage(language: String): String = when (LanguageDetector.normalizeIsoLanguage(language)) {
            "it" -> "IT"
            "es" -> "ES"
            "fr" -> "FR"
            "de" -> "DE"
            "pt" -> "PT"
            "nl" -> "NL"
            "pl" -> "PL"
            "sv" -> "SE"
            else -> "US"
        }
    }
}
