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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import it.rfmariano.stet.R
import it.rfmariano.stet.domain.ranking.EditorialTier
import it.rfmariano.stet.model.ReadingStatus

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

val LocalAllowRemoteCovers = compositionLocalOf { true }

/**
 * Lightweight cover art using `AsyncImage` + `showFallback` state (P9: zero `SubcomposeAsyncImage`
 * or `BoxWithConstraints` inside scrolling lists) and `Math.floorMod` (fixes Bug #8 `Int.MIN_VALUE`).
 * Respects `LocalAllowRemoteCovers` so "Offline only" never triggers network cover requests.
 */
@Composable
fun BookCoverArt(
    title: String,
    author: String,
    coverUrl: String,
    isbn: String = "",
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    shape: Shape = RoundedCornerShape(12.dp),
) {
    val allowRemoteCovers = LocalAllowRemoteCovers.current
    val resolvedUrl = remember(allowRemoteCovers, coverUrl, isbn) {
        if (!allowRemoteCovers) {
            ""
        } else {
            coverUrl.ifBlank {
                val clean = isbn.filter { it in '0'..'9' || it == 'X' || it == 'x' }.uppercase()
                if (clean.length == 10 || clean.length == 13) {
                    "https://covers.openlibrary.org/b/isbn/$clean-L.jpg?default=false"
                } else {
                    ""
                }
            }
        }
    }
    var showFallback by remember(resolvedUrl) { mutableStateOf(resolvedUrl.isBlank()) }

    Box(
        modifier = modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        EditorialJacketFallback(
            title = title,
            author = author,
            compact = compact,
            modifier = Modifier.fillMaxSize(),
        )
        if (resolvedUrl.isNotBlank() && !showFallback) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(resolvedUrl)
                    .crossfade(true)
                    .build(),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                onError = { showFallback = true },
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
) {
    // Bug #8 fix: Math.floorMod never produces negative index even for Int.MIN_VALUE
    val paletteIndex = Math.floorMod(title.hashCode() xor author.hashCode(), JACKET_PALETTES.size)
    val palette = JACKET_PALETTES[paletteIndex]

    Box(
        modifier = modifier
            .background(Brush.verticalGradient(listOf(palette.top, palette.bottom)))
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
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = if (compact) 10.sp else 13.sp,
                lineHeight = if (compact) 12.sp else 16.sp,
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

@Composable
fun StetSectionCard(
    title: String? = null,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(modifier = Modifier.padding(contentPadding)) {
            if (!title.isNullOrBlank()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(10.dp))
            }
            content()
        }
    }
}

@Composable
fun SheetActionFooter(
    primaryLabel: String,
    onPrimary: () -> Unit,
    primaryEnabled: Boolean = true,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (secondaryLabel != null && onSecondary != null) {
            OutlinedButton(onClick = onSecondary) {
                Text(secondaryLabel)
            }
        }
        Button(onClick = onPrimary, enabled = primaryEnabled) {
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

@Composable
fun ReadingStatusBadge(
    status: ReadingStatus,
    modifier: Modifier = Modifier,
) {
    val (labelRes, bg, fg) = when (status) {
        ReadingStatus.READ -> Triple(
            R.string.status_read,
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
        )
        ReadingStatus.CURRENTLY_READING -> Triple(
            R.string.status_reading,
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
        )
        ReadingStatus.TO_READ -> Triple(
            R.string.status_to_read,
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
        )
        ReadingStatus.DID_NOT_FINISH -> Triple(
            R.string.status_dnf,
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

@Composable
fun PlayBooksPreviewButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TextButton(onClick = onClick, modifier = modifier) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
