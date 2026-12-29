package it.rfmariano.stet.ui.modals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import it.rfmariano.stet.R
import it.rfmariano.stet.model.ImportPriorMode
import it.rfmariano.stet.ui.components.SheetActionFooter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoryGraphImportSheet(
    onPickCsvFile: (ImportPriorMode) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedPrior by rememberSaveable { mutableStateOf(ImportPriorMode.SOFT_PRIOR) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.modal_import_title),
                style = MaterialTheme.typography.headlineSmall,
            )
            PriorOptionRow(
                label = stringResource(R.string.modal_import_prior_soft),
                selected = selectedPrior == ImportPriorMode.SOFT_PRIOR,
                onClick = { selectedPrior = ImportPriorMode.SOFT_PRIOR },
            )
            PriorOptionRow(
                label = stringResource(R.string.modal_import_prior_fresh),
                selected = selectedPrior == ImportPriorMode.FRESH_SLATE,
                onClick = { selectedPrior = ImportPriorMode.FRESH_SLATE },
            )
            SheetActionFooter(
                primaryLabel = stringResource(R.string.modal_import_pick_file),
                onPrimary = { onPickCsvFile(selectedPrior) },
                secondaryLabel = stringResource(R.string.action_cancel),
                onSecondary = onDismiss,
            )
        }
    }
}

@Composable
private fun PriorOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(8.dp))
        Text(text = label, style = MaterialTheme.typography.bodyLarge)
    }
}
