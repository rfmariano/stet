package it.rfmariano.stet.model

import kotlinx.serialization.Serializable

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
)

data class TasteProfile(
    val topThemes: List<ThemeAffinity> = emptyList(),
    val topAuthors: List<AuthorAffinity> = emptyList(),
    val dislikedSignals: List<DislikedSignal> = emptyList(),
    val fictionShare: Double = 0.5,
    val dominantEra: String = "",
    val preferredLanguages: List<String> = listOf("en"),
    val summary: String = "",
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
