package it.rfmariano.stet.data

import it.rfmariano.stet.model.AppSettings
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.BookSourcePreference
import it.rfmariano.stet.model.ComparisonOutcome
import it.rfmariano.stet.model.ComparisonRecord
import it.rfmariano.stet.model.DiscoveryRecommendation
import it.rfmariano.stet.model.LibrarySnapshot
import it.rfmariano.stet.model.QuickPlaceState
import it.rfmariano.stet.model.ReadingStatus
import it.rfmariano.stet.model.ThemeMode
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BookRepositoryTest {

    @Test
    fun fileLibraryStorage_roundTripAndCorruptBackupRecovery() = runTest {
        val tempDir = Files.createTempDirectory("stet_storage_test").toFile()
        try {
            val file = File(tempDir, "library.json")
            val storage = FileLibraryStorage(file, UnconfinedTestDispatcher(testScheduler))
            val book = Book(id = "b1", title = "Dune", author = "Frank Herbert", status = ReadingStatus.READ)
            storage.save(LibrarySnapshot(books = listOf(book)))

            val loaded = storage.load()
            assertEquals(1, loaded.books.size)
            assertEquals("Dune", loaded.books.first().title)

            // Corrupt the file and verify backup is created before falling back
            file.writeText("{corrupt json!!!")
            val recovered = storage.load()
            assertTrue(recovered.books.isEmpty())
            val backups = tempDir.listFiles { _, name -> name.startsWith("library.json.corrupt-") && name.endsWith(".bak") }
            assertNotNull(backups)
            assertEquals(1, backups!!.size)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun mutate_waitsForEnsureLoadedAndDoesNotWipeDisk() = runTest {
        val loadGate = CompletableDeferred<Unit>()
        val existing = Book(id = "old", title = "Existing Book", author = "Author One")
        val slowStorage = object : LibraryStorage {
            var lastSaved: LibrarySnapshot? = null
            override suspend fun load(): LibrarySnapshot {
                loadGate.await()
                return LibrarySnapshot(books = listOf(existing))
            }

            override suspend fun save(snapshot: LibrarySnapshot) {
                lastSaved = snapshot
            }
        }
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val repo = BookRepository(slowStorage, dispatcher, backgroundScope)

        val addJob = launch {
            repo.addBook(Book(id = "new", title = "New Book", author = "Author Two"))
        }
        loadGate.complete(Unit)
        addJob.join()
        repo.flush()

        val titles = repo.snapshot.value.books.map { it.title }.toSet()
        assertEquals(setOf("Existing Book", "New Book"), titles)
        assertEquals(2, slowStorage.lastSaved?.books?.size)
    }

    @Test
    fun deleteBook_reconcilesSurvivingOpponentDuelStats() = runTest {
        val a = Book(id = "a", title = "Dune", author = "Frank Herbert", status = ReadingStatus.READ)
        val b = Book(id = "b", title = "Piranesi", author = "Susanna Clarke", status = ReadingStatus.READ)
        val c = Book(id = "c", title = "Hyperion", author = "Dan Simmons", status = ReadingStatus.READ)
        val storage = InMemoryLibraryStorage(LibrarySnapshot(books = listOf(a, b, c)))
        val repo = BookRepository(storage, UnconfinedTestDispatcher(testScheduler), backgroundScope)

        repo.recordDuel("a", "b", ComparisonOutcome.BOOK_A)
        repo.recordDuel("b", "c", ComparisonOutcome.BOOK_A)
        assertEquals(2, repo.snapshot.value.books.first { it.id == "b" }.comparisonCount)
        assertEquals(1, repo.snapshot.value.books.first { it.id == "b" }.wins)
        assertEquals(1, repo.snapshot.value.books.first { it.id == "b" }.losses)

        // Delete book A -> B's loss against A must be removed cleanly!
        repo.deleteBook("a")
        val survivingB = repo.snapshot.value.books.first { it.id == "b" }
        assertEquals(1, survivingB.comparisonCount)
        assertEquals(1, survivingB.wins)
        assertEquals(0, survivingB.losses)
        assertEquals(1, repo.snapshot.value.comparisons.size)
    }

    @Test
    fun undoLastDuel_restoresQuickPlaceStateAndPlacedRatingAtomically() = runTest {
        val a = Book(id = "a", title = "Dune", author = "Frank Herbert", rating = 1500.0)
        val b = Book(id = "b", title = "Piranesi", author = "Susanna Clarke", rating = 1650.0)
        val storage = InMemoryLibraryStorage(LibrarySnapshot(books = listOf(a, b)))
        val repo = BookRepository(storage, UnconfinedTestDispatcher(testScheduler), backgroundScope)

        val qpState = QuickPlaceState("a", listOf("b"), lowIndex = 0, highIndex = 0, step = 1, maxSteps = 1)
        repo.recordDuel(
            bookAId = "a",
            bookBId = "b",
            outcome = ComparisonOutcome.BOOK_A,
            previousQuickPlace = qpState,
            overridePlacedRating = "a" to 1685.0,
        )
        assertEquals(1685.0, repo.snapshot.value.books.first { it.id == "a" }.rating, 0.01)

        val undone = repo.undoLastDuel()
        assertEquals(qpState, undone?.previousQuickPlace)
        assertEquals(1500.0, repo.snapshot.value.books.first { it.id == "a" }.rating, 0.01)
        assertTrue(repo.snapshot.value.comparisons.isEmpty())
    }

    @Test
    fun undoLastDuel_restoresOnlyDuelRatingsAndPreservesLaterEditsAndSettings() = runTest {
        val a = Book(id = "a", title = "Dune", author = "Frank Herbert", rating = 1500.0, status = ReadingStatus.READ)
        val b = Book(id = "b", title = "Piranesi", author = "Susanna Clarke", rating = 1600.0, status = ReadingStatus.READ)
        val storage = InMemoryLibraryStorage(LibrarySnapshot(books = listOf(a, b)))
        val repo = BookRepository(storage, UnconfinedTestDispatcher(testScheduler), backgroundScope)

        repo.recordDuel("a", "b", ComparisonOutcome.BOOK_A)
        assertTrue(repo.snapshot.value.books.first { it.id == "a" }.rating > 1500.0)
        assertEquals(1, repo.snapshot.value.comparisons.size)

        // Make non-duel edits after the duel: add book, edit note, change status, change settings
        val added = Book(id = "c", title = "Hyperion", author = "Dan Simmons", status = ReadingStatus.TO_READ)
        repo.addBook(added)
        repo.updateBook("a") { it.copy(notes = "Desert masterpiece") }
        repo.updateBook("b") { it.copy(status = ReadingStatus.CURRENTLY_READING) }
        repo.updateSettings {
            it.copy(
                themeMode = ThemeMode.DARK,
                searchSource = BookSourcePreference.NONE,
                coverSource = BookSourcePreference.NONE,
            )
        }

        // Undo the duel: only ratings/duel stats and comparison must be reverted
        repo.undoLastDuel()

        val snap = repo.snapshot.value
        assertEquals(3, snap.books.size)
        assertTrue(snap.comparisons.isEmpty())

        val restoredA = snap.books.first { it.id == "a" }
        assertEquals(1500.0, restoredA.rating, 0.01)
        assertEquals(0, restoredA.comparisonCount)
        assertEquals(0, restoredA.wins)
        assertEquals("Desert masterpiece", restoredA.notes)

        val restoredB = snap.books.first { it.id == "b" }
        assertEquals(1600.0, restoredB.rating, 0.01)
        assertEquals(0, restoredB.comparisonCount)
        assertEquals(0, restoredB.losses)
        assertEquals(ReadingStatus.CURRENTLY_READING, restoredB.status)

        assertTrue(snap.books.any { it.id == "c" && it.title == "Hyperion" })
        assertEquals(ThemeMode.DARK, snap.settings.themeMode)
        assertEquals(BookSourcePreference.NONE, snap.settings.searchSource)
        assertEquals(BookSourcePreference.NONE, snap.settings.coverSource)
    }

    @Test
    fun importAndAddBook_doesNotMergeDifferentSeriesBooksSharingColonPrefix() = runTest {
        val storage = InMemoryLibraryStorage(LibrarySnapshot())
        val repo = BookRepository(storage, UnconfinedTestDispatcher(testScheduler), backgroundScope)

        val heir = Book(
            id = "sw1",
            title = "Star Wars: Heir to the Empire",
            author = "Timothy Zahn",
            isbn = "9780553296129",
        )
        val thrawn = Book(
            id = "sw2",
            title = "Star Wars: Thrawn",
            author = "Timothy Zahn",
            isbn = "9780345511270",
        )
        val summary = repo.importBooks(listOf(heir, thrawn))
        assertEquals(2, summary.addedCount)
        assertEquals(2, repo.snapshot.value.books.size)

        // Adding a third series entry by hand must not collide with existing ones
        val alliances = Book(
            id = "sw3",
            title = "Star Wars: Thrawn: Alliances",
            author = "Timothy Zahn",
            isbn = "9780525480488",
        )
        val saved = repo.addBook(alliances)
        assertEquals("Star Wars: Thrawn: Alliances", saved.title)
        assertEquals(3, repo.snapshot.value.books.size)

        // A genuine subtitle variant of the same book (one without subtitle) still merges
        repo.addBook(Book(id = "sap1", title = "Sapiens", author = "Yuval Noah Harari"))
        val merged = repo.addBook(
            Book(id = "sap2", title = "Sapiens: A Brief History of Humankind", author = "Yuval Noah Harari"),
        )
        assertEquals("sap1", merged.id)
        assertEquals(4, repo.snapshot.value.books.size)
    }

    @Test
    fun libraryBackupCodec_roundTripSanitizesAndRejectsInvalidJson() {
        val bookA = Book(id = "a", title = "Dune", author = "Frank Herbert", status = ReadingStatus.READ, rating = 1710.0)
        val bookB = Book(id = "b", title = "Piranesi", author = "Susanna Clarke", status = ReadingStatus.READ, rating = 1650.0)
        val validComp = ComparisonRecord("c1", "a", "b", ComparisonOutcome.BOOK_A, 1234L)
        val danglingComp = ComparisonRecord("c2", "a", "missing", ComparisonOutcome.BOOK_A, 1235L)
        val snapshot = LibrarySnapshot(
            version = 1,
            books = listOf(bookA, bookB),
            comparisons = listOf(validComp, danglingComp),
            cachedDiscovery = listOf(
                DiscoveryRecommendation(id = "r1", title = "Hyperion", author = "Dan Simmons"),
            ),
            settings = AppSettings(
                themeMode = ThemeMode.DARK,
                searchSource = BookSourcePreference.GOOGLE_BOOKS,
                googleBooksApiKey = "test-key",
            ),
        )

        val encoded = LibraryBackupCodec.encode(snapshot)
        val decoded = LibraryBackupCodec.decode(encoded)

        assertEquals(2, decoded.books.size)
        assertEquals(listOf(validComp), decoded.comparisons)
        assertTrue(decoded.cachedDiscovery.isEmpty())
        assertEquals(ThemeMode.DARK, decoded.settings.themeMode)
        // API key must never be leaked in exported backup JSON
        assertEquals("", decoded.settings.googleBooksApiKey)
        assertFalse(encoded.contains("test-key"))

        assertThrows(IllegalArgumentException::class.java) { LibraryBackupCodec.decode("") }
        assertThrows(IllegalArgumentException::class.java) { LibraryBackupCodec.decode("[]") }
        assertThrows(IllegalArgumentException::class.java) { LibraryBackupCodec.decode("{}") }
        assertThrows(IllegalArgumentException::class.java) { LibraryBackupCodec.decode("""{"unrelated":123}""") }
        // Missing 'books' array must be rejected so unrelated JSON with 'version' cannot wipe the shelf
        assertThrows(IllegalArgumentException::class.java) { LibraryBackupCodec.decode("""{"version":1}""") }
        assertThrows(IllegalArgumentException::class.java) { LibraryBackupCodec.decode("""{"settings":{}}""") }
        // Unsupported future schema version must be rejected
        assertThrows(IllegalArgumentException::class.java) { LibraryBackupCodec.decode("""{"version":99,"books":[]}""") }

        // Deduplicates duplicate book IDs and sanitizes corrupted Glicko fields
        val messy = """
            {
              "version": 1,
              "books": [
                {"id": "dup", "title": "First", "author": "Author A", "ratingDeviation": 0.0, "wins": -3},
                {"id": "dup", "title": "Duplicate", "author": "Author A"},
                {"id": "  ", "title": "Blank ID", "author": "Author B"}
              ],
              "comparisons": [
                {"id": "c1", "bookAId": "dup", "bookBId": "dup", "outcome": "BOOK_A"}
              ]
            }
        """.trimIndent()
        val sanitized = LibraryBackupCodec.decode(messy)
        assertEquals(1, sanitized.books.size)
        assertEquals("First", sanitized.books.first().title)
        assertEquals(55.0, sanitized.books.first().ratingDeviation, 0.01)
        assertEquals(0, sanitized.books.first().wins)
        assertTrue(sanitized.comparisons.isEmpty())
    }

    @Test
    fun importBooks_neverMergesDistinctSeriesEntriesSharingPrefixOrRomanNumerals() = runTest {
        val storage = InMemoryLibraryStorage(LibrarySnapshot())
        val repo = BookRepository(storage, UnconfinedTestDispatcher(testScheduler), backgroundScope)

        val incoming = listOf(
            Book(id = "s1", title = "The Adventures of Sherlock Holmes", author = "Arthur Conan Doyle", isbn = "9780140439076"),
            Book(id = "s2", title = "The Memoirs of Sherlock Holmes", author = "Arthur Conan Doyle", isbn = "9780140439083"),
            Book(id = "s3", title = "The Return of Sherlock Holmes", author = "Arthur Conan Doyle", isbn = "9780140439090"),
            Book(id = "l1", title = "Little House in the Big Woods", author = "Laura Ingalls Wilder", isbn = "9780064400015"),
            Book(id = "l2", title = "Little House on the Prairie", author = "Laura Ingalls Wilder", isbn = "9780064400022"),
            Book(id = "p1", title = "Percy Jackson and the Lightning Thief", author = "Rick Riordan", isbn = "9780786838653"),
            Book(id = "p2", title = "Percy Jackson and the Sea of Monsters", author = "Rick Riordan", isbn = "9781423103349"),
            Book(id = "h1", title = "Henry VI, Part I", author = "William Shakespeare", isbn = "9780743484992"),
            Book(id = "h2", title = "Henry VI, Part II", author = "William Shakespeare", isbn = "9780743485005"),
        )
        val summary = repo.importBooks(incoming)
        assertEquals(incoming.size, summary.addedCount)
        assertEquals(0, summary.updatedCount)
        assertEquals(0, summary.skippedCount)
        assertEquals(incoming.size, repo.snapshot.value.books.size)

        // Distinct authors sharing first initial and surname must also remain distinct
        val authors = repo.importBooks(
            listOf(
                Book(id = "k1", title = "The Outsider", author = "Stephen King"),
                Book(id = "k2", title = "The Outsider", author = "Sarah King"),
            ),
        )
        assertEquals(2, authors.addedCount)
    }

    @Test
    fun restoreSnapshot_replacesLibraryClearsUndoAndPersistsImmediately() = runTest {
        val tempDir = Files.createTempDirectory("stet_restore_test").toFile()
        try {
            val file = File(tempDir, "library.json")
            val dispatcher = UnconfinedTestDispatcher(testScheduler)
            val storage = FileLibraryStorage(file, dispatcher)
            val repo = BookRepository(storage, dispatcher, backgroundScope)

            val initialA = Book(id = "a", title = "Old A", author = "Author A")
            val initialB = Book(id = "b", title = "Old B", author = "Author B")
            repo.addBook(initialA)
            repo.addBook(initialB)
            repo.updateSettings { it.copy(googleBooksApiKey = "local-secret") }
            repo.recordDuel("a", "b", ComparisonOutcome.BOOK_A)
            assertTrue(repo.canUndo.value)

            val restoredBook = Book(id = "r1", title = "Restored Book", author = "Restored Author", rating = 1820.0)
            val restoredSnapshot = LibrarySnapshot(
                books = listOf(restoredBook),
                settings = AppSettings(themeMode = ThemeMode.LIGHT, googleBooksApiKey = ""),
            )

            val summary = repo.restoreSnapshot(restoredSnapshot)
            assertEquals(1, summary.bookCount)
            assertEquals(0, summary.comparisonCount)
            assertFalse(repo.canUndo.value)
            assertEquals(listOf("Restored Book"), repo.snapshot.value.books.map { it.title })

            val reloaded = storage.load()
            assertEquals(listOf("Restored Book"), reloaded.books.map { it.title })
            // Preserves local API key when restored backup redacted it
            assertEquals("local-secret", reloaded.settings.googleBooksApiKey)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun setDemoMode_isNonDestructiveAndPersistsSettingsToRealLibrary() = runTest {
        val tempDir = Files.createTempDirectory("stet_demo_test").toFile()
        try {
            val file = File(tempDir, "library.json")
            val dispatcher = UnconfinedTestDispatcher(testScheduler)
            val storage = FileLibraryStorage(file, dispatcher)
            val realBook = Book(id = "real-1", title = "My Real Book", author = "Real Author", status = ReadingStatus.READ)
            storage.save(LibrarySnapshot(books = listOf(realBook)))

            val repo = BookRepository(storage, dispatcher, backgroundScope)
            repo.ensureLoaded()
            assertFalse(repo.isDemoMode.value)

            repo.setDemoMode(true)
            assertTrue(repo.isDemoMode.value)
            assertTrue(repo.snapshot.value.books.any { it.id == "demo-1" })
            repo.addBook(Book(id = "demo-extra", title = "Temporary Demo Book", author = "Temp"))
            repo.updateSettings { it.copy(amoledBlack = true, themeMode = ThemeMode.DARK) }
            repo.flush()

            val onDiskDuringDemo = storage.load()
            assertEquals(listOf("My Real Book"), onDiskDuringDemo.books.map { it.title })
            assertTrue(onDiskDuringDemo.settings.amoledBlack)
            assertEquals(ThemeMode.DARK, onDiskDuringDemo.settings.themeMode)
            assertFalse(onDiskDuringDemo.settings.demoModeEnabled)

            repo.setDemoMode(false)
            assertFalse(repo.isDemoMode.value)
            assertEquals(listOf("My Real Book"), repo.snapshot.value.books.map { it.title })
            assertTrue(repo.snapshot.value.settings.amoledBlack)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun libraryBackupCodec_inspectDetectsAlreadyCurrentAndChangesEvenWithLocalApiKey() {
        val bookA = Book(id = "a", title = "Dune", author = "Frank Herbert", status = ReadingStatus.READ)
        val current = LibrarySnapshot(
            books = listOf(bookA),
            cachedDiscovery = listOf(DiscoveryRecommendation(id = "r1", title = "Hyperion", author = "Dan Simmons")),
            settings = AppSettings(themeMode = ThemeMode.DARK, amoledBlack = true, googleBooksApiKey = "local-secret"),
        )
        val sameJson = LibraryBackupCodec.encode(current)
        val sameInspection = LibraryBackupCodec.inspect(sameJson, current)
        assertFalse(sameInspection.hasChanges)
        assertEquals(1, sameInspection.backupCounts.bookCount)
        assertEquals(0, sameInspection.backupCounts.comparisonCount)

        val changedJson = LibraryBackupCodec.encode(
            current.copy(books = current.books + Book(id = "b", title = "Piranesi", author = "Susanna Clarke")),
        )
        val changedInspection = LibraryBackupCodec.inspect(changedJson, current)
        assertTrue(changedInspection.hasChanges)
        assertEquals(2, changedInspection.backupCounts.bookCount)
        assertEquals(1, changedInspection.currentCounts.bookCount)
    }
}
