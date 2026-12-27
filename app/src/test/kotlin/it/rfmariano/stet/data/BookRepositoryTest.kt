package it.rfmariano.stet.data

import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.ComparisonOutcome
import it.rfmariano.stet.model.LibrarySnapshot
import it.rfmariano.stet.model.QuickPlaceState
import it.rfmariano.stet.model.ReadingStatus
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
}
