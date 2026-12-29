package it.rfmariano.stet.ui.settings

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import it.rfmariano.stet.data.BackupRecordCounts
import it.rfmariano.stet.data.BackupRestoreSummary
import it.rfmariano.stet.data.BookRepository
import it.rfmariano.stet.data.ImportMergeSummary
import it.rfmariano.stet.data.LibraryBackupCodec
import it.rfmariano.stet.data.StarterShelfSeed
import it.rfmariano.stet.data.StoryGraphCsvParser
import it.rfmariano.stet.data.UiPreferences
import it.rfmariano.stet.data.UiPreferencesPort
import it.rfmariano.stet.data.source.BookDiscoverySource
import it.rfmariano.stet.data.source.GoogleBooksClient
import it.rfmariano.stet.model.AppSettings
import it.rfmariano.stet.model.BookSourcePreference
import it.rfmariano.stet.model.DefaultStartTab
import it.rfmariano.stet.model.ImportPriorMode
import it.rfmariano.stet.model.LanguageOption
import it.rfmariano.stet.model.LibrarySnapshot
import it.rfmariano.stet.model.ThemeMode
import java.io.ByteArrayOutputStream
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

enum class BackupOperation {
    EXPORT,
    CHECK_RESTORE,
    RESTORE,
    ERASE,
}

data class PendingRestoreCandidate(
    val snapshot: LibrarySnapshot,
    val backupCounts: BackupRecordCounts,
    val currentCounts: BackupRecordCounts,
)

sealed interface BackupEvent {
    data class Exported(val summary: BackupRestoreSummary) : BackupEvent
    data object ExportFailed : BackupEvent
    data object AlreadyCurrent : BackupEvent
    data class Restored(val summary: BackupRestoreSummary) : BackupEvent
    data object RestoreInvalid : BackupEvent
    data object RestoreFailed : BackupEvent
    data object Erased : BackupEvent
    data object EraseFailed : BackupEvent
}

data class BackupUiState(
    val operation: BackupOperation? = null,
    val pendingRestore: PendingRestoreCandidate? = null,
    val showEraseConfirm: Boolean = false,
    val event: BackupEvent? = null,
) {
    val isBusy: Boolean
        get() = operation != null
}

/**
 * Dedicated Settings & Library Maintenance ViewModel.
 *
 * - Coordinates synchronous [UiPreferencesPort] with [BookRepository] so cold-start appearance,
 *   language, and default tab stay flicker-free while persisting in backups.
 * - Inspects JSON backups (size-bounded by [LibraryBackupCodec.MAX_BACKUP_BYTES]) before restore
 *   with book/duel preview and already-current detection.
 * - Runs bounded concurrent cover sync with miss caching and supports non-destructive Demo Mode.
 */
class SettingsViewModel(
    private val repository: BookRepository,
    private val uiPreferencesPort: UiPreferencesPort,
    private val discoverySource: BookDiscoverySource,
    private val googleBooksClient: GoogleBooksClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    val isLoaded: StateFlow<Boolean> = repository.isLoaded

    val uiPreferences: StateFlow<UiPreferences> = uiPreferencesPort.state

    val isDemoMode: StateFlow<Boolean> = repository.isDemoMode

    val settings: StateFlow<AppSettings> = repository.snapshot
        .map { it.settings }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = AppSettings(),
        )

    val hasLibraryData: StateFlow<Boolean> = repository.snapshot
        .map { it.books.isNotEmpty() || it.comparisons.isNotEmpty() }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = false,
        )

    private val _backupUiState = MutableStateFlow(BackupUiState())
    val backupUiState: StateFlow<BackupUiState> = _backupUiState.asStateFlow()

    private val _isSyncingCovers = MutableStateFlow(false)
    val isSyncingCovers: StateFlow<Boolean> = _isSyncingCovers.asStateFlow()

    private val _isTestingKey = MutableStateFlow(false)
    val isTestingKey: StateFlow<Boolean> = _isTestingKey.asStateFlow()

    private val _isImportingCsv = MutableStateFlow(false)
    val isImportingCsv: StateFlow<Boolean> = _isImportingCsv.asStateFlow()

    private val coverMissCache = Collections.synchronizedSet(HashSet<String>())

    fun setThemeMode(mode: ThemeMode) {
        uiPreferencesPort.setThemeMode(mode)
        viewModelScope.launch {
            repository.updateSettings { it.copy(themeMode = mode) }
        }
    }

    fun setAmoledBlack(enabled: Boolean) {
        uiPreferencesPort.setAmoledBlack(enabled)
        viewModelScope.launch {
            repository.updateSettings { it.copy(amoledBlack = enabled) }
        }
    }

    fun setDynamicColor(enabled: Boolean) {
        uiPreferencesPort.setDynamicColor(enabled)
        viewModelScope.launch {
            repository.updateSettings { it.copy(dynamicColor = enabled) }
        }
    }

    fun setLanguage(language: LanguageOption) {
        uiPreferencesPort.setLanguage(language)
    }

    fun setDefaultTab(tab: DefaultStartTab) {
        uiPreferencesPort.setDefaultTab(tab)
        viewModelScope.launch {
            repository.updateSettings { it.copy(defaultTab = tab) }
        }
    }

    fun setSearchSource(pref: BookSourcePreference) {
        viewModelScope.launch {
            repository.updateSettings { it.copy(searchSource = pref) }
        }
    }

    fun setCoverSource(pref: BookSourcePreference) {
        coverMissCache.clear()
        viewModelScope.launch {
            repository.updateSettings { it.copy(coverSource = pref) }
        }
    }

    fun setGoogleBooksApiKey(key: String) {
        coverMissCache.clear()
        viewModelScope.launch {
            repository.updateSettings { it.copy(googleBooksApiKey = key.trim()) }
        }
    }

    fun setLiveDiscoveryEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateSettings { it.copy(liveDiscoveryEnabled = enabled) }
        }
    }

    fun testGoogleBooksKey(candidateKey: String, onResult: (Boolean) -> Unit) {
        if (_isTestingKey.value) return
        val currentSettings = repository.snapshot.value.settings
        if (currentSettings.searchSource == BookSourcePreference.NONE &&
            currentSettings.coverSource == BookSourcePreference.NONE
        ) {
            onResult(false)
            return
        }
        viewModelScope.launch {
            _isTestingKey.value = true
            try {
                val ok = googleBooksClient.validateApiKey(candidateKey)
                onResult(ok)
            } finally {
                _isTestingKey.value = false
            }
        }
    }

    fun importStoryGraphCsvFromUri(
        contentResolver: ContentResolver,
        uri: Uri,
        priorMode: ImportPriorMode,
        onSuccess: (ImportMergeSummary) -> Unit,
        onError: () -> Unit,
    ) {
        if (_isImportingCsv.value) return
        viewModelScope.launch {
            _isImportingCsv.value = true
            try {
                val csvText = withContext(ioDispatcher) {
                    try {
                        contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    } catch (_: Exception) {
                        null
                    }
                }
                if (csvText.isNullOrBlank()) {
                    onError()
                    return@launch
                }
                val parsed = withContext(computeDispatcher) {
                    val res = StoryGraphCsvParser.parse(csvText)
                    StoryGraphCsvParser.materialize(res.rows, priorMode)
                }
                if (parsed.isEmpty()) {
                    onError()
                    return@launch
                }
                val summary = repository.importBooks(parsed)
                onSuccess(summary)
            } finally {
                _isImportingCsv.value = false
            }
        }
    }

    fun exportBackupToUri(
        contentResolver: ContentResolver,
        uri: Uri,
    ) {
        if (!tryStartOperation(BackupOperation.EXPORT)) return
        viewModelScope.launch {
            val event = try {
                val snapshot = repository.exportSnapshot()
                val payload = withContext(computeDispatcher) {
                    LibraryBackupCodec.encode(snapshot)
                }
                val written = withContext(ioDispatcher) {
                    try {
                        val stream = runCatching { contentResolver.openOutputStream(uri, "wt") }.getOrNull()
                            ?: contentResolver.openOutputStream(uri)
                        stream?.use { out ->
                            out.write(payload.toByteArray(Charsets.UTF_8))
                            out.flush()
                            true
                        } ?: false
                    } catch (_: Exception) {
                        false
                    }
                }
                if (written) {
                    BackupEvent.Exported(
                        BackupRestoreSummary(
                            bookCount = snapshot.books.size,
                            comparisonCount = snapshot.comparisons.size,
                        ),
                    )
                } else {
                    BackupEvent.ExportFailed
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                BackupEvent.ExportFailed
            }
            finishOperation(event)
        }
    }

    fun inspectBackupFromUri(
        contentResolver: ContentResolver,
        uri: Uri,
    ) {
        if (repository.isDemoMode.value) return
        if (!tryStartOperation(BackupOperation.CHECK_RESTORE)) return
        viewModelScope.launch {
            val rawJson = withContext(ioDispatcher) {
                try {
                    contentResolver.openInputStream(uri)?.use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        var exceeded = false
                        while (true) {
                            val read = input.read(buf)
                            if (read < 0) break
                            total += read
                            if (total > LibraryBackupCodec.MAX_BACKUP_BYTES) {
                                exceeded = true
                                break
                            }
                            out.write(buf, 0, read)
                        }
                        if (exceeded) null else out.toString(Charsets.UTF_8.name())
                    }
                } catch (_: Exception) {
                    null
                }
            }
            if (rawJson.isNullOrBlank()) {
                finishOperation(BackupEvent.RestoreInvalid)
                return@launch
            }
            inspectBackupJsonInternal(rawJson)
        }
    }

    internal fun inspectBackupJsonForTest(rawJson: String) {
        if (repository.isDemoMode.value) return
        if (!tryStartOperation(BackupOperation.CHECK_RESTORE)) return
        viewModelScope.launch {
            inspectBackupJsonInternal(rawJson)
        }
    }

    private suspend fun inspectBackupJsonInternal(rawJson: String) {
        try {
            val current = repository.exportSnapshot()
            val inspection = withContext(computeDispatcher) {
                LibraryBackupCodec.inspect(rawJson, current)
            }
            if (inspection.hasChanges) {
                _backupUiState.update {
                    it.copy(
                        operation = null,
                        pendingRestore = PendingRestoreCandidate(
                            snapshot = inspection.snapshot,
                            backupCounts = inspection.backupCounts,
                            currentCounts = inspection.currentCounts,
                        ),
                    )
                }
            } else {
                finishOperation(BackupEvent.AlreadyCurrent)
            }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            finishOperation(BackupEvent.RestoreInvalid)
        }
    }

    fun dismissRestoreConfirmation() {
        _backupUiState.update { it.copy(pendingRestore = null) }
    }

    fun confirmRestore() {
        val candidate = _backupUiState.value.pendingRestore ?: return
        if (repository.isDemoMode.value) {
            dismissRestoreConfirmation()
            return
        }
        var started = false
        _backupUiState.update { current ->
            started = false
            if (current.operation != null || current.pendingRestore == null) {
                current
            } else {
                started = true
                current.copy(
                    operation = BackupOperation.RESTORE,
                    pendingRestore = null,
                )
            }
        }
        if (!started) return
        viewModelScope.launch {
            val event = try {
                val summary = repository.restoreSnapshot(candidate.snapshot)
                uiPreferencesPort.syncRestoredSettings(candidate.snapshot.settings)
                BackupEvent.Restored(summary)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                BackupEvent.RestoreFailed
            }
            finishOperation(event)
        }
    }

    fun requestEraseLibrary() {
        if (repository.isDemoMode.value || _backupUiState.value.isBusy) return
        _backupUiState.update { it.copy(showEraseConfirm = true) }
    }

    fun dismissEraseConfirmation() {
        _backupUiState.update { it.copy(showEraseConfirm = false) }
    }

    fun confirmEraseLibrary() {
        if (repository.isDemoMode.value) {
            dismissEraseConfirmation()
            return
        }
        var started = false
        _backupUiState.update { current ->
            started = false
            if (current.operation != null) {
                current
            } else {
                started = true
                current.copy(
                    operation = BackupOperation.ERASE,
                    showEraseConfirm = false,
                )
            }
        }
        if (!started) return
        viewModelScope.launch {
            val event = try {
                repository.clearLibraryKeepSettings()
                BackupEvent.Erased
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                BackupEvent.EraseFailed
            }
            finishOperation(event)
        }
    }

    fun consumeBackupEvent(event: BackupEvent) {
        _backupUiState.update { current ->
            if (current.event == event) current.copy(event = null) else current
        }
    }

    fun syncMissingCovers(onFinished: (Int) -> Unit) {
        if (_isSyncingCovers.value) return
        if (repository.snapshot.value.settings.coverSource == BookSourcePreference.NONE) {
            onFinished(0)
            return
        }
        viewModelScope.launch {
            _isSyncingCovers.value = true
            var updatedTotal = 0
            try {
                val missing = repository.snapshot.value.books.filter {
                    it.coverUrlOverride.isBlank() && it.id !in coverMissCache
                }
                val semaphore = Semaphore(4)
                val chunks = missing.chunked(20)
                for (chunk in chunks) {
                    val found = coroutineScope {
                        chunk.map { book ->
                            async(ioDispatcher) {
                                val url = semaphore.withPermit {
                                    discoverySource.findCoverUrl(book.title, book.author, book.isbn)
                                }
                                if (url.isNullOrBlank()) {
                                    coverMissCache.add(book.id)
                                    null
                                } else {
                                    book.id to url
                                }
                            }
                        }.awaitAll().filterNotNull().toMap()
                    }
                    if (found.isNotEmpty()) {
                        repository.batchUpdateCovers(found)
                        updatedTotal += found.size
                    }
                }
            } finally {
                _isSyncingCovers.value = false
                onFinished(updatedTotal)
            }
        }
    }

    fun setDemoMode(enabled: Boolean, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            repository.setDemoMode(
                enabled = enabled,
                demoSnapshotProvider = StarterShelfSeed::createDemoSnapshot,
            )
            onDone()
        }
    }

    private fun tryStartOperation(operation: BackupOperation): Boolean {
        var started = false
        _backupUiState.update { current ->
            started = false
            if (current.operation != null) {
                current
            } else {
                started = true
                current.copy(
                    operation = operation,
                    pendingRestore = null,
                    showEraseConfirm = false,
                )
            }
        }
        return started
    }

    private fun finishOperation(event: BackupEvent) {
        _backupUiState.update {
            it.copy(
                operation = null,
                pendingRestore = null,
                showEraseConfirm = false,
                event = event,
            )
        }
    }
}
