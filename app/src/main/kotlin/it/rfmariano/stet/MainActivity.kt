package it.rfmariano.stet

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.rfmariano.stet.model.DefaultStartTab
import it.rfmariano.stet.navigation.HomeTab
import it.rfmariano.stet.navigation.StetNavHost
import it.rfmariano.stet.ui.detail.BookDetailViewModel
import it.rfmariano.stet.ui.discover.DiscoverViewModel
import it.rfmariano.stet.ui.duel.DuelViewModel
import it.rfmariano.stet.ui.settings.SettingsViewModel
import it.rfmariano.stet.ui.shelf.ShelfViewModel
import it.rfmariano.stet.ui.theme.StetTheme
import it.rfmariano.stet.ui.theme.isDarkThemeForMode

/**
 * Main activity with:
 * - AppCompat per-app language & day/night support via [UiPreferencesStore].
 * - Synchronous frame-0 theme, AMOLED black, and default start tab resolution.
 * - Reactive `enableEdgeToEdge(SystemBarStyle)` whenever `ThemeMode` overrides system polarity.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var shelfViewModel: ShelfViewModel
    private lateinit var duelViewModel: DuelViewModel
    private lateinit var discoverViewModel: DiscoverViewModel
    private lateinit var detailViewModel: BookDetailViewModel
    private lateinit var settingsViewModel: SettingsViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val container = (application as StetApp).container
        container.uiPreferencesStore.applyStoredLanguage()
        enableEdgeToEdge()

        val factory = StetViewModelFactory(container)
        val provider = ViewModelProvider(this, factory)
        shelfViewModel = provider[ShelfViewModel::class.java]
        duelViewModel = provider[DuelViewModel::class.java]
        discoverViewModel = provider[DiscoverViewModel::class.java]
        detailViewModel = provider[BookDetailViewModel::class.java]
        settingsViewModel = provider[SettingsViewModel::class.java]

        val initialTab = container.uiPreferencesStore.state.value.defaultTab.toHomeTab()

        setContent {
            val uiPrefs by container.uiPreferencesStore.state.collectAsStateWithLifecycle()
            val isLoaded by container.repository.isLoaded.collectAsStateWithLifecycle()
            val isDark = isDarkThemeForMode(uiPrefs.themeMode)

            LaunchedEffect(isLoaded) {
                if (isLoaded) {
                    container.uiPreferencesStore.seedFromAppSettingsIfUnset(
                        container.repository.snapshot.value.settings,
                    )
                }
            }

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
                themeMode = uiPrefs.themeMode,
                dynamicColor = uiPrefs.dynamicColor,
                amoledBlack = uiPrefs.amoledBlack,
            ) {
                val windowBg = MaterialTheme.colorScheme.background
                LaunchedEffect(windowBg) {
                    window.setBackgroundDrawable(ColorDrawable(windowBg.toArgb()))
                }
                StetNavHost(
                    shelfViewModel = shelfViewModel,
                    duelViewModel = duelViewModel,
                    discoverViewModel = discoverViewModel,
                    detailViewModel = detailViewModel,
                    settingsViewModel = settingsViewModel,
                    initialTab = initialTab,
                )
            }
        }
    }
}

private fun DefaultStartTab.toHomeTab(): HomeTab = when (this) {
    DefaultStartTab.SHELF -> HomeTab.SHELF
    DefaultStartTab.DUEL -> HomeTab.DUEL
    DefaultStartTab.DISCOVER -> HomeTab.DISCOVER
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
            uiPreferencesPort = container.uiPreferencesStore,
        ) as T
        modelClass.isAssignableFrom(BookDetailViewModel::class.java) -> BookDetailViewModel(
            repository = container.repository,
            previewResolver = container.previewResolver,
        ) as T
        modelClass.isAssignableFrom(SettingsViewModel::class.java) -> SettingsViewModel(
            repository = container.repository,
            uiPreferencesPort = container.uiPreferencesStore,
            discoverySource = container.discoverySource,
            googleBooksClient = container.googleBooksClient,
        ) as T
        else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
