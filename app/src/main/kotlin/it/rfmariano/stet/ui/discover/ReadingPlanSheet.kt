package it.rfmariano.stet.ui.discover

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import it.rfmariano.stet.R
import it.rfmariano.stet.model.ReadingPlan
import it.rfmariano.stet.model.ReadingPlanConfig
import it.rfmariano.stet.model.ReadingPlanItem
import it.rfmariano.stet.ui.components.BookCoverArt
import it.rfmariano.stet.ui.components.SheetActionFooter
import it.rfmariano.stet.ui.components.StetSwitchRow
import it.rfmariano.stet.ui.components.groupedItemShape
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ReadingPlanSheet(
    config: ReadingPlanConfig,
    plan: ReadingPlan?,
    onConfigChange: ((ReadingPlanConfig) -> ReadingPlanConfig) -> Unit,
    onRegenerate: () -> Unit,
    onSaveAllToTbr: (List<ReadingPlanItem>) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val countSliderState = rememberSliderState(
        value = config.count.toFloat(),
        steps = 8,
        trackRange = 3f..12f,
    )
    val ratioSliderState = rememberSliderState(
        value = config.targetFictionRatio.toFloat(),
        steps = 0,
        trackRange = 0f..1f,
    )

    LaunchedEffect(config.count) {
        if (countSliderState.value.roundToInt() != config.count) {
            countSliderState.value = config.count.toFloat()
        }
    }
    LaunchedEffect(config.targetFictionRatio) {
        val target = config.targetFictionRatio.toFloat()
        if (abs(ratioSliderState.value - target) > 0.01f) {
            ratioSliderState.value = target
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.plan_title),
                style = MaterialTheme.typography.headlineSmall,
            )

            Text(
                text = stringResource(R.string.plan_books_count, config.count),
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            )
            Slider(
                state = countSliderState,
                onValueChange = { v ->
                    countSliderState.value = v
                    onConfigChange { it.copy(count = v.roundToInt().coerceIn(3, 12)) }
                },
            )

            Text(
                text = stringResource(R.string.plan_fiction_ratio, (config.targetFictionRatio * 100).roundToInt()),
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            )
            Slider(
                state = ratioSliderState,
                onValueChange = { v ->
                    ratioSliderState.value = v
                    onConfigChange { it.copy(targetFictionRatio = v.toDouble()) }
                },
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    StetSwitchRow(
                        label = stringResource(R.string.plan_include_tbr),
                        checked = config.includeTbr,
                        onCheckedChange = { checked -> onConfigChange { it.copy(includeTbr = checked) } },
                    )
                    StetSwitchRow(
                        label = stringResource(R.string.plan_series_guard),
                        checked = config.enforceSeriesOrder,
                        onCheckedChange = { checked -> onConfigChange { it.copy(enforceSeriesOrder = checked) } },
                    )
                    StetSwitchRow(
                        label = stringResource(R.string.plan_diverse_countries),
                        checked = config.preferDiverseCountries && config.preferDiverseEras,
                        onCheckedChange = { checked ->
                            onConfigChange { it.copy(preferDiverseCountries = checked, preferDiverseEras = checked) }
                        },
                    )
                }
            }

            if (plan == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ContainedLoadingIndicator(modifier = Modifier.size(44.dp))
                }
            } else if (plan.items.isNotEmpty()) {
                Text(
                    text = stringResource(
                        R.string.plan_summary,
                        plan.fictionCount,
                        plan.nonFictionCount,
                        plan.tbrCount,
                        plan.awardWinnerCount,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    plan.items.forEachIndexed { idx, item ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = groupedItemShape(index = idx, count = plan.items.size),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                BookCoverArt(
                                    title = item.title,
                                    author = item.author,
                                    coverUrl = item.coverUrl,
                                    isbn = item.isbn,
                                    compact = true,
                                    modifier = Modifier
                                        .width(42.dp)
                                        .aspectRatio(2f / 3f),
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${idx + 1}. ${item.title}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = item.author,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (item.isFromTbr) {
                                        Spacer(Modifier.height(4.dp))
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                        ) {
                                            Text(
                                                text = stringResource(R.string.plan_tbr_badge),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            SheetActionFooter(
                primaryLabel = stringResource(R.string.plan_add_all_tbr),
                onPrimary = {
                    val items = plan?.items.orEmpty()
                    onSaveAllToTbr(items)
                },
                primaryEnabled = plan?.items?.any { !it.isFromTbr } == true,
                secondaryLabel = stringResource(R.string.plan_regenerate),
                onSecondary = onRegenerate,
            )
        }
    }
}
