package it.rfmariano.stet.domain.discovery

import it.rfmariano.stet.data.source.BookDiscoverySource
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.domain.text.LanguageDetector
import it.rfmariano.stet.model.DiscoveryRecommendation
import it.rfmariano.stet.model.LocalizedEdition

/**
 * Batch-localizes Taste Graph / Open Library recommendations into the user's target reading
 * language (including `"en"` cover healing for blank or foreign-ISBN graph covers) while strictly
 * preventing foreign-language cover retention.
 */
object EditionLocalizer {

    private val OL_ISBN_COVER_RE = Regex("""/b/isbn/([0-9Xx]{10,13})(?:-[SML])?\.jpg""", RegexOption.IGNORE_CASE)

    fun extractIsbnFromCoverUrl(coverUrl: String): String {
        if (coverUrl.isBlank()) return ""
        val raw = OL_ISBN_COVER_RE.find(coverUrl)?.groupValues?.getOrNull(1) ?: return ""
        return BookTextMatcher.cleanIsbn(raw)
    }

    /**
     * Returns true when a cover URL (or its embedded/associated ISBN) is safe to display for
     * [targetLanguage] without showing a third-language edition jacket (e.g., Dutch/German/Turkish
     * covers on Italian/Spanish/English cards).
     */
    fun isSafeCoverForLanguage(
        coverUrl: String,
        isbn: String,
        targetLanguage: String,
        allowEnglishFallback: Boolean = true,
    ): Boolean {
        val target = LanguageDetector.normalizeIsoLanguage(targetLanguage).ifBlank { "en" }
        val urlIsbn = extractIsbnFromCoverUrl(coverUrl)
        val checkIsbn = urlIsbn.ifBlank { BookTextMatcher.cleanIsbn(isbn) }
        if (checkIsbn.isEmpty()) return true
        val isbnLang = LanguageDetector.detectLanguageFromIsbnExtended(checkIsbn)
        if (isbnLang.isEmpty()) return true
        if (isbnLang == target) return true
        if (allowEnglishFallback && isbnLang == "en") return true
        return false
    }

    fun isForeignCoverUrl(
        coverUrl: String,
        targetLanguage: String,
        allowEnglishFallback: Boolean = false,
    ): Boolean {
        if (coverUrl.isBlank()) return false
        val urlIsbn = extractIsbnFromCoverUrl(coverUrl)
        if (urlIsbn.isEmpty()) return false
        return !isSafeCoverForLanguage(
            coverUrl = coverUrl,
            isbn = urlIsbn,
            targetLanguage = targetLanguage,
            allowEnglishFallback = allowEnglishFallback,
        )
    }

    fun buildRequest(
        rec: DiscoveryRecommendation,
        targetLanguage: String,
        localizedTitleHint: String = "",
    ): EditionLocalizationRequest = EditionLocalizationRequest(
        title = rec.title,
        author = rec.author,
        workKey = rec.workKey,
        targetLanguage = targetLanguage,
        localizedTitleHint = localizedTitleHint,
        series = rec.series,
        expectedSeriesPosition = rec.seriesPosition,
        sourceTags = rec.tags,
    )

    /**
     * Applies a verified [LocalizedEdition] onto [rec], strictly refusing to retain a foreign or
     * non-target-language cover URL when the localized edition has no cover of its own.
     */
    fun applyLocalizedEdition(
        rec: DiscoveryRecommendation,
        edition: LocalizedEdition,
        targetLanguage: String,
    ): DiscoveryRecommendation {
        val target = LanguageDetector.normalizeIsoLanguage(targetLanguage).ifBlank { "en" }
        val resolvedLang = LanguageDetector.normalizeIsoLanguage(edition.language).ifBlank { target }

        // Foreign-cover drop: never retain an old foreign/English ISBN cover after localizing!
        val retainedOldCover = if (rec.coverUrl.isNotBlank() &&
            rec.language.equals(resolvedLang, ignoreCase = true) &&
            isSafeCoverForLanguage(
                coverUrl = rec.coverUrl,
                isbn = rec.isbn,
                targetLanguage = resolvedLang,
                allowEnglishFallback = (resolvedLang == "en"),
            )
        ) {
            rec.coverUrl
        } else {
            ""
        }

        val resolvedCover = edition.coverUrl.ifBlank { retainedOldCover }
        val mergedSourceLabel = when {
            edition.sourceLabel.isBlank() -> rec.sourceLabel
            rec.sourceLabel.contains(edition.sourceLabel, ignoreCase = true) -> rec.sourceLabel
            else -> "Taste Graph · ${edition.sourceLabel}"
        }

        return rec.copy(
            title = edition.title.ifBlank { rec.title },
            author = edition.author.ifBlank { rec.author },
            isbn = edition.isbn.ifBlank { rec.isbn },
            workKey = edition.workKey.ifBlank { rec.workKey },
            coverUrl = resolvedCover,
            language = resolvedLang,
            sourceLabel = mergedSourceLabel,
            isLiveSource = true,
        )
    }

    suspend fun localizeRecommendations(
        recommendations: List<DiscoveryRecommendation>,
        targetLanguage: String,
        source: BookDiscoverySource,
        maxToLocalize: Int = 10,
        includeEnglishCoverHealing: Boolean = false,
        titleHintsByWorkKey: Map<String, String> = emptyMap(),
        canonicalTitlesByWorkKey: Map<String, String> = emptyMap(),
    ): List<DiscoveryRecommendation> {
        val lang = LanguageDetector.normalizeIsoLanguage(targetLanguage)
        if (lang.isEmpty() || maxToLocalize <= 0 || recommendations.isEmpty()) return recommendations
        if (lang == "en" && !includeEnglishCoverHealing) return recommendations

        val candidateIndices = ArrayList<Int>(minOf(maxToLocalize, recommendations.size))
        val requests = ArrayList<EditionLocalizationRequest>(minOf(maxToLocalize, recommendations.size))

        for (i in recommendations.indices) {
            if (candidateIndices.size >= maxToLocalize) break
            val rec = recommendations[i]
            val alreadyTarget = rec.language.equals(lang, ignoreCase = true)
            val needsCoverHealing = rec.coverUrl.isBlank() ||
                isForeignCoverUrl(rec.coverUrl, lang, allowEnglishFallback = (lang == "en"))
            val eligibleSource = rec.sourceLabel.contains("Taste Graph", ignoreCase = true) ||
                rec.sourceLabel.contains("Open Library", ignoreCase = true)
            val shouldLocalize = if (lang == "en") {
                eligibleSource && needsCoverHealing
            } else {
                eligibleSource && (!alreadyTarget || !rec.isLiveSource || needsCoverHealing)
            }
            if (shouldLocalize) {
                candidateIndices.add(i)
                val normWk = BookTextMatcher.normalizeWorkKey(rec.workKey)
                val hint = titleHintsByWorkKey[normWk].orEmpty()
                val canonical = canonicalTitlesByWorkKey[normWk]?.takeIf { it.isNotBlank() } ?: rec.title
                val reqRec = if (canonical != rec.title) rec.copy(title = canonical) else rec
                requests.add(buildRequest(reqRec, lang, localizedTitleHint = hint))
            }
        }
        if (candidateIndices.isEmpty()) return recommendations

        val batchMap = source.localizeEditionsBatch(requests, lang)
        if (batchMap.isEmpty()) return recommendations

        val localizedByIndex = HashMap<Int, DiscoveryRecommendation>(batchMap.size * 2)
        for (k in candidateIndices.indices) {
            val idx = candidateIndices[k]
            val req = requests[k]
            val edition = batchMap[req.requestKey()] ?: continue
            localizedByIndex[idx] = applyLocalizedEdition(recommendations[idx], edition, lang)
        }
        if (localizedByIndex.isEmpty()) return recommendations

        return recommendations.mapIndexed { idx, rec -> localizedByIndex[idx] ?: rec }
    }
}
