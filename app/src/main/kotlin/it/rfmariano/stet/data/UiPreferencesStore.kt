package it.rfmariano.stet.data

import android.content.Context
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import it.rfmariano.stet.model.AppSettings
import it.rfmariano.stet.model.DefaultStartTab
import it.rfmariano.stet.model.LanguageOption
import it.rfmariano.stet.model.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class UiPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val amoledBlack: Boolean = false,
    val dynamicColor: Boolean = false,
    val language: LanguageOption = LanguageOption.SYSTEM,
    val defaultTab: DefaultStartTab = DefaultStartTab.SHELF,
)

interface UiPreferencesPort {
    val state: StateFlow<UiPreferences>
    fun setThemeMode(value: ThemeMode)
    fun setAmoledBlack(value: Boolean)
    fun setDynamicColor(value: Boolean)
    fun setLanguage(value: LanguageOption)
    fun setDefaultTab(value: DefaultStartTab)
    fun seedFromAppSettingsIfUnset(settings: AppSettings)
    fun syncRestoredSettings(settings: AppSettings)
}

/**
 * Pure-JVM in-memory implementation used by unit tests and deterministic debug captures.
 */
class InMemoryUiPreferences(
    initial: UiPreferences = UiPreferences(),
) : UiPreferencesPort {
    private val _state = MutableStateFlow(initial)
    override val state: StateFlow<UiPreferences> = _state.asStateFlow()

    override fun setThemeMode(value: ThemeMode) {
        _state.value = _state.value.copy(themeMode = value)
    }

    override fun setAmoledBlack(value: Boolean) {
        _state.value = _state.value.copy(amoledBlack = value)
    }

    override fun setDynamicColor(value: Boolean) {
        _state.value = _state.value.copy(dynamicColor = value)
    }

    override fun setLanguage(value: LanguageOption) {
        _state.value = _state.value.copy(language = value)
    }

    override fun setDefaultTab(value: DefaultStartTab) {
        _state.value = _state.value.copy(defaultTab = value)
    }

    override fun seedFromAppSettingsIfUnset(settings: AppSettings) = Unit

    override fun syncRestoredSettings(settings: AppSettings) {
        _state.value = _state.value.copy(
            themeMode = settings.themeMode,
            amoledBlack = settings.amoledBlack,
            dynamicColor = settings.dynamicColor,
            defaultTab = settings.defaultTab,
        )
    }
}

/**
 * Synchronous SharedPreferences + AppCompatDelegate store for startup-critical UI preferences
 * (theme, AMOLED black, dynamic color, language, and default tab) so cold starts have zero flicker.
 */
class UiPreferencesStore(context: Context) : UiPreferencesPort {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(readPreferences())
    override val state: StateFlow<UiPreferences> = _state.asStateFlow()

    override fun setThemeMode(value: ThemeMode) {
        preferences.edit().putString(KEY_THEME, value.name).apply()
        _state.value = _state.value.copy(themeMode = value)
        applyTheme(value)
    }

    override fun setAmoledBlack(value: Boolean) {
        preferences.edit().putBoolean(KEY_AMOLED_BLACK, value).apply()
        _state.value = _state.value.copy(amoledBlack = value)
    }

    override fun setDynamicColor(value: Boolean) {
        preferences.edit().putBoolean(KEY_DYNAMIC_COLOR, value).apply()
        _state.value = _state.value.copy(dynamicColor = value)
    }

    override fun setLanguage(value: LanguageOption) {
        preferences.edit().putString(KEY_LANGUAGE, value.name).apply()
        _state.value = _state.value.copy(language = value)
        applyLanguage(value)
    }

    override fun setDefaultTab(value: DefaultStartTab) {
        preferences.edit().putString(KEY_DEFAULT_TAB, value.name).apply()
        _state.value = _state.value.copy(defaultTab = value)
    }

    override fun seedFromAppSettingsIfUnset(settings: AppSettings) {
        val editor = preferences.edit()
        var changed = false
        var next = _state.value

        if (!preferences.contains(KEY_THEME)) {
            editor.putString(KEY_THEME, settings.themeMode.name)
            next = next.copy(themeMode = settings.themeMode)
            changed = true
        }
        if (!preferences.contains(KEY_AMOLED_BLACK)) {
            editor.putBoolean(KEY_AMOLED_BLACK, settings.amoledBlack)
            next = next.copy(amoledBlack = settings.amoledBlack)
            changed = true
        }
        if (!preferences.contains(KEY_DYNAMIC_COLOR)) {
            editor.putBoolean(KEY_DYNAMIC_COLOR, settings.dynamicColor)
            next = next.copy(dynamicColor = settings.dynamicColor)
            changed = true
        }
        if (!preferences.contains(KEY_DEFAULT_TAB)) {
            editor.putString(KEY_DEFAULT_TAB, settings.defaultTab.name)
            next = next.copy(defaultTab = settings.defaultTab)
            changed = true
        }
        if (changed) {
            editor.apply()
            _state.value = next
            applyTheme(next.themeMode)
        }
    }

    override fun syncRestoredSettings(settings: AppSettings) {
        preferences.edit()
            .putString(KEY_THEME, settings.themeMode.name)
            .putBoolean(KEY_AMOLED_BLACK, settings.amoledBlack)
            .putBoolean(KEY_DYNAMIC_COLOR, settings.dynamicColor)
            .putString(KEY_DEFAULT_TAB, settings.defaultTab.name)
            .apply()
        _state.value = _state.value.copy(
            themeMode = settings.themeMode,
            amoledBlack = settings.amoledBlack,
            dynamicColor = settings.dynamicColor,
            defaultTab = settings.defaultTab,
        )
        applyTheme(settings.themeMode)
    }

    fun applyStoredLanguage() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val platformLocales = AppCompatDelegate.getApplicationLocales()
            val resolved = if (platformLocales.isEmpty) {
                LanguageOption.SYSTEM
            } else {
                LanguageOption.entries.firstOrNull { option ->
                    option.languageTag != null &&
                        platformLocales[0]?.language == option.languageTag
                } ?: LanguageOption.SYSTEM
            }
            if (_state.value.language != resolved) {
                preferences.edit().putString(KEY_LANGUAGE, resolved.name).apply()
                _state.value = _state.value.copy(language = resolved)
            }
            return
        }
        applyLanguage(_state.value.language)
    }

    fun applyStoredTheme() {
        applyTheme(_state.value.themeMode)
    }

    private fun readPreferences(): UiPreferences {
        val theme = preferences.getString(KEY_THEME, null)
            ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
            ?: ThemeMode.SYSTEM
        val amoledBlack = preferences.getBoolean(KEY_AMOLED_BLACK, false)
        val dynamicColor = preferences.getBoolean(KEY_DYNAMIC_COLOR, false)
        val language = preferences.getString(KEY_LANGUAGE, null)
            ?.let { runCatching { LanguageOption.valueOf(it) }.getOrNull() }
            ?: LanguageOption.SYSTEM
        val defaultTab = preferences.getString(KEY_DEFAULT_TAB, null)
            ?.let { runCatching { DefaultStartTab.valueOf(it) }.getOrNull() }
            ?: DefaultStartTab.SHELF
        return UiPreferences(
            themeMode = theme,
            amoledBlack = amoledBlack,
            dynamicColor = dynamicColor,
            language = language,
            defaultTab = defaultTab,
        )
    }

    private fun applyLanguage(value: LanguageOption) {
        val locales = value.languageTag
            ?.let(LocaleListCompat::forLanguageTags)
            ?: LocaleListCompat.getEmptyLocaleList()
        if (AppCompatDelegate.getApplicationLocales() != locales) {
            AppCompatDelegate.setApplicationLocales(locales)
        }
    }

    private fun applyTheme(value: ThemeMode) {
        val mode = when (value) {
            ThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            ThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
        }
        if (AppCompatDelegate.getDefaultNightMode() != mode) {
            AppCompatDelegate.setDefaultNightMode(mode)
        }
    }

    private companion object {
        const val PREFERENCES_NAME = "stet_ui_preferences"
        const val KEY_THEME = "theme"
        const val KEY_AMOLED_BLACK = "amoled_black"
        const val KEY_DYNAMIC_COLOR = "dynamic_color"
        const val KEY_LANGUAGE = "language"
        const val KEY_DEFAULT_TAB = "default_tab"
    }
}
