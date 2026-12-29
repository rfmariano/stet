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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Dedicated Settings & Library Maintenance ViewModel.
 *
 * Fixes:
 * - Reads StoryGraph CSV off the main thread (`Dispatchers.IO`) and surfaces null/IO errors cleanly (Bug #11).
 * - Batches `syncMissingCovers` repository writes every 20 books (P8a: 5x-10x fewer JSON rewrites).
 * - Zero `TasteGraphPreset` / multi-graph remnants (S3).
 */
enum class BackupTransferMode {
    IDLE,
    EXPORTING,
    IMPORTING,
}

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

    private val _backupTransferMode = MutableStateFlow(BackupTransferMode.IDLE)
    val backupTransferMode: StateFlow<BackupTransferMode> = _backupTransferMode.asStateFlow()

    private val _isImportingCsv = MutableStateFlow(false)
    val isImportingCsv: StateFlow<Boolean> = _isImportingCsv.asStateFlow()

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
            } finally {
                _isImportingCsv.value = false
            }
        }
    }

    fun exportBackupToUri(
        contentResolver: ContentResolver,
        uri: Uri,
        onSuccess: (BackupRestoreSummary) -> Unit,
        onError: () -> Unit,
    ) {
        if (_backupTransferMode.value != BackupTransferMode.IDLE) return
        viewModelScope.launch {
            _backupTransferMode.value = BackupTransferMode.EXPORTING
            try {
                val snapshot = repository.exportSnapshot()
                val payload = withContext(Dispatchers.Default) {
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
                _backupTransferMode.value = BackupTransferMode.IDLE
            }
        }
    }

    fun importBackupFromUri(
        contentResolver: ContentResolver,
        uri: Uri,
        onSuccess: (BackupRestoreSummary) -> Unit,
        onError: () -> Unit,
    ) {
        if (_backupTransferMode.value != BackupTransferMode.IDLE) return
        viewModelScope.launch {
            _backupTransferMode.value = BackupTransferMode.IMPORTING
            try {
                val rawJson = withContext(ioDispatcher) {
                    try {
                        contentResolver.openInputStream(uri)?.use { input ->
                            val out = java.io.ByteArrayOutputStream()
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
                val summary = runCatching { repository.restoreSnapshot(decoded) }.getOrNull()
                if (summary != null) {
                    onSuccess(summary)
                } else {
                    onError()
                }
            } finally {
                _backupTransferMode.value = BackupTransferMode.IDLE
            }
        }
    }

    private val coverMissCache = java.util.Collections.synchronizedSet(HashSet<String>())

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
