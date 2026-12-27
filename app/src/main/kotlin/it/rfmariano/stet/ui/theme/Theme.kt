package it.rfmariano.stet.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import it.rfmariano.stet.model.ThemeMode

private val StetLightColorScheme = lightColorScheme(
    primary = TerracottaInkLight,
    onPrimary = OnTerracottaLight,
    primaryContainer = TerracottaContainerLight,
    onPrimaryContainer = OnTerracottaContainerLight,
    secondary = BotanicalSageLight,
    onSecondary = OnBotanicalSageLight,
    secondaryContainer = BotanicalSageContainerLight,
    onSecondaryContainer = OnBotanicalSageContainerLight,
    tertiary = AntiqueOchreLight,
    onTertiary = OnAntiqueOchreLight,
    tertiaryContainer = AntiqueOchreContainerLight,
    onTertiaryContainer = OnAntiqueOchreContainerLight,
    background = ArchivalPaperLight,
    onBackground = InkOnPaperLight,
    surface = ArchivalPaperLight,
    onSurface = InkOnPaperLight,
    surfaceVariant = SurfaceHighLight,
    onSurfaceVariant = InkMutedLight,
    outline = OutlineLight,
    outlineVariant = OutlineVariantLight,
    surfaceContainerLowest = SurfaceLowestLight,
    surfaceContainerLow = SurfaceLowLight,
    surfaceContainer = SurfaceDefaultLight,
    surfaceContainerHigh = SurfaceHighLight,
    surfaceContainerHighest = SurfaceHighestLight,
)

private val StetDarkColorScheme = darkColorScheme(
    primary = TerracottaDark,
    onPrimary = OnTerracottaDark,
    primaryContainer = TerracottaContainerDark,
    onPrimaryContainer = OnTerracottaContainerDark,
    secondary = BotanicalSageDark,
    onSecondary = OnBotanicalSageDark,
    secondaryContainer = BotanicalSageContainerDark,
    onSecondaryContainer = OnBotanicalSageContainerDark,
    tertiary = AntiqueOchreDark,
    onTertiary = OnAntiqueOchreDark,
    tertiaryContainer = AntiqueOchreContainerDark,
    onTertiaryContainer = OnAntiqueOchreContainerDark,
    background = CandlelitSurfaceDark,
    onBackground = ParchmentTextDark,
    surface = CandlelitSurfaceDark,
    onSurface = ParchmentTextDark,
    surfaceVariant = SurfaceHighDark,
    onSurfaceVariant = ParchmentMutedDark,
    outline = OutlineDark,
    outlineVariant = OutlineVariantDark,
    surfaceContainerLowest = SurfaceLowestDark,
    surfaceContainerLow = SurfaceLowDark,
    surfaceContainer = SurfaceDefaultDark,
    surfaceContainerHigh = SurfaceHighDark,
    surfaceContainerHighest = SurfaceHighestDark,
)

@Composable
fun isDarkThemeForMode(themeMode: ThemeMode): Boolean = when (themeMode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun StetTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val darkTheme = isDarkThemeForMode(themeMode)
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> StetDarkColorScheme
        else -> StetLightColorScheme
    }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        typography = StetTypography,
        content = content,
    )
}
