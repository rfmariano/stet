package it.rfmariano.stet.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import it.rfmariano.stet.R
import it.rfmariano.stet.data.source.OpenLibraryClient
import it.rfmariano.stet.domain.ranking.EditorialTier
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.model.BookSourcePreference
import it.rfmariano.stet.model.ReadingStatus
import it.rfmariano.stet.ui.theme.StetIcons

private data class JacketPalette(
    val top: Color,
    val bottom: Color,
    val accent: Color,
    val text: Color,
)

private val JACKET_PALETTES = listOf(
    JacketPalette(Color(0xFF9C4124), Color(0xFF6B2814), Color(0xFFFFDBD0), Color(0xFFFFF8F5)),
    JacketPalette(Color(0xFF476351), Color(0xFF2B4133), Color(0xFFC9E9D1), Color(0xFFF5FBF6)),
    JacketPalette(Color(0xFF7B570D), Color(0xFF533906), Color(0xFFFFDEA7), Color(0xFFFFFBF2)),
    JacketPalette(Color(0xFF4A536B), Color(0xFF2B3245), Color(0xFFD6DFF5), Color(0xFFF6F8FD)),
    JacketPalette(Color(0xFF6E3B4B), Color(0xFF47212E), Color(0xFFF7D5DF), Color(0xFFFFF6F8)),
    JacketPalette(Color(0xFF3E5B62), Color(0xFF243B41), Color(0xFFC7E7EE), Color(0xFFF4FBFC)),
)

val LocalCoverSource = compositionLocalOf { BookSourcePreference.OPEN_LIBRARY }

/**
 * Lightweight cover art using `AsyncImage` + `isLoaded`/`loadFailed` state.
 * Respects `LocalCoverSource` so "Offline only" never requests network covers and non-Open-Library
 * sources never fall back to hardcoded Open Library URLs; removes fallback composition once loaded.
 */
@Composable
fun BookCoverArt(
    title: String,
    author: String,
    coverUrl: String,
    modifier: Modifier = Modifier,
    isbn: String = "",
    compact: Boolean = false,
    shape: Shape = RoundedCornerShape(12.dp),
    onCoverLoadFailed: (() -> Unit)? = null,
) {
    val coverSource = LocalCoverSource.current
    val resolvedUrl = remember(coverSource, coverUrl, isbn) {
        if (coverSource == BookSourcePreference.NONE) {
            ""
        } else {
            coverUrl.ifBlank {
                if (coverSource == BookSourcePreference.OPEN_LIBRARY) {
                    val clean = BookTextMatcher.cleanIsbn(isbn)
                    if (clean.isNotEmpty()) OpenLibraryClient.isbnCoverUrl(clean) else ""
                } else {
                    ""
                }
            }
        }
    }
    var loadFailed by remember(resolvedUrl) { mutableStateOf(resolvedUrl.isBlank()) }
    var isLoaded by remember(resolvedUrl) { mutableStateOf(false) }
    var reportedFailure by remember(resolvedUrl) { mutableStateOf(false) }

    val context = LocalContext.current
    val imageRequest = remember(context, resolvedUrl) {
        if (resolvedUrl.isBlank()) {
            null
        } else {
            ImageRequest.Builder(context)
                .data(resolvedUrl)
                .crossfade(true)
                .build()
        }
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        if (!isLoaded || loadFailed) {
            EditorialJacketFallback(
                title = title,
                author = author,
                compact = compact,
                decorative = imageRequest != null && !loadFailed,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (imageRequest != null && !loadFailed) {
            AsyncImage(
                model = imageRequest,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                onSuccess = { isLoaded = true },
                onError = {
                    loadFailed = true
                    if (!reportedFailure && coverSource != BookSourcePreference.NONE) {
                        reportedFailure = true
                        onCoverLoadFailed?.invoke()
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
fun EditorialJacketFallback(
    title: String,
    author: String,
    compact: Boolean,
    modifier: Modifier = Modifier,
    decorative: Boolean = false,
) {
    val paletteIndex = Math.floorMod(title.hashCode() xor author.hashCode(), JACKET_PALETTES.size)
    val palette = JACKET_PALETTES[paletteIndex]
    val brush = remember(palette) { Brush.verticalGradient(listOf(palette.top, palette.bottom)) }
    val semanticsModifier = if (decorative) Modifier.clearAndSetSemantics {} else Modifier

    Box(
        modifier = modifier
            .then(semanticsModifier)
            .background(brush)
            .padding(horizontal = if (compact) 6.dp else 10.dp, vertical = if (compact) 8.dp else 12.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .width(if (compact) 16.dp else 24.dp)
                    .height(2.dp)
                    .background(palette.accent.copy(alpha = 0.7f)),
            )
            Text(
                text = title,
                color = palette.text,
                style = TextStyle(
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (compact) 9.5.sp else 12.5.sp,
                    lineHeight = if (compact) 11.5.sp else 15.5.sp,
                    hyphens = Hyphens.Auto,
                    lineBreak = LineBreak.Heading,
                ),
                maxLines = if (compact) 3 else 4,
                overflow = TextOverflow.Ellipsis,
            )
            if (!compact && author.isNotBlank()) {
                Text(
                    text = author,
                    color = palette.accent,
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Spacer(Modifier.height(1.dp))
            }
        }
    }
}

/**
 * Material 3 Expressive segmented/grouped list container shape:
 * outer corners are generously rounded (`outerRadius`), while touching inner corners
 * tighten to `innerRadius` so consecutive rows read as a cohesive stack.
 */
fun groupedItemShape(
    index: Int,
    count: Int,
    outerRadius: Dp = 20.dp,
    innerRadius: Dp = 4.dp,
): RoundedCornerShape = when {
    count <= 1 -> RoundedCornerShape(outerRadius)
    index == 0 -> RoundedCornerShape(
        topStart = outerRadius,
        topEnd = outerRadius,
        bottomStart = innerRadius,
        bottomEnd = innerRadius,
    )
    index == count - 1 -> RoundedCornerShape(
        topStart = innerRadius,
        topEnd = innerRadius,
        bottomStart = outerRadius,
        bottomEnd = outerRadius,
    )
    else -> RoundedCornerShape(innerRadius)
}

@Composable
fun StetSectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    shape: Shape = RoundedCornerShape(20.dp),
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
        ),
    ) {
        Column(modifier = Modifier.padding(contentPadding)) {
            if (!title.isNullOrBlank()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(10.dp))
            }
            content()
        }
    }
}

@Composable
fun StetSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = null)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SheetActionFooter(
    primaryLabel: String,
    onPrimary: () -> Unit,
    modifier: Modifier = Modifier,
    primaryEnabled: Boolean = true,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (secondaryLabel != null && onSecondary != null) {
            OutlinedButton(
                onClick = onSecondary,
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(secondaryLabel)
            }
        }
        Button(
            onClick = onPrimary,
            enabled = primaryEnabled,
            shapes = ButtonDefaults.shapes(),
        ) {
            Text(primaryLabel)
        }
    }
}

@Composable
fun EditorialTierBadge(
    tier: EditorialTier,
    modifier: Modifier = Modifier,
) {
    val (labelRes, bg, fg) = when (tier) {
        EditorialTier.MASTERPIECE -> Triple(
            R.string.tier_masterpiece,
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
        )
        EditorialTier.STANDOUT -> Triple(
            R.string.tier_standout,
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
        )
        EditorialTier.GREAT -> Triple(
            R.string.tier_great,
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
        )
        EditorialTier.GOOD -> Triple(
            R.string.tier_good,
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
        EditorialTier.MIXED -> Triple(
            R.string.tier_mixed,
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = bg,
    ) {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

fun readingStatusLabelRes(status: ReadingStatus): Int = when (status) {
    ReadingStatus.READ -> R.string.status_read
    ReadingStatus.CURRENTLY_READING -> R.string.status_reading
    ReadingStatus.TO_READ -> R.string.status_to_read
    ReadingStatus.DID_NOT_FINISH -> R.string.status_dnf
}

@Composable
fun ReadingStatusBadge(
    status: ReadingStatus,
    modifier: Modifier = Modifier,
) {
    val (bg, fg) = when (status) {
        ReadingStatus.READ ->
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        ReadingStatus.CURRENTLY_READING ->
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        ReadingStatus.TO_READ ->
            MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        ReadingStatus.DID_NOT_FINISH ->
            MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = bg,
    ) {
        Text(
            text = stringResource(readingStatusLabelRes(status)),
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PlayBooksPreviewButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TextButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(),
        modifier = modifier,
    ) {
        Icon(
            imageVector = StetIcons.OpenInNew,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
