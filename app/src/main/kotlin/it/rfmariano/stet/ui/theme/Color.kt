package it.rfmariano.stet.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color

// Light — Editorial Bookshop (Archival Paper, Terracotta Ink, Botanical Sage, Antique Ochre)
internal val TerracottaInkLight = Color(0xFF963A1D)
internal val OnTerracottaLight = Color(0xFFFFFFFF)
internal val TerracottaContainerLight = Color(0xFFFFD8CB)
internal val OnTerracottaContainerLight = Color(0xFF3B0B00)

internal val BotanicalSageLight = Color(0xFF3D5E49)
internal val OnBotanicalSageLight = Color(0xFFFFFFFF)
internal val BotanicalSageContainerLight = Color(0xFFC5E8CF)
internal val OnBotanicalSageContainerLight = Color(0xFF062112)

internal val AntiqueOchreLight = Color(0xFF785307)
internal val OnAntiqueOchreLight = Color(0xFFFFFFFF)
internal val AntiqueOchreContainerLight = Color(0xFFFFDEA2)
internal val OnAntiqueOchreContainerLight = Color(0xFF261800)

internal val ArchivalPaperLight = Color(0xFFFBF6EE)
internal val InkOnPaperLight = Color(0xFF1F1814)
internal val InkMutedLight = Color(0xFF54453E)
internal val OutlineLight = Color(0xFF847269)
internal val OutlineVariantLight = Color(0xFFD5C1B5)

internal val SurfaceLowestLight = Color(0xFFFFFFFF)
internal val SurfaceLowLight = Color(0xFFF2E7D9)
internal val SurfaceDefaultLight = Color(0xFFEBDCC9)
internal val SurfaceHighLight = Color(0xFFE2D0BA)
internal val SurfaceHighestLight = Color(0xFFD8C4AC)

// Dark — Candlelit Study
internal val TerracottaDark = Color(0xFFFFB49B)
internal val OnTerracottaDark = Color(0xFF5C1500)
internal val TerracottaContainerDark = Color(0xFF78290E)
internal val OnTerracottaContainerDark = Color(0xFFFFDBD0)

internal val BotanicalSageDark = Color(0xFFA9CEB4)
internal val OnBotanicalSageDark = Color(0xFF173524)
internal val BotanicalSageContainerDark = Color(0xFF2A4836)
internal val OnBotanicalSageContainerDark = Color(0xFFC5E8CF)

internal val AntiqueOchreDark = Color(0xFFF2C066)
internal val OnAntiqueOchreDark = Color(0xFF422C00)
internal val AntiqueOchreContainerDark = Color(0xFF5B3E00)
internal val OnAntiqueOchreContainerDark = Color(0xFFFFDEA2)

internal val CandlelitSurfaceDark = Color(0xFF140F0C)
internal val ParchmentTextDark = Color(0xFFEFE2DB)
internal val ParchmentMutedDark = Color(0xFFD5C1B7)
internal val OutlineDark = Color(0xFFA08D85)
internal val OutlineVariantDark = Color(0xFF53443D)

internal val SurfaceLowestDark = Color(0xFF0E0A08)
internal val SurfaceLowDark = Color(0xFF201915)
internal val SurfaceDefaultDark = Color(0xFF271F1B)
internal val SurfaceHighDark = Color(0xFF322823)
internal val SurfaceHighestDark = Color(0xFF3E332D)

/**
 * Adapts a dark [ColorScheme] for AMOLED displays by replacing base surfaces with pure black
 * (`#000000`) while keeping stepped near-black container tones so cards, segmented lists,
 * navigation bars, dialogs, and switches remain clearly distinguishable.
 */
internal fun ColorScheme.toAmoledBlack(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0F0F0F),
    surfaceContainer = Color(0xFF151515),
    surfaceContainerHigh = Color(0xFF1E1E1E),
    surfaceContainerHighest = Color(0xFF272727),
    surfaceBright = Color(0xFF2E2E2E),
)
