package it.rfmariano.stet.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

enum class HomeTab {
    SHELF,
    DUEL,
    DISCOVER,
}

@Serializable
sealed interface StetNavKey : NavKey {
    @Serializable
    data object Home : StetNavKey

    @Serializable
    data class BookDetail(val bookId: String) : StetNavKey

    @Serializable
    data object Settings : StetNavKey
}
