package it.rfmariano.stet.ui.shelf

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import it.rfmariano.stet.R
import it.rfmariano.stet.model.ReadingStatus
import it.rfmariano.stet.model.ShelfSort
import it.rfmariano.stet.ui.components.BookCoverArt
import it.rfmariano.stet.ui.components.EditorialTierBadge
import it.rfmariano.stet.ui.components.ReadingStatusBadge
import kotlin.math.roundToInt

@Composable
fun ShelfScreen(
    uiState: ShelfUiState,
    onSearchQueryChange: (String) -> Unit,
    onStatusFilterChange: (ReadingStatus?) -> Unit,
    onSortChange: (ShelfSort) -> Unit,
    onBookClick: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenImportSheet: () -> Unit,
    onOpenAddBookSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var searchText by rememberSaveable { mutableStateOf(uiState.searchQuery) }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            ShelfHeader(
                sort = uiState.sort,
                onSortChange = onSortChange,
                onOpenSettings = onOpenSettings,
            )

            if (!uiState.isLoaded) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            } else if (uiState.totalBookCount == 0) {
                EmptyLibraryView(
                    onImportStoryGraph = onOpenImportSheet,
                    onAddManualBook = onOpenAddBookSheet,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 4.dp,
                        bottom = 88.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item(key = "search") {
                        OutlinedTextField(
                            value = searchText,
                            onValueChange = { next ->
                                searchText = next
                                onSearchQueryChange(next)
                            },
                            placeholder = { Text(stringResource(R.string.shelf_search_hint)) },
                            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                            trailingIcon = {
                                if (searchText.isNotEmpty()) {
                                    IconButton(
                                        onClick = {
                                            searchText = ""
                                            onSearchQueryChange("")
                                        },
                                    ) {
                                        Icon(
                                            Icons.Rounded.Close,
                                            contentDescription = stringResource(R.string.cd_clear_search),
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    item(key = "status-chips") {
                        StatusFilterRow(
                            selected = uiState.selectedStatus,
                            counts = uiState.statusCounts,
                            total = uiState.totalBookCount,
                            onSelect = onStatusFilterChange,
                        )
                    }

                    if (uiState.podiumBooks.isNotEmpty()) {
                        item(key = "podium") {
                            PodiumSection(
                                podiumBooks = uiState.podiumBooks,
                                onBookClick = onBookClick,
                                modifier = Modifier.padding(vertical = 4.dp),
                            )
                        }
                    }

                    if (uiState.filteredItems.isEmpty() && uiState.podiumBooks.isEmpty()) {
                        item(key = "no-matches") {
                            Text(
                                text = stringResource(R.string.shelf_no_matches),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 32.dp),
                            )
                        }
                    } else if (uiState.filteredItems.isNotEmpty()) {
                        items(
                            items = uiState.filteredItems,
                            key = { it.book.id },
                        ) { item ->
                            ShelfBookRow(
                                item = item,
                                onClick = { onBookClick(item.book.id) },
                            )
                        }
                    }
                }
            }
        }

        if (uiState.isLoaded && uiState.totalBookCount > 0) {
            FloatingActionButton(
                onClick = onOpenAddBookSheet,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = stringResource(R.string.cd_add_book),
                )
            }
        }
    }
}

@Composable
private fun ShelfHeader(
    sort: ShelfSort,
    onSortChange: (ShelfSort) -> Unit,
    onOpenSettings: () -> Unit,
) {
    var sortMenuOpen by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.shelf_title),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Box {
            IconButton(onClick = { sortMenuOpen = true }) {
                Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = null)
            }
            DropdownMenu(
                expanded = sortMenuOpen,
                onDismissRequest = { sortMenuOpen = false },
            ) {
                ShelfSort.entries.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(sortLabelRes(option)),
                                fontWeight = if (option == sort) FontWeight.Bold else FontWeight.Normal,
                            )
                        },
                        onClick = {
                            sortMenuOpen = false
                            onSortChange(option)
                        },
                    )
                }
            }
        }
        IconButton(onClick = onOpenSettings) {
            Icon(
                imageVector = Icons.Rounded.Settings,
                contentDescription = stringResource(R.string.cd_settings),
            )
        }
    }
}

@Composable
private fun StatusFilterRow(
    selected: ReadingStatus?,
    counts: Map<ReadingStatus, Int>,
    total: Int,
    onSelect: (ReadingStatus?) -> Unit,
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            FilterChip(
                selected = selected == null,
                onClick = { onSelect(null) },
                label = { Text("${stringResource(R.string.status_all)} ($total)") },
            )
        }
        item {
            FilterChip(
                selected = selected == ReadingStatus.READ,
                onClick = { onSelect(ReadingStatus.READ) },
                label = { Text("${stringResource(R.string.status_read)} (${counts[ReadingStatus.READ] ?: 0})") },
            )
        }
        item {
            FilterChip(
                selected = selected == ReadingStatus.CURRENTLY_READING,
                onClick = { onSelect(ReadingStatus.CURRENTLY_READING) },
                label = {
                    Text("${stringResource(R.string.status_reading)} (${counts[ReadingStatus.CURRENTLY_READING] ?: 0})")
                },
            )
        }
        item {
            FilterChip(
                selected = selected == ReadingStatus.TO_READ,
                onClick = { onSelect(ReadingStatus.TO_READ) },
                label = { Text("${stringResource(R.string.status_to_read)} (${counts[ReadingStatus.TO_READ] ?: 0})") },
            )
        }
        item {
            FilterChip(
                selected = selected == ReadingStatus.DID_NOT_FINISH,
                onClick = { onSelect(ReadingStatus.DID_NOT_FINISH) },
                label = { Text("${stringResource(R.string.status_dnf)} (${counts[ReadingStatus.DID_NOT_FINISH] ?: 0})") },
            )
        }
    }
}

@Composable
private fun ShelfBookRow(
    item: RankedShelfItem,
    onClick: () -> Unit,
) {
    val book = item.book
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BookCoverArt(
                title = book.title,
                author = book.author,
                coverUrl = book.coverUrlOverride,
                isbn = book.isbn,
                compact = true,
                modifier = Modifier
                    .width(48.dp)
                    .aspectRatio(2f / 3f),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = book.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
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
                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (item.tier != null) {
                        EditorialTierBadge(tier = item.tier)
                    } else {
                        ReadingStatusBadge(status = book.status)
                    }
                    if (book.comparisonCount > 0) {
                        Text(
                            text = stringResource(R.string.shelf_duels_count, book.comparisonCount),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (item.rank != null) {
                Column(
                    horizontalAlignment = Alignment.End,
                    modifier = Modifier.padding(start = 8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.shelf_rank_badge, item.rank),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "${book.rating.roundToInt()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun sortLabelRes(sort: ShelfSort): Int = when (sort) {
    ShelfSort.RANK -> R.string.sort_rank
    ShelfSort.RECENTLY_READ -> R.string.sort_recent
    ShelfSort.TITLE -> R.string.sort_title
    ShelfSort.AUTHOR -> R.string.sort_author
    ShelfSort.NEWEST_ADDED -> R.string.sort_added
}
