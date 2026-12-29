package it.rfmariano.stet.ui.modals

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import it.rfmariano.stet.R
import it.rfmariano.stet.model.BookSearchResult
import it.rfmariano.stet.model.ReadingStatus
import it.rfmariano.stet.ui.components.SheetActionFooter
import it.rfmariano.stet.ui.components.groupedItemShape
import it.rfmariano.stet.ui.components.readingStatusLabelRes
import it.rfmariano.stet.ui.shelf.OnlineSearchStatus
import it.rfmariano.stet.ui.theme.StetIcons

/**
 * Add Book modal sheet using `rememberSaveable` for all fields so device rotation preserves input.
 */
@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalLayoutApi::class,
    ExperimentalMaterial3ExpressiveApi::class,
)
@Composable
fun AddBookSheet(
    searchResults: List<BookSearchResult>,
    isSearching: Boolean,
    searchStatus: OnlineSearchStatus = OnlineSearchStatus.IDLE,
    onSearchOnline: (String) -> Unit,
    onAddBook: (title: String, author: String, isbn: String, status: ReadingStatus, coverUrl: String, workKey: String, year: Int, tags: List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableStateOf("") }
    var isbn by rememberSaveable { mutableStateOf("") }
    var coverUrl by rememberSaveable { mutableStateOf("") }
    var workKey by rememberSaveable { mutableStateOf("") }
    var year by rememberSaveable { mutableIntStateOf(0) }
    var tagsCsv by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf(ReadingStatus.READ) }

    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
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
                text = stringResource(R.string.modal_add_book_title),
                style = MaterialTheme.typography.headlineSmall,
            )

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(stringResource(R.string.modal_add_search_hint)) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearchOnline(searchQuery) }),
                trailingIcon = {
                    if (isSearching) {
                        LoadingIndicator(modifier = Modifier.size(22.dp))
                    } else {
                        IconButton(onClick = { onSearchOnline(searchQuery) }) {
                            Icon(
                                imageVector = StetIcons.Search,
                                contentDescription = stringResource(R.string.cd_search),
                            )
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            when (searchStatus) {
                OnlineSearchStatus.OFFLINE_ONLY -> {
                    Text(
                        text = stringResource(R.string.modal_add_search_offline),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OnlineSearchStatus.FAILED -> {
                    Text(
                        text = stringResource(R.string.modal_add_search_failed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                OnlineSearchStatus.NO_RESULTS -> {
                    Text(
                        text = stringResource(R.string.modal_add_search_no_results),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> Unit
            }

            if (searchResults.isNotEmpty()) {
                val topResults = searchResults.take(5)
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    topResults.forEachIndexed { idx, result ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    title = result.title
                                    author = result.author
                                    isbn = result.isbn
                                    coverUrl = result.coverUrl
                                    workKey = result.workKey
                                    year = result.firstPublishYear
                                    tagsCsv = result.tags.joinToString(",")
                                },
                            shape = groupedItemShape(index = idx, count = topResults.size, outerRadius = 16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = result.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = result.author,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (result.firstPublishYear > 0) {
                                    Text(
                                        text = "${result.firstPublishYear}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(2.dp))
            OutlinedTextField(
                value = title,
                onValueChange = {
                    title = it
                    coverUrl = ""
                    workKey = ""
                    year = 0
                    tagsCsv = ""
                },
                label = { Text(stringResource(R.string.modal_add_title_label)) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = author,
                onValueChange = {
                    author = it
                    coverUrl = ""
                    workKey = ""
                    year = 0
                    tagsCsv = ""
                },
                label = { Text(stringResource(R.string.modal_add_author_label)) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = isbn,
                onValueChange = { isbn = it },
                label = { Text(stringResource(R.string.modal_add_isbn_label)) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ReadingStatus.entries.forEach { st ->
                    FilterChip(
                        selected = status == st,
                        onClick = { status = st },
                        label = { Text(stringResource(readingStatusLabelRes(st))) },
                    )
                }
            }

            SheetActionFooter(
                primaryLabel = stringResource(R.string.action_save),
                onPrimary = {
                    val tags = tagsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    onAddBook(title, author, isbn, status, coverUrl, workKey, year, tags)
                },
                primaryEnabled = title.isNotBlank() && author.isNotBlank(),
                secondaryLabel = stringResource(R.string.action_cancel),
                onSecondary = onDismiss,
            )
        }
    }
}
