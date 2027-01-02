package it.rfmariano.stet.domain.discovery

import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.domain.text.LanguageDetector
import kotlin.math.abs

data class EditionLocalizationRequest(
    val title: String,
    val author: String,
    val workKey: String = "",
    val targetLanguage: String,
    val localizedTitleHint: String = "",
    val series: String = "",
    val expectedSeriesPosition: Double = 0.0,
    val sourceTags: List<String> = emptyList(),
) {
    fun requestKey(): String {
        val normWk = BookTextMatcher.normalizeWorkKey(workKey)
        if (normWk.isNotEmpty()) return normWk
        return "${BookTextMatcher.normalizeDistinctTitleKey(title)}|${BookTextMatcher.authorSurname(author)}"
    }
}

data class EditionCandidate(
    val title: String,
    val subtitle: String = "",
    val author: String = "",
    val isbn: String = "",
    val allIsbns: List<String> = emptyList(),
    val workKey: String = "",
    val coverUrl: String = "",
    val coverId: Int = 0,
    val language: String = "",
    val allLanguages: List<String> = emptyList(),
    val description: String = "",
    val sourceLabel: String = "",
    val hasWorkKeyAnchor: Boolean = false,
) {
    val fullTitle: String
        get() = if (subtitle.isBlank() || title.contains(subtitle, ignoreCase = true)) {
            title.trim()
        } else {
            "${title.trim()}: ${subtitle.trim()}"
        }
}

/**
 * 100% general, zero-hardcoding edition localization verifier & scorer shared by
 * OpenLibraryClient, AppleBooksClient, GoogleBooksClient, and PlayBooksPreviewResolver.
 *
 * Enforces:
 * 1. Work-identity anchor (exact workKey OR verified title/series-prefixed match; never author-only).
 * 2. Multilingual box-set / omnibus / study-guide / graphic-novel adaptation filtering.
 * 3. General multilingual installment / volume / split-edition matching.
 * 4. Umbrella-series subtitle guard for numbered series editions.
 * 5. Script, ISBN-group contradiction, metadata, and synopsis language verification.
 */
object EditionVerifier {

    private val SERIES_PREFIX_SPLIT_RE = Regex("""\s*(?::|—|–|\s-\s)\s*""")
    private val VOLUME_NUMBER_PREFIX_STRIP_RE = Regex(
        """(?i)\s*(?:\b(?:book|bk\.?|vol\.?|volume|part|pt\.?|libro|tomo|parte|tome|livre|band|teil|buch|livro)\s+(?:\d+|[ivx]+|[\p{L}]+)|#\s*\d+|(?<=\p{L})\s+\d+\.?)(?=\s*[:—–.\-]|$)""",
    )
    private val SPLIT_PART_NOISE_RE = Regex(
        """(?i)(?:\s+-\s+(?:II|III|IV|V|VI|VII|VIII|IX|X)\b|\b(?:parte|part|tome|teil)\s+(?:2|3|ii|iii|seconda|second|deuxi[eè]me|zweiter?)\b)""",
    )

    fun verify(
        request: EditionLocalizationRequest,
        candidate: EditionCandidate,
        requirePositiveLanguageEvidence: Boolean = false,
    ): Boolean {
        val targetLang = LanguageDetector.normalizeIsoLanguage(request.targetLanguage)
        if (targetLang.isEmpty()) return false

        val candFullTitle = candidate.fullTitle
        if (candFullTitle.isBlank()) return false

        // 1. Box-set / omnibus / study-guide & graphic-novel adaptation filters
        if (!BookTextMatcher.isSpamOrBoxSetTitle(request.title) &&
            BookTextMatcher.isSpamOrBoxSetTitle(candFullTitle)
        ) {
            return false
        }
        if (BookTextMatcher.isAdaptationMismatch(request.title, request.sourceTags, candFullTitle)) {
            return false
        }

        // 2. Script verification (prevents CJK/Hebrew/Cyrillic titles stamped as Latin target language)
        if (LanguageDetector.isLatinLanguage(targetLang) &&
            !LanguageDetector.isLatinScriptDominant(candidate.title)
        ) {
            return false
        }

        // 3. Author verification
        if (request.author.isNotBlank() && candidate.author.isNotBlank() &&
            !BookTextMatcher.isSameAuthor(request.author, candidate.author)
        ) {
            return false
        }

        // 4. ISBN-group contradiction guard (rejects Chinese/Polish/Turkish/Dutch ISBNs tagged as targetLang)
        val cleanIsbns = buildList {
            if (candidate.isbn.isNotBlank()) {
                val c = BookTextMatcher.cleanIsbn(candidate.isbn)
                if (c.isNotEmpty()) add(c)
            }
            for (raw in candidate.allIsbns) {
                val c = BookTextMatcher.cleanIsbn(raw)
                if (c.isNotEmpty() && c !in this) add(c)
            }
        }
        val detectedIsbnLangs = cleanIsbns.mapNotNull { isbn ->
            LanguageDetector.detectLanguageFromIsbnExtended(isbn).takeIf { it.isNotEmpty() }
        }
        if (detectedIsbnLangs.isNotEmpty() && targetLang !in detectedIsbnLangs) {
            return false
        }
        val isbnConfirmsTarget = targetLang in detectedIsbnLangs

        // 5. Explicit metadata & synopsis language verification
        val candLang = LanguageDetector.normalizeIsoLanguage(candidate.language)
        val candAllLangs = candidate.allLanguages
            .map { LanguageDetector.normalizeIsoLanguage(it) }
            .filter { it.isNotEmpty() }
        if (candAllLangs.isNotEmpty() && targetLang !in candAllLangs) {
            return false
        }
        if (candLang.isNotEmpty() && candLang != targetLang) {
            return false
        }

        val synopsisLang = LanguageDetector.detectLanguageFromSynopsis(candidate.description)
        if (synopsisLang.isNotEmpty() && synopsisLang != targetLang) {
            return false
        }

        val titleLang = LanguageDetector.detectLanguageFromText(candFullTitle)
        // Spain's ISBN-84 registration group covers both Castilian Spanish (es) and Catalan (ca),
        // and Open Library frequently mis-stamps Catalan editions as `spa` — always reject titles
        // with clear Catalan morphology/orthography when targeting Spanish.
        if (targetLang == "es" && titleLang == "ca") {
            return false
        }
        if (!candidate.hasWorkKeyAnchor &&
            candLang.isEmpty() &&
            synopsisLang.isEmpty() &&
            titleLang.isNotEmpty() &&
            titleLang != targetLang
        ) {
            return false
        }

        if (requirePositiveLanguageEvidence) {
            val hintConfirmed = request.localizedTitleHint.isNotBlank() &&
                matchesTitleOrSeriesPrefixed(
                    anchorTitle = request.localizedTitleHint,
                    candidateTitle = candFullTitle,
                    series = request.series,
                    expectedSeriesPosition = request.expectedSeriesPosition,
                ) &&
                (synopsisLang.isEmpty() || synopsisLang == targetLang) &&
                (titleLang.isEmpty() || titleLang == targetLang)
            val confirmed = synopsisLang == targetLang ||
                isbnConfirmsTarget ||
                (synopsisLang.isEmpty() && titleLang == targetLang) ||
                hintConfirmed
            if (!confirmed) return false
        }

        // 6. Installment / volume / split-edition guard (general across EN/IT/ES/FR/DE/PT)
        if (!matchesExpectedInstallment(request.title, request.expectedSeriesPosition, candFullTitle)) {
            return false
        }

        // 7. Work-identity anchor & umbrella-series subtitle guard
        val mustMatchTitle = !candidate.hasWorkKeyAnchor ||
            (targetLang == "en" && LanguageDetector.detectLanguageFromText(request.title) in setOf("", "en"))
        if (mustMatchTitle) {
            val anchor = request.localizedTitleHint.ifBlank { request.title }
            if (!matchesTitleOrSeriesPrefixed(
                    anchorTitle = anchor,
                    candidateTitle = candFullTitle,
                    series = request.series,
                    expectedSeriesPosition = request.expectedSeriesPosition,
                )
            ) {
                return false
            }
            if (!candidate.hasWorkKeyAnchor &&
                isUmbrellaSeriesSubtitleTrap(
                    anchorTitle = anchor,
                    candidateTitle = candFullTitle,
                    series = request.series,
                    expectedSeriesPosition = request.expectedSeriesPosition,
                )
            ) {
                return false
            }
        }

        return true
    }

    /**
     * Checks whether [candidateTitle] agrees with [expectedSeriesPosition] (or standalone status
     * when `expectedSeriesPosition <= 0.0`).
     */
    fun matchesExpectedInstallment(
        sourceTitle: String,
        expectedSeriesPosition: Double,
        candidateTitle: String,
    ): Boolean {
        val candNums = BookTextMatcher.extractInstallmentNumbers(candidateTitle)
        if (candNums.isEmpty()) return true

        // Multi-installment candidate (e.g. "Book 1, Book 2") is a bundled omnibus
        if (candNums.size > 1) return false

        val candNum = candNums.first()
        if (expectedSeriesPosition > 0.0) {
            return abs(candNum - expectedSeriesPosition) <= 0.5
        }

        // Standalone book: reject explicit volume >= 2 unless source title itself carries the same number
        val srcNums = BookTextMatcher.extractInstallmentNumbers(sourceTitle)
        if (srcNums.isEmpty()) {
            return candNum <= 1
        }
        return candNum in srcNums
    }

    /**
     * Matches [candidateTitle] against [anchorTitle] directly, with trailing volume/series qualifiers
     * normalized, or as a series-prefixed title (`"<Series> - <BookTitle>"`, `"<Series>: <BookTitle>"`).
     */
    fun matchesTitleOrSeriesPrefixed(
        anchorTitle: String,
        candidateTitle: String,
        series: String = "",
        expectedSeriesPosition: Double = 0.0,
    ): Boolean {
        if (anchorTitle.isBlank() || candidateTitle.isBlank()) return false

        val anchorKey = BookTextMatcher.normalizeTitleKey(anchorTitle)
        val candKey = BookTextMatcher.normalizeTitleKey(candidateTitle)
        if (anchorKey.isEmpty() || candKey.isEmpty()) return false

        // Direct work-title check (guards ordinals and conflicting subtitles)
        if (BookTextMatcher.isSameWorkTitle(anchorTitle, candidateTitle)) return true

        // Handle numbered volume title where publisher inserts volume number right after base title:
        // e.g. anchor "Il trono di spade" vs candidate "Il trono di spade 1. Il trono di spade, ..."
        val strippedCandBase = VOLUME_NUMBER_PREFIX_STRIP_RE.replace(candidateTitle, "").trim()
        if (strippedCandBase.isNotBlank() && strippedCandBase != candidateTitle) {
            val strippedKey = BookTextMatcher.normalizeTitleKey(strippedCandBase)
            if (strippedKey == anchorKey &&
                !BookTextMatcher.hasConflictingSubtitles(anchorTitle, strippedCandBase)
            ) {
                return true
            }
        }

        // Handle publisher series-prefixed titles like "Hunger Games - Ballata..." or "GrishaVerse - Sei di corvi"
        val segments = SERIES_PREFIX_SPLIT_RE.split(candidateTitle).map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.size >= 2) {
            val suffix = segments.drop(1).joinToString(": ")
            if (suffix.isNotEmpty() && BookTextMatcher.isSameWorkTitle(anchorTitle, suffix)) {
                return true
            }
            val lastSeg = segments.last()
            if (lastSeg != suffix && BookTextMatcher.isSameWorkTitle(anchorTitle, lastSeg)) {
                return true
            }
        }

        // Handle numbered series edition where candidate starts with anchorTitle + explicit matching volume #
        if (expectedSeriesPosition > 0.0) {
            val candNums = BookTextMatcher.extractInstallmentNumbers(candidateTitle)
            if (candNums.size == 1 && abs(candNums[0] - expectedSeriesPosition) <= 0.5) {
                val baseNoNum = candidateTitle.replace(Regex("""\b\d+\.?\b"""), " ").trim()
                if (BookTextMatcher.normalizeTitleKey(baseNoNum) == anchorKey) {
                    return true
                }
            }
        }

        // Reject if series name alone matched without matching the actual book title
        val seriesKey = BookTextMatcher.normalizeTitleKey(series)
        if (seriesKey.isNotEmpty() && candKey == seriesKey && anchorKey != seriesKey) {
            return false
        }
        return false
    }

    /**
     * Guards against umbrella-series subtitle traps on numbered series books:
     * When a localized anchor equals the umbrella series title (or has no subtitle) and a
     * non-workKey candidate adds a non-generic subtitle/suffix without carrying an explicit
     * matching installment number (e.g., "Il trono di spade: La danza dei draghi" for Book #1),
     * reject it rather than risk swapping in a different volume!
     */
    fun isUmbrellaSeriesSubtitleTrap(
        anchorTitle: String,
        candidateTitle: String,
        series: String,
        expectedSeriesPosition: Double,
    ): Boolean {
        if (expectedSeriesPosition <= 0.0) return false

        // If candidate carries an explicit matching installment number, it is NOT an ambiguous trap
        val candNums = BookTextMatcher.extractInstallmentNumbers(candidateTitle)
        if (candNums.size == 1 && abs(candNums[0] - expectedSeriesPosition) <= 0.5) {
            return false
        }

        // If candidate matched via series-prefix (suffix == anchorTitle), it is NOT a trap
        val segments = SERIES_PREFIX_SPLIT_RE.split(candidateTitle).map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.size >= 2) {
            val suffix = segments.drop(1).joinToString(": ")
            if (BookTextMatcher.isSameWorkTitle(anchorTitle, suffix) ||
                BookTextMatcher.isSameWorkTitle(anchorTitle, segments.last())
            ) {
                return false
            }
        }

        // Check if candidate appends a non-generic subtitle/dash-suffix absent from anchorTitle
        val anchorSub = BookTextMatcher.extractSubtitle(anchorTitle)
        val candSub = BookTextMatcher.extractSubtitle(candidateTitle)
        if (anchorSub.isEmpty() && candSub.isNotEmpty()) {
            return true
        }
        if (segments.size >= 2 && anchorSub.isEmpty()) {
            val extraSuffix = BookTextMatcher.normalizeSpaceLower(segments.drop(1).joinToString(" "))
            val anchorKey = BookTextMatcher.normalizeTitleKey(anchorTitle)
            val prefixKey = BookTextMatcher.normalizeTitleKey(segments.first())
            val seriesKey = BookTextMatcher.normalizeTitleKey(series)
            if (extraSuffix.length >= 4 &&
                (prefixKey == anchorKey || (seriesKey.isNotEmpty() && prefixKey == seriesKey))
            ) {
                return true
            }
        }
        return false
    }

    /**
     * Ranks already-verified candidates so the cleanest, monolingual, target-ISBN-confirmed,
     * cover-bearing complete edition wins.
     */
    fun scoreVerifiedCandidate(
        request: EditionLocalizationRequest,
        candidate: EditionCandidate,
    ): Int {
        val targetLang = LanguageDetector.normalizeIsoLanguage(request.targetLanguage)
        var score = 0

        val normLangs = candidate.allLanguages
            .map { LanguageDetector.normalizeIsoLanguage(it) }
            .filter { it.isNotEmpty() }
            .distinct()
        if (normLangs.size == 1 && normLangs[0] == targetLang) {
            score += 4
        } else if (normLangs.isEmpty() && LanguageDetector.normalizeIsoLanguage(candidate.language) == targetLang) {
            score += 2
        }

        val allIsbns = buildList {
            if (candidate.isbn.isNotBlank()) add(candidate.isbn)
            addAll(candidate.allIsbns)
        }
        if (allIsbns.any { LanguageDetector.detectLanguageFromIsbnExtended(it) == targetLang }) {
            score += 3
        }

        if (candidate.coverId > 0 || candidate.coverUrl.isNotBlank()) {
            score += 3
        }

        val title = candidate.title.trim()
        val letterCount = title.count { it.isLetter() }
        val upperCount = title.count { it.isUpperCase() }
        if (letterCount >= 6 && upperCount == letterCount) {
            score -= 2 // Penalize ALL CAPS bibliographic noise
        } else if (title.length in 2..90) {
            score += 1
        }

        if (SPLIT_PART_NOISE_RE.containsMatchIn(candidate.fullTitle)) {
            score -= 3
        }

        if (request.expectedSeriesPosition > 0.0) {
            val nums = BookTextMatcher.extractInstallmentNumbers(candidate.fullTitle)
            if (nums.size == 1 && abs(nums[0] - request.expectedSeriesPosition) <= 0.5) {
                score += 2
            }
            if (isBareSeriesTitle(candidate.fullTitle, request.series, request.expectedSeriesPosition)) {
                score -= 5 // Strongly prefer specific installment title over bare umbrella series name
            }
        }

        if (LanguageDetector.detectLanguageFromSynopsis(candidate.description) == targetLang) {
            score += 2
        }

        return score
    }

    /**
     * Returns true when a sequel (`expectedSeriesPosition >= 2.0`) edition carries ONLY the bare
     * umbrella series name without its distinguishing subtitle (e.g. OL edition titled only
     * `"Hunger games"` when its subtitle `"La ragazza di fuoco"` was omitted).
     */
    fun isBareSeriesTitle(
        candidateTitle: String,
        series: String,
        expectedSeriesPosition: Double,
    ): Boolean {
        if (expectedSeriesPosition < 2.0 || series.isBlank()) return false
        val candKey = BookTextMatcher.normalizeTitleKey(candidateTitle)
        val seriesKey = BookTextMatcher.normalizeTitleKey(series)
        if (candKey.isEmpty() || seriesKey.isEmpty()) return false
        val hasSubtitle = BookTextMatcher.extractSubtitle(candidateTitle).isNotEmpty()
        if (hasSubtitle) return false
        return candKey == seriesKey ||
            (seriesKey.length >= 6 && candKey.length >= 6 && seriesKey.startsWith(candKey))
    }

    /**
     * Cleans bibliographic MARC punctuation (`"Title :"`, `"Title;"`, `"Title."`) and bilingual
     * slash suffixes `"Localized Title / Original English Title"`.
     */
    fun cleanBilingualTitle(candidateTitle: String, sourceTitle: String): String {
        var cleaned = candidateTitle.trim()
        if (cleaned.contains(" / ")) {
            val parts = cleaned.split(" / ").map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size == 2) {
                cleaned = when {
                    BookTextMatcher.isSameWorkTitle(parts[1], sourceTitle) -> parts[0]
                    BookTextMatcher.isSameWorkTitle(parts[0], sourceTitle) -> parts[1]
                    else -> cleaned
                }
            }
        }
        cleaned = MARC_TRAILING_PUNCT_RE.replace(cleaned, "").trim()
        if (cleaned.endsWith(".") && !cleaned.endsWith("...") && cleaned.length >= 2) {
            cleaned = cleaned.dropLast(1).trimEnd()
        }
        return cleaned
    }

    private val MARC_TRAILING_PUNCT_RE = Regex("""\s*[:;/]+\s*$""")
}
