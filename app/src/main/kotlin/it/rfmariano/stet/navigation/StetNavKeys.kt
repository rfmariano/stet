package it.rfmariano.stet.navigation

import androidx.navigation3.runtime.NavKey

enum class HomeTab {
    SHELF,
    DUEL,
    DISCOVER,
}

sealed interface StetNavKey : NavKey {
    data object Home : StetNavKey

    data class BookDetail(val bookId: String) : StetNavKey

    data object Settings : StetNavKey
}
