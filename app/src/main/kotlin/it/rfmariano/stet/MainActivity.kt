package it.rfmariano.stet

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.rfmariano.stet.model.ThemeMode
import it.rfmariano.stet.navigation.StetNavHost
import it.rfmariano.stet.ui.detail.BookDetailViewModel
import it.rfmariano.stet.ui.discover.DiscoverViewModel
import it.rfmariano.stet.ui.duel.DuelViewModel
import it.rfmariano.stet.ui.settings.SettingsViewModel
import it.rfmariano.stet.ui.shelf.ShelfViewModel
import it.rfmariano.stet.ui.theme.StetTheme
import it.rfmariano.stet.ui.theme.isDarkThemeForMode
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Main activity with:
 * - Scoped `themeState` collection (P9: avoids root recompositions on library/search mutations).
 * - Reactive `enableEdgeToEdge(SystemBarStyle)` whenever `ThemeMode` overrides system polarity (Bug #11).
 */
class MainActivity : ComponentActivity() {

    private lateinit var shelfViewModel: ShelfViewModel
    private lateinit var duelViewModel: DuelViewModel
    private lateinit var discoverViewModel: DiscoverViewModel
    private lateinit var detailViewModel: BookDetailViewModel
    private lateinit var settingsViewModel: SettingsViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as StetApp).container
        val factory = StetViewModelFactory(container)
        val provider = ViewModelProvider(this, factory)
        shelfViewModel = provider[ShelfViewModel::class.java]
        duelViewModel = provider[DuelViewModel::class.java]
        discoverViewModel = provider[DiscoverViewModel::class.java]
        detailViewModel = provider[BookDetailViewModel::class.java]
        settingsViewModel = provider[SettingsViewModel::class.java]

        val themeFlow = container.repository.snapshot
            .map { it.settings.themeMode to it.settings.dynamicColor }
            .distinctUntilChanged()

        setContent {
            val themeState by themeFlow.collectAsStateWithLifecycle(
                initialValue = ThemeMode.SYSTEM to false,
            )
            val (themeMode, dynamicColor) = themeState
            val isDark = isDarkThemeForMode(themeMode)

            LaunchedEffect(isDark) {
                val barStyle = if (isDark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle,
                )
            }

            StetTheme(
                themeMode = themeMode,
                dynamicColor = dynamicColor,
            ) {
                StetNavHost(
                    shelfViewModel = shelfViewModel,
                    duelViewModel = duelViewModel,
                    discoverViewModel = discoverViewModel,
                    detailViewModel = detailViewModel,
                    settingsViewModel = settingsViewModel,
                )
            }
        }
    }
}

class StetViewModelFactory(
    private val container: StetContainer,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = when {
        modelClass.isAssignableFrom(ShelfViewModel::class.java) -> ShelfViewModel(
            repository = container.repository,
            discoverySource = container.discoverySource,
        ) as T
        modelClass.isAssignableFrom(DuelViewModel::class.java) -> DuelViewModel(
            repository = container.repository,
        ) as T
        modelClass.isAssignableFrom(DiscoverViewModel::class.java) -> DiscoverViewModel(
            repository = container.repository,
            graphStore = container.tasteGraphStore,
            discoverySource = container.discoverySource,
            previewResolver = container.previewResolver,
        ) as T
        modelClass.isAssignableFrom(BookDetailViewModel::class.java) -> BookDetailViewModel(
            repository = container.repository,
            previewResolver = container.previewResolver,
        ) as T
        modelClass.isAssignableFrom(SettingsViewModel::class.java) -> SettingsViewModel(
            repository = container.repository,
            discoverySource = container.discoverySource,
            googleBooksClient = container.googleBooksClient,
        ) as T
        else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
