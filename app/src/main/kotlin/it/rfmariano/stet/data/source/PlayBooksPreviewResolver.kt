package it.rfmariano.stet.data.source

import it.rfmariano.stet.domain.discovery.EditionVerifier
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.domain.text.LanguageDetector
import it.rfmariano.stet.model.LocalizedEdition
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Resolves Google Play Books preview deep links with:
 * - Concurrency capped at 2 (P8a: protects free Google Books quota)
 * - In-memory result cache keyed by ISBN/title+author + effective language
 * - Ebook-only Play Store verification (`filter=ebooks` + `saleInfo.isEbook`) so print-only
 *   Google Books catalog IDs never produce 404 links on Google Play
 * - Strict work-title & installment verification (never matches on author alone!)
 * - App/reading-language localization (`hl=<lang>`, strict `volumeInfo.language` preference,
 *   and verified edition title localization for translated works)
 */
class PlayBooksPreviewResolver(
    private val http: HttpJsonClient,
    private val apiKeyProvider: () -> String = { "" },
    private val allowNetworkProvider: () -> Boolean = { true },
    private val preferredLanguageProvider: () -> String = { "" },
    private val editionLocalizer: (suspend (title: String, author: String, workKey: String, targetLanguage: String) -> LocalizedEdition?)? = null,
) {
    private val concurrencyGate = Semaphore(permits = 2)
    private val cache = ConcurrentHashMap<String, String>()

    fun isNetworkAllowed(): Boolean = allowNetworkProvider()

    fun activeLanguageCode(fallbackLanguage: String = ""): String {
        val preferred = LanguageDetector.normalizeIsoLanguage(preferredLanguageProvider())
        if (preferred.isNotEmpty()) return preferred
        return LanguageDetector.normalizeIsoLanguage(fallbackLanguage)
    }

    fun shouldUseCachedPreviewUrl(cachedUrl: String, bookLanguage: String = ""): Boolean {
        if (cachedUrl.isBlank()) return false
        // Reject known Google Books print-only catalog IDs (e.g. *ACAAJ) that 404 on Play Store.
        if (cachedUrl.contains("play.google.com/store/books/details", ignoreCase = true) &&
            PRINT_CATALOG_ID_REGEX.containsMatchIn(cachedUrl)
        ) {
            return false
        }
        val preferred = LanguageDetector.normalizeIsoLanguage(preferredLanguageProvider())
        if (preferred.isNotEmpty()) {
            val hlMatch = HL_PARAM_REGEX.find(cachedUrl)?.groupValues?.getOrNull(2)?.lowercase()
            if (hlMatch != preferred) return false
        }
        return true
    }

    fun localizePreviewUrl(url: String, fallbackLanguage: String = ""): String {
        val lang = activeLanguageCode(fallbackLanguage)
        if (lang.isEmpty() || !isGooglePlayOrBooksUrl(url)) return url
        return upsertQueryParam(url, "hl", lang)
    }

    suspend fun resolvePreviewUrl(
        title: String,
        author: String,
        isbn: String = "",
        language: String = "",
        workKey: String = "",
        series: String = "",
        expectedSeriesPosition: Double = 0.0,
    ): String? {
        if (!allowNetworkProvider()) return null

        val cleanIsbn = isbn.filter { it in '0'..'9' || it == 'X' || it == 'x' }.uppercase()
        val key = apiKeyProvider().trim()
        val preferredLang = LanguageDetector.normalizeIsoLanguage(preferredLanguageProvider())
        val effectiveLang = activeLanguageCode(language)

        val baseCacheKey = BookTextMatcher.isbnCore(isbn).ifEmpty {
            "${BookTextMatcher.normalizeDistinctTitleKey(title)}|${BookTextMatcher.authorSurname(author)}"
        }
        val cacheKey = "$baseCacheKey|${BookTextMatcher.normalizeWorkKey(workKey)}|$effectiveLang"
        cache[cacheKey]?.let { return it }

        // Localize English titles/editions when the resolved reading/UI language is non-English.
        var searchTitle = title
        var searchAuthor = author
        var searchIsbn = cleanIsbn
        val sourceLang = LanguageDetector.normalizeIsoLanguage(language)
            .ifBlank { LanguageDetector.detectLanguageFromIsbnExtended(cleanIsbn) }
            .ifBlank { LanguageDetector.detectLanguageFromText(title) }
        val needsLocalization = preferredLang.isNotEmpty() &&
            preferredLang != "en" &&
            (sourceLang.isEmpty() || sourceLang != preferredLang)

        val localizer = editionLocalizer
        if (needsLocalization && localizer != null) {
            val localized = runCatching {
                localizer.invoke(title, author, workKey, preferredLang)
            }.getOrNull()
            if (localized != null) {
                if (localized.title.isNotBlank()) searchTitle = localized.title
                if (localized.author.isNotBlank()) searchAuthor = localized.author
                val localizedIsbn = localized.isbn.filter { it in '0'..'9' || it == 'X' || it == 'x' }.uppercase()
                searchIsbn = localizedIsbn
            } else if (sourceLang.isNotEmpty() && sourceLang != preferredLang) {
                // Don't lock onto a non-target-language ISBN when searching for the target-language edition.
                searchIsbn = ""
            }
        }

        val fallbackUrl = buildFallbackSearchUrl(
            title = searchTitle,
            author = searchAuthor,
            cleanIsbn = searchIsbn,
            language = effectiveLang,
        )

        // Google Books API rejects keyless requests with HTTP 429 (daily quota 0).
        // Without an API key, open Google Play Books search directly without wasted API calls.
        if (key.isEmpty()) {
            if (!fallbackUrl.isNullOrBlank()) cache[cacheKey] = fallbackUrl
            return fallbackUrl
        }

        val resolved = concurrencyGate.withPermit {
            // 1) If we have a verified target-language ISBN, try ISBN ebook lookup first.
            val canUseIsbn = (searchIsbn.length == 10 || searchIsbn.length == 13) &&
                (preferredLang.isEmpty() || !needsLocalization || LanguageDetector.detectLanguageFromIsbnExtended(searchIsbn) == preferredLang)
            if (canUseIsbn) {
                val isbnHit = queryPlayEbook(
                    query = "isbn:$searchIsbn",
                    expectedTitle = searchTitle,
                    expectedAuthor = searchAuthor,
                    expectedLanguage = effectiveLang,
                    strictTitleMatch = false,
                    strictLanguageMatch = preferredLang.isNotEmpty(),
                    apiKey = key,
                    series = series,
                    expectedSeriesPosition = expectedSeriesPosition,
                )
                if (!isbnHit.isNullOrBlank()) return@withPermit isbnHit
            }

            // 2) Search by verified title + author restricted to ebooks first, then readable print previews.
            // Never perform an author-only relaxed query (prevents opening wrong books / box sets!).
            val textQuery = listOf(searchTitle, searchAuthor).filter { it.isNotBlank() }.joinToString(" ")
            if (textQuery.isNotBlank()) {
                for (filter in listOf("ebooks", "partial")) {
                    val textHit = queryPlayEbook(
                        query = textQuery,
                        expectedTitle = searchTitle,
                        expectedAuthor = searchAuthor,
                        expectedLanguage = effectiveLang,
                        strictTitleMatch = true,
                        strictLanguageMatch = preferredLang.isNotEmpty(),
                        apiKey = key,
                        filter = filter,
                        series = series,
                        expectedSeriesPosition = expectedSeriesPosition,
                    )
                    if (!textHit.isNullOrBlank()) return@withPermit textHit
                }
            }
            null
        }
        val finalUrl = resolved ?: fallbackUrl
        if (!finalUrl.isNullOrBlank()) {
            cache[cacheKey] = finalUrl
        }
        return finalUrl
    }

    private suspend fun queryPlayEbook(
        query: String,
        expectedTitle: String,
        expectedAuthor: String,
        expectedLanguage: String,
        strictTitleMatch: Boolean,
        strictLanguageMatch: Boolean,
        apiKey: String,
        filter: String = "ebooks",
        series: String = "",
        expectedSeriesPosition: Double = 0.0,
    ): String? {
        val sb = StringBuilder("https://www.googleapis.com/books/v1/volumes?q=")
        sb.append(HttpJsonClient.encodeQuery(query))
        sb.append("&filter=").append(filter).append("&maxResults=10&fields=")
        sb.append(HttpJsonClient.encodeQuery(PREVIEW_FIELDS))
        val lang = LanguageDetector.normalizeIsoLanguage(expectedLanguage)
        if (lang.isNotEmpty() && !query.startsWith("isbn:")) {
            sb.append("&langRestrict=").append(lang)
        }
        sb.append("&key=").append(HttpJsonClient.encodeQuery(apiKey))

        val root = http.getJsonObject(sb.toString()) ?: return null
        return selectBestPreviewUrl(
            root = root,
            expectedTitle = expectedTitle,
            expectedAuthor = expectedAuthor,
            expectedLanguage = lang,
            strictTitleMatch = strictTitleMatch,
            strictLanguageMatch = strictLanguageMatch,
            series = series,
            expectedSeriesPosition = expectedSeriesPosition,
        )
    }

    internal fun selectBestPreviewUrl(
        root: JsonObject,
        expectedTitle: String,
        expectedAuthor: String,
        expectedLanguage: String,
        strictTitleMatch: Boolean,
        strictLanguageMatch: Boolean,
        series: String = "",
        expectedSeriesPosition: Double = 0.0,
    ): String? {
        val items = root.arr("items") ?: return null
        var langMatchedBookPreview: String? = null
        var langMatchedPlayDetails: String? = null
        var fallbackBookPreview: String? = null
        var fallbackPlayDetails: String? = null

        for (el in items) {
            val item = el as? JsonObject ?: continue
            val id = item.str("id")
            val info = item.obj("volumeInfo") ?: continue
            val saleInfo = item.obj("saleInfo")
            val accessInfo = item.obj("accessInfo")

            val itemTitle = info.str("title")
            val itemSubtitle = info.str("subtitle")
            val fullTitle = if (itemSubtitle.isBlank()) itemTitle else "$itemTitle: $itemSubtitle"
            val itemAuthor = info.arr("authors")?.firstOrNull()?.asStr().orEmpty()
            val itemLang = LanguageDetector.normalizeIsoLanguage(info.str("language"))
            val isEbook = saleInfo?.get("isEbook")?.jsonPrimitive?.booleanOrNull == true
            val buyLink = saleInfo?.str("buyLink").orEmpty()
            val viewability = accessInfo?.str("viewability").orEmpty()
            val hasReadablePages = viewability.equals("PARTIAL", ignoreCase = true) ||
                viewability.equals("ALL_PAGES", ignoreCase = true)

            if (!BookTextMatcher.isSpamOrBoxSetTitle(expectedTitle) &&
                BookTextMatcher.isSpamOrBoxSetTitle(fullTitle)
            ) {
                continue
            }
            if (BookTextMatcher.isAdaptationMismatch(expectedTitle, emptyList(), fullTitle)) {
                continue
            }
            if (!EditionVerifier.matchesExpectedInstallment(expectedTitle, expectedSeriesPosition, fullTitle)) {
                continue
            }
            if (expectedAuthor.isNotBlank() && !BookTextMatcher.isSameAuthor(expectedAuthor, itemAuthor)) {
                continue
            }
            if (strictTitleMatch) {
                val titleMatched = EditionVerifier.matchesTitleOrSeriesPrefixed(
                    anchorTitle = expectedTitle,
                    candidateTitle = fullTitle,
                    series = series,
                    expectedSeriesPosition = expectedSeriesPosition,
                )
                if (!titleMatched) continue
                if (EditionVerifier.isUmbrellaSeriesSubtitleTrap(
                        anchorTitle = expectedTitle,
                        candidateTitle = fullTitle,
                        series = series,
                        expectedSeriesPosition = expectedSeriesPosition,
                    )
                ) {
                    continue
                }
            }
            val matchesLanguage = expectedLanguage.isEmpty() || itemLang == expectedLanguage
            if (strictLanguageMatch && !matchesLanguage) {
                continue
            }

            // 1) Direct readable Google Books preview (works in any browser without Play Books app or sign-in)
            val directPreviewUrl = if (hasReadablePages && id.isNotBlank()) {
                localizePreviewUrl(
                    "https://books.google.com/books?id=$id&printsec=frontcover",
                    expectedLanguage,
                )
            } else if (hasReadablePages) {
                val link = info.str("previewLink").ifBlank { info.str("infoLink") }
                link.takeIf { it.isNotBlank() }
                    ?.let { localizePreviewUrl(it.replace("http://", "https://"), expectedLanguage) }
            } else {
                null
            }

            if (directPreviewUrl != null) {
                if (matchesLanguage) {
                    if (isEbook) return directPreviewUrl
                    if (langMatchedBookPreview == null) langMatchedBookPreview = directPreviewUrl
                } else if (fallbackBookPreview == null) {
                    fallbackBookPreview = directPreviewUrl
                }
                continue
            }

            // 2) Fallback to Google Play Books store listing only for verified ebooks (avoids print-only 404s)
            val playUrl = if (isEbook && id.isNotBlank() && !PRINT_ID_SUFFIX_REGEX.containsMatchIn(id)) {
                localizePreviewUrl("https://play.google.com/store/books/details?id=$id", expectedLanguage)
            } else if (buyLink.contains("play.google.com/store/books/details", ignoreCase = true)) {
                localizePreviewUrl(buyLink.replace("http://", "https://"), expectedLanguage)
            } else {
                null
            }

            if (playUrl != null) {
                if (matchesLanguage) {
                    if (langMatchedPlayDetails == null) langMatchedPlayDetails = playUrl
                } else if (fallbackPlayDetails == null) {
                    fallbackPlayDetails = playUrl
                }
            }
        }
        return langMatchedBookPreview
            ?: langMatchedPlayDetails
            ?: fallbackBookPreview
            ?: fallbackPlayDetails
    }

    companion object {
        private const val PREVIEW_FIELDS =
            "items(id,volumeInfo(title,subtitle,authors,language,previewLink,infoLink),saleInfo(isEbook,buyLink),accessInfo(viewability))"
        private val PRINT_CATALOG_ID_REGEX = Regex("[?&]id=[^&]*ACAAJ(?:&|$)", RegexOption.IGNORE_CASE)
        private val PRINT_ID_SUFFIX_REGEX = Regex("ACAAJ$", RegexOption.IGNORE_CASE)
        private val HL_PARAM_REGEX = Regex("([?&])hl=([^&]*)")

        internal fun isExactPreviewUrl(url: String): Boolean =
            url.contains("play.google.com/store/books/details", ignoreCase = true) ||
                url.contains("books.google.", ignoreCase = true)

        internal fun isGooglePlayOrBooksUrl(url: String): Boolean =
            url.contains("play.google.com/", ignoreCase = true) ||
                url.contains("books.google.", ignoreCase = true)

        internal fun buildFallbackSearchUrl(
            title: String,
            author: String,
            cleanIsbn: String,
            language: String = "",
        ): String? {
            val query = listOf(title, author).filter { it.isNotBlank() }.joinToString(" ")
                .ifBlank { cleanIsbn }
            if (query.isBlank()) return null
            val base = "https://play.google.com/store/search?q=${HttpJsonClient.encodeQuery(query)}&c=books"
            val lang = LanguageDetector.normalizeIsoLanguage(language)
            return if (lang.isNotEmpty()) "$base&hl=$lang" else base
        }

        internal fun buildPlayBooksAppReaderUrl(url: String): String? {
            if (!isExactPreviewUrl(url)) return null
            val id = VOLUME_ID_REGEX.find(url)?.groupValues?.getOrNull(2)?.takeIf { it.isNotBlank() }
                ?: return null
            if (PRINT_ID_SUFFIX_REGEX.containsMatchIn(id)) return null
            val hl = HL_PARAM_REGEX.find(url)?.groupValues?.getOrNull(2)?.takeIf { it.isNotBlank() }
            val base = "https://play.google.com/books/reader?id=$id"
            return if (hl != null) "$base&hl=$hl" else base
        }

        private val VOLUME_ID_REGEX = Regex("([?&])id=([^&#]+)")

        internal fun upsertQueryParam(url: String, key: String, value: String): String {
            val encodedValue = HttpJsonClient.encodeQuery(value)
            val regex = Regex("([?&])$key=[^&]*")
            return if (regex.containsMatchIn(url)) {
                url.replace(regex) { match -> "${match.groupValues[1]}$key=$encodedValue" }
            } else {
                val sep = if ('?' in url) '&' else '?'
                "$url$sep$key=$encodedValue"
            }
        }
    }
}
