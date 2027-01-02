package it.rfmariano.stet.data.source

import it.rfmariano.stet.domain.discovery.EditionCandidate
import it.rfmariano.stet.domain.discovery.EditionLocalizationRequest
import it.rfmariano.stet.domain.discovery.EditionVerifier
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.domain.text.LanguageDetector
import it.rfmariano.stet.model.BookSearchResult
import it.rfmariano.stet.model.LocalizedEdition
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonObject

/**
 * Open Library client built on the shared cached [HttpJsonClient].
 *
 * Implements two-stage batch localization:
 * - Stage 1: Batched Solr query (up to 15 works per HTTP request) requesting nested `editions.*`
 *   filtered by `&lang=<iso2>` and verified through [EditionVerifier].
 * - Stage 2: Targeted `/works/{wk}/editions.json?limit=200` scoring for Stage-1 suspects,
 *   coverless hits, dirty records, and single-item lookups (explicitly ignoring `-1` cover sentinels).
 */
class OpenLibraryClient(
    private val http: HttpJsonClient,
) : BookDiscoverySource {

    override suspend fun searchBooksWithStatus(query: String, limit: Int, language: String): BookSearchOutcome {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return BookSearchOutcome.Success(emptyList())
        val normLang = LanguageDetector.normalizeIsoLanguage(language)
        val olLang = toOlLanguageCode(normLang)
        val langClause = if (olLang.isNotEmpty()) "&language=$olLang&lang=$normLang" else ""
        val fields = if (olLang.isNotEmpty()) SUBJECT_EDITION_FIELDS else SEARCH_FIELDS
        val url = "$BASE_URL/search.json?q=${HttpJsonClient.encodeQuery(trimmed)}" +
            "&fields=$fields&limit=${limit.coerceIn(1, 25)}$langClause"
        val root = http.getJsonObject(url) ?: return BookSearchOutcome.Failed
        return BookSearchOutcome.Success(parseSearchDocs(root, requestedLanguage = normLang))
    }

    override suspend fun searchBySubject(subject: String, limit: Int, language: String): List<BookSearchResult> {
        val clean = subject.trim().lowercase().replace(' ', '_')
        if (clean.isEmpty()) return emptyList()
        val normLang = LanguageDetector.normalizeIsoLanguage(language)
        val olLang = toOlLanguageCode(normLang)
        val langClause = if (olLang.isNotEmpty()) "+language:$olLang" else ""
        val langParam = if (normLang.isNotEmpty()) "&lang=$normLang" else ""
        val fields = if (olLang.isNotEmpty()) SUBJECT_EDITION_FIELDS else SEARCH_FIELDS
        val url = "$BASE_URL/search.json?q=subject:${HttpJsonClient.encodeQuery(clean)}$langClause" +
            "$langParam&sort=rating&fields=$fields&limit=${limit.coerceIn(1, 20)}"
        val root = http.getJsonObject(url) ?: return emptyList()
        return parseSearchDocs(root, requestedLanguage = normLang)
    }

    override suspend fun findCoverUrl(title: String, author: String, isbn: String): String? {
        val cleanIsbn = BookTextMatcher.cleanIsbn(isbn)
        if (cleanIsbn.isNotEmpty()) {
            val isbnCover = isbnCoverUrl(cleanIsbn)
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
            if (coverId > 0 &&
                !BookTextMatcher.isSpamOrBoxSetTitle(docTitle) &&
                BookTextMatcher.isSameWorkTitle(title, docTitle) &&
                (author.isBlank() || BookTextMatcher.isSameAuthor(author, docAuthor))
            ) {
                val candidate = idCoverUrl(coverId)
                if (http.headReturnsOk(candidate)) return candidate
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
        val targetLang = LanguageDetector.normalizeIsoLanguage(request.targetLanguage)
        val olLang = toOlLanguageCode(targetLang)
        if (olLang.isEmpty()) return null
        val normalizedReq = request.copy(targetLanguage = targetLang)

        val normWorkKey = BookTextMatcher.normalizeWorkKey(normalizedReq.workKey)
        if (normWorkKey.isNotEmpty()) {
            val fromEditions = fetchBestEditionFromWork(normalizedReq, normWorkKey, targetLang)
            if (fromEditions != null) return fromEditions
        }

        // Strict verified fallback when no workKey is present (or workKey editions had no match)
        return searchFallbackVerified(normalizedReq, normWorkKey, targetLang, olLang)
    }

    override suspend fun localizeEditionsBatch(
        requests: List<EditionLocalizationRequest>,
        targetLanguage: String,
    ): Map<String, LocalizedEdition> = coroutineScope {
        val targetLang = LanguageDetector.normalizeIsoLanguage(targetLanguage)
        val olLang = toOlLanguageCode(targetLang)
        if (requests.isEmpty() || olLang.isEmpty()) return@coroutineScope emptyMap()

        val normalized = requests.map { it.copy(targetLanguage = targetLang) }
        val withWorkKey = normalized.filter { BookTextMatcher.normalizeWorkKey(it.workKey).isNotEmpty() }
        val withoutWorkKey = normalized.filter { BookTextMatcher.normalizeWorkKey(it.workKey).isEmpty() }

        val resolved = LinkedHashMap<String, LocalizedEdition>(normalized.size)
        val stage2Queue = ArrayList<EditionLocalizationRequest>()

        if (withWorkKey.size == 1) {
            stage2Queue.add(withWorkKey[0])
        } else if (withWorkKey.size > 1) {
            val byWorkKey = withWorkKey.associateBy { BookTextMatcher.normalizeWorkKey(it.workKey) }
            for (chunk in withWorkKey.chunked(SOLR_BATCH_SIZE)) {
                val queryParts = chunk.joinToString(" OR ") {
                    "/works/${BookTextMatcher.normalizeWorkKey(it.workKey)}"
                }
                val q = "key:($queryParts) language:$olLang"
                val url = "$BASE_URL/search.json?q=${HttpJsonClient.encodeQuery(q)}" +
                    "&lang=$targetLang&fields=$BATCH_EDITION_FIELDS&limit=${chunk.size}"
                val root = http.getJsonObject(url)
                if (root == null) {
                    // Solr endpoint failed: fall back to Stage 2 for this chunk
                    stage2Queue.addAll(chunk)
                    continue
                }
                val docs = root.arr("docs") ?: continue
                for (el in docs) {
                    val doc = el as? JsonObject ?: continue
                    val wk = BookTextMatcher.normalizeWorkKey(doc.str("key"))
                    val req = byWorkKey[wk] ?: continue
                    val editionsObj = doc.obj("editions") ?: continue
                    val numFound = editionsObj.intVal("numFound")
                    val edDocs = editionsObj.arr("docs")

                    val eval = evaluateSolrEditions(req, wk, targetLang, edDocs, numFound)
                    if (eval.best != null) {
                        resolved[req.requestKey()] = eval.best
                    }
                    if (eval.needsStage2) {
                        stage2Queue.add(req)
                    }
                }
            }
        }

        // Stage 2: targeted /works/{wk}/editions.json?limit=200 for suspects, coverless hits, & single items
        if (stage2Queue.isNotEmpty()) {
            val semaphore = Semaphore(4)
            val stage2Results = stage2Queue.distinctBy { it.requestKey() }.map { req ->
                async {
                    val wk = BookTextMatcher.normalizeWorkKey(req.workKey)
                    val ed = semaphore.withPermit {
                        fetchBestEditionFromWork(req, wk, targetLang)
                    }
                    req.requestKey() to ed
                }
            }.awaitAll()

            for ((key, ed) in stage2Results) {
                if (ed != null) {
                    val existing = resolved[key]
                    if (existing == null || ed.coverUrl.isNotBlank() || existing.coverUrl.isBlank()) {
                        resolved[key] = ed
                    }
                }
            }
        }

        // Verified fallback for requests lacking a workKey
        if (withoutWorkKey.isNotEmpty()) {
            val semaphore = Semaphore(3)
            val fallbackResults = withoutWorkKey.map { req ->
                async {
                    val ed = semaphore.withPermit {
                        searchFallbackVerified(req, "", targetLang, olLang)
                    }
                    req.requestKey() to ed
                }
            }.awaitAll()
            for ((key, ed) in fallbackResults) {
                if (ed != null) resolved[key] = ed
            }
        }

        resolved
    }

    private data class SolrEvalResult(
        val best: LocalizedEdition?,
        val needsStage2: Boolean,
    )

    private fun evaluateSolrEditions(
        req: EditionLocalizationRequest,
        workKey: String,
        targetLang: String,
        edDocs: kotlinx.serialization.json.JsonArray?,
        numFound: Int,
    ): SolrEvalResult {
        if (edDocs == null || edDocs.isEmpty()) {
            return SolrEvalResult(best = null, needsStage2 = numFound > 0)
        }
        var bestEdition: LocalizedEdition? = null
        var bestScore = Int.MIN_VALUE
        var bestSuspect = false

        for (el in edDocs) {
            val ed = el as? JsonObject ?: continue
            val rawTitle = ed.str("title")
            if (rawTitle.isBlank()) continue
            val rawSubtitle = ed.str("subtitle")
            val cleanBaseTitle = EditionVerifier.cleanBilingualTitle(rawTitle, req.title)
            val displayTitle = formatDisplayTitle(cleanBaseTitle, rawSubtitle, req, targetLang)
            val edLangs = ed.arr("language")
                ?.mapNotNull { LanguageDetector.normalizeIsoLanguage(it.asStr()).takeIf { l -> l.isNotEmpty() } }
                ?.distinct()
                .orEmpty()
            val edIsbns = ed.arr("isbn")
                ?.mapNotNull { BookTextMatcher.cleanIsbn(it.asStr()).takeIf { s -> s.isNotEmpty() } }
                .orEmpty()
            val targetIsbn = selectTargetIsbn(edIsbns, targetLang)
            val coverId = ed.intVal("cover_i").takeIf { it > 0 } ?: 0
            val coverUrl = if (coverId > 0) idCoverUrl(coverId) else ""

            val candidate = EditionCandidate(
                title = cleanBaseTitle,
                subtitle = rawSubtitle,
                author = req.author,
                isbn = targetIsbn,
                allIsbns = edIsbns,
                workKey = workKey,
                coverUrl = coverUrl,
                coverId = coverId,
                language = if (targetLang in edLangs) targetLang else edLangs.firstOrNull().orEmpty(),
                allLanguages = edLangs,
                sourceLabel = SOURCE_LABEL,
                hasWorkKeyAnchor = true,
            )
            if (!EditionVerifier.verify(req, candidate)) continue

            val score = EditionVerifier.scoreVerifiedCandidate(req, candidate)
            if (score > bestScore) {
                bestScore = score
                bestEdition = LocalizedEdition(
                    title = displayTitle,
                    author = req.author,
                    isbn = targetIsbn,
                    workKey = workKey,
                    coverUrl = coverUrl,
                    language = targetLang,
                    sourceLabel = SOURCE_LABEL,
                )
                val isbnConfirms = edIsbns.any { LanguageDetector.detectLanguageFromIsbnExtended(it) == targetLang }
                val bareSeries = EditionVerifier.isBareSeriesTitle(displayTitle, req.series, req.expectedSeriesPosition)
                bestSuspect = (edLangs.size > 1 && !isbnConfirms) ||
                    (coverId <= 0 && numFound > 1) ||
                    (bareSeries && numFound > 1)
            }
        }

        val needsStage2 = when {
            bestEdition == null -> numFound > 0
            bestSuspect -> true
            else -> false
        }
        return SolrEvalResult(best = bestEdition, needsStage2 = needsStage2)
    }

    private suspend fun fetchBestEditionFromWork(
        request: EditionLocalizationRequest,
        normWorkKey: String,
        targetLang: String,
    ): LocalizedEdition? {
        val edUrl = "$BASE_URL/works/$normWorkKey/editions.json?limit=$EDITIONS_LIMIT"
        val edObj = http.getJsonObject(edUrl) ?: return null
        val entries = edObj.arr("entries") ?: return null

        var bestCandidate: EditionCandidate? = null
        var bestScore = Int.MIN_VALUE

        for (el in entries) {
            val entry = el as? JsonObject ?: continue
            val langs = entry.arr("languages")
                ?.mapNotNull { l ->
                    val rawKey = (l as? JsonObject)?.str("key").orEmpty().substringAfterLast('/')
                    LanguageDetector.normalizeIsoLanguage(rawKey).takeIf { it.isNotEmpty() }
                }
                ?.distinct()
                .orEmpty()
            if (targetLang !in langs) continue

            val rawTitle = entry.str("title")
            if (rawTitle.isBlank()) continue
            val cleanTitle = EditionVerifier.cleanBilingualTitle(rawTitle, request.title)
            val subtitle = entry.str("subtitle")

            val allIsbns = buildList {
                entry.arr("isbn_13")?.forEach { v ->
                    val c = BookTextMatcher.cleanIsbn(v.asStr())
                    if (c.isNotEmpty()) add(c)
                }
                entry.arr("isbn_10")?.forEach { v ->
                    val c = BookTextMatcher.cleanIsbn(v.asStr())
                    if (c.isNotEmpty() && c !in this) add(c)
                }
            }
            val targetIsbn = selectTargetIsbn(allIsbns, targetLang)

            // Skip OL deleted-cover sentinels (e.g. -1)
            val coverId = entry.arr("covers")
                ?.mapNotNull { it.asStr().toIntOrNull() }
                ?.firstOrNull { it > 0 }
                ?: 0
            val coverUrl = if (coverId > 0) idCoverUrl(coverId) else ""

            val candidate = EditionCandidate(
                title = cleanTitle,
                subtitle = subtitle,
                author = request.author,
                isbn = targetIsbn,
                allIsbns = allIsbns,
                workKey = normWorkKey,
                coverUrl = coverUrl,
                coverId = coverId,
                language = targetLang,
                allLanguages = langs,
                sourceLabel = SOURCE_LABEL,
                hasWorkKeyAnchor = true,
            )
            if (!EditionVerifier.verify(request, candidate)) continue

            val score = EditionVerifier.scoreVerifiedCandidate(request, candidate)
            if (score > bestScore) {
                bestScore = score
                bestCandidate = candidate
            }
        }

        val chosen = bestCandidate ?: return null
        val finalCoverUrl = when {
            chosen.coverUrl.isNotBlank() -> chosen.coverUrl
            chosen.isbn.isNotBlank() &&
                LanguageDetector.detectLanguageFromIsbnExtended(chosen.isbn) == targetLang -> {
                val isbnUrl = isbnCoverUrl(chosen.isbn)
                if (http.headReturnsOk(isbnUrl)) isbnUrl else ""
            }
            else -> ""
        }
        val finalDisplayTitle = formatDisplayTitle(chosen.title, chosen.subtitle, request, targetLang)
        return LocalizedEdition(
            title = finalDisplayTitle,
            author = request.author,
            isbn = chosen.isbn,
            workKey = normWorkKey,
            coverUrl = finalCoverUrl,
            language = targetLang,
            sourceLabel = SOURCE_LABEL,
        )
    }

    private fun formatDisplayTitle(
        cleanBaseTitle: String,
        rawSubtitle: String,
        req: EditionLocalizationRequest,
        targetLang: String,
    ): String {
        // When healing English covers, keep the clean canonical English title rather than raw MARC variants
        if (targetLang == "en" && req.title.isNotBlank()) {
            return req.title
        }
        val cleanSub = EditionVerifier.cleanBilingualTitle(rawSubtitle, req.title)
        if (cleanSub.isNotBlank() &&
            EditionVerifier.isBareSeriesTitle(cleanBaseTitle, req.series, req.expectedSeriesPosition)
        ) {
            return "$cleanBaseTitle: $cleanSub"
        }
        return cleanBaseTitle
    }

    private suspend fun searchFallbackVerified(
        request: EditionLocalizationRequest,
        normWorkKey: String,
        targetLang: String,
        olLang: String,
    ): LocalizedEdition? {
        val searchTitle = request.localizedTitleHint.ifBlank { request.title }
        if (searchTitle.isBlank()) return null
        val searchUrl = "$BASE_URL/search.json?title=${HttpJsonClient.encodeQuery(searchTitle)}" +
            "&author=${HttpJsonClient.encodeQuery(request.author)}&language=$olLang&lang=$targetLang" +
            "&fields=$BATCH_EDITION_FIELDS&limit=5"
        val root = http.getJsonObject(searchUrl) ?: return null
        val docs = root.arr("docs") ?: return null

        var bestEdition: LocalizedEdition? = null
        var bestScore = Int.MIN_VALUE

        for (el in docs) {
            val doc = el as? JsonObject ?: continue
            val docTitle = doc.str("title")
            val docAuthor = doc.arr("author_name")?.firstOrNull()?.asStr().orEmpty()
            val wk = BookTextMatcher.normalizeWorkKey(doc.str("key"))
            if (docTitle.isBlank()) continue
            if (request.author.isNotBlank() && !BookTextMatcher.isSameAuthor(request.author, docAuthor)) continue

            // First try nested localized edition docs when work title matches request
            val edDocs = doc.obj("editions")?.arr("docs")
            val workTitleMatches = EditionVerifier.matchesTitleOrSeriesPrefixed(
                anchorTitle = searchTitle,
                candidateTitle = docTitle,
                series = request.series,
                expectedSeriesPosition = request.expectedSeriesPosition,
            ) && !EditionVerifier.isUmbrellaSeriesSubtitleTrap(
                anchorTitle = searchTitle,
                candidateTitle = docTitle,
                series = request.series,
                expectedSeriesPosition = request.expectedSeriesPosition,
            )

            if (workTitleMatches && edDocs != null && edDocs.isNotEmpty()) {
                val eval = evaluateSolrEditions(request, wk.ifBlank { normWorkKey }, targetLang, edDocs, edDocs.size)
                if (eval.best != null) return eval.best
            }

            // Otherwise verify the doc itself strictly (never author-only!)
            val docIsbns = doc.arr("isbn")
                ?.mapNotNull { BookTextMatcher.cleanIsbn(it.asStr()).takeIf { s -> s.isNotEmpty() } }
                .orEmpty()
            val docLangs = doc.arr("language")
                ?.mapNotNull { LanguageDetector.normalizeIsoLanguage(it.asStr()).takeIf { l -> l.isNotEmpty() } }
                ?.distinct()
                .orEmpty()
            val coverId = doc.intVal("cover_i").takeIf { it > 0 } ?: 0
            val targetIsbn = selectTargetIsbn(docIsbns, targetLang)
            val cand = EditionCandidate(
                title = EditionVerifier.cleanBilingualTitle(docTitle, request.title),
                author = docAuthor.ifBlank { request.author },
                isbn = targetIsbn,
                allIsbns = docIsbns,
                workKey = wk.ifBlank { normWorkKey },
                coverUrl = if (coverId > 0) idCoverUrl(coverId) else "",
                coverId = coverId,
                language = if (targetLang in docLangs) targetLang else docLangs.firstOrNull().orEmpty(),
                allLanguages = docLangs,
                sourceLabel = SOURCE_LABEL,
                hasWorkKeyAnchor = false,
            )
            if (!EditionVerifier.verify(request, cand, requirePositiveLanguageEvidence = (targetLang != "en"))) {
                continue
            }
            val score = EditionVerifier.scoreVerifiedCandidate(request, cand)
            if (score > bestScore) {
                bestScore = score
                bestEdition = LocalizedEdition(
                    title = cand.title,
                    author = cand.author,
                    isbn = cand.isbn,
                    workKey = cand.workKey,
                    coverUrl = cand.coverUrl,
                    language = targetLang,
                    sourceLabel = SOURCE_LABEL,
                )
            }
        }
        return bestEdition
    }

    internal fun parseSearchDocs(
        root: JsonObject,
        requestedLanguage: String = "",
    ): List<BookSearchResult> {
        val docs = root.arr("docs") ?: return emptyList()
        val reqLang = LanguageDetector.normalizeIsoLanguage(requestedLanguage)
        val results = ArrayList<BookSearchResult>(docs.size)

        for (el in docs) {
            val doc = el as? JsonObject ?: continue
            val workTitle = doc.str("title")
            val author = doc.arr("author_name")?.firstOrNull()?.asStr().orEmpty()
            if (workTitle.isBlank() || author.isBlank()) continue
            if (BookTextMatcher.isSpamOrBoxSetTitle(workTitle)) continue

            val workKey = BookTextMatcher.normalizeWorkKey(doc.str("key"))
            val year = doc.intVal("first_publish_year")
            val docLangs = doc.arr("language")
                ?.mapNotNull { LanguageDetector.normalizeIsoLanguage(it.asStr()).takeIf { l -> l.isNotEmpty() } }
                ?.distinct()
                .orEmpty()

            // When a specific language was requested, prefer verified nested edition title & cover
            var title = workTitle
            var coverId = doc.intVal("cover_i").takeIf { it > 0 } ?: 0
            var isbn = ""
            var resolvedLang = ""

            if (reqLang.isNotEmpty()) {
                val edDocs = doc.obj("editions")?.arr("docs")
                if (edDocs != null && edDocs.isNotEmpty()) {
                    val req = EditionLocalizationRequest(
                        title = workTitle,
                        author = author,
                        workKey = workKey,
                        targetLanguage = reqLang,
                    )
                    val eval = evaluateSolrEditions(req, workKey, reqLang, edDocs, edDocs.size)
                    if (eval.best != null) {
                        title = eval.best.title
                        isbn = eval.best.isbn
                        resolvedLang = reqLang
                        if (eval.best.coverUrl.isNotBlank()) {
                            coverId = -1 // Signal to use eval.best.coverUrl directly
                        }
                        val coverUrl = eval.best.coverUrl.ifBlank {
                            if (coverId > 0) idCoverUrl(coverId) else ""
                        }
                        val tags = parseSubjectTags(doc)
                        results.add(
                            BookSearchResult(
                                title = title,
                                author = author,
                                isbn = isbn,
                                workKey = workKey,
                                coverUrl = coverUrl,
                                firstPublishYear = year,
                                tags = tags,
                                language = resolvedLang,
                                sourceLabel = SOURCE_LABEL,
                            ),
                        )
                        continue
                    }
                }
            }

            // Never blindly take doc.language[0] (fixes lang="ch" from ['chi','fre','por','pol']!).
            resolvedLang = inferWorkDocLanguage(title, docLangs, reqLang)
            if (reqLang.isNotEmpty() && LanguageDetector.isLatinLanguage(reqLang) && !LanguageDetector.isLatinScriptDominant(title)) {
                continue
            }

            val coverUrl = if (coverId > 0) idCoverUrl(coverId) else ""
            val tags = parseSubjectTags(doc)

            results.add(
                BookSearchResult(
                    title = title,
                    author = author,
                    isbn = isbn,
                    workKey = workKey,
                    coverUrl = coverUrl,
                    firstPublishYear = year,
                    tags = tags,
                    language = resolvedLang,
                    sourceLabel = SOURCE_LABEL,
                ),
            )
        }
        return results
    }

    private fun inferWorkDocLanguage(
        title: String,
        docLangs: List<String>,
        requestedLang: String,
    ): String {
        val detectedTitleLang = LanguageDetector.detectLanguageFromText(title)
        if (docLangs.size == 1) {
            val sole = docLangs[0]
            if (detectedTitleLang.isEmpty() || detectedTitleLang == sole) return sole
            return detectedTitleLang
        }
        if (detectedTitleLang.isNotEmpty() && (docLangs.isEmpty() || detectedTitleLang in docLangs)) {
            return detectedTitleLang
        }
        if (requestedLang.isNotEmpty() && requestedLang in docLangs && detectedTitleLang == requestedLang) {
            return requestedLang
        }
        if ("en" in docLangs && (detectedTitleLang.isEmpty() || detectedTitleLang == "en")) {
            return "en"
        }
        return detectedTitleLang
    }

    private fun parseSubjectTags(doc: JsonObject): List<String> =
        doc.arr("subject")?.mapNotNull { s ->
            val text = s.asStr()
            if (text.length in 3..32) text.lowercase() else null
        }?.distinct()?.take(6).orEmpty()

    private fun selectTargetIsbn(isbns: List<String>, targetLang: String): String {
        if (isbns.isEmpty()) return ""
        val matching = isbns.filter { LanguageDetector.detectLanguageFromIsbnExtended(it) == targetLang }
        matching.firstOrNull { it.length == 13 }?.let { return it }
        matching.firstOrNull()?.let { return it }
        // Only fall back to neutral/unknown ISBNs (never return a contradicting foreign ISBN)
        val neutral = isbns.filter { LanguageDetector.detectLanguageFromIsbnExtended(it).isEmpty() }
        return neutral.firstOrNull { it.length == 13 } ?: neutral.firstOrNull().orEmpty()
    }

    companion object {
        const val SOURCE_LABEL = "Open Library"
        private const val BASE_URL = "https://openlibrary.org"
        private const val SOLR_BATCH_SIZE = 15
        private const val EDITIONS_LIMIT = 200
        private const val SEARCH_FIELDS = "key,title,author_name,first_publish_year,cover_i,subject,language"
        private const val SUBJECT_EDITION_FIELDS =
            "key,title,author_name,first_publish_year,cover_i,subject,language," +
                "editions,editions.key,editions.title,editions.subtitle,editions.language,editions.cover_i,editions.isbn"
        private const val BATCH_EDITION_FIELDS =
            "key,title,author_name," +
                "editions,editions.key,editions.title,editions.subtitle,editions.language,editions.cover_i,editions.isbn"

        fun isbnCoverUrl(cleanIsbn: String): String =
            "https://covers.openlibrary.org/b/isbn/$cleanIsbn-L.jpg?default=false"

        fun idCoverUrl(coverId: Int): String =
            "https://covers.openlibrary.org/b/id/$coverId-L.jpg?default=false"

        internal fun toOlLanguageCode(iso2: String): String = when (LanguageDetector.normalizeIsoLanguage(iso2)) {
            "en" -> "eng"
            "it" -> "ita"
            "es" -> "spa"
            "fr" -> "fre"
            "de" -> "ger"
            "pt" -> "por"
            "nl" -> "dut"
            "pl" -> "pol"
            "ru" -> "rus"
            "sv" -> "swe"
            "ja" -> "jpn"
            "zh" -> "chi"
            else -> ""
        }
    }
}
