package it.rfmariano.stet.data

import it.rfmariano.stet.domain.ranking.PairwiseRankingEngine
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.model.AppSettings
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.ComparisonOutcome
import it.rfmariano.stet.model.ComparisonRecord
import it.rfmariano.stet.model.DiscoveryRecommendation
import it.rfmariano.stet.model.DismissedRecommendation
import it.rfmariano.stet.model.LibrarySnapshot
import it.rfmariano.stet.model.QuickPlaceState
import it.rfmariano.stet.model.ReadingStatus
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

interface LibraryStorage {
    suspend fun load(): LibrarySnapshot
    suspend fun save(snapshot: LibrarySnapshot)
}

data class ImportMergeSummary(
    val addedCount: Int,
    val updatedCount: Int,
    val skippedCount: Int,
)

data class BackupRestoreSummary(
    val bookCount: Int,
    val comparisonCount: Int,
)

data class BookRatingSnapshot(
    val bookId: String,
    val rating: Double,
    val ratingDeviation: Double,
    val comparisonCount: Int,
    val wins: Int,
    val losses: Int,
    val ties: Int,
) {
    companion object {
        fun from(book: Book): BookRatingSnapshot = BookRatingSnapshot(
            bookId = book.id,
            rating = book.rating,
            ratingDeviation = book.ratingDeviation,
            comparisonCount = book.comparisonCount,
            wins = book.wins,
            losses = book.losses,
            ties = book.ties,
        )
    }
}

data class UndoEntry(
    val comparisonId: String,
    val previousBookA: BookRatingSnapshot,
    val previousBookB: BookRatingSnapshot,
    val previousQuickPlace: QuickPlaceState? = null,
)

/**
 * Atomic file-backed JSON storage.
 * Fixes:
 * - Bug #4: Backs up corrupt JSON before falling back to empty LibrarySnapshot.
 * - P10: Uses temp file + `fd.sync()` + `Files.move(ATOMIC_MOVE, REPLACE_EXISTING)`.
 */
class FileLibraryStorage(
    private val file: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : LibraryStorage {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = false
        encodeDefaults = false
    }

    override suspend fun load(): LibrarySnapshot = withContext(ioDispatcher) {
        if (!file.exists() || file.length() == 0L) {
            return@withContext LibrarySnapshot()
        }
        val content = try {
            file.readText(Charsets.UTF_8)
        } catch (_: Exception) {
            backupCorruptFile()
            return@withContext LibrarySnapshot()
        }
        try {
            json.decodeFromString(LibrarySnapshot.serializer(), content)
        } catch (_: Exception) {
            // Defensive recovery: never let ephemeral cachedDiscovery schema drift or corruption
            // wipe the user's books, duels, dismissals, or settings!
            tryRecoverSnapshotWithDefensiveCache(content) ?: run {
                backupCorruptFile()
                LibrarySnapshot()
            }
        }
    }

    private fun tryRecoverSnapshotWithDefensiveCache(content: String): LibrarySnapshot? {
        val root = try {
            json.parseToJsonElement(content) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: return null

        val cachedArray = root["cachedDiscovery"] as? JsonArray
        val salvagedCache = if (cachedArray != null) {
            cachedArray.mapNotNull { elem ->
                try {
                    json.decodeFromJsonElement(DiscoveryRecommendation.serializer(), elem)
                } catch (_: Exception) {
                    null
                }
            }
        } else {
            emptyList()
        }

        val withoutCache = JsonObject(root.filterKeys { it != "cachedDiscovery" })
        return try {
            val core = json.decodeFromJsonElement(LibrarySnapshot.serializer(), withoutCache)
            core.copy(cachedDiscovery = salvagedCache)
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun save(snapshot: LibrarySnapshot) {
        withContext(ioDispatcher) {
            val parent = file.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            val payload = json.encodeToString(LibrarySnapshot.serializer(), snapshot)
            val tmpFile = File(parent ?: file.absoluteFile.parentFile, "${file.name}.tmp")
            FileOutputStream(tmpFile).use { fos ->
                fos.write(payload.toByteArray(Charsets.UTF_8))
                fos.flush()
                fos.fd.sync()
            }
            try {
                Files.move(
                    tmpFile.toPath(),
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: Exception) {
                Files.move(
                    tmpFile.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        }
    }

    private fun backupCorruptFile() {
        try {
            val backup = File(
                file.parentFile,
                "${file.name}.corrupt-${System.currentTimeMillis()}.bak",
            )
            file.copyTo(backup, overwrite = true)
        } catch (_: Exception) {
            // Best-effort backup; never crash during recovery.
        }
    }
}

/**
 * Thread-safe repository with:
 * - `ensureLoaded()` guard before every mutation (fixes Bug #4 early-mutation wipe)
 * - Conflated immediate background writer on `Dispatchers.IO` (P10)
 * - Opponent-stat reconciliation on `deleteBook` (fixes Bug #5)
 * - Multi-step undo stack carrying optional `QuickPlaceState` for atomic Quick Place rollback (fixes Bug #6)
 */
class BookRepository(
    private val storage: LibraryStorage,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
) {
    private val mutex = Mutex()
    private val writeMutex = Mutex()
    private val loadedDeferred = CompletableDeferred<Unit>()
    private val writeChannel = Channel<LibrarySnapshot>(Channel.CONFLATED)

    private val _snapshot = MutableStateFlow(LibrarySnapshot())
    val snapshot: StateFlow<LibrarySnapshot> = _snapshot.asStateFlow()

    private val _isLoaded = MutableStateFlow(false)
    val isLoaded: StateFlow<Boolean> = _isLoaded.asStateFlow()

    private val _isDemoMode = MutableStateFlow(false)
    val isDemoMode: StateFlow<Boolean> = _isDemoMode.asStateFlow()

    private var realSnapshotBackup: LibrarySnapshot? = null

    private val undoStack = ArrayDeque<UndoEntry>()
    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    init {
        scope.launch {
            val loaded = storage.load()
            val sanitized = if (loaded.settings.demoModeEnabled) {
                loaded.copy(settings = loaded.settings.copy(demoModeEnabled = false))
            } else {
                loaded
            }
            mutex.withLock {
                _snapshot.value = sanitized
                _isLoaded.value = true
                loadedDeferred.complete(Unit)
            }
        }
        scope.launch {
            for (pending in writeChannel) {
                try {
                    writeMutex.withLock {
                        storage.save(pending)
                    }
                } catch (_: Exception) {
                    // Storage failures should not kill the writer loop.
                }
            }
        }
    }

    suspend fun ensureLoaded() {
        loadedDeferred.await()
    }

    /**
     * Flushes the latest snapshot directly to storage (primarily for tests and lifecycle checkpoints).
     */
    suspend fun flush() {
        ensureLoaded()
        val toPersist = mutex.withLock {
            if (_isDemoMode.value) realSnapshotBackup ?: return else _snapshot.value
        }
        writeMutex.withLock {
            storage.save(toPersist)
        }
    }

    suspend fun addBook(book: Book): Book {
        var added = book
        mutate { current ->
            val existing = findMatchingBook(current.books, book)
            if (existing != null) {
                added = existing
                current
            } else {
                current.copy(books = current.books + book)
            }
        }
        return added
    }

    suspend fun addBooks(incoming: List<Book>): Int {
        if (incoming.isEmpty()) return 0
        var addedCount = 0
        mutate { current ->
            val mutableBooks = current.books.toMutableList()
            val index = LibraryBookIndex(mutableBooks)
            for (book in incoming) {
                if (index.findMatchIndex(mutableBooks, book) < 0) {
                    val idx = mutableBooks.size
                    mutableBooks.add(book)
                    index.register(book, idx)
                    addedCount++
                }
            }
            if (addedCount > 0) current.copy(books = mutableBooks) else current
        }
        return addedCount
    }

    suspend fun updateBook(bookId: String, transform: (Book) -> Book) {
        mutate { current ->
            val updated = current.books.map { if (it.id == bookId) transform(it) else it }
            current.copy(books = updated)
        }
    }

    /**
     * Removes a book, strips all its comparisons, reconciles surviving opponents'
     * wins/losses/ties/comparisonCount (Bug #5), and invalidates stale undo entries.
     */
    suspend fun deleteBook(bookId: String) {
        mutate { current ->
            val remainingBooks = current.books.filterNot { it.id == bookId }
            val removedComparisons = current.comparisons.filter { it.bookAId == bookId || it.bookBId == bookId }
            val remainingComparisons = current.comparisons.filterNot { it.bookAId == bookId || it.bookBId == bookId }

            // Tally wins/losses/ties to subtract from surviving opponents
            val winsDelta = HashMap<String, Int>()
            val lossesDelta = HashMap<String, Int>()
            val tiesDelta = HashMap<String, Int>()
            val countDelta = HashMap<String, Int>()

            for (comp in removedComparisons) {
                val opponentId = if (comp.bookAId == bookId) comp.bookBId else comp.bookAId
                countDelta[opponentId] = (countDelta[opponentId] ?: 0) + 1
                when (comp.outcome) {
                    ComparisonOutcome.TIE -> tiesDelta[opponentId] = (tiesDelta[opponentId] ?: 0) + 1
                    ComparisonOutcome.BOOK_A -> {
                        if (comp.bookAId == opponentId) {
                            winsDelta[opponentId] = (winsDelta[opponentId] ?: 0) + 1
                        } else {
                            lossesDelta[opponentId] = (lossesDelta[opponentId] ?: 0) + 1
                        }
                    }
                    ComparisonOutcome.BOOK_B -> {
                        if (comp.bookBId == opponentId) {
                            winsDelta[opponentId] = (winsDelta[opponentId] ?: 0) + 1
                        } else {
                            lossesDelta[opponentId] = (lossesDelta[opponentId] ?: 0) + 1
                        }
                    }
                }
            }

            val reconciledBooks = remainingBooks.map { book ->
                val dc = countDelta[book.id] ?: 0
                if (dc == 0) {
                    book
                } else {
                    book.copy(
                        comparisonCount = (book.comparisonCount - dc).coerceAtLeast(0),
                        wins = (book.wins - (winsDelta[book.id] ?: 0)).coerceAtLeast(0),
                        losses = (book.losses - (lossesDelta[book.id] ?: 0)).coerceAtLeast(0),
                        ties = (book.ties - (tiesDelta[book.id] ?: 0)).coerceAtLeast(0),
                    )
                }
            }

            undoStack.clear()
            _canUndo.value = false

            current.copy(
                books = reconciledBooks,
                comparisons = remainingComparisons,
            )
        }
    }

    suspend fun recordDuel(
        bookAId: String,
        bookBId: String,
        outcome: ComparisonOutcome,
        previousQuickPlace: QuickPlaceState? = null,
        overridePlacedRating: Pair<String, Double>? = null,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): Boolean {
        var applied = false
        mutate { current ->
            val bookA = current.books.firstOrNull { it.id == bookAId } ?: return@mutate current
            val bookB = current.books.firstOrNull { it.id == bookBId } ?: return@mutate current

            val result = PairwiseRankingEngine.recordDuel(bookA, bookB, outcome)
            val record = ComparisonRecord(
                id = UUID.randomUUID().toString(),
                bookAId = bookAId,
                bookBId = bookBId,
                outcome = outcome,
                timestampEpochMs = nowEpochMs,
            )

            pushUndo(
                UndoEntry(
                    comparisonId = record.id,
                    previousBookA = BookRatingSnapshot.from(bookA),
                    previousBookB = BookRatingSnapshot.from(bookB),
                    previousQuickPlace = previousQuickPlace,
                ),
            )

            val updatedBooks = current.books.map { book ->
                var next = when (book.id) {
                    bookAId -> result.updatedA
                    bookBId -> result.updatedB
                    else -> book
                }
                if (overridePlacedRating != null && next.id == overridePlacedRating.first) {
                    next = next.copy(
                        rating = overridePlacedRating.second,
                        ratingDeviation = minOf(next.ratingDeviation, 150.0),
                    )
                }
                next
            }
            applied = true
            current.copy(
                books = updatedBooks,
                comparisons = current.comparisons + record,
            )
        }
        return applied
    }

    suspend fun undoLastDuel(): UndoEntry? {
        ensureLoaded()
        return mutex.withLock {
            val entry = undoStack.removeLastOrNull() ?: return@withLock null
            _canUndo.value = undoStack.isNotEmpty()
            val current = _snapshot.value
            val restoredBooks = current.books.map { book ->
                when (book.id) {
                    entry.previousBookA.bookId -> book.copy(
                        rating = entry.previousBookA.rating,
                        ratingDeviation = entry.previousBookA.ratingDeviation,
                        comparisonCount = entry.previousBookA.comparisonCount,
                        wins = entry.previousBookA.wins,
                        losses = entry.previousBookA.losses,
                        ties = entry.previousBookA.ties,
                    )
                    entry.previousBookB.bookId -> book.copy(
                        rating = entry.previousBookB.rating,
                        ratingDeviation = entry.previousBookB.ratingDeviation,
                        comparisonCount = entry.previousBookB.comparisonCount,
                        wins = entry.previousBookB.wins,
                        losses = entry.previousBookB.losses,
                        ties = entry.previousBookB.ties,
                    )
                    else -> book
                }
            }
            val next = current.copy(
                books = restoredBooks,
                comparisons = current.comparisons.filterNot { it.id == entry.comparisonId },
            )
            _snapshot.value = next
            if (!_isDemoMode.value) {
                writeChannel.trySend(next)
            }
            entry
        }
    }

    suspend fun importBooks(incoming: List<Book>): ImportMergeSummary {
        var added = 0
        var updated = 0
        var skipped = 0

        mutate { current ->
            val mutableBooks = current.books.toMutableList()
            val index = LibraryBookIndex(mutableBooks)
            for (book in incoming) {
                val matchIdx = index.findMatchIndex(mutableBooks, book)
                if (matchIdx < 0) {
                    val newIdx = mutableBooks.size
                    mutableBooks.add(book)
                    index.register(book, newIdx)
                    added++
                } else {
                    val existing = mutableBooks[matchIdx]
                    val nextStatus = when {
                        existing.status == ReadingStatus.TO_READ && book.status != ReadingStatus.TO_READ -> book.status
                        existing.status == ReadingStatus.CURRENTLY_READING &&
                            (book.status == ReadingStatus.READ || book.status == ReadingStatus.DID_NOT_FINISH) -> book.status
                        else -> existing.status
                    }
                    val merged = existing.copy(
                        isbn = existing.isbn.ifBlank { book.isbn },
                        workKey = existing.workKey.ifBlank { book.workKey },
                        status = nextStatus,
                        starRating = existing.starRating ?: book.starRating,
                        lastDateRead = existing.lastDateRead.ifBlank { book.lastDateRead },
                        review = existing.review.ifBlank { book.review },
                        moods = mergeDistinctCaseInsensitive(existing.moods, book.moods),
                        tags = mergeDistinctCaseInsensitive(existing.tags, book.tags),
                        language = existing.language.ifBlank { book.language },
                    )
                    if (merged != existing) {
                        mutableBooks[matchIdx] = merged
                        index.register(merged, matchIdx)
                        updated++
                    } else {
                        skipped++
                    }
                }
            }
            current.copy(books = mutableBooks)
        }

        return ImportMergeSummary(
            addedCount = added,
            updatedCount = updated,
            skippedCount = skipped,
        )
    }

    suspend fun batchUpdateCovers(updates: Map<String, String>) {
        if (updates.isEmpty()) return
        mutate { current ->
            var changed = false
            val nextBooks = current.books.map { book ->
                val newCover = updates[book.id]
                if (!newCover.isNullOrBlank() && book.coverUrlOverride != newCover) {
                    changed = true
                    book.copy(coverUrlOverride = newCover)
                } else {
                    book
                }
            }
            if (changed) current.copy(books = nextBooks) else current
        }
    }

    suspend fun updateCachedDiscovery(recommendations: List<DiscoveryRecommendation>) {
        mutate { current ->
            current.copy(cachedDiscovery = recommendations)
        }
    }

    suspend fun dismissRecommendation(rec: DiscoveryRecommendation, nowEpochMs: Long = System.currentTimeMillis()) {
        mutate { current ->
            val dismissal = DismissedRecommendation(
                titleKey = rec.title,
                authorSurname = BookTextMatcher.authorSurname(rec.author),
                cfNodeIndex = rec.cfNodeIndex,
                timestampEpochMs = nowEpochMs,
            )
            current.copy(
                dismissedRecommendations = current.dismissedRecommendations + dismissal,
                cachedDiscovery = current.cachedDiscovery.filterNot { it.id == rec.id },
            )
        }
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        ensureLoaded()
        mutex.withLock {
            val current = _snapshot.value
            if (_isDemoMode.value) {
                val baseReal = realSnapshotBackup ?: current
                val updatedRealSettings = transform(baseReal.settings).copy(demoModeEnabled = false)
                val nextReal = baseReal.copy(settings = updatedRealSettings)
                realSnapshotBackup = nextReal
                _snapshot.value = current.copy(
                    settings = updatedRealSettings.copy(demoModeEnabled = true),
                )
                writeChannel.trySend(nextReal)
            } else {
                val next = current.copy(settings = transform(current.settings))
                if (next != current) {
                    _snapshot.value = next
                    writeChannel.trySend(next)
                }
            }
        }
    }

    /**
     * Toggles non-destructive Demo Mode: switches the active in-memory snapshot to a sample
     * library without touching the user's real library on disk, and restores the real library
     * intact when toggled off.
     */
    suspend fun setDemoMode(
        enabled: Boolean,
        demoSnapshotProvider: () -> LibrarySnapshot = StarterShelfSeed::createDemoSnapshot,
    ) {
        ensureLoaded()
        mutex.withLock {
            if (enabled == _isDemoMode.value) return@withLock
            undoStack.clear()
            _canUndo.value = false
            if (enabled) {
                val real = _snapshot.value
                realSnapshotBackup = real
                _isDemoMode.value = true
                _snapshot.value = demoSnapshotProvider().copy(
                    settings = real.settings.copy(demoModeEnabled = true),
                )
            } else {
                val restoredReal = (realSnapshotBackup ?: storage.load()).let { snap ->
                    snap.copy(settings = snap.settings.copy(demoModeEnabled = false))
                }
                realSnapshotBackup = null
                _isDemoMode.value = false
                _snapshot.value = restoredReal
            }
        }
    }

    suspend fun replaceSnapshotForDemo(demoSnapshot: LibrarySnapshot) {
        setDemoMode(enabled = true, demoSnapshotProvider = { demoSnapshot })
    }

    suspend fun exportSnapshot(): LibrarySnapshot {
        ensureLoaded()
        return mutex.withLock { _snapshot.value }
    }

    suspend fun restoreSnapshot(restored: LibrarySnapshot): BackupRestoreSummary {
        ensureLoaded()
        val persisted = mutex.withLock {
            check(!_isDemoMode.value) { "Cannot restore backup while in demo mode." }
            val localKey = _snapshot.value.settings.googleBooksApiKey
            val mergedSettings = if (restored.settings.googleBooksApiKey.isBlank() && localKey.isNotBlank()) {
                restored.settings.copy(googleBooksApiKey = localKey, demoModeEnabled = false)
            } else {
                restored.settings.copy(demoModeEnabled = false)
            }
            val next = restored.copy(settings = mergedSettings)
            // Persist atomically before updating in-memory state so a disk error never splits RAM vs disk
            // and never performs a redundant double write/fsync.
            writeMutex.withLock {
                storage.save(next)
            }
            undoStack.clear()
            _canUndo.value = false
            _snapshot.value = next
            next
        }
        return BackupRestoreSummary(
            bookCount = persisted.books.size,
            comparisonCount = persisted.comparisons.size,
        )
    }

    suspend fun clearLibraryKeepSettings() {
        ensureLoaded()
        mutex.withLock {
            check(!_isDemoMode.value) { "Cannot erase library while in demo mode." }
            val cleared = LibrarySnapshot(
                settings = _snapshot.value.settings.copy(demoModeEnabled = false),
            )
            writeMutex.withLock {
                storage.save(cleared)
            }
            undoStack.clear()
            _canUndo.value = false
            _snapshot.value = cleared
        }
    }

    private suspend fun mutate(transform: (LibrarySnapshot) -> LibrarySnapshot) {
        ensureLoaded()
        mutex.withLock {
            val current = _snapshot.value
            val next = transform(current)
            if (next != current) {
                _snapshot.value = next
                if (!_isDemoMode.value) {
                    writeChannel.trySend(next)
                }
            }
        }
    }

    private fun pushUndo(entry: UndoEntry) {
        if (undoStack.size >= 25) {
            undoStack.removeFirst()
        }
        undoStack.addLast(entry)
        _canUndo.value = true
    }

    private fun findMatchingBook(books: List<Book>, candidate: Book): Book? =
        books.firstOrNull { isSameLibraryBook(it, candidate) }

    private fun mergeDistinctCaseInsensitive(existing: List<String>, incoming: List<String>): List<String> {
        if (incoming.isEmpty()) return existing
        val seen = HashSet<String>(existing.size + incoming.size)
        val out = ArrayList<String>(existing.size + incoming.size)
        for (item in existing) {
            if (seen.add(item.trim().lowercase())) out.add(item)
        }
        for (item in incoming) {
            if (seen.add(item.trim().lowercase())) out.add(item)
        }
        return out
    }

    private inner class LibraryBookIndex(books: List<Book>) {
        private val byIsbn = HashMap<String, Int>(books.size)
        private val byWorkKey = HashMap<String, Int>(books.size)
        private val bySurname = HashMap<String, MutableList<Int>>(books.size)

        init {
            for (i in books.indices) {
                register(books[i], i)
            }
        }

        fun register(book: Book, idx: Int) {
            val isbn = BookTextMatcher.isbnCore(book.isbn)
            if (isbn.isNotEmpty() && isbn !in byIsbn) byIsbn[isbn] = idx
            val wk = BookTextMatcher.normalizeWorkKey(book.workKey)
            if (wk.isNotEmpty() && wk !in byWorkKey) byWorkKey[wk] = idx
            for (sur in BookTextMatcher.authorSurnames(book.author)) {
                val list = bySurname.getOrPut(sur) { ArrayList(2) }
                if (idx !in list) list.add(idx)
            }
        }

        fun findMatchIndex(books: List<Book>, candidate: Book): Int {
            val wk = BookTextMatcher.normalizeWorkKey(candidate.workKey)
            if (wk.isNotEmpty()) {
                byWorkKey[wk]?.let { return it }
            }
            val isbn = BookTextMatcher.isbnCore(candidate.isbn)
            if (isbn.isNotEmpty()) {
                byIsbn[isbn]?.let { idx ->
                    val existingWk = BookTextMatcher.normalizeWorkKey(books[idx].workKey)
                    if (wk.isEmpty() || existingWk.isEmpty() || wk == existingWk) return idx
                }
            }
            for (sur in BookTextMatcher.authorSurnames(candidate.author)) {
                val bucket = bySurname[sur] ?: continue
                for (idx in bucket) {
                    if (isSameLibraryBook(books[idx], candidate)) return idx
                }
            }
            return -1
        }
    }

    private fun isSameLibraryBook(a: Book, b: Book): Boolean {
        val wkA = BookTextMatcher.normalizeWorkKey(a.workKey)
        val wkB = BookTextMatcher.normalizeWorkKey(b.workKey)
        if (wkA.isNotEmpty() && wkB.isNotEmpty()) {
            return wkA == wkB
        }
        val isbnA = BookTextMatcher.isbnCore(a.isbn)
        val isbnB = BookTextMatcher.isbnCore(b.isbn)
        if (isbnA.isNotEmpty() && isbnB.isNotEmpty()) {
            if (isbnA == isbnB) return true
            // Both carry distinct valid ISBNs: only treat as same work when author & full distinct title match exactly.
            return BookTextMatcher.isSameAuthor(a.author, b.author) &&
                BookTextMatcher.isSameLibraryTitle(a.title, b.title, requireSubtitleMatch = true)
        }
        return BookTextMatcher.isSameAuthor(a.author, b.author) &&
            BookTextMatcher.isSameLibraryTitle(a.title, b.title, requireSubtitleMatch = false)
    }
}
