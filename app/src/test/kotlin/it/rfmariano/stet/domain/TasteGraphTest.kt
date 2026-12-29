package it.rfmariano.stet.domain

import it.rfmariano.stet.domain.graph.TasteBookNode
import it.rfmariano.stet.domain.graph.TasteGraph
import it.rfmariano.stet.domain.text.BookTextMatcher
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TasteGraphTest {

    @Test
    fun isbnCore_preserves979PrefixesWithoutCollidingWith978OrIsbn10() {
        // Bug #9 fix: 978 strips prefix to 9 digits; 979 keeps 12 digits!
        assertEquals("044117271", BookTextMatcher.isbnCore("978-0-441-17271-9"))
        assertEquals("044117271", BookTextMatcher.isbnCore("0441172717"))
        assertEquals("979125967123", BookTextMatcher.isbnCore("979-12-5967-123-4"))
        assertNotEquals(
            BookTextMatcher.isbnCore("9781259671234"),
            BookTextMatcher.isbnCore("9791259671234"),
        )
    }

    @Test
    fun binaryV2Parser_rejectsBadMagicAndUnsupportedV1Version() {
        fun gzipBytes(block: DataOutputStream.() -> Unit): ByteArray {
            val baos = ByteArrayOutputStream()
            GZIPOutputStream(baos).use { gz ->
                DataOutputStream(gz).use(block)
            }
            return baos.toByteArray()
        }

        val badMagic = gzipBytes {
            writeBytes("NOPE")
            writeByte(2)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TasteGraph.loadFromStream(ByteArrayInputStream(badMagic))
        }

        val v1Bytes = gzipBytes {
            writeBytes("FCFG")
            writeByte(1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TasteGraph.loadFromStream(ByteArrayInputStream(v1Bytes))
        }
    }

    @Test
    fun binaryV2Parser_roundTripsNodesEdgesIsbn979AndSurnameLookup() {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { gz ->
            val dos = DataOutputStream(gz)
            fun writeStr16(s: String) {
                val b = s.toByteArray(Charsets.UTF_8)
                dos.writeShort(b.size)
                dos.write(b)
            }
            fun writeStr8(s: String) {
                val b = s.toByteArray(Charsets.UTF_8)
                dos.writeByte(b.size)
                dos.write(b)
            }

            dos.writeBytes("FCFG")
            dos.writeByte(2) // version
            dos.writeShort(2) // numBooks
            dos.writeByte(2) // numTags
            dos.writeByte(1) // numCountries
            dos.writeShort(1) // numSeries
            dos.writeInt(2) // numEdges

            writeStr16("science-fiction")
            writeStr16("classics")
            writeStr16("Italy")
            writeStr16("Dune")

            // Interned author vocab
            dos.writeShort(2)
            writeStr16("Frank Herbert")
            writeStr16("Italo Calvino")

            // Book 0: Dune
            writeStr16("Dune")
            dos.writeShort(0) // authorId
            writeStr8("9780441172719")
            writeStr8("OL893415W")
            dos.writeShort(1965)
            dos.writeShort(432) // 4.32
            dos.writeInt(25000)
            dos.writeByte(255) // no country
            dos.writeShort(0) // series 0 ("Dune")
            dos.writeByte(10) // #1.0
            dos.writeByte(TasteBookNode.FLAG_AWARD_WINNER)
            dos.writeByte(2) // 2 tags
            dos.writeByte(0)
            dos.writeByte(1)

            // Book 1: Italian 979-12 ISBN book
            writeStr16("Le città invisibili")
            dos.writeShort(1)
            writeStr8("9791259671234")
            writeStr8("OL14933414W")
            dos.writeShort(1972)
            dos.writeShort(440)
            dos.writeInt(12000)
            dos.writeByte(0) // Italy
            dos.writeShort(65535) // no series
            dos.writeByte(0)
            dos.writeByte(0)
            dos.writeByte(1)
            dos.writeByte(1)

            // Edges: 0 -> 1, 1 -> 0
            dos.writeByte(1)
            dos.writeShort(1)
            dos.writeShort(65535)
            dos.writeByte(1)
            dos.writeShort(0)
            dos.writeShort(32768)
        }

        val graph = TasteGraph.loadFromStream(ByteArrayInputStream(baos.toByteArray()))
        assertEquals(2, graph.size)
        assertEquals(2, graph.totalEdges)
        assertEquals(0, graph.findByIsbn("0441172717"))
        assertEquals(1, graph.findByIsbn("979-12-5967-123-4"))
        assertEquals(-1, graph.findByIsbn("978-12-5967-123-4"))
        assertEquals(0, graph.matchBook("Dune", "Frank Herbert"))
        assertEquals(1, graph.matchBook("Le citta invisibili", "Italo Calvino"))
        assertEquals(listOf("science-fiction", "classics"), graph.tagsOf(0))
        assertEquals("Dune", graph.nodeAt(0).series)
        assertEquals(1.0, graph.nodeAt(0).seriesPosition, 0.01)
    }

    @Test
    fun textMatcher_handlesSubtitlesAdaptationsMultiAuthorsCognatesAndSequelGuard() {
        // Period-separated European subtitles split cleanly, while abbreviations/dates/ellipses stay intact
        assertEquals("sampletitle", BookTextMatcher.normalizeTitleKey("Sample Title. A Long Explanatory Subtitle"))
        assertEquals("mrsdalloway", BookTextMatcher.normalizeTitleKey("Mrs. Dalloway"))
        assertEquals("120499", BookTextMatcher.normalizeTitleKey("12.04.99"))
        assertEquals("leadingdots", BookTextMatcher.normalizeTitleKey("... Leading Dots"))
        assertEquals("samplework", BookTextMatcher.normalizeTitleKey("Sample Work adapted for Young Adults"))

        // Multi-author strings and middle names
        assertEquals(listOf("doe", "smith"), BookTextMatcher.authorSurnames("Jane Doe, John Smith"))
        assertEquals(true, BookTextMatcher.isSameAuthor("Jane Doe, John Smith", "John Smith"))
        assertEquals(true, BookTextMatcher.isSameAuthor("A. B. Example", "Alice B. Example"))
        assertEquals(false, BookTextMatcher.isSameAuthor("Albert Camus", "Stephen King"))

        // Algorithmic cognate matching across Romance/English titles without hardcoded aliases
        assertEquals(true, BookTextMatcher.isSameWorkTitle("La divina commedia", "The Divine Comedy"))
        assertEquals(true, BookTextMatcher.isSameWorkTitle("Le Comte de Monte-Cristo", "The Count of Monte Cristo"))

        // Sequel titles must never collide
        assertEquals(false, BookTextMatcher.isSameWorkTitle("Dune", "Dune Messiah"))
        assertEquals(false, BookTextMatcher.isSameWorkTitle("Foundation", "Foundation and Empire"))

        // Different series books sharing a colon/dash prefix must never collide
        assertEquals(false, BookTextMatcher.isSameWorkTitle("Star Wars: Thrawn", "Star Wars: Heir to the Empire"))
        assertEquals(false, BookTextMatcher.isSameWorkTitle("Star Wars: Thrawn", "Star Wars: Thrawn: Alliances"))
        assertEquals(false, BookTextMatcher.isSameWorkTitle("Mistborn: The Final Empire", "Mistborn: The Well of Ascension"))
        assertEquals(false, BookTextMatcher.isSameWorkTitle("Harry Potter: Volume 1", "Harry Potter: Volume 2"))

        // Matching subtitles, series parentheticals, missing subtitle, or generic subtitle still match
        assertEquals(true, BookTextMatcher.isSameWorkTitle("Star Wars: Thrawn", "Star Wars: Thrawn (Thrawn, #1)"))
        assertEquals(true, BookTextMatcher.isSameWorkTitle("Sapiens", "Sapiens: A Brief History of Humankind"))
        assertEquals(true, BookTextMatcher.isSameWorkTitle("The Goldfinch: A Novel", "The Goldfinch: Pulitzer Edition"))

        // Generalized non-collision invariants: ordinal/Roman numerals, shared prefixes, leading English words, abbreviations, author first names
        assertEquals(false, BookTextMatcher.isSameWorkTitle("Chronicle Part I", "Chronicle Part II"))
        assertEquals(false, BookTextMatcher.isSameWorkTitle("Chronicle Vol. 1", "Chronicle Vol. 2"))
        assertEquals(false, BookTextMatcher.isSameWorkTitle("Chronicles of Alpha Beta", "Tales of Alpha Beta"))
        assertEquals(false, BookTextMatcher.isSameWorkTitle("Journey in the Quiet Woods", "Journey on the Open Plain"))
        assertEquals("irobot", BookTextMatcher.normalizeTitleKey("I, Robot"))
        assertEquals("diehard", BookTextMatcher.normalizeTitleKey("Die Hard"))
        assertEquals("deptofspeculation", BookTextMatcher.normalizeTitleKey("Dept. of Speculation"))
        assertEquals("500daysofsummer", BookTextMatcher.normalizeTitleKey("(500) Days of Summer"))
        assertEquals(false, BookTextMatcher.isSameAuthor("Stephen King", "Sarah King"))
        assertEquals(true, BookTextMatcher.isSameAuthor("S. King", "Stephen King"))
        assertEquals("9780441172719", BookTextMatcher.cleanIsbn("978-0-441-17271-9"))
        assertEquals("", BookTextMatcher.cleanIsbn("uid-x-123456789"))
    }

    @Test
    fun tasteGraph_doesNotMatchDifferentSubtitleSeriesBookToWrongNode() {
        val graph = TasteGraph.fromSynthetic(
            nodes = listOf(
                TasteBookNode(0, "Star Wars: Heir to the Empire", "Timothy Zahn", "9780553296129", "OL1W", 1991, 4.2, 5000, "United States", "Thrawn", 1.0, 0),
            ),
            tagsPerNode = listOf(listOf("science-fiction")),
            edgesPerNode = listOf(emptyList()),
        )
        assertEquals(0, graph.matchBook("Star Wars: Heir to the Empire", "Timothy Zahn"))
        assertEquals(-1, graph.matchBook("Star Wars: Thrawn", "Timothy Zahn"))
    }

    @Test
    fun binaryV3Parser_roundTripsMultilingualAliasesAndMatchesLocalizedEditions() {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { gz ->
            val dos = DataOutputStream(gz)
            fun writeStr16(s: String) {
                val b = s.toByteArray(Charsets.UTF_8)
                dos.writeShort(b.size)
                dos.write(b)
            }
            fun writeStr8(s: String) {
                val b = s.toByteArray(Charsets.UTF_8)
                dos.writeByte(b.size)
                dos.write(b)
            }

            dos.writeBytes("FCFG")
            dos.writeByte(3) // version 3
            dos.writeShort(1) // numBooks
            dos.writeByte(1) // numTags
            dos.writeByte(0) // numCountries
            dos.writeShort(0) // numSeries
            dos.writeInt(0) // numEdges

            writeStr16("classics")
            dos.writeShort(1)
            writeStr16("Frances Hodgson Burnett")

            writeStr16("The Secret Garden")
            dos.writeShort(0)
            writeStr8("9780064401883")
            writeStr8("OL1W")
            dos.writeShort(1911)
            dos.writeShort(420)
            dos.writeInt(5000)
            dos.writeByte(255)
            dos.writeShort(65535)
            dos.writeByte(0)
            dos.writeByte(0)
            dos.writeByte(1)
            dos.writeByte(0)

            // 0 edges
            dos.writeByte(0)

            // v3 trailing alias CSR table
            dos.writeInt(2)
            dos.writeByte(2)
            writeStr8("giardinosegreto")
            writeStr8("jardinsecreto")
        }

        val graph = TasteGraph.loadFromStream(ByteArrayInputStream(baos.toByteArray()))
        assertEquals(listOf("giardinosegreto", "jardinsecreto"), graph.aliasesOf(0))
        assertEquals(0, graph.matchBook("Il giardino segreto", "Frances Hodgson Burnett"))
        assertEquals(0, graph.matchBook("El jardín secreto", "F. H. Burnett"))
    }
}
