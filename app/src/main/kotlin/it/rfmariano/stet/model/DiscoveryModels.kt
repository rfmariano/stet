package it.rfmariano.stet.model

import kotlinx.serialization.Serializable

/**
 * Flat, R8-safe structured recommendation reason persisted inside [DiscoveryRecommendation].
 * Uses primitive fields rather than polymorphic sealed serialization so R8 minification or
 * future schema evolution can never break deserialization of existing local libraries.
 */
@Serializable
data class RecommendationReasonSpec(
    val kind: String = "",
    val arg: String = "",
    val position: Double = 0.0,
) {
    companion object {
        const val KIND_NEXT_IN_SERIES = "next_in_series"
        const val KIND_BECAUSE_YOU_LIKED = "because_you_liked"
        const val KIND_AWARD_WINNING_THEME = "award_winning_theme"
        const val KIND_FITS_THEME = "fits_theme"
        const val KIND_MATCHES_THEME = "matches_theme"
        const val KIND_FRESH_FROM_SOURCE = "fresh_from_source"
        const val KIND_TASTE_GRAPH_PICK = "taste_graph_pick"
        const val KIND_SIMILAR_TO_SEED = "similar_to_seed"
        const val KIND_FROM_TBR = "from_tbr"
    }
}

enum class EraBucket(val key: String) {
    PRE_1900("Pre-1900"),
    ERA_1900_1949("1900–1949"),
    ERA_1950_1979("1950–1979"),
    ERA_1980_1999("1980–1999"),
    ERA_2000_2014("2000–2014"),
    ERA_2015_PLUS("2015+"),
}

sealed interface TasteSummary {
    data object Empty : TasteSummary
    data class ThemesAndEra(
        val topThemeTags: List<String>,
        val dominantEra: EraBucket? = null,
    ) : TasteSummary
    data class RankedShelfCount(val readCount: Int) : TasteSummary
}

sealed interface DislikedSignalKind {
    data class Theme(
        val tag: String,
        val exampleBookTitle: String = "",
    ) : DislikedSignalKind

    data class Author(
        val authorName: String,
        val dnfBookTitle: String = "",
    ) : DislikedSignalKind
}

sealed interface TbrNegativeReason {
    data class LowerMatchForTheme(val tag: String) : TbrNegativeReason
    data object LowerMatchRecentTaste : TbrNegativeReason
}

@Serializable
data class DiscoveryRecommendation(
    val id: String,
    val title: String,
    val author: String,
    val isbn: String = "",
    val workKey: String = "",
    val coverUrl: String = "",
    val playBooksPreviewUrl: String = "",
    val firstPublishYear: Int = 0,
    val tags: List<String> = emptyList(),
    val reason: String = "",
    val reasonSpec: RecommendationReasonSpec? = null,
    val matchScore: Int = 0,
    val rawScore: Double = 0.0,
    val isNonFiction: Boolean = false,
    val isAwardWinner: Boolean = false,
    val hasAdaptation: Boolean = false,
    val country: String = "",
    val series: String = "",
    val seriesPosition: Double = 0.0,
    val sourceLabel: String = "Taste Graph",
    val isLiveSource: Boolean = false,
    val cfNodeIndex: Int = -1,
    val language: String = "",
)

data class ThemeAffinity(
    val tag: String,
    val label: String,
    val score: Double,
    val sampleCount: Int,
)

data class AuthorAffinity(
    val author: String,
    val averageRating: Double,
    val readCount: Int,
)

data class DislikedSignal(
    val label: String,
    val score: Double,
    val referenceNote: String = "",
    val kind: DislikedSignalKind? = null,
)

data class TasteProfile(
    val topThemes: List<ThemeAffinity> = emptyList(),
    val topAuthors: List<AuthorAffinity> = emptyList(),
    val dislikedSignals: List<DislikedSignal> = emptyList(),
    val fictionShare: Double = 0.5,
    val dominantEra: String = "",
    val dominantEraBucket: EraBucket? = null,
    val preferredLanguages: List<String> = listOf("en"),
    val summary: String = "",
    val summaryDetail: TasteSummary = TasteSummary.Empty,
)

data class ReadingPlanConfig(
    val count: Int = 6,
    val targetFictionRatio: Double = 0.65,
    val maxPerAuthor: Int = 1,
    val includeTbr: Boolean = true,
    val minAwardWinners: Int = 1,
    val enforceSeriesOrder: Boolean = true,
    val preferDiverseCountries: Boolean = true,
    val preferDiverseEras: Boolean = true,
)

data class ReadingPlanItem(
    val title: String,
    val author: String,
    val isbn: String,
    val coverUrl: String,
    val isFromTbr: Boolean,
    val bookId: String?,
    val isNonFiction: Boolean,
    val isAwardWinner: Boolean,
    val country: String,
    val firstPublishYear: Int,
    val series: String,
    val seriesPosition: Double,
    val tags: List<String>,
    val affinityScore: Double,
    val reason: String,
    val reasonSpec: RecommendationReasonSpec? = null,
    val workKey: String = "",
    val language: String = "",
)

data class ReadingPlan(
    val items: List<ReadingPlanItem>,
    val fictionCount: Int,
    val nonFictionCount: Int,
    val tbrCount: Int,
    val awardWinnerCount: Int,
    val distinctCountries: Int,
    val distinctEras: Int,
)

data class QuickPlaceState(
    val targetBookId: String,
    val sortedAnchorIds: List<String>,
    val lowIndex: Int,
    val highIndex: Int,
    val step: Int,
    val maxSteps: Int,
    val tiedAtPivot: Boolean = false,
) {
    val pivotIndex: Int
        get() = (lowIndex + highIndex) / 2

    val pivotBookId: String?
        get() = sortedAnchorIds.getOrNull(pivotIndex)

    val isComplete: Boolean
        get() = lowIndex > highIndex || sortedAnchorIds.isEmpty()
}

data class BookSearchResult(
    val title: String,
    val author: String,
    val isbn: String = "",
    val workKey: String = "",
    val coverUrl: String = "",
    val firstPublishYear: Int = 0,
    val tags: List<String> = emptyList(),
    val language: String = "",
    val sourceLabel: String = "",
)

data class LocalizedEdition(
    val title: String,
    val author: String,
    val isbn: String = "",
    val workKey: String = "",
    val coverUrl: String = "",
    val language: String = "",
    val sourceLabel: String = "",
)
