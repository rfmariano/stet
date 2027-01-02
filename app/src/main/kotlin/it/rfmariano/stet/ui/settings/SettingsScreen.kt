@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package it.rfmariano.stet.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import it.rfmariano.stet.BuildConfig
import it.rfmariano.stet.R
import it.rfmariano.stet.data.UiPreferences
import it.rfmariano.stet.model.AppSettings
import it.rfmariano.stet.model.BookSourcePreference
import it.rfmariano.stet.model.DefaultStartTab
import it.rfmariano.stet.model.LanguageOption
import it.rfmariano.stet.model.ThemeMode
import it.rfmariano.stet.ui.theme.StetIcons
import it.rfmariano.stet.ui.theme.stetPreviewColorSchemes
import it.rfmariano.stet.ui.theme.supportsDynamicColor

private enum class SettingsSheet {
    LANGUAGE,
    DEFAULT_TAB,
    SEARCH_SOURCE,
    COVER_SOURCE,
}

@Composable
fun SettingsScreen(
    settings: AppSettings,
    uiPreferences: UiPreferences,
    hasLibraryData: Boolean,
    isDemoMode: Boolean,
    isSyncingCovers: Boolean,
    isTestingKey: Boolean,
    isImportingCsv: Boolean = false,
    backupUiState: BackupUiState,
    onBack: () -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onAmoledBlackToggle: (Boolean) -> Unit,
    onDynamicColorToggle: (Boolean) -> Unit,
    onLanguageChange: (LanguageOption) -> Unit,
    onDefaultTabChange: (DefaultStartTab) -> Unit,
    onSearchSourceChange: (BookSourcePreference) -> Unit,
    onCoverSourceChange: (BookSourcePreference) -> Unit,
    onLiveDiscoveryToggle: (Boolean) -> Unit,
    onGoogleBooksKeySave: (String) -> Unit,
    onTestGoogleBooksKey: (String) -> Unit,
    onOpenImportSheet: () -> Unit,
    onSyncMissingCovers: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onConfirmRestore: () -> Unit,
    onDismissRestore: () -> Unit,
    onRequestEraseLibrary: () -> Unit,
    onConfirmEraseLibrary: () -> Unit,
    onDismissEraseLibrary: () -> Unit,
    onDemoModeToggle: (Boolean) -> Unit,
    scrollState: ScrollState = rememberScrollState(),
) {
    val context = LocalContext.current
    val dynamicColorSupported = supportsDynamicColor()
    val (lightPreviewScheme, darkPreviewScheme) = remember(
        context,
        uiPreferences.dynamicColor,
        uiPreferences.amoledBlack,
    ) {
        stetPreviewColorSchemes(
            context = context,
            dynamicColor = uiPreferences.dynamicColor,
            amoledBlack = uiPreferences.amoledBlack,
        )
    }
    val compactHeight = isCompactHeight()
    val scrollBehavior = if (compactHeight) {
        TopAppBarDefaults.enterAlwaysScrollBehavior()
    } else {
        TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    }

    var activeSheet by rememberSaveable { mutableStateOf<SettingsSheet?>(null) }
    var showApiKeyDialog by rememberSaveable { mutableStateOf(false) }

    val busy = backupUiState.isBusy
    val restoreEnabled = !isDemoMode && !busy
    val eraseEnabled = hasLibraryData && !isDemoMode && !busy

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            if (compactHeight) {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.settings_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = StetIcons.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back),
                            )
                        }
                    },
                    colors = stetTopAppBarColors(),
                    scrollBehavior = scrollBehavior,
                )
            } else {
                MediumFlexibleTopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.settings_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = StetIcons.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back),
                            )
                        }
                    },
                    colors = stetTopAppBarColors(),
                    scrollBehavior = scrollBehavior,
                )
            }
        },
    ) { padding ->
        val layoutDirection = LocalLayoutDirection.current
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = padding.calculateStartPadding(layoutDirection),
                    top = padding.calculateTopPadding(),
                    end = padding.calculateEndPadding(layoutDirection),
                )
                .verticalScroll(scrollState),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .stetReadableWidth()
                    .padding(
                        start = 16.dp,
                        top = 4.dp,
                        end = 16.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ),
            ) {
                // Appearance
                SettingsSectionHeader(R.string.settings_appearance_section, isFirst = true)
                ThemePreviewSelector(
                    selected = uiPreferences.themeMode,
                    lightScheme = lightPreviewScheme,
                    darkScheme = darkPreviewScheme,
                    onSelect = onThemeModeChange,
                )
                Spacer(Modifier.height(12.dp))
                val appearanceRowCount = if (dynamicColorSupported) 3 else 2
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SwitchSettingsItem(
                        icon = StetIcons.DarkMode,
                        title = stringResource(R.string.settings_amoled_black),
                        value = stringResource(R.string.settings_amoled_black_description),
                        checked = uiPreferences.amoledBlack,
                        enabled = uiPreferences.themeMode != ThemeMode.LIGHT,
                        shapes = ListItemDefaults.segmentedShapes(0, appearanceRowCount),
                        modifier = Modifier.testTag("settings_amoled_black"),
                        onCheckedChange = onAmoledBlackToggle,
                    )
                    if (dynamicColorSupported) {
                        SwitchSettingsItem(
                            icon = StetIcons.Palette,
                            title = stringResource(R.string.settings_dynamic_color),
                            value = stringResource(R.string.settings_dynamic_color_description),
                            checked = uiPreferences.dynamicColor,
                            shapes = ListItemDefaults.segmentedShapes(1, appearanceRowCount),
                            onCheckedChange = onDynamicColorToggle,
                        )
                    }
                    SettingsItem(
                        icon = StetIcons.Language,
                        title = stringResource(R.string.settings_language),
                        value = languageLabel(uiPreferences.language),
                        shapes = ListItemDefaults.segmentedShapes(
                            appearanceRowCount - 1,
                            appearanceRowCount,
                        ),
                        modifier = Modifier.testTag("settings_language"),
                        onClick = { activeSheet = SettingsSheet.LANGUAGE },
                    )
                }

                // General
                SettingsSectionHeader(R.string.settings_general_section)
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SettingsItem(
                        icon = StetIcons.Home,
                        title = stringResource(R.string.settings_default_screen),
                        value = defaultTabLabel(uiPreferences.defaultTab),
                        shapes = ListItemDefaults.segmentedShapes(0, 1),
                        modifier = Modifier.testTag("settings_default_screen"),
                        onClick = { activeSheet = SettingsSheet.DEFAULT_TAB },
                    )
                }

                // Books & Discovery
                SettingsSectionHeader(R.string.settings_sources_section)
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SettingsItem(
                        icon = StetIcons.Search,
                        title = stringResource(R.string.settings_search_source),
                        value = sourceSummaryLabel(settings.searchSource, settings.googleBooksApiKey),
                        shapes = ListItemDefaults.segmentedShapes(0, 4),
                        modifier = Modifier.testTag("settings_search_source"),
                        onClick = { activeSheet = SettingsSheet.SEARCH_SOURCE },
                    )
                    SettingsItem(
                        icon = StetIcons.PhotoLibrary,
                        title = stringResource(R.string.settings_cover_source),
                        value = sourceSummaryLabel(settings.coverSource, settings.googleBooksApiKey),
                        shapes = ListItemDefaults.segmentedShapes(1, 4),
                        modifier = Modifier.testTag("settings_cover_source"),
                        onClick = { activeSheet = SettingsSheet.COVER_SOURCE },
                    )
                    SwitchSettingsItem(
                        icon = StetIcons.Public,
                        title = stringResource(R.string.settings_live_discovery),
                        value = stringResource(R.string.settings_live_discovery_description),
                        checked = settings.liveDiscoveryEnabled,
                        shapes = ListItemDefaults.segmentedShapes(2, 4),
                        onCheckedChange = onLiveDiscoveryToggle,
                    )
                    SettingsItem(
                        icon = StetIcons.Key,
                        title = stringResource(R.string.settings_google_key_title),
                        value = stringResource(
                            if (settings.googleBooksApiKey.isNotBlank()) {
                                R.string.settings_google_key_configured
                            } else {
                                R.string.settings_google_key_not_set
                            },
                        ),
                        shapes = ListItemDefaults.segmentedShapes(3, 4),
                        showChevron = true,
                        modifier = Modifier.testTag("settings_google_key"),
                        onClick = { showApiKeyDialog = true },
                    )
                }

                // Data
                SettingsSectionHeader(R.string.settings_data_section)
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SettingsItem(
                        icon = StetIcons.UploadFile,
                        title = stringResource(R.string.settings_import_csv),
                        value = stringResource(R.string.settings_import_csv_description),
                        enabled = !isImportingCsv && !busy,
                        shapes = ListItemDefaults.segmentedShapes(0, 4),
                        showChevron = !isImportingCsv,
                        trailingContent = if (isImportingCsv) {
                            { SettingsProgressIndicator("import_csv_progress") }
                        } else {
                            null
                        },
                        onClick = onOpenImportSheet,
                    )
                    SettingsItem(
                        icon = StetIcons.ImageSearch,
                        title = stringResource(R.string.settings_sync_covers),
                        value = stringResource(R.string.settings_sync_covers_description),
                        enabled = !isSyncingCovers && !busy,
                        shapes = ListItemDefaults.segmentedShapes(1, 4),
                        trailingContent = if (isSyncingCovers) {
                            { SettingsProgressIndicator("sync_covers_progress") }
                        } else {
                            null
                        },
                        onClick = onSyncMissingCovers,
                    )
                    SettingsItem(
                        icon = StetIcons.Save,
                        title = stringResource(R.string.settings_create_backup),
                        value = stringResource(R.string.settings_create_backup_description),
                        enabled = !busy,
                        shapes = ListItemDefaults.segmentedShapes(2, 4),
                        trailingContent = if (backupUiState.operation == BackupOperation.EXPORT) {
                            { SettingsProgressIndicator("create_backup_progress") }
                        } else {
                            null
                        },
                        onClick = onExportBackup,
                    )
                    SettingsItem(
                        icon = StetIcons.SettingsBackupRestore,
                        title = stringResource(R.string.settings_restore_backup),
                        value = stringResource(
                            if (isDemoMode) {
                                R.string.settings_restore_backup_demo_description
                            } else {
                                R.string.settings_restore_backup_description
                            },
                        ),
                        enabled = restoreEnabled,
                        shapes = ListItemDefaults.segmentedShapes(3, 4),
                        trailingContent = if (
                            backupUiState.operation == BackupOperation.CHECK_RESTORE ||
                            backupUiState.operation == BackupOperation.RESTORE
                        ) {
                            { SettingsProgressIndicator("restore_backup_progress") }
                        } else {
                            null
                        },
                        onClick = onImportBackup,
                    )
                }

                Spacer(Modifier.height(12.dp))
                val eraseActionColor = MaterialTheme.colorScheme.error.copy(
                    alpha = if (eraseEnabled) 1f else 0.38f,
                )
                SettingsItem(
                    icon = StetIcons.Delete,
                    title = stringResource(R.string.settings_erase_library),
                    value = stringResource(
                        when {
                            isDemoMode -> R.string.settings_erase_library_demo_description
                            !hasLibraryData -> R.string.settings_erase_library_empty_description
                            else -> R.string.settings_erase_library_description
                        },
                    ),
                    enabled = eraseEnabled,
                    shapes = ListItemDefaults.segmentedShapes(0, 1),
                    titleColor = eraseActionColor,
                    iconContainerColor = MaterialTheme.colorScheme.errorContainer,
                    iconContentColor = MaterialTheme.colorScheme.onErrorContainer,
                    trailingContent = if (backupUiState.operation == BackupOperation.ERASE) {
                        { SettingsProgressIndicator("erase_library_progress") }
                    } else {
                        null
                    },
                    modifier = Modifier.testTag("settings_erase_library"),
                    onClick = onRequestEraseLibrary,
                )

                DeveloperSettingsSection(
                    isDemoMode = isDemoMode,
                    enabled = !busy,
                    onDemoModeToggle = onDemoModeToggle,
                )

                Spacer(Modifier.height(28.dp))
                Text(
                    text = "${stringResource(R.string.app_name)} ${BuildConfig.VERSION_NAME}",
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_graph_attribution),
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }

    when (activeSheet) {
        SettingsSheet.LANGUAGE -> ChoiceBottomSheet(
            title = stringResource(R.string.settings_language),
            choices = LanguageOption.entries,
            selected = uiPreferences.language,
            label = { languageLabel(it) },
            onSelect = {
                activeSheet = null
                onLanguageChange(it)
            },
            onDismiss = { activeSheet = null },
        )

        SettingsSheet.DEFAULT_TAB -> ChoiceBottomSheet(
            title = stringResource(R.string.settings_default_screen),
            choices = DefaultStartTab.entries,
            selected = uiPreferences.defaultTab,
            label = { defaultTabLabel(it) },
            leadingIcon = { defaultTabIcon(it) },
            onSelect = {
                onDefaultTabChange(it)
                activeSheet = null
            },
            onDismiss = { activeSheet = null },
        )

        SettingsSheet.SEARCH_SOURCE -> ChoiceBottomSheet(
            title = stringResource(R.string.settings_search_source),
            choices = BookSourcePreference.entries,
            selected = settings.searchSource,
            label = { stringResource(sourceLabelRes(it)) },
            supportingLabel = { stringResource(sourceDescriptionRes(it)) },
            leadingIcon = { sourceIcon(it) },
            onSelect = {
                onSearchSourceChange(it)
                activeSheet = null
            },
            onDismiss = { activeSheet = null },
        )

        SettingsSheet.COVER_SOURCE -> ChoiceBottomSheet(
            title = stringResource(R.string.settings_cover_source),
            choices = BookSourcePreference.entries,
            selected = settings.coverSource,
            label = { stringResource(sourceLabelRes(it)) },
            supportingLabel = { stringResource(sourceDescriptionRes(it)) },
            leadingIcon = { sourceIcon(it) },
            onSelect = {
                onCoverSourceChange(it)
                activeSheet = null
            },
            onDismiss = { activeSheet = null },
        )

        null -> Unit
    }

    if (showApiKeyDialog) {
        GoogleBooksKeyDialog(
            initialKey = settings.googleBooksApiKey,
            isTestingKey = isTestingKey,
            onTestKey = onTestGoogleBooksKey,
            onSaveKey = { key ->
                onGoogleBooksKeySave(key)
                showApiKeyDialog = false
            },
            onDismiss = { showApiKeyDialog = false },
        )
    }

    backupUiState.pendingRestore?.let { candidate ->
        RestoreConfirmationDialog(
            candidate = candidate,
            busy = busy,
            onConfirm = onConfirmRestore,
            onDismiss = onDismissRestore,
        )
    }

    if (backupUiState.showEraseConfirm) {
        EraseLibraryConfirmationDialog(
            onConfirm = onConfirmEraseLibrary,
            onDismiss = onDismissEraseLibrary,
        )
    }

    backupUiState.operation?.let { BackupProgressDialog(it) }
}

@Composable
private fun GoogleBooksKeyDialog(
    initialKey: String,
    isTestingKey: Boolean,
    onTestKey: (String) -> Unit,
    onSaveKey: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var keyDraft by rememberSaveable(initialKey) { mutableStateOf(initialKey) }
    val hasChanges = keyDraft.trim() != initialKey.trim()

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(StetIcons.Key, contentDescription = null) },
        title = { Text(stringResource(R.string.settings_google_key_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_google_key_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = keyDraft,
                    onValueChange = { keyDraft = it },
                    label = { Text(stringResource(R.string.settings_google_key)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { onTestKey(keyDraft) },
                        enabled = keyDraft.isNotBlank() && !isTestingKey,
                    ) {
                        if (isTestingKey) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(stringResource(R.string.settings_test_key))
                    }
                    if (keyDraft.isNotBlank()) {
                        TextButton(onClick = { keyDraft = "" }) {
                            Text(stringResource(R.string.settings_google_key_clear))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSaveKey(keyDraft) },
                enabled = hasChanges,
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun RestoreConfirmationDialog(
    candidate: PendingRestoreCandidate,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val replacesCurrentData = !candidate.currentCounts.isEmpty
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(StetIcons.SettingsBackupRestore, contentDescription = null) },
        title = {
            Text(
                stringResource(
                    if (replacesCurrentData) {
                        R.string.settings_restore_replace_title
                    } else {
                        R.string.settings_restore_confirm_title
                    },
                ),
            )
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(
                        R.string.settings_backup_preview,
                        candidate.backupCounts.bookCount,
                        candidate.backupCounts.comparisonCount,
                    ),
                )
                Text(
                    text = if (replacesCurrentData) {
                        stringResource(
                            R.string.settings_restore_replaces_records,
                            candidate.currentCounts.bookCount,
                            candidate.currentCounts.comparisonCount,
                        )
                    } else {
                        stringResource(
                            R.string.settings_restore_into_empty,
                            candidate.backupCounts.bookCount,
                            candidate.backupCounts.comparisonCount,
                        )
                    },
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = onConfirm) {
                Text(stringResource(R.string.settings_restore_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun EraseLibraryConfirmationDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = StetIcons.Delete,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(stringResource(R.string.settings_erase_library_question)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.settings_erase_library_warning))
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
                modifier = Modifier.testTag("settings_erase_library_confirm"),
            ) {
                Text(stringResource(R.string.settings_erase_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun languageLabel(option: LanguageOption): String = when (option) {
    LanguageOption.SYSTEM -> stringResource(R.string.settings_system_default)
    LanguageOption.ENGLISH -> "English"
    LanguageOption.ITALIAN -> "Italiano"
    LanguageOption.SPANISH -> "Español"
}

@Composable
private fun defaultTabLabel(tab: DefaultStartTab): String = stringResource(
    when (tab) {
        DefaultStartTab.SHELF -> R.string.tab_shelf
        DefaultStartTab.DUEL -> R.string.tab_duel
        DefaultStartTab.DISCOVER -> R.string.tab_discover
    },
)

private fun defaultTabIcon(tab: DefaultStartTab): ImageVector = when (tab) {
    DefaultStartTab.SHELF -> StetIcons.CollectionsBookmark
    DefaultStartTab.DUEL -> StetIcons.CompareArrows
    DefaultStartTab.DISCOVER -> StetIcons.AutoAwesome
}

@Composable
private fun sourceSummaryLabel(pref: BookSourcePreference, googleBooksApiKey: String): String =
    if (pref == BookSourcePreference.GOOGLE_BOOKS && googleBooksApiKey.isBlank()) {
        stringResource(R.string.source_google_books_key_required)
    } else {
        stringResource(sourceLabelRes(pref))
    }

private fun sourceLabelRes(pref: BookSourcePreference): Int = when (pref) {
    BookSourcePreference.OPEN_LIBRARY -> R.string.source_open_library
    BookSourcePreference.APPLE_BOOKS -> R.string.source_apple_books
    BookSourcePreference.GOOGLE_BOOKS -> R.string.source_google_books
    BookSourcePreference.NONE -> R.string.source_none
}

private fun sourceDescriptionRes(pref: BookSourcePreference): Int = when (pref) {
    BookSourcePreference.OPEN_LIBRARY -> R.string.source_open_library_description
    BookSourcePreference.APPLE_BOOKS -> R.string.source_apple_books_description
    BookSourcePreference.GOOGLE_BOOKS -> R.string.source_google_books_description
    BookSourcePreference.NONE -> R.string.source_none_description
}

private fun sourceIcon(pref: BookSourcePreference): ImageVector = when (pref) {
    BookSourcePreference.OPEN_LIBRARY -> StetIcons.AutoStories
    BookSourcePreference.APPLE_BOOKS -> StetIcons.Book
    BookSourcePreference.GOOGLE_BOOKS -> StetIcons.Cloud
    BookSourcePreference.NONE -> StetIcons.CloudOff
}
