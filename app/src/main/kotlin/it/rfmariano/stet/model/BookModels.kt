package it.rfmariano.stet.model

import kotlinx.serialization.Serializable

@Serializable
enum class ReadingStatus {
    READ,
    CURRENTLY_READING,
    TO_READ,
    DID_NOT_FINISH,
}

@Serializable
enum class ImportPriorMode {
    FRESH_SLATE,
    SOFT_PRIOR,
}

@Serializable
enum class ComparisonOutcome {
    BOOK_A,
    BOOK_B,
    TIE,
}

@Serializable
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

@Serializable
enum class LanguageOption(val languageTag: String?) {
    SYSTEM(null),
    ENGLISH("en"),
    ITALIAN("it"),
    SPANISH("es"),
}

@Serializable
enum class DefaultStartTab {
    SHELF,
    DUEL,
    DISCOVER,
}

@Serializable
enum class BookSourcePreference {
    OPEN_LIBRARY,
    APPLE_BOOKS,
    GOOGLE_BOOKS,
    NONE,
}

@Serializable
enum class ShelfSort {
    RANK,
    RECENTLY_READ,
    TITLE,
    AUTHOR,
    NEWEST_ADDED,
}

@Serializable
enum class DiscoveryFilter {
    ALL,
    FICTION,
    NON_FICTION,
    NEW_AUTHORS,
    AWARD_WINNERS,
    CLASSICS,
    SERIES_NEXT,
}

@Serializable
data class Book(
    val id: String,
    val title: String,
    val author: String,
    val isbn: String = "",
    val workKey: String = "",
    val status: ReadingStatus = ReadingStatus.READ,
    val rating: Double = 1500.0,
    val ratingDeviation: Double = 350.0,
    val comparisonCount: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val ties: Int = 0,
    val starRating: Double? = null,
    val lastDateRead: String = "",
    val review: String = "",
    val notes: String = "",
    val moods: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val firstPublishYear: Int = 0,
    val coverUrlOverride: String = "",
    val playBooksPreviewUrl: String = "",
    val language: String = "",
    val addedAtEpochMs: Long = 0L,
)

@Serializable
data class ComparisonRecord(
    val id: String,
    val bookAId: String,
    val bookBId: String,
    val outcome: ComparisonOutcome,
    val timestampEpochMs: Long = 0L,
)

@Serializable
data class DismissedRecommendation(
    val titleKey: String,
    val authorSurname: String = "",
    val cfNodeIndex: Int = -1,
    val timestampEpochMs: Long = 0L,
)

@Serializable
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val amoledBlack: Boolean = false,
    val dynamicColor: Boolean = false,
    val defaultTab: DefaultStartTab = DefaultStartTab.SHELF,
    val searchSource: BookSourcePreference = BookSourcePreference.OPEN_LIBRARY,
    val coverSource: BookSourcePreference = BookSourcePreference.OPEN_LIBRARY,
    val googleBooksApiKey: String = "",
    val liveDiscoveryEnabled: Boolean = true,
    val demoModeEnabled: Boolean = false,
)

@Serializable
data class LibrarySnapshot(
    val version: Int = 1,
    val books: List<Book> = emptyList(),
    val comparisons: List<ComparisonRecord> = emptyList(),
    val dismissedRecommendations: List<DismissedRecommendation> = emptyList(),
    val cachedDiscovery: List<DiscoveryRecommendation> = emptyList(),
    val settings: AppSettings = AppSettings(),
)
