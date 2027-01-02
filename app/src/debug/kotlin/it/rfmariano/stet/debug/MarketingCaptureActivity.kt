package it.rfmariano.stet.debug

import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.lifecycleScope
import it.rfmariano.stet.StetApp
import it.rfmariano.stet.data.BookRepository
import it.rfmariano.stet.data.InMemoryUiPreferences
import it.rfmariano.stet.data.LibraryStorage
import it.rfmariano.stet.data.StarterShelfSeed
import it.rfmariano.stet.data.UiPreferences
import it.rfmariano.stet.model.LanguageOption
import it.rfmariano.stet.model.LibrarySnapshot
import it.rfmariano.stet.model.ThemeMode
import it.rfmariano.stet.navigation.HomeTab
import it.rfmariano.stet.navigation.StetNavHost
import it.rfmariano.stet.navigation.StetNavKey
import it.rfmariano.stet.ui.detail.BookDetailViewModel
import it.rfmariano.stet.ui.discover.DiscoverViewModel
import it.rfmariano.stet.ui.duel.DuelViewModel
import it.rfmariano.stet.ui.settings.SettingsViewModel
import it.rfmariano.stet.ui.shelf.ShelfViewModel
import it.rfmariano.stet.ui.theme.StetTheme
import java.util.Locale

/**
 * Debug-only deterministic capture activity for marketing & README screenshots.
 *
 * Launch extras:
 *   --es locale en|it|es
 *   --es theme light|dark
 *   --es scenario shelf|duel|discover|plan|detail|settings
 */
class MarketingCaptureActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val localeTag = intent?.getStringExtra("locale")?.takeIf { it.isNotBlank() } ?: "en"
        val locale = Locale.forLanguageTag(localeTag)
        val localizedConfig = Configuration(resources.configuration).apply {
            setLocale(locale)
        }
        val localizedContext = createConfigurationContext(localizedConfig)

        val themeArg = intent.getStringExtra("theme")?.lowercase() ?: "light"
        val scenario = intent.getStringExtra("scenario")?.lowercase() ?: "shelf"
        val isDark = themeArg == "dark"
        val themeMode = if (isDark) ThemeMode.DARK else ThemeMode.LIGHT

        val barStyle = if (isDark) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)

        val appContainer = (application as StetApp).container
        val baseSnapshot = if (scenario == "empty") {
            LibrarySnapshot()
        } else {
            StarterShelfSeed.createDemoSnapshot()
        }
        val demoSnapshot = baseSnapshot.let { snap ->
            snap.copy(settings = snap.settings.copy(themeMode = themeMode, dynamicColor = false))
        }
        val ephemeralRepo = BookRepository(
            storage = object : LibraryStorage {
                override suspend fun load(): LibrarySnapshot = demoSnapshot
                override suspend fun save(snapshot: LibrarySnapshot) = Unit
            },
            scope = lifecycleScope,
        )

        val captureLanguageOption = LanguageOption.entries.firstOrNull {
            it.languageTag.equals(locale.language, ignoreCase = true)
        } ?: LanguageOption.SYSTEM
        val captureUiPrefs = InMemoryUiPreferences(
            UiPreferences(
                themeMode = themeMode,
                dynamicColor = false,
                language = captureLanguageOption,
            ),
        )

        val shelfVm = ShelfViewModel(ephemeralRepo, appContainer.discoverySource)
        val duelVm = DuelViewModel(ephemeralRepo)
        val discoverVm = DiscoverViewModel(
            repository = ephemeralRepo,
            graphStore = appContainer.tasteGraphStore,
            discoverySource = appContainer.discoverySource,
            previewResolver = appContainer.previewResolver,
            uiPreferencesPort = captureUiPrefs,
            systemLocaleProvider = { locale.language },
        )
        val detailVm = BookDetailViewModel(ephemeralRepo, appContainer.previewResolver)
        val settingsVm = SettingsViewModel(
            repository = ephemeralRepo,
            uiPreferencesPort = captureUiPrefs,
            discoverySource = appContainer.discoverySource,
            googleBooksClient = appContainer.googleBooksClient,
        )

        val (initialTab, initialDest, openPlan) = when (scenario) {
            "duel" -> Triple(HomeTab.DUEL, StetNavKey.Home, false)
            "discover" -> Triple(HomeTab.DISCOVER, StetNavKey.Home, false)
            "plan" -> Triple(HomeTab.DISCOVER, StetNavKey.Home, true)
            "detail" -> Triple(HomeTab.SHELF, StetNavKey.BookDetail("demo-1"), false)
            "settings" -> Triple(HomeTab.SHELF, StetNavKey.Settings, false)
            else -> Triple(HomeTab.SHELF, StetNavKey.Home, false)
        }

        setContent {
            CompositionLocalProvider(
                LocalResources provides localizedContext.resources,
                LocalConfiguration provides localizedConfig,
            ) {
                StetTheme(themeMode = themeMode, dynamicColor = false) {
                    StetNavHost(
                        shelfViewModel = shelfVm,
                        duelViewModel = duelVm,
                        discoverViewModel = discoverVm,
                        detailViewModel = detailVm,
                        settingsViewModel = settingsVm,
                        initialTab = initialTab,
                        initialDestination = initialDest,
                        openPlanSheetInitially = openPlan,
                    )
                }
            }
        }
    }
}
