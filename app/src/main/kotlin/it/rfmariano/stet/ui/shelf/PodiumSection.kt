package it.rfmariano.stet.ui.shelf

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import it.rfmariano.stet.R
import it.rfmariano.stet.ui.components.BookCoverArt
import kotlin.math.roundToInt

/**
 * Top-3 ranked podium with strict 2:3 book-jacket aspect ratio in both portrait and landscape
 * (fixes Landscape Bug #2: never stretches covers to 1.91:1 wide boxes).
 */
@Composable
fun PodiumSection(
    podiumBooks: List<RankedShelfItem>,
    onBookClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (podiumBooks.isEmpty()) return

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.shelf_top_podium),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val useHorizontalCard = maxWidth >= 560.dp
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                podiumBooks.forEach { item ->
                    if (useHorizontalCard) {
                        HorizontalPodiumCard(
                            item = item,
                            onClick = { onBookClick(item.book.id) },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    } else {
                        VerticalPodiumCard(
                            item = item,
                            onClick = { onBookClick(item.book.id) },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VerticalPodiumCard(
    item: RankedShelfItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rank = item.rank ?: 1
    val isFirst = rank == 1
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(22.dp),
        border = if (isFirst) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
        } else {
            null
        },
        colors = CardDefaults.cardColors(
            containerColor = if (isFirst) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(horizontal = 10.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            RankMedallion(rank = rank)
            Spacer(Modifier.height(8.dp))
            // Strict 2:3 portrait cover ratio — never distorted!
            BookCoverArt(
                title = item.book.title,
                author = item.book.author,
                coverUrl = item.book.coverUrlOverride,
                isbn = item.book.isbn,
                compact = true,
                modifier = Modifier
                    .height(114.dp)
                    .aspectRatio(2f / 3f),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = item.book.title,
                style = MaterialTheme.typography.titleSmall,
                color = if (isFirst) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "${item.book.rating.roundToInt()}",
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFeatureSettings = "tnum",
                ),
                fontWeight = FontWeight.Bold,
                color = if (isFirst) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun HorizontalPodiumCard(
    item: RankedShelfItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rank = item.rank ?: 1
    val isFirst = rank == 1
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(22.dp),
        border = if (isFirst) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
        } else {
            null
        },
        colors = CardDefaults.cardColors(
            containerColor = if (isFirst) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Strict 2:3 portrait cover on the left (68dp x 102dp)
            BookCoverArt(
                title = item.book.title,
                author = item.book.author,
                coverUrl = item.book.coverUrlOverride,
                isbn = item.book.isbn,
                compact = true,
                modifier = Modifier
                    .width(68.dp)
                    .aspectRatio(2f / 3f),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                RankMedallion(rank = rank)
                Column {
                    Text(
                        text = item.book.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (isFirst) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = item.book.author,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isFirst) {
                            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = stringResource(R.string.detail_elo, item.book.rating.roundToInt()),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFeatureSettings = "tnum",
                    ),
                    fontWeight = FontWeight.Bold,
                    color = if (isFirst) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RankMedallion(rank: Int) {
    val bg = when (rank) {
        1 -> MaterialTheme.colorScheme.primary
        2 -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.tertiary
    }
    val fg = when (rank) {
        1 -> MaterialTheme.colorScheme.onPrimary
        2 -> MaterialTheme.colorScheme.onSecondary
        else -> MaterialTheme.colorScheme.onTertiary
    }
    val shape = when (rank) {
        1 -> MaterialShapes.SoftBurst.toShape()
        2 -> MaterialShapes.Cookie9Sided.toShape()
        else -> MaterialShapes.Sunny.toShape()
    }
    Surface(
        shape = shape,
        color = bg,
        modifier = Modifier.size(if (rank == 1) 36.dp else 32.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.shelf_rank_badge, rank),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFeatureSettings = "tnum",
                ),
                fontWeight = FontWeight.ExtraBold,
                color = fg,
            )
        }
    }
}
