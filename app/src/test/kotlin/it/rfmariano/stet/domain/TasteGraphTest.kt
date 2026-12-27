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
}
