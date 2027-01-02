package it.rfmariano.stet.domain

import it.rfmariano.stet.domain.discovery.CfScorer
import it.rfmariano.stet.domain.discovery.DiscoveryEngine
import it.rfmariano.stet.domain.discovery.SeriesGuard
import it.rfmariano.stet.domain.graph.TasteBookNode
import it.rfmariano.stet.domain.graph.TasteGraph
import it.rfmariano.stet.domain.planner.ReadingPlanBuilder
import it.rfmariano.stet.domain.preference.SignedPreferenceModel
import it.rfmariano.stet.domain.preference.ThemeTaxonomy
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.DiscoveryFilter
import it.rfmariano.stet.model.ReadingPlanConfig
import it.rfmariano.stet.model.ReadingStatus
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RankingAndMatchingUpgradeTest {

    @Test
    fun binaryV4Parser_roundTripsCoverIdsLocalizedTitlesSecondaryWorkKeysAndPrestigeFlag() {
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
            dos.writeByte(4) // version 4
            dos.writeShort(2) // numBooks
            dos.writeByte(2) // numTags
            dos.writeByte(1) // numCountries
            dos.writeShort(0) // numSeries
            dos.writeInt(2) // numEdges

            writeStr16("popular-science")
            writeStr16("psychology")
            writeStr16("United Kingdom")

            dos.writeShort(2)
            writeStr16("Matthew Walker")
            writeStr16("Adam Grant")

            // Book 0: Why We Sleep
            writeStr16("Why We Sleep")
            dos.writeShort(0)
            writeStr8("9781501144318")
            writeStr8("OL19752315W")
            dos.writeShort(2017)
            dos.writeShort(442)
            dos.writeInt(18000)
            dos.writeByte(0)
            dos.writeShort(65535)
            dos.writeByte(0)
            dos.writeByte(TasteBookNode.FLAG_NON_FICTION or TasteBookNode.FLAG_PRESTIGE_AUTHOR)
            dos.writeByte(2)
            dos.writeByte(0)
            dos.writeByte(1)

            // Book 1: Think Again
            writeStr16("Think Again")
            dos.writeShort(1)
            writeStr8("9781984878106")
            writeStr8("OL22484556W")
            dos.writeShort(2021)
            dos.writeShort(425)
            dos.writeInt(14000)
            dos.writeByte(255)
            dos.writeShort(65535)
            dos.writeByte(0)
            dos.writeByte(TasteBookNode.FLAG_NON_FICTION or TasteBookNode.FLAG_AWARD_WINNER)
            dos.writeByte(1)
            dos.writeByte(1)

            // Edges (unsigned UInt16)
            dos.writeByte(1)
            dos.writeShort(1)
            dos.writeShort(65535)
            dos.writeByte(1)
            dos.writeShort(0)
            dos.writeShort(50000)

            // v3 aliases CSR (folded, deduplicated against localizedTitles)
            dos.writeInt(1)
            dos.writeByte(1)
            writeStr8("grossebuchvomschlaf")
            dos.writeByte(0)

            // v4 Block 1: coverIds Int32[2]
            dos.writeInt(8231990)
            dos.writeInt(-1)

            // v4 Block 2: localizedTitles CSR (total=3)
            dos.writeInt(3)
            dos.writeByte(2)
            dos.writeByte(0) // it
            writeStr16("Perché dormiamo")
            dos.writeByte(3) // de
            writeStr16("Das große Buch vom Schlaf")
            dos.writeByte(1)
            dos.writeByte(0) // it
            writeStr16("Pensaci ancora")

            // v4 Block 3: secondaryWorkKeys
            dos.writeInt(1)
            writeStr8("OL31679442W")
            dos.writeShort(1)
        }

        val graph = TasteGraph.loadFromStream(ByteArrayInputStream(baos.toByteArray()))
        assertEquals(4, graph.formatVersion)
        assertEquals(8231990, graph.nodeAt(0).coverId)
        assertEquals(-1, graph.nodeAt(1).coverId)
        assertTrue(graph.nodeAt(0).isPrestigeAuthor)
        assertFalse(graph.nodeAt(0).isAwardWinner)
        assertTrue(graph.nodeAt(1).isAwardWinner)
        assertEquals("Perché dormiamo", graph.localizedTitleOf(0, "it"))
        assertEquals("Das große Buch vom Schlaf", graph.localizedTitleOf(0, "de"))
        assertEquals("Pensaci ancora", graph.localizedTitleOf(1, "it"))
        assertNull(graph.localizedTitleOf(1, "fr"))

        // Localized display titles automatically index into matchBook without duplicating alias bytes!
        assertEquals(0, graph.matchBook("Perché dormiamo", "Matthew Walker"))
        assertEquals(0, graph.matchBook("Das große Buch vom Schlaf", "Matthew Walker"))
        assertEquals(1, graph.matchBook("Pensaci ancora", "Adam Grant"))
        // Secondary workKey resolves to canonical node
        assertEquals(1, graph.findByWorkKey("OL31679442W"))
        assertEquals(1, graph.matchBook("Unrelated Edition Title", "Someone", workKey = "/works/OL31679442W"))
    }

    @Test
    fun textMatcher_phoneticSurnamesLigaturesElidedArticlesAnthologyAndBoxSets() {
        // Slavic / European phonetic surname equivalence
        assertTrue(BookTextMatcher.isSameAuthor("Fyodor Dostoevsky", "Fiódor Dostoievski"))
        assertTrue(BookTextMatcher.isSameAuthor("Fyodor Dostoyevsky", "Fjodor Dostojewski"))
        assertTrue(BookTextMatcher.isSameAuthor("Leo Tolstoy", "Léon Tolstoï"))
        assertTrue(BookTextMatcher.isSameAuthor("Anton Chekhov", "Anton Tschechow"))
        assertTrue(BookTextMatcher.isSameAuthor("Mikhail Bulgakov", "Michail Boulgakov"))
        assertTrue(BookTextMatcher.isSameAuthor("Alexander Pushkin", "Alexandre Pouchkine"))

        // Non-collision guards
        assertFalse(BookTextMatcher.isSameAuthor("Stephen King", "Sarah King"))
        assertFalse(BookTextMatcher.isSameAuthor("Stephen King", "Patrick King"))

        // Cautious "Last, First" inversion vs multi-author strings
        assertEquals("Larry King", BookTextMatcher.normalizeInvertedAuthor("King, Larry"))
        assertEquals(listOf("king"), BookTextMatcher.authorSurnames("King, Larry"))
        assertEquals(listOf("muller", "king"), BookTextMatcher.authorSurnames("Frank Muller, Stephen King"))
        assertEquals(listOf("doe", "smith"), BookTextMatcher.authorSurnames("Jane Doe, John Smith"))

        // Ligature folding, elided articles, trailing anthology suffix
        assertEquals("grossebuchvomschlaf", BookTextMatcher.normalizeTitleKey("Das große Buch vom Schlaf"))
        assertEquals("aucoeurdestenebres", BookTextMatcher.normalizeTitleKey("Au cœur des ténèbres"))
        assertEquals("etranger", BookTextMatcher.normalizeTitleKey("L'Étranger"))
        assertEquals("educazione", BookTextMatcher.normalizeTitleKey("L'educazione"))
        assertEquals("storiedellatuavita", BookTextMatcher.normalizeTitleKey("Storie della tua vita e altri racconti"))
        assertEquals("dubliners", BookTextMatcher.normalizeTitleKey("Dubliners and Other Stories"))

        // Cross-lingual subtitle allowance vs same-language conflict
        assertFalse(
            BookTextMatcher.hasConflictingSubtitles(
                "Sapiens: Da animali a dèi",
                "Sapiens: A Brief History of Humankind",
            ),
        )
        assertTrue(
            BookTextMatcher.hasConflictingSubtitles(
                "Star Wars: Thrawn",
                "Star Wars: Heir to the Empire",
            ),
        )

        // Multi-slash / trilogy / multilingual box sets
        assertTrue(BookTextMatcher.isSpamOrBoxSetTitle("The Hunger Games Trilogy (Hunger Games / Catching Fire / Mockingjay)"))
        assertTrue(BookTextMatcher.isSpamOrBoxSetTitle("Works (Carrie / Night Shift / 'Salem's Lot / Shining)"))
        assertTrue(BookTextMatcher.isSpamOrBoxSetTitle("Michael Crichton's Jurassic World (Jurassic Park / Lost World)"))
        assertTrue(BookTextMatcher.isSpamOrBoxSetTitle("Hunger games. La trilogia"))
        assertTrue(BookTextMatcher.isSpamOrBoxSetTitle("Il signore degli anelli. Cofanetto"))
        assertFalse(BookTextMatcher.isSpamOrBoxSetTitle("The New York Trilogy"))

        // Script check
        assertTrue(BookTextMatcher.isPredominantlyLatin("Le Petit Prince"))
        assertTrue(BookTextMatcher.isPredominantlyLatin("1984"))
        assertFalse(BookTextMatcher.isPredominantlyLatin("ההיסטוריה של המחר"))
        assertFalse(BookTextMatcher.isPredominantlyLatin("Метро 2033"))
    }

    @Test
    fun themeTaxonomy_canonicalizesRawBisacTagsAndTriStateNonFiction() {
        assertEquals(listOf("popular-science", "psychology"), ThemeTaxonomy.canonicalizeTags(listOf("Neurosciences", "Brain")))
        assertEquals(listOf("sociology"), ThemeTaxonomy.canonicalizeTags(listOf("Social Science")))
        assertEquals(listOf("biography", "memoir"), ThemeTaxonomy.canonicalizeTags(listOf("Biography & Autobiography")))
        assertEquals(listOf("essays"), ThemeTaxonomy.canonicalizeTags(listOf("Language Arts & Disciplines")))
        assertEquals(emptyList<String>(), ThemeTaxonomy.canonicalizeTags(listOf("Happy Stamps", "Fiction")))

        // Tri-state: untagged ambiguous title -> null (does NOT falsely assume Fiction!)
        assertNull(ThemeTaxonomy.inferIsNonFictionOrNull(emptyList(), "Unknown Translated Title"))
        assertEquals(true, ThemeTaxonomy.inferIsNonFictionOrNull(listOf("Neurosciences", "Brain"), "Phantoms in the Brain"))
        assertEquals(false, ThemeTaxonomy.inferIsNonFictionOrNull(listOf("Science Fiction"), "Dune"))
    }

    @Test
    fun freshSlateColdStart_retainsPositiveSeedsAndNeverUsesCurrentlyReadingForReasons() {
        val graph = TasteGraph.fromSynthetic(
            nodes = listOf(
                TasteBookNode(0, "Dune", "Frank Herbert", "", "OL1W", 1965, 4.3, 5000, "US", "", 0.0, 0),
                TasteBookNode(1, "Hyperion", "Dan Simmons", "", "OL2W", 1989, 4.2, 4000, "US", "", 0.0, 0),
                TasteBookNode(2, "The Kite Runner", "Khaled Hosseini", "", "OL3W", 2003, 4.3, 6000, "US", "", 0.0, 0),
                TasteBookNode(3, "A Thousand Splendid Suns", "Khaled Hosseini", "", "OL4W", 2007, 4.3, 5000, "US", "", 0.0, 0),
                TasteBookNode(4, "Foundation", "Isaac Asimov", "", "OL5W", 1951, 4.2, 4500, "US", "", 0.0, 0),
            ),
            tagsPerNode = listOf(
                listOf("science-fiction"),
                listOf("science-fiction"),
                listOf("literary-fiction"),
                listOf("literary-fiction"),
                listOf("science-fiction"),
            ),
            edgesPerNode = listOf(
                listOf(1 to 0.9, 4 to 0.8),
                listOf(0 to 0.9, 4 to 0.7),
                listOf(3 to 0.95),
                listOf(2 to 0.95),
                listOf(0 to 0.8, 1 to 0.7),
            ),
        )
        val books = listOf(
            Book("1", "Dune", "Frank Herbert", status = ReadingStatus.READ, rating = 1500.0, comparisonCount = 0),
            Book("2", "The Kite Runner", "Khaled Hosseini", status = ReadingStatus.CURRENTLY_READING),
        )
        val cf = CfScorer.score(books, graph)
        assertTrue("FRESH_SLATE must not collapse to 0 positive seeds", cf.positiveFictionSeedCount >= 1)
        assertTrue("Hyperion must receive positive CF score", cf.scores[1] > 0.1)
        assertNull("CURRENTLY_READING must NEVER populate bestSeedTitle", cf.bestSeedTitle[3])
    }

    @Test
    fun seriesGuard_infersChronologicalOrderForPos0AndSeriesNextExemptsChildrensFlag() {
        val graph = TasteGraph.fromSynthetic(
            nodes = listOf(
                TasteBookNode(0, "Jurassic Park", "Michael Crichton", "", "OL1W", 1990, 4.2, 5000, "US", "Jurassic Park", 0.0, 0),
                TasteBookNode(1, "The Lost World", "Michael Crichton", "", "OL2W", 1995, 3.9, 4000, "US", "Jurassic Park", 0.0, 0),
                TasteBookNode(2, "Wizard Book 1", "Author West", "", "OL3W", 1997, 4.4, 9000, "UK", "Wizard", 1.0, TasteBookNode.FLAG_CHILDRENS_OR_MG),
                TasteBookNode(3, "Wizard Book 2", "Author West", "", "OL4W", 1998, 4.3, 8500, "UK", "Wizard", 2.0, TasteBookNode.FLAG_CHILDRENS_OR_MG),
                TasteBookNode(4, "Other Adult Book", "Author Alpha", "", "OL5W", 2005, 4.1, 3000, "US", "", 0.0, 0),
            ),
            tagsPerNode = listOf(
                listOf("science-fiction"),
                listOf("science-fiction"),
                listOf("fantasy"),
                listOf("fantasy"),
                listOf("science-fiction"),
            ),
            edgesPerNode = listOf(
                listOf(1 to 0.9, 4 to 0.5),
                listOf(0 to 0.9, 4 to 0.5),
                listOf(3 to 0.95),
                listOf(2 to 0.95),
                listOf(0 to 0.5, 1 to 0.5),
            ),
        )
        // Adult reader who read Other Adult Book + Wizard Book 1 (NOT Jurassic Park!)
        val books = listOf(
            Book("a1", "Other Adult Book", "Author Alpha", status = ReadingStatus.READ, rating = 1700.0, comparisonCount = 4),
            Book("w1", "Wizard Book 1", "Author West", status = ReadingStatus.READ, rating = 1650.0, comparisonCount = 4),
            Book("a2", "Extra Adult 1", "Author Beta", status = ReadingStatus.READ, rating = 1600.0, comparisonCount = 4),
            Book("a3", "Extra Adult 2", "Author Gamma", status = ReadingStatus.READ, rating = 1580.0, comparisonCount = 4),
            Book("a4", "Extra Adult 3", "Author Delta", status = ReadingStatus.READ, rating = 1560.0, comparisonCount = 4),
        )
        val cf = CfScorer.score(books, graph)
        val model = SignedPreferenceModel.fit(books, emptyList(), graph, cf.matchedNodeByBookId)
        val guard = SeriesGuard.fromLibrary(books, graph, cf.matchedNodeByBookId)

        // Chronological inference blocks The Lost World (1995) when Jurassic Park (1990) is unread!
        assertTrue(guard.isAllowed("Jurassic Park", 0.0, 0))
        assertFalse(guard.isAllowed("Jurassic Park", 0.0, 1))

        // SERIES_NEXT must exempt isChildrensOrMg so Wizard Book 2 unlocks after reading Wizard Book 1!
        val nextRecs = DiscoveryEngine.generateGraphRecommendations(
            books = books,
            graph = graph,
            cfResult = cf,
            preferenceModel = model,
            filter = DiscoveryFilter.SERIES_NEXT,
            limit = 10,
        )
        assertTrue("Wizard Book 2 must unlock in SERIES_NEXT despite FLAG_CHILDRENS_OR_MG", nextRecs.any { it.title == "Wizard Book 2" })
    }

    @Test
    fun readingPlanBuilder_hardVetoesDnfAuthorsDedupsTbrByNodeIdxAndRegeneratesWithSeed() {
        val graph = TasteGraph.fromSynthetic(
            nodes = listOf(
                TasteBookNode(0, "Dune", "Frank Herbert", "", "OL1W", 1965, 4.3, 5000, "US", "", 0.0, TasteBookNode.FLAG_AWARD_WINNER),
                TasteBookNode(1, "Thus Spoke Zarathustra", "Friedrich Nietzsche", "", "OL2W", 1883, 4.2, 4000, "Germany", "", 0.0, TasteBookNode.FLAG_NON_FICTION),
                TasteBookNode(2, "Beyond Good and Evil", "Friedrich Nietzsche", "", "OL3W", 1886, 4.3, 4500, "Germany", "", 0.0, TasteBookNode.FLAG_NON_FICTION),
                TasteBookNode(3, "The Blank Slate", "Steven Pinker", "", "OL4W", 2002, 4.2, 3000, "Canada", "", 0.0, TasteBookNode.FLAG_NON_FICTION),
                TasteBookNode(4, "Hyperion", "Dan Simmons", "", "OL5W", 1989, 4.3, 4000, "US", "", 0.0, TasteBookNode.FLAG_AWARD_WINNER),
                TasteBookNode(5, "Foundation", "Isaac Asimov", "", "OL6W", 1951, 4.2, 5000, "US", "", 0.0, TasteBookNode.FLAG_AWARD_WINNER),
                TasteBookNode(6, "Neuromancer", "William Gibson", "", "OL7W", 1984, 4.1, 3500, "Canada", "", 0.0, TasteBookNode.FLAG_AWARD_WINNER),
                TasteBookNode(7, "The Selfish Gene", "Richard Dawkins", "", "OL8W", 1976, 4.2, 4000, "UK", "", 0.0, TasteBookNode.FLAG_NON_FICTION),
                TasteBookNode(8, "Sapiens", "Yuval Noah Harari", "", "OL9W", 2011, 4.1, 6000, "Israel", "", 0.0, TasteBookNode.FLAG_NON_FICTION),
            ),
            tagsPerNode = listOf(
                listOf("science-fiction"),
                listOf("philosophy"),
                listOf("philosophy"),
                listOf("psychology"),
                listOf("science-fiction"),
                listOf("science-fiction"),
                listOf("cyberpunk"),
                listOf("popular-science"),
                listOf("history"),
            ),
            edgesPerNode = listOf(
                listOf(4 to 0.9, 5 to 0.88, 6 to 0.85, 7 to 0.4),
                listOf(2 to 0.95),
                listOf(1 to 0.95, 7 to 0.7),
                listOf(7 to 0.8, 8 to 0.8),
                listOf(0 to 0.9, 5 to 0.8),
                listOf(0 to 0.88, 4 to 0.8),
                listOf(0 to 0.85),
                listOf(3 to 0.8, 8 to 0.85),
                listOf(3 to 0.8, 7 to 0.85),
            ),
            aliasesPerNode = listOf(
                emptyList(),
                emptyList(),
                emptyList(),
                listOf("Tabula rasa"),
                emptyList(),
                emptyList(),
                emptyList(),
                emptyList(),
                emptyList(),
            ),
        )
        val books = listOf(
            Book("r1", "Dune", "Frank Herbert", status = ReadingStatus.READ, rating = 1750.0, comparisonCount = 5),
            Book("d1", "Thus Spoke Zarathustra", "Friedrich Nietzsche", status = ReadingStatus.DID_NOT_FINISH),
            // Duplicate TBR editions of the exact same work (both map to node 3!)
            Book("t1", "Tabula rasa", "Steven Pinker", status = ReadingStatus.TO_READ),
            Book("t2", "The Blank Slate", "Steven Pinker", status = ReadingStatus.TO_READ),
        )
        val cf = CfScorer.score(books, graph)
        val model = SignedPreferenceModel.fit(books, emptyList(), graph, cf.matchedNodeByBookId)
        val cfg = ReadingPlanConfig(count = 4, targetFictionRatio = 0.5, includeTbr = true, minAwardWinners = 1, maxPerAuthor = 1)
        val plan42 = ReadingPlanBuilder.buildPlan(cfg, books, graph, cf, model, seed = 42L)
        val plan42Again = ReadingPlanBuilder.buildPlan(cfg, books, graph, cf, model, seed = 42L)

        assertEquals("Default seed 42L must be deterministic", plan42.items.map { it.title }, plan42Again.items.map { it.title })
        assertFalse("DNF author Nietzsche must be hard-vetoed", plan42.items.any { it.author.contains("Nietzsche") })
        assertEquals("Duplicate TBR editions of node 3 must deduplicate to 1 item", 1, plan42.items.count { it.author == "Steven Pinker" })
        assertTrue("TBR book must be included when includeTbr=true", plan42.tbrCount >= 1)
    }

    @Test
    fun classicsFilter_strictYear1975GateNeverOverriddenByClassicsTag() {
        val graph = TasteGraph.fromSynthetic(
            nodes = listOf(
                TasteBookNode(0, "Dune", "Frank Herbert", "", "OL1W", 1965, 4.3, 5000, "US", "", 0.0, 0),
                TasteBookNode(1, "Modern Book Tagged Classics", "Author M", "", "OL2W", 1993, 4.2, 5000, "US", "", 0.0, 0),
                TasteBookNode(2, "Genuine Classic 1972", "Author C", "", "OL3W", 1972, 4.3, 5000, "IT", "", 0.0, 0),
            ),
            tagsPerNode = listOf(
                listOf("science-fiction", "classics"),
                listOf("science-fiction", "classics"),
                listOf("literary-fiction", "classics"),
            ),
            edgesPerNode = listOf(
                listOf(1 to 0.95, 2 to 0.70),
                listOf(0 to 0.95),
                listOf(0 to 0.70),
            ),
        )
        val books = listOf(Book("1", "Dune", "Frank Herbert", status = ReadingStatus.READ, rating = 1700.0))
        val cf = CfScorer.score(books, graph)
        val model = SignedPreferenceModel.fit(books, emptyList(), graph, cf.matchedNodeByBookId)
        val classics = DiscoveryEngine.generateGraphRecommendations(
            books = books,
            graph = graph,
            cfResult = cf,
            preferenceModel = model,
            filter = DiscoveryFilter.CLASSICS,
            limit = 10,
        )
        assertEquals(listOf("Genuine Classic 1972"), classics.map { it.title })
        assertNotEquals("Modern Book Tagged Classics", classics.firstOrNull()?.title)
    }
}
