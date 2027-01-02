package it.rfmariano.stet.ui.discover

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import it.rfmariano.stet.R
import it.rfmariano.stet.domain.discovery.SeriesGuard
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.model.DiscoveryFilter
import it.rfmariano.stet.model.DiscoveryRecommendation
import it.rfmariano.stet.model.TasteProfile
import it.rfmariano.stet.ui.components.BookCoverArt
import it.rfmariano.stet.ui.components.PlayBooksPreviewButton
import it.rfmariano.stet.ui.components.StetSectionCard
import it.rfmariano.stet.ui.localization.DomainStringFormatter
import it.rfmariano.stet.ui.theme.StetIcons
import kotlin.math.floor

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DiscoverScreen(
    uiState: DiscoverUiState,
    onFilterChange: (DiscoveryFilter) -> Unit,
    onRefreshLive: () -> Unit,
    onOpenReadingPlan: () -> Unit,
    onSaveToTbr: (DiscoveryRecommendation) -> Unit,
    onDismiss: (DiscoveryRecommendation) -> Unit,
    onPreview: (DiscoveryRecommendation) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onCoverLoadFailed: (DiscoveryRecommendation) -> Unit = {},
) {
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.discover_title),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onOpenSettings) {
                Icon(StetIcons.Settings, contentDescription = stringResource(R.string.cd_settings))
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "taste-dna") {
                TasteDnaCard(
                    profile = uiState.tasteProfile,
                    liveDiscoveryEnabled = uiState.liveDiscoveryEnabled,
                    isRefreshing = uiState.isRefreshingLive,
                    onOpenReadingPlan = onOpenReadingPlan,
                    onRefreshLive = onRefreshLive,
                )
            }

            item(key = "filters") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(items = DiscoveryFilter.entries, key = { it.name }) { filter ->
                        FilterChip(
                            selected = uiState.selectedFilter == filter,
                            onClick = { onFilterChange(filter) },
                            label = { Text(stringResource(filterLabelRes(filter))) },
                        )
                    }
                }
            }

            if (uiState.isGraphLoading) {
                item(key = "loading") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ContainedLoadingIndicator(modifier = Modifier.size(44.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.discover_graph_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else if (uiState.recommendations.isEmpty()) {
                item(key = "empty") {
                    StetSectionCard {
                        Text(
                            text = stringResource(R.string.discover_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                items(
                    items = uiState.recommendations,
                    key = { it.id },
                ) { rec ->
                    RecommendationCard(
                        rec = rec,
                        onSaveToTbr = { onSaveToTbr(rec) },
                        onDismiss = { onDismiss(rec) },
                        onPreview = { onPreview(rec) },
                        onCoverLoadFailed = { onCoverLoadFailed(rec) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TasteDnaCard(
    profile: TasteProfile,
    liveDiscoveryEnabled: Boolean,
    isRefreshing: Boolean,
    onOpenReadingPlan: () -> Unit,
    onRefreshLive: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = MaterialShapes.Clover4Leaf.toShape(),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = StetIcons.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.discover_taste_dna),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            val resources = LocalResources.current
            val summaryText = remember(resources, profile.summaryDetail, profile.summary) {
                DomainStringFormatter.formatTasteSummary(resources, profile)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = summaryText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (profile.topThemes.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.discover_top_themes),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    profile.topThemes.forEach { theme ->
                        val themeLabel = remember(resources, theme.tag, theme.label) {
                            DomainStringFormatter.formatThemeLabel(resources, theme.tag)
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Text(
                                text = themeLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }

            if (profile.topAuthors.isNotEmpty()) {
                val authorsText = remember(profile.topAuthors) {
                    profile.topAuthors.take(3).joinToString(" · ") { it.author }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "${stringResource(R.string.discover_top_authors)}: $authorsText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (profile.dislikedSignals.isNotEmpty()) {
                val dislikedText = remember(resources, profile.dislikedSignals) {
                    profile.dislikedSignals.take(3).joinToString(" · ") { sig ->
                        DomainStringFormatter.formatDislikedSignal(resources, sig)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${stringResource(R.string.discover_disliked)}: $dislikedText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(16.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onOpenReadingPlan,
                    shapes = ButtonDefaults.shapes(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Icon(StetIcons.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.discover_plan_cta), maxLines = 1)
                }
                if (liveDiscoveryEnabled) {
                    OutlinedButton(
                        onClick = onRefreshLive,
                        enabled = !isRefreshing,
                        shapes = ButtonDefaults.shapes(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        if (isRefreshing) {
                            LoadingIndicator(modifier = Modifier.size(18.dp))
                        } else {
                            Icon(StetIcons.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.discover_refresh_cta), maxLines = 1)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RecommendationCard(
    rec: DiscoveryRecommendation,
    onSaveToTbr: () -> Unit,
    onDismiss: () -> Unit,
    onPreview: () -> Unit,
    onCoverLoadFailed: () -> Unit,
) {
    val resources = LocalResources.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BookCoverArt(
                    title = rec.title,
                    author = rec.author,
                    coverUrl = rec.coverUrl,
                    isbn = rec.isbn,
                    compact = true,
                    onCoverLoadFailed = onCoverLoadFailed,
                    modifier = Modifier
                        .width(64.dp)
                        .aspectRatio(2f / 3f),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = rec.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = rec.author,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = onDismiss,
                        ) {
                            Icon(
                                imageVector = StetIcons.Close,
                                contentDescription = stringResource(R.string.discover_dismiss),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = stringResource(R.string.discover_match_badge, rec.matchScore),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFeatureSettings = "tnum",
                                ),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            )
                        }
                        val seriesNumber = remember(rec.seriesPosition) {
                            if (rec.seriesPosition <= 0.0) {
                                ""
                            } else if (rec.seriesPosition == floor(rec.seriesPosition)) {
                                rec.seriesPosition.toInt().toString()
                            } else {
                                rec.seriesPosition.toString()
                            }
                        }
                        val isSeriesSameAsTitle = remember(rec.series, rec.title) {
                            rec.series.isNotBlank() &&
                                BookTextMatcher.normalizeTitleKey(rec.series) == BookTextMatcher.normalizeTitleKey(rec.title)
                        }
                        val seriesBadge = when {
                            rec.series.isBlank() -> ""
                            isSeriesSameAsTitle && seriesNumber.isNotEmpty() ->
                                stringResource(R.string.discover_series_book_number, seriesNumber)
                            isSeriesSameAsTitle -> ""
                            else -> SeriesGuard.formatBadge(rec.series, rec.seriesPosition)
                        }
                        if (seriesBadge.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                            ) {
                                Text(
                                    text = seriesBadge,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    val localizedReason = remember(resources, rec.reasonSpec, rec.reason) {
                        DomainStringFormatter.formatReason(resources, rec)
                    }
                    if (localizedReason.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = localizedReason,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayBooksPreviewButton(
                    label = stringResource(R.string.discover_preview),
                    onClick = onPreview,
                )
                OutlinedButton(
                    onClick = onSaveToTbr,
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Icon(StetIcons.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.discover_add_tbr))
                }
            }
        }
    }
}

private fun filterLabelRes(filter: DiscoveryFilter): Int = when (filter) {
    DiscoveryFilter.ALL -> R.string.filter_all
    DiscoveryFilter.FICTION -> R.string.filter_fiction
    DiscoveryFilter.NON_FICTION -> R.string.filter_non_fiction
    DiscoveryFilter.NEW_AUTHORS -> R.string.filter_new_authors
    DiscoveryFilter.AWARD_WINNERS -> R.string.filter_award_winners
    DiscoveryFilter.CLASSICS -> R.string.filter_classics
    DiscoveryFilter.SERIES_NEXT -> R.string.filter_series_next
}
