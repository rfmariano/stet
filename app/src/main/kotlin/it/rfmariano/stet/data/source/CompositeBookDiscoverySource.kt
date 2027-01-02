package it.rfmariano.stet.data.source

import it.rfmariano.stet.domain.discovery.EditionLocalizationRequest
import it.rfmariano.stet.domain.text.LanguageDetector
import it.rfmariano.stet.model.BookSearchResult
import it.rfmariano.stet.model.BookSourcePreference
import it.rfmariano.stet.model.LocalizedEdition
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Coordinates Open Library, Apple Books, and Google Books according to user preferences.
 *
 * Guarantees:
 * - Strict 0-request offline behavior when `searchSource == NONE` or `coverSource == NONE`.
 * - Two-stage batch localization via Open Library Solr + cross-source localized cover enrichment
 *   using Apple Books (verified by synopsis language) when an OL edition has a verified title
 *   but no cover.
 */
class CompositeBookDiscoverySource(
    private val openLibrary: OpenLibraryClient,
    private val appleBooks: AppleBooksClient,
    private val googleBooks: GoogleBooksClient,
    private val searchSourceProvider: () -> BookSourcePreference,
    private val coverSourceProvider: () -> BookSourcePreference,
) : BookDiscoverySource {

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
        val pref = searchSourceProvider()
        if (pref == BookSourcePreference.NONE) return null
        val targetLang = LanguageDetector.normalizeIsoLanguage(request.targetLanguage)
        if (targetLang.isEmpty()) return null
        val normalizedReq = request.copy(targetLanguage = targetLang)
        val allowCoverFallback = coverSourceProvider() != BookSourcePreference.NONE
        val order = orderedSources(pref)

        var coverlessHit: LocalizedEdition? = null
        for (source in order) {
            val reqForSource = if (coverlessHit != null && normalizedReq.localizedTitleHint.isBlank()) {
                normalizedReq.copy(localizedTitleHint = coverlessHit.title)
            } else {
                normalizedReq
            }
            val hit = source.localizeEdition(reqForSource) ?: continue
            if (hit.coverUrl.isNotBlank() || !allowCoverFallback) {
                return if (coverlessHit != null && hit.coverUrl.isNotBlank()) {
                    coverlessHit.copy(
                        coverUrl = hit.coverUrl,
                        sourceLabel = if (coverlessHit.sourceLabel.contains(hit.sourceLabel)) {
                            coverlessHit.sourceLabel
                        } else {
                            "${coverlessHit.sourceLabel} · ${hit.sourceLabel}"
                        },
                    )
                } else {
                    hit
                }
            }
            if (coverlessHit == null) {
                coverlessHit = hit
            }
        }
        return coverlessHit
    }

    override suspend fun localizeEditionsBatch(
        requests: List<EditionLocalizationRequest>,
        targetLanguage: String,
    ): Map<String, LocalizedEdition> = coroutineScope {
        val pref = searchSourceProvider()
        if (pref == BookSourcePreference.NONE || requests.isEmpty()) return@coroutineScope emptyMap()
        val targetLang = LanguageDetector.normalizeIsoLanguage(targetLanguage)
        if (targetLang.isEmpty()) return@coroutineScope emptyMap()

        val normalized = requests.map { it.copy(targetLanguage = targetLang) }
        val allowCovers = coverSourceProvider() != BookSourcePreference.NONE
        val order = orderedSources(pref)
        if (order.isEmpty()) return@coroutineScope emptyMap()

        val resolved = LinkedHashMap<String, LocalizedEdition>(normalized.size)

        // Stage 1: If Open Library is the primary (or keyless Google Books fell back to OL),
        // batch-resolve all workKeys in 1–2 Solr calls!
        val primary = order.first()
        val remainingSources = order.drop(1)

        if (primary === openLibrary) {
            val olHits = openLibrary.localizeEditionsBatch(normalized, targetLang)
            resolved.putAll(olHits)
        } else {
            val semaphore = Semaphore(4)
            val primaryHits = normalized.map { req ->
                async {
                    val hit = semaphore.withPermit { primary.localizeEdition(req) }
                    if (hit != null) req.requestKey() to hit else null
                }
            }.awaitAll().filterNotNull()
            for ((k, v) in primaryHits) resolved[k] = v
        }

        // Stage 2: Run fallback sources for misses AND cover-fill for verified coverless titles
        for (fallbackSource in remainingSources) {
            val misses = normalized.filter { it.requestKey() !in resolved }
            val coverless = if (allowCovers) {
                normalized.filter { req ->
                    val hit = resolved[req.requestKey()]
                    hit != null && hit.coverUrl.isBlank()
                }
            } else {
                emptyList()
            }
            if (misses.isEmpty() && coverless.isEmpty()) break

            if (fallbackSource === openLibrary) {
                if (misses.isNotEmpty()) {
                    val olMissHits = openLibrary.localizeEditionsBatch(misses, targetLang)
                    resolved.putAll(olMissHits)
                }
            } else {
                val semaphore = Semaphore(4)
                val coverFillTasks = coverless.map { req ->
                    val existing = resolved[req.requestKey()]!!
                    val hinted = req.copy(localizedTitleHint = existing.title)
                    async {
                        val hit = semaphore.withPermit { fallbackSource.localizeEdition(hinted) }
                        if (hit != null && hit.coverUrl.isNotBlank()) {
                            req.requestKey() to existing.copy(
                                coverUrl = hit.coverUrl,
                                sourceLabel = if (existing.sourceLabel.contains(hit.sourceLabel)) {
                                    existing.sourceLabel
                                } else {
                                    "${existing.sourceLabel} · ${hit.sourceLabel}"
                                },
                            )
                        } else {
                            null
                        }
                    }
                }
                val missTasks = misses.map { req ->
                    async {
                        val hit = semaphore.withPermit { fallbackSource.localizeEdition(req) }
                        if (hit != null) req.requestKey() to hit else null
                    }
                }
                for ((k, v) in (coverFillTasks + missTasks).awaitAll().filterNotNull()) {
                    resolved[k] = v
                }
            }
        }

        // If cover loading is disabled, strip any cover URLs returned by metadata lookups
        if (!allowCovers) {
            return@coroutineScope resolved.mapValues { (_, ed) -> ed.copy(coverUrl = "") }
        }
        resolved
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
