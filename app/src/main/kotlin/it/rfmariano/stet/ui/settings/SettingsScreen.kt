package it.rfmariano.stet.ui.settings

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import it.rfmariano.stet.BuildConfig
import it.rfmariano.stet.R
import it.rfmariano.stet.model.AppSettings
import it.rfmariano.stet.model.BookSourcePreference
import it.rfmariano.stet.model.ThemeMode
import it.rfmariano.stet.ui.components.StetSectionCard
import it.rfmariano.stet.ui.components.StetSwitchRow
import it.rfmariano.stet.ui.components.groupedItemShape
import it.rfmariano.stet.ui.theme.StetIcons

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalLayoutApi::class,
    ExperimentalMaterial3ExpressiveApi::class,
)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    hasLibraryData: Boolean,
    isSyncingCovers: Boolean,
    isTestingKey: Boolean,
    backupTransferMode: BackupTransferMode,
    isImportingCsv: Boolean,
    onBack: () -> Unit,
    onOpenImportSheet: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onSyncMissingCovers: () -> Unit,
    onSearchSourceChange: (BookSourcePreference) -> Unit,
    onCoverSourceChange: (BookSourcePreference) -> Unit,
    onGoogleBooksKeySave: (String) -> Unit,
    onTestGoogleBooksKey: (String) -> Unit,
    onLiveDiscoveryToggle: (Boolean) -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onDynamicColorToggle: (Boolean) -> Unit,
    onLoadDemoShelf: () -> Unit,
    onClearLibrary: () -> Unit,
) {
    var keyDraft by rememberSaveable(settings.googleBooksApiKey) { mutableStateOf(settings.googleBooksApiKey) }
    var showRestoreConfirm by rememberSaveable { mutableStateOf(false) }
    var showClearConfirm by rememberSaveable { mutableStateOf(false) }
    val isTransferringBackup = backupTransferMode != BackupTransferMode.IDLE
    val isOfflineAll = settings.searchSource == BookSourcePreference.NONE &&
        settings.coverSource == BookSourcePreference.NONE

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = StetIcons.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        val sectionCount = if (BuildConfig.DEBUG) 4 else 3
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            StetSectionCard(
                title = stringResource(R.string.settings_library_section),
                shape = groupedItemShape(index = 0, count = sectionCount, outerRadius = 24.dp, innerRadius = 6.dp),
            ) {
                Button(
                    onClick = onOpenImportSheet,
                    enabled = !isImportingCsv,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isImportingCsv) {
                        LoadingIndicator(modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.settings_import_csv))
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onExportBackup,
                    enabled = !isTransferringBackup,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (backupTransferMode == BackupTransferMode.EXPORTING) {
                        LoadingIndicator(modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.settings_export_backup))
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = {
                        if (hasLibraryData) {
                            showRestoreConfirm = true
                        } else {
                            onImportBackup()
                        }
                    },
                    enabled = !isTransferringBackup,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (backupTransferMode == BackupTransferMode.IMPORTING) {
                        LoadingIndicator(modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.settings_import_backup))
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onSyncMissingCovers,
                    enabled = !isSyncingCovers && settings.coverSource != BookSourcePreference.NONE,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isSyncingCovers) {
                        LoadingIndicator(modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.settings_sync_covers))
                }
            }

            StetSectionCard(
                title = stringResource(R.string.settings_sources_section),
                shape = groupedItemShape(index = 1, count = sectionCount, outerRadius = 24.dp, innerRadius = 6.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_search_source),
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(Modifier.height(6.dp))
                SourceChipRow(
                    selected = settings.searchSource,
                    onSelect = onSearchSourceChange,
                )

                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.settings_cover_source),
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(Modifier.height(6.dp))
                SourceChipRow(
                    selected = settings.coverSource,
                    onSelect = onCoverSourceChange,
                )

                Spacer(Modifier.height(12.dp))
                StetSwitchRow(
                    label = stringResource(R.string.settings_live_discovery),
                    checked = settings.liveDiscoveryEnabled,
                    onCheckedChange = onLiveDiscoveryToggle,
                )

                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = keyDraft,
                    onValueChange = { keyDraft = it },
                    label = { Text(stringResource(R.string.settings_google_key)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onGoogleBooksKeySave(keyDraft) },
                        enabled = keyDraft.trim() != settings.googleBooksApiKey.trim(),
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(stringResource(R.string.action_save))
                    }
                    OutlinedButton(
                        onClick = { onTestGoogleBooksKey(keyDraft) },
                        enabled = keyDraft.isNotBlank() && !isTestingKey && !isOfflineAll,
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        if (isTestingKey) {
                            LoadingIndicator(modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(stringResource(R.string.settings_test_key))
                    }
                }
            }

            StetSectionCard(
                title = stringResource(R.string.settings_appearance_section),
                shape = groupedItemShape(index = 2, count = sectionCount, outerRadius = 24.dp, innerRadius = 6.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_theme),
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { onThemeModeChange(mode) },
                            label = { Text(stringResource(themeLabelRes(mode))) },
                        )
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Spacer(Modifier.height(10.dp))
                    StetSwitchRow(
                        label = stringResource(R.string.settings_dynamic_color),
                        checked = settings.dynamicColor,
                        onCheckedChange = onDynamicColorToggle,
                    )
                }
            }

            if (BuildConfig.DEBUG) {
                StetSectionCard(
                    title = stringResource(R.string.settings_debug_section),
                    shape = groupedItemShape(index = 3, count = sectionCount, outerRadius = 24.dp, innerRadius = 6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = onLoadDemoShelf,
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(R.string.settings_load_demo))
                        }
                        OutlinedButton(
                            onClick = { showClearConfirm = true },
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(R.string.settings_clear_library))
                        }
                    }
                }
            }
        }
    }

    if (showRestoreConfirm) {
        AlertDialog(
            onDismissRequest = { showRestoreConfirm = false },
            title = { Text(stringResource(R.string.settings_restore_confirm_title)) },
            text = { Text(stringResource(R.string.settings_restore_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRestoreConfirm = false
                        onImportBackup()
                    },
                ) {
                    Text(stringResource(R.string.settings_restore_confirm_cta))
                }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text(stringResource(R.string.settings_clear_confirm_title)) },
            text = { Text(stringResource(R.string.settings_clear_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirm = false
                        onClearLibrary()
                    },
                ) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceChipRow(
    selected: BookSourcePreference,
    onSelect: (BookSourcePreference) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BookSourcePreference.entries.forEach { pref ->
            FilterChip(
                selected = selected == pref,
                onClick = { onSelect(pref) },
                label = { Text(stringResource(sourceLabelRes(pref))) },
            )
        }
    }
}

private fun sourceLabelRes(pref: BookSourcePreference): Int = when (pref) {
    BookSourcePreference.OPEN_LIBRARY -> R.string.source_open_library
    BookSourcePreference.APPLE_BOOKS -> R.string.source_apple_books
    BookSourcePreference.GOOGLE_BOOKS -> R.string.source_google_books
    BookSourcePreference.NONE -> R.string.source_none
}

private fun themeLabelRes(mode: ThemeMode): Int = when (mode) {
    ThemeMode.SYSTEM -> R.string.settings_theme_system
    ThemeMode.LIGHT -> R.string.settings_theme_light
    ThemeMode.DARK -> R.string.settings_theme_dark
}
