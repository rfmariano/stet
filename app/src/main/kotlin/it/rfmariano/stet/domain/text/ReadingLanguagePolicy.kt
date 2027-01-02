package it.rfmariano.stet.domain.text

import it.rfmariano.stet.model.Book

data class ResolvedLanguagePolicy(
    val uiLanguage: String,
    val editionTargetLanguage: String,
    val preferredLanguages: List<String>,
    val libraryProfile: LanguageProfile,
)

/**
 * Pure-JVM policy reconciling explicit app UI language, device system locale, and the user's
 * library reading language across EN/IT/ES/FR/DE/PT and bilingual shelves.
 *
 * Shared by DiscoverViewModel, DiscoveryEngine, ReadingPlan, and PlayBooksPreviewResolver.
 */
object ReadingLanguagePolicy {

    private val SUPPORTED_UI_LANGUAGES = setOf("en", "it", "es")

    fun resolve(
        books: List<Book>,
        explicitAppLanguage: String?,
        systemLocaleLanguage: String?,
    ): ResolvedLanguagePolicy {
        val normExplicit = LanguageDetector.normalizeIsoLanguage(explicitAppLanguage)
        val normSystem = LanguageDetector.normalizeIsoLanguage(systemLocaleLanguage).ifBlank { "en" }
        val uiLanguage = normExplicit.ifBlank { normSystem }.ifBlank { "en" }

        val libraryProfile = LanguageDetector.inferUserProfile(books, fallbackLocale = uiLanguage)
        val dominant = libraryProfile.primaryLanguage
        val dominantShare = libraryProfile.languageShares[dominant] ?: 0.0
        val systemShare = libraryProfile.languageShares[normSystem] ?: 0.0

        val editionTargetLanguage = if (normExplicit.isNotEmpty()) {
            // Preserve non-UI-offered dominant reading languages (e.g., FR/DE/PT shelf using EN UI)
            if (libraryProfile.knownCount >= 3 &&
                dominantShare >= 0.60 &&
                dominant !in SUPPORTED_UI_LANGUAGES
            ) {
                dominant
            } else {
                normExplicit
            }
        } else {
            // App language is SYSTEM default
            if (libraryProfile.knownCount >= 3 && dominantShare >= 0.50) {
                // Balanced bilingual shelf respects the system locale when well-represented
                if (dominantShare < 0.65 && systemShare >= 0.25) {
                    normSystem
                } else {
                    dominant
                }
            } else {
                // Cold-start or < 3 known-language books -> follow system locale, not hardcoded "en"
                normSystem
            }
        }

        val preferred = LinkedHashSet<String>()
        preferred.add(editionTargetLanguage)
        for (lang in libraryProfile.preferredLanguages) {
            if (lang.isNotEmpty()) preferred.add(lang)
        }

        return ResolvedLanguagePolicy(
            uiLanguage = uiLanguage,
            editionTargetLanguage = editionTargetLanguage,
            preferredLanguages = preferred.toList(),
            libraryProfile = libraryProfile,
        )
    }
}
