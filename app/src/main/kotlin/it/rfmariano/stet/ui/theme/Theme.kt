package it.rfmariano.stet.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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

private val AmoledStetDarkColorScheme = StetDarkColorScheme.toAmoledBlack()

fun supportsDynamicColor(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

internal fun resolveStetColorScheme(
    useDarkTheme: Boolean,
    amoledBlack: Boolean,
    dynamicColorScheme: ColorScheme? = null,
): ColorScheme = when {
    dynamicColorScheme != null ->
        if (useDarkTheme && amoledBlack) dynamicColorScheme.toAmoledBlack() else dynamicColorScheme

    useDarkTheme && amoledBlack -> AmoledStetDarkColorScheme
    useDarkTheme -> StetDarkColorScheme
    else -> StetLightColorScheme
}

internal fun stetPreviewColorSchemes(
    context: Context,
    dynamicColor: Boolean,
    amoledBlack: Boolean,
): Pair<ColorScheme, ColorScheme> {
    val useDynamic = dynamicColor && supportsDynamicColor()
    val light = resolveStetColorScheme(
        useDarkTheme = false,
        amoledBlack = false,
        dynamicColorScheme = if (useDynamic) dynamicLightColorScheme(context) else null,
    )
    val dark = resolveStetColorScheme(
        useDarkTheme = true,
        amoledBlack = amoledBlack,
        dynamicColorScheme = if (useDynamic) dynamicDarkColorScheme(context) else null,
    )
    return light to dark
}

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
    amoledBlack: Boolean = false,
    content: @Composable () -> Unit,
) {
    val darkTheme = isDarkThemeForMode(themeMode)
    val context = LocalContext.current
    val colorScheme = remember(context, darkTheme, dynamicColor, amoledBlack) {
        val dynamicScheme = if (dynamicColor && supportsDynamicColor()) {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else {
            null
        }
        resolveStetColorScheme(
            useDarkTheme = darkTheme,
            amoledBlack = amoledBlack,
            dynamicColorScheme = dynamicScheme,
        )
    }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        typography = StetTypography,
        content = content,
    )
}
