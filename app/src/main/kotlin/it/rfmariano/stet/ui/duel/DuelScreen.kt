package it.rfmariano.stet.ui.duel

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import it.rfmariano.stet.R
import it.rfmariano.stet.domain.ranking.PairwiseRankingEngine
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.ComparisonOutcome
import it.rfmariano.stet.ui.components.BookCoverArt
import it.rfmariano.stet.ui.components.EditorialTierBadge
import it.rfmariano.stet.ui.components.groupedItemShape
import it.rfmariano.stet.ui.theme.StetIcons
import kotlin.math.roundToInt

/**
 * Pairwise Arena screen.
 *
 * Fixes Landscape Bug #1:
 * - Wide contender `Row` has `Modifier.height(IntrinsicSize.Max)` and both `ContenderCard`s use
 *   `Modifier.weight(1f).fillMaxHeight()` with fixed 2:3 cover dimensions & `Spacer(weight(1f))`
 *   above the footer row so both cards always match heights identically.
 * - `HorizontalFloatingToolbar` (`Undo | Too Close | Skip`) is docked in a dedicated non-overlapping
 *   bottom slot of the outer `Column` below `Modifier.weight(1f)` content (never overlays cards!).
 * - On compact-height viewports (`maxHeight < 480.dp`), collapses title + mode toggle into a
 *   single top row so cards have maximum breathing room.
 * - `AnimatedContent` reads strictly from its `targetState` lambda parameter and uses M3E spring motion.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DuelScreen(
    uiState: DuelUiState,
    onModeChange: (DuelMode) -> Unit,
    onStartQuickPlace: (String) -> Unit,
    onChoose: (ComparisonOutcome) -> Unit,
    onUndo: () -> Unit,
    onSkip: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    val scaleSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val effectsSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val compactHeight = maxHeight < 480.dp
        val wideLayout = maxWidth >= 560.dp

        Column(modifier = Modifier.fillMaxSize()) {
            // Header + Mode toggle (collapsed into one row on compact-height landscape!)
            DuelHeader(
                mode = uiState.mode,
                compactHeight = compactHeight,
                onModeChange = onModeChange,
                onOpenSettings = onOpenSettings,
            )

            if (uiState.readCount < 2) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = stringResource(R.string.duel_need_two_title),
                            style = MaterialTheme.typography.headlineSmall,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.duel_need_two_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else if (uiState.mode == DuelMode.QUICK_PLACE && uiState.quickPlaceState == null) {
                QuickPlacePickerList(
                    books = uiState.quickPlaceCandidates,
                    rankByBookId = uiState.rankByBookId,
                    onPick = onStartQuickPlace,
                    modifier = Modifier.weight(1f),
                )
                if (uiState.canUndo) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        HorizontalFloatingToolbar(
                            expanded = true,
                            colors = FloatingToolbarDefaults.vibrantFloatingToolbarColors(),
                        ) {
                            TextButton(
                                onClick = onUndo,
                                shapes = ButtonDefaults.shapes(),
                                colors = ButtonDefaults.textButtonColors(
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                            ) {
                                Icon(StetIcons.Undo, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.duel_action_undo))
                            }
                        }
                    }
                }
            } else if (uiState.bookA != null && uiState.bookB != null) {
                val pairState = DuelPairSnapshot(
                    bookA = uiState.bookA,
                    rankA = uiState.rankByBookId[uiState.bookA.id],
                    bookB = uiState.bookB,
                    rankB = uiState.rankByBookId[uiState.bookB.id],
                )
                val qp = uiState.quickPlaceState

                // Scrollable arena content takes all available space ABOVE the non-overlapping toolbar!
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = if (compactHeight) 4.dp else 10.dp),
                    verticalArrangement = if (wideLayout && !compactHeight) Arrangement.Center else Arrangement.Top,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = if (qp != null) {
                            stringResource(
                                R.string.duel_quick_place_progress,
                                pairState.bookA.title,
                                qp.step,
                                qp.maxSteps.coerceAtLeast(1),
                            )
                        } else {
                            stringResource(R.string.duel_prompt)
                        },
                        style = if (compactHeight) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(if (compactHeight) 8.dp else 14.dp))

                    AnimatedContent(
                        targetState = pairState,
                        transitionSpec = {
                            (slideInHorizontally(animationSpec = spatialSpec) { it / 6 } +
                                scaleIn(initialScale = 0.96f, animationSpec = scaleSpec) +
                                fadeIn(animationSpec = effectsSpec))
                                .togetherWith(
                                    slideOutHorizontally(animationSpec = spatialSpec) { -it / 6 } +
                                        scaleOut(targetScale = 0.96f, animationSpec = scaleSpec) +
                                        fadeOut(animationSpec = effectsSpec),
                                )
                        },
                        label = "duel-pair",
                    ) { target ->
                        if (wideLayout) {
                            Row(
                                modifier = Modifier
                                    .widthIn(max = 960.dp)
                                    .fillMaxWidth()
                                    .height(IntrinsicSize.Max),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ContenderCard(
                                    book = target.bookA,
                                    rank = target.rankA,
                                    compact = compactHeight,
                                    onClick = { onChoose(ComparisonOutcome.BOOK_A) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight(),
                                )
                                ContenderCard(
                                    book = target.bookB,
                                    rank = target.rankB,
                                    compact = compactHeight,
                                    onClick = { onChoose(ComparisonOutcome.BOOK_B) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight(),
                                )
                            }
                        } else {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ContenderCard(
                                    book = target.bookA,
                                    rank = target.rankA,
                                    compact = false,
                                    onClick = { onChoose(ComparisonOutcome.BOOK_A) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                ContenderCard(
                                    book = target.bookB,
                                    rank = target.rankB,
                                    compact = false,
                                    onClick = { onChoose(ComparisonOutcome.BOOK_B) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }

                // Non-overlapping M3E HorizontalFloatingToolbar below arena content
                DuelActionBar(
                    canUndo = uiState.canUndo,
                    onUndo = onUndo,
                    onTie = { onChoose(ComparisonOutcome.TIE) },
                    onSkip = onSkip,
                    compact = compactHeight,
                )
            }
        }
    }
}

@Composable
private fun DuelHeader(
    mode: DuelMode,
    compactHeight: Boolean,
    onModeChange: (DuelMode) -> Unit,
    onOpenSettings: () -> Unit,
) {
    if (compactHeight) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.duel_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            DuelModeToggle(
                mode = mode,
                onModeChange = onModeChange,
                modifier = Modifier.width(280.dp),
            )
            IconButton(onClick = onOpenSettings) {
                Icon(StetIcons.Settings, contentDescription = stringResource(R.string.cd_settings))
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.duel_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onOpenSettings) {
                    Icon(StetIcons.Settings, contentDescription = stringResource(R.string.cd_settings))
                }
            }
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                DuelModeToggle(
                    mode = mode,
                    onModeChange = onModeChange,
                    modifier = Modifier
                        .widthIn(max = 480.dp)
                        .fillMaxWidth(),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DuelModeToggle(
    mode: DuelMode,
    onModeChange: (DuelMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val swissLabel = stringResource(R.string.duel_mode_swiss)
    val quickPlaceLabel = stringResource(R.string.duel_mode_quick_place)
    val swissInteraction = remember { MutableInteractionSource() }
    val quickPlaceInteraction = remember { MutableInteractionSource() }
    val colors = ToggleButtonDefaults.colors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        checkedContainerColor = MaterialTheme.colorScheme.primary,
        checkedContentColor = MaterialTheme.colorScheme.onPrimary,
    )

    ButtonGroup(
        overflowIndicator = { menuState ->
            ButtonGroupDefaults.OverflowIndicator(menuState = menuState)
        },
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        customItem(
            buttonGroupContent = {
                ToggleButton(
                    checked = mode == DuelMode.SWISS,
                    onCheckedChange = { onModeChange(DuelMode.SWISS) },
                    shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                    colors = colors,
                    interactionSource = swissInteraction,
                    modifier = Modifier
                        .weight(1f)
                        .animateWidth(swissInteraction)
                        .semantics { role = Role.RadioButton },
                ) {
                    Text(swissLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            menuContent = { state ->
                DropdownMenuItem(
                    text = { Text(swissLabel) },
                    onClick = {
                        onModeChange(DuelMode.SWISS)
                        state.dismiss()
                    },
                )
            },
        )
        customItem(
            buttonGroupContent = {
                ToggleButton(
                    checked = mode == DuelMode.QUICK_PLACE,
                    onCheckedChange = { onModeChange(DuelMode.QUICK_PLACE) },
                    shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                    colors = colors,
                    interactionSource = quickPlaceInteraction,
                    modifier = Modifier
                        .weight(1f)
                        .animateWidth(quickPlaceInteraction)
                        .semantics { role = Role.RadioButton },
                ) {
                    Text(quickPlaceLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            menuContent = { state ->
                DropdownMenuItem(
                    text = { Text(quickPlaceLabel) },
                    onClick = {
                        onModeChange(DuelMode.QUICK_PLACE)
                        state.dismiss()
                    },
                )
            },
        )
    }
}

@Composable
private fun ContenderCard(
    book: Book,
    rank: Int?,
    compact: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(if (compact) 12.dp else 16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Fixed 2:3 cover dimensions so cards match height cleanly
            BookCoverArt(
                title = book.title,
                author = book.author,
                coverUrl = book.coverUrlOverride,
                isbn = book.isbn,
                compact = compact,
                modifier = Modifier
                    .width(if (compact) 74.dp else 88.dp)
                    .aspectRatio(2f / 3f),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                Text(
                    text = book.title,
                    style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = book.author,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    EditorialTierBadge(tier = PairwiseRankingEngine.tierFor(book))
                    if (rank != null) {
                        Text(
                            text = "${stringResource(R.string.shelf_rank_badge, rank)} · ${book.rating.roundToInt()}",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontFeatureSettings = "tnum",
                            ),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DuelActionBar(
    canUndo: Boolean,
    onUndo: () -> Unit,
    onTie: () -> Unit,
    onSkip: () -> Unit,
    compact: Boolean,
) {
    val actionColors = ButtonDefaults.textButtonColors(
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        disabledContentColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.38f),
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = if (compact) 6.dp else 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        HorizontalFloatingToolbar(
            expanded = true,
            colors = FloatingToolbarDefaults.vibrantFloatingToolbarColors(),
            contentPadding = FloatingToolbarDefaults.ContentPadding,
        ) {
            TextButton(
                onClick = onUndo,
                enabled = canUndo,
                shapes = ButtonDefaults.shapes(),
                colors = actionColors,
            ) {
                Icon(StetIcons.Undo, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.duel_action_undo), maxLines = 1)
            }
            TextButton(
                onClick = onTie,
                shapes = ButtonDefaults.shapes(),
                colors = actionColors,
            ) {
                Icon(StetIcons.Balance, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.duel_action_tie), maxLines = 1)
            }
            TextButton(
                onClick = onSkip,
                shapes = ButtonDefaults.shapes(),
                colors = actionColors,
            ) {
                Icon(StetIcons.SkipNext, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.duel_action_skip), maxLines = 1)
            }
        }
    }
}

@Composable
private fun QuickPlacePickerList(
    books: List<Book>,
    rankByBookId: Map<String, Int>,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        item(key = "qp-header") {
            Text(
                text = stringResource(R.string.duel_quick_place_pick),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        itemsIndexed(books, key = { _, book -> book.id }) { index, book ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(book.id) },
                shape = groupedItemShape(index = index, count = books.size),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = book.title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = book.author,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val r = rankByBookId[book.id]
                    if (r != null) {
                        Text(
                            text = stringResource(R.string.shelf_rank_badge, r),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFeatureSettings = "tnum",
                            ),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

private data class DuelPairSnapshot(
    val bookA: Book,
    val rankA: Int?,
    val bookB: Book,
    val rankB: Int?,
)
