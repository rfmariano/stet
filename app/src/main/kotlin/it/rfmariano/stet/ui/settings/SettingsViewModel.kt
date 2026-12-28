package it.rfmariano.stet.ui.settings

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import it.rfmariano.stet.data.BackupRestoreSummary
import it.rfmariano.stet.data.BookRepository
import it.rfmariano.stet.data.ImportMergeSummary
import it.rfmariano.stet.data.LibraryBackupCodec
import it.rfmariano.stet.data.StarterShelfSeed
import it.rfmariano.stet.data.StoryGraphCsvParser
import it.rfmariano.stet.data.source.BookDiscoverySource
import it.rfmariano.stet.data.source.GoogleBooksClient
import it.rfmariano.stet.model.AppSettings
import it.rfmariano.stet.model.BookSourcePreference
import it.rfmariano.stet.model.ImportPriorMode
import it.rfmariano.stet.model.ThemeMode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Dedicated Settings & Library Maintenance ViewModel.
 *
 * Fixes:
 * - Reads StoryGraph CSV off the main thread (`Dispatchers.IO`) and surfaces null/IO errors cleanly (Bug #11).
 * - Batches `syncMissingCovers` repository writes every 20 books (P8a: 5x-10x fewer JSON rewrites).
 * - Zero `TasteGraphPreset` / multi-graph remnants (S3).
 */
class SettingsViewModel(
    private val repository: BookRepository,
    private val discoverySource: BookDiscoverySource,
    private val googleBooksClient: GoogleBooksClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    val isLoaded: StateFlow<Boolean> = repository.isLoaded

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

    private val _isSyncingCovers = MutableStateFlow(false)
    val isSyncingCovers: StateFlow<Boolean> = _isSyncingCovers.asStateFlow()

    private val _isTestingKey = MutableStateFlow(false)
    val isTestingKey: StateFlow<Boolean> = _isTestingKey.asStateFlow()

    private val _isTransferringBackup = MutableStateFlow(false)
    val isTransferringBackup: StateFlow<Boolean> = _isTransferringBackup.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            repository.updateSettings { it.copy(themeMode = mode) }
        }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateSettings { it.copy(dynamicColor = enabled) }
        }
    }

    fun setSearchSource(pref: BookSourcePreference) {
        viewModelScope.launch {
            repository.updateSettings { it.copy(searchSource = pref) }
        }
    }

    fun setCoverSource(pref: BookSourcePreference) {
        viewModelScope.launch {
            repository.updateSettings { it.copy(coverSource = pref) }
        }
    }

    fun setGoogleBooksApiKey(key: String) {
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
        viewModelScope.launch {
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
            val parsed = withContext(Dispatchers.Default) {
                val res = StoryGraphCsvParser.parse(csvText)
                StoryGraphCsvParser.materialize(res.rows, priorMode)
            }
            if (parsed.isEmpty()) {
                onError()
                return@launch
            }
            val summary = repository.importBooks(parsed)
            onSuccess(summary)
        }
    }

    fun exportBackupToUri(
        contentResolver: ContentResolver,
        uri: Uri,
        onSuccess: (BackupRestoreSummary) -> Unit,
        onError: () -> Unit,
    ) {
        if (_isTransferringBackup.value) return
        viewModelScope.launch {
            _isTransferringBackup.value = true
            try {
                val snapshot = repository.exportSnapshot()
                val payload = withContext(Dispatchers.Default) {
                    LibraryBackupCodec.encode(snapshot)
                }
                val written = withContext(ioDispatcher) {
                    try {
                        contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(payload.toByteArray(Charsets.UTF_8))
                            out.flush()
                            true
                        } ?: false
                    } catch (_: Exception) {
                        false
                    }
                }
                if (written) {
                    onSuccess(
                        BackupRestoreSummary(
                            bookCount = snapshot.books.size,
                            comparisonCount = snapshot.comparisons.size,
                        ),
                    )
                } else {
                    onError()
                }
            } finally {
                _isTransferringBackup.value = false
            }
        }
    }

    fun importBackupFromUri(
        contentResolver: ContentResolver,
        uri: Uri,
        onSuccess: (BackupRestoreSummary) -> Unit,
        onError: () -> Unit,
    ) {
        if (_isTransferringBackup.value) return
        viewModelScope.launch {
            _isTransferringBackup.value = true
            try {
                val rawJson = withContext(ioDispatcher) {
                    try {
                        contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    } catch (_: Exception) {
                        null
                    }
                }
                if (rawJson.isNullOrBlank()) {
                    onError()
                    return@launch
                }
                val decoded = withContext(Dispatchers.Default) {
                    runCatching { LibraryBackupCodec.decode(rawJson) }.getOrNull()
                }
                if (decoded == null) {
                    onError()
                    return@launch
                }
                val summary = repository.restoreSnapshot(decoded)
                onSuccess(summary)
            } finally {
                _isTransferringBackup.value = false
            }
        }
    }

    fun syncMissingCovers(onFinished: (Int) -> Unit) {
        if (_isSyncingCovers.value) return
        viewModelScope.launch {
            _isSyncingCovers.value = true
            var updatedTotal = 0
            try {
                val missing = repository.snapshot.value.books.filter { it.coverUrlOverride.isBlank() }
                val batch = HashMap<String, String>(24)
                for (book in missing) {
                    val url = discoverySource.findCoverUrl(book.title, book.author, book.isbn)
                    if (!url.isNullOrBlank()) {
                        batch[book.id] = url
                        updatedTotal++
                        if (batch.size >= 20) {
                            repository.batchUpdateCovers(batch.toMap())
                            batch.clear()
                        }
                    }
                }
                if (batch.isNotEmpty()) {
                    repository.batchUpdateCovers(batch.toMap())
                }
            } finally {
                _isSyncingCovers.value = false
                onFinished(updatedTotal)
            }
        }
    }

    fun loadDemoShelf(onDone: () -> Unit = {}) {
        viewModelScope.launch {
            repository.replaceSnapshotForDemo(StarterShelfSeed.createDemoSnapshot())
            onDone()
        }
    }

    fun clearLibrary(onDone: () -> Unit = {}) {
        viewModelScope.launch {
            repository.clearLibraryKeepSettings()
            onDone()
        }
    }
}
