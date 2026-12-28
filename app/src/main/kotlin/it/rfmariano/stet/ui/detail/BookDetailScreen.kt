package it.rfmariano.stet.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.unit.dp
import it.rfmariano.stet.R
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.ReadingStatus
import it.rfmariano.stet.ui.components.BookCoverArt
import it.rfmariano.stet.ui.components.EditorialTierBadge
import it.rfmariano.stet.ui.components.PlayBooksPreviewButton
import it.rfmariano.stet.ui.components.StetSectionCard
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BookDetailScreen(
    uiState: BookDetailUiState,
    onBack: () -> Unit,
    onQuickPlace: (String) -> Unit,
    onStatusChange: (ReadingStatus) -> Unit,
    onSaveNotes: (String) -> Unit,
    onOpenPlayPreview: (Book) -> Unit,
    onDeleteBook: () -> Unit,
) {
    val book = uiState.book
    var showDeleteDialog by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.detail_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
                actions = {
                    if (book != null) {
                        IconButton(onClick = { showDeleteDialog = true }) {
                            Icon(
                                imageVector = Icons.Rounded.Delete,
                                contentDescription = stringResource(R.string.detail_delete),
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        if (book == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.shelf_no_matches))
            }
            return@Scaffold
        }

        var notesDraft by rememberSaveable(book.id, book.notes) { mutableStateOf(book.notes) }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                BookCoverArt(
                    title = book.title,
                    author = book.author,
                    coverUrl = book.coverUrlOverride,
                    isbn = book.isbn,
                    compact = false,
                    modifier = Modifier
                        .width(110.dp)
                        .aspectRatio(2f / 3f),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = book.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = book.author,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (book.firstPublishYear > 0) {
                        Text(
                            text = "${book.firstPublishYear}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    if (uiState.tier != null) {
                        EditorialTierBadge(tier = uiState.tier)
                    }
                    if (uiState.rank != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "#${uiState.rank} / ${uiState.totalRead} · " +
                                stringResource(R.string.detail_elo, book.rating.roundToInt()),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (book.comparisonCount > 0) {
                        Text(
                            text = stringResource(R.string.detail_duel_record, book.wins, book.losses, book.ties),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (book.status == ReadingStatus.READ && uiState.totalRead >= 2) {
                Button(
                    onClick = { onQuickPlace(book.id) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.FlashOn, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.detail_quick_place))
                }
            }

            StetSectionCard(title = stringResource(R.string.detail_status)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ReadingStatus.entries.forEach { st ->
                        FilterChip(
                            selected = book.status == st,
                            onClick = { onStatusChange(st) },
                            label = { Text(stringResource(statusLabelRes(st))) },
                        )
                    }
                }
            }

            StetSectionCard(title = stringResource(R.string.detail_notes)) {
                if (book.review.isNotBlank()) {
                    Text(
                        text = book.review,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                }
                OutlinedTextField(
                    value = notesDraft,
                    onValueChange = { notesDraft = it },
                    placeholder = { Text(stringResource(R.string.detail_notes_hint)) },
                    minLines = 3,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { onSaveNotes(notesDraft) },
                    enabled = notesDraft.trim() != book.notes.trim(),
                ) {
                    Text(stringResource(R.string.detail_save_notes))
                }
            }

            PlayBooksPreviewButton(
                label = stringResource(R.string.detail_play_preview),
                onClick = { onOpenPlayPreview(book) },
            )
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(stringResource(R.string.detail_delete_confirm_title)) },
            text = { Text(stringResource(R.string.detail_delete_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        onDeleteBook()
                    },
                ) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

private fun statusLabelRes(status: ReadingStatus): Int = when (status) {
    ReadingStatus.READ -> R.string.status_read
    ReadingStatus.CURRENTLY_READING -> R.string.status_reading
    ReadingStatus.TO_READ -> R.string.status_to_read
    ReadingStatus.DID_NOT_FINISH -> R.string.status_dnf
}
