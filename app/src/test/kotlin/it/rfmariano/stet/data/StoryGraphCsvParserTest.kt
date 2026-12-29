package it.rfmariano.stet.data

import it.rfmariano.stet.model.ImportPriorMode
import it.rfmariano.stet.model.ReadingStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryGraphCsvParserTest {

    private val sampleCsv = """
        Title,Authors,Contributors,ISBN/UID,Format,Read Status,Date Added,Last Date Read,Dates Read,Read Count,Moods,Pace,Character- or Plot-Driven?,Strong Character Development?,Loveable Characters?,Diverse Characters?,Flawed Characters?,Star Rating,Review,Content Warnings,Content Warning Description,Tags,Owned?
        "Dune","Frank Herbert","",9780441172719,paperback,read,2024/01/01,2024/03/15,2024/03/15,1,"adventurous, challenging",medium,,,,,,5.0,"<p>First paragraph.</p><p>Second paragraph.<br/>Third line.</p>",,,"sci-fi, classics",Yes
        "The Left Hand of Darkness","Ursula K. Le Guin","",9780441478125,ebook,read,2024/02/01,2024/04/10,2024/04/10,1,"reflective",slow,,,,,,4.0,"Great prose",,,"sci-fi",No
        "The Alchemist","Paulo Coelho","",9780062315007,paperback,did-not-finish,2024/02/05,,,,"",,,,,,1.5,"Not for me",,,"philosophy",No
        "Hyperion","Dan Simmons","",9780553283686,paperback,"",2024/02/10,,,,,,,,,,,,"",,,"space-opera",Yes
        "","Missing Title Author","",1234567890,paperback,read,,,,,,,,,,,,,,,,,No
    """.trimIndent()

    @Test
    fun parse_handlesQuotedCommasHtmlReviewsAndEmptyStatuses() {
        val result = StoryGraphCsvParser.parse(sampleCsv)
        assertEquals(4, result.rows.size)
        assertEquals(2, result.ownedCount)
        assertEquals(1, result.skippedRows)

        val dune = result.rows[0]
        assertEquals("Dune", dune.title)
        assertEquals("Frank Herbert", dune.author)
        assertEquals("9780441172719", dune.isbn)
        assertEquals(ReadingStatus.READ, dune.status)
        assertEquals("2024-03-15", dune.lastDateRead)
        assertEquals(listOf("adventurous", "challenging"), dune.moods)
        // Verifies newline preservation inside HTML reviews (cleanReview bug fix!)
        assertTrue(dune.review.contains("First paragraph.\n\nSecond paragraph.\nThird line."))

        assertEquals(ReadingStatus.DID_NOT_FINISH, result.rows[2].status)
        assertEquals(ReadingStatus.TO_READ, result.rows[3].status)
    }

    @Test
    fun materialize_freshSlateIgnoresStarRatingsAndStartsEqual() {
        val parsed = StoryGraphCsvParser.parse(sampleCsv)
        val books = StoryGraphCsvParser.materialize(parsed.rows, ImportPriorMode.FRESH_SLATE)
        assertTrue(books.all { it.rating == 1500.0 && it.ratingDeviation == 350.0 })
    }

    @Test
    fun materialize_softPriorSeedsOrderWithoutHighCertainty() {
        val parsed = StoryGraphCsvParser.parse(sampleCsv)
        val books = StoryGraphCsvParser.materialize(parsed.rows, ImportPriorMode.SOFT_PRIOR)
        val dune = books.first { it.title == "Dune" }
        val leftHand = books.first { it.title == "The Left Hand of Darkness" }
        val dnf = books.first { it.title == "The Alchemist" }

        assertTrue(dune.rating > leftHand.rating)
        assertEquals(280.0, dune.ratingDeviation, 0.01)
        // DNF keeps neutral rating/RD
        assertEquals(1500.0, dnf.rating, 0.01)
        assertEquals(350.0, dnf.ratingDeviation, 0.01)
    }

    @Test
    fun parse_handlesMidFieldQuotesCommaRatingsDatesAndRejectsNonIsbnUids() {
        val trickyCsv = listOf(
            "Title,Authors,ISBN/UID,Read Status,Last Date Read,Star Rating,Review",
            "6\" Edition Guide,Author One,uid-x-123456789,read,2025/4/9,\"4,5\",\"Line 1\"\"quoted\"\".\"",
            "Second Book,Author Two,9780441172719,read,2025/12/1,5.0,Clean review",
        ).joinToString("\r\n")

        val result = StoryGraphCsvParser.parse(trickyCsv)
        assertEquals(2, result.rows.size)
        assertEquals("""6" Edition Guide""", result.rows[0].title)
        assertEquals("", result.rows[0].isbn)
        assertEquals("2025-04-09", result.rows[0].lastDateRead)
        assertEquals(4.5, result.rows[0].starRating ?: 0.0, 0.001)
        assertEquals("Second Book", result.rows[1].title)
        assertEquals("9780441172719", result.rows[1].isbn)
        assertEquals("2025-12-01", result.rows[1].lastDateRead)
    }
}
