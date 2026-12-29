package it.rfmariano.stet.domain

import it.rfmariano.stet.data.source.BookDiscoverySource
import it.rfmariano.stet.data.source.BookSearchOutcome
import it.rfmariano.stet.domain.discovery.CfScorer
import it.rfmariano.stet.domain.discovery.DiscoveryEngine
import it.rfmariano.stet.domain.discovery.DiversityReranker
import it.rfmariano.stet.domain.discovery.EditionLocalizer
import it.rfmariano.stet.domain.discovery.LibraryDeduplicator
import it.rfmariano.stet.domain.discovery.SeriesGuard
import it.rfmariano.stet.domain.graph.TasteBookNode
import it.rfmariano.stet.domain.graph.TasteGraph
import it.rfmariano.stet.domain.planner.ReadingPlanBuilder
import it.rfmariano.stet.domain.preference.SignedPreferenceModel
import it.rfmariano.stet.domain.preference.ThemeTaxonomy
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.BookSearchResult
import it.rfmariano.stet.model.DiscoveryFilter
import it.rfmariano.stet.model.DiscoveryRecommendation
import it.rfmariano.stet.model.DismissedRecommendation
import it.rfmariano.stet.model.LocalizedEdition
import it.rfmariano.stet.model.ReadingPlanConfig
import it.rfmariano.stet.model.ReadingStatus
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryAndPlannerTest {

    private fun syntheticSciFiGraph(): TasteGraph {
        val nodes = listOf(
            TasteBookNode(0, "Dune", "Frank Herbert", "9780441172719", "OL1W", 1965, 4.3, 5000, "United States", "Dune", 1.0, TasteBookNode.FLAG_AWARD_WINNER),
            TasteBookNode(1, "Dune Messiah", "Frank Herbert", "9780593098233", "OL2W", 1969, 4.0, 2000, "United States", "Dune", 2.0, 0),
            TasteBookNode(2, "Children of Dune", "Frank Herbert", "9780441104024", "OL3W", 1976, 4.0, 1500, "United States", "Dune", 3.0, 0),
            TasteBookNode(3, "Hyperion", "Dan Simmons", "9780553283686", "OL4W", 1989, 4.25, 3000, "United States", "Hyperion Cantos", 1.0, TasteBookNode.FLAG_AWARD_WINNER),
            TasteBookNode(4, "The Left Hand of Darkness", "Ursula K. Le Guin", "9780441478125", "OL5W", 1969, 4.2, 4000, "United States", "", 0.0, TasteBookNode.FLAG_AWARD_WINNER),
            TasteBookNode(5, "Sapiens", "Yuval Noah Harari", "9780062316110", "OL6W", 2011, 4.1, 8000, "Israel", "", 0.0, TasteBookNode.FLAG_NON_FICTION),
            TasteBookNode(6, "The Selfish Gene", "Richard Dawkins", "9780198788607", "OL7W", 1976, 4.15, 3500, "United Kingdom", "", 0.0, TasteBookNode.FLAG_NON_FICTION),
            TasteBookNode(7, "The Alchemist", "Paulo Coelho", "9780062315007", "OL8W", 1988, 3.85, 9000, "Brazil", "", 0.0, 0),
            TasteBookNode(8, "Brida", "Paulo Coelho", "9780061578953", "OL9W", 1990, 3.6, 1200, "Brazil", "", 0.0, 0),
            TasteBookNode(9, "The Outsider", "Stephen King", "9781501180989", "OL10W", 2018, 4.0, 2500, "United States", "", 0.0, 0),
            TasteBookNode(10, "Zero Rating Novel", "New Author", "9780000000010", "OL11W", 2021, 0.0, 50, "France", "", 0.0, 0),
        )
        val tags = listOf(
            listOf("science-fiction", "space-opera", "classics"),
            listOf("science-fiction", "space-opera"),
            listOf("science-fiction", "space-opera"),
            listOf("science-fiction", "space-opera"),
            listOf("science-fiction", "literary-fiction", "classics"),
            listOf("history", "popular-science"),
            listOf("popular-science", "nature"),
            listOf("self-help", "fantasy"),
            listOf("self-help", "fantasy"),
            listOf("horror", "thriller"),
            listOf("science-fiction", "hard-sci-fi"),
        )
        val edges = listOf(
            listOf(1 to 0.95, 2 to 0.85, 3 to 0.80, 4 to 0.78, 10 to 0.65),
            listOf(0 to 0.95, 2 to 0.90, 3 to 0.70),
            listOf(1 to 0.90, 0 to 0.85),
            listOf(0 to 0.80, 4 to 0.75, 10 to 0.60),
            listOf(0 to 0.78, 3 to 0.75, 6 to 0.40),
            listOf(6 to 0.85),
            listOf(5 to 0.85, 4 to 0.40),
            listOf(8 to 0.95),
            listOf(7 to 0.95),
            listOf(3 to 0.30),
            listOf(0 to 0.65, 3 to 0.60),
        )
        return TasteGraph.fromSynthetic(nodes, tags, edges)
    }

    @Test
    fun bug02_sequelGuard_allowsDuneMessiahWhenDuneIsReadAndBlocksBook3() {
        val graph = syntheticSciFiGraph()
        val dune = Book(id = "b1", title = "Dune", author = "Frank Herbert", isbn = "9780441172719", status = ReadingStatus.READ, rating = 1720.0, comparisonCount = 5)
        val books = listOf(dune)
        val cf = CfScorer.score(books, graph)
        val model = SignedPreferenceModel.fit(books, emptyList(), graph, cf.matchedNodeByBookId)

        val recs = DiscoveryEngine.generateGraphRecommendations(books, graph, cf, model, limit = 10)
        val titles = recs.map { it.title }
        assertTrue("Dune Messiah must NOT be blocked by Dune!", "Dune Messiah" in titles)
        assertFalse("Children of Dune (#3) must be blocked until #2 is read!", "Children of Dune" in titles)
    }

    @Test
    fun bugB08_crossAuthorSameTitleDoesNotCollide() {
        val camus = Book(id = "camus", title = "The Outsider", author = "Albert Camus", status = ReadingStatus.READ)
        val dedup = LibraryDeduplicator(listOf(camus))
        assertTrue(dedup.isOwnedOrDismissed("The Outsider", "Albert Camus"))
        assertFalse(dedup.isOwnedOrDismissed("The Outsider", "Stephen King"))
    }

    @Test
    fun deduplicator_doesNotBlockDifferentSubtitleSeriesBookBySameAuthor() {
        val heir = Book(id = "sw1", title = "Star Wars: Heir to the Empire", author = "Timothy Zahn", status = ReadingStatus.READ)
        val dismissed = listOf(
            DismissedRecommendation(titleKey = "Star Wars: Thrawn", authorSurname = "zahn"),
        )
        val dedup = LibraryDeduplicator(listOf(heir), dismissed)
        assertTrue(dedup.isOwnedOrDismissed("Star Wars: Heir to the Empire", "Timothy Zahn"))
        assertTrue(dedup.isOwnedOrDismissed("Star Wars: Thrawn", "Timothy Zahn"))
        assertFalse(dedup.isOwnedOrDismissed("Star Wars: Dark Force Rising", "Timothy Zahn"))
    }

    @Test
    fun multilingualGraphAlias_deduplicatesLocalizedShelfBookWithoutHardcodedTables() {
        val graph = TasteGraph.fromSynthetic(
            nodes = listOf(
                TasteBookNode(0, "The Secret Garden", "Frances Hodgson Burnett", "9780064401883", "OL1W", 1911, 4.2, 5000, "United Kingdom", "", 0.0, 0),
                TasteBookNode(1, "A Little Princess", "Frances Hodgson Burnett", "9780142437018", "OL2W", 1905, 4.2, 4000, "United Kingdom", "", 0.0, 0),
            ),
            tagsPerNode = listOf(listOf("classics"), listOf("classics")),
            edgesPerNode = listOf(listOf(1 to 0.9), listOf(0 to 0.9)),
            aliasesPerNode = listOf(listOf("Il giardino segreto", "Der geheime Garten"), emptyList()),
        )
        val readLocalized = Book(
            id = "loc1",
            title = "Der geheime Garten",
            author = "F. H. Burnett",
            isbn = "",
            workKey = "",
            status = ReadingStatus.READ,
            rating = 1650.0,
            comparisonCount = 4,
        )
        val cf = CfScorer.score(listOf(readLocalized), graph)
        assertEquals(0, cf.matchedNodeByBookId[readLocalized.id])
        val model = SignedPreferenceModel.fit(listOf(readLocalized), emptyList(), graph, cf.matchedNodeByBookId)
        val recs = DiscoveryEngine.generateGraphRecommendations(listOf(readLocalized), graph, cf, model, limit = 5)
        assertFalse("Matched multilingual alias node must be deduplicated", recs.any { it.cfNodeIndex == 0 })
        assertTrue("Unowned sibling work should still be recommended", recs.any { it.cfNodeIndex == 1 })
    }

    @Test
    fun bug01_rescoreCachedDiscovery_retainsAppleBooksLocalizedNonEnglishPicks() {
        val graph = syntheticSciFiGraph()
        val dune = Book(id = "b1", title = "Dune", author = "Frank Herbert", isbn = "9788834739679", status = ReadingStatus.READ, language = "it")
        val localizedByApple = DiscoveryRecommendation(
            id = "cf-OL4W",
            title = "Hyperion (Edizione Italiana)",
            author = "Dan Simmons",
            isbn = "9780553283686", // English graph ISBN retained!
            workKey = "", // AppleBooks left workKey empty!
            tags = listOf("science-fiction"),
            sourceLabel = "Taste Graph · Apple Books",
            isLiveSource = true,
            cfNodeIndex = 3,
            language = "it",
        )
        val cf = CfScorer.score(listOf(dune), graph)
        val model = SignedPreferenceModel.fit(listOf(dune), emptyList(), graph, cf.matchedNodeByBookId)
        val rescored = DiscoveryEngine.rescoreCachedDiscovery(
            cached = listOf(localizedByApple),
            books = listOf(dune),
            graph = graph,
            cfResult = cf,
            preferenceModel = model,
            preferredLanguages = listOf("it"),
        )
        assertEquals(1, rescored.size)
        assertEquals("Hyperion (Edizione Italiana)", rescored.first().title)
    }

    @Test
    fun bug10_zeroAvgRatingWithPositiveCountGetsZeroBayesianPrior() {
        assertEquals(0.0, DiscoveryEngine.bayesianQualityPrior(0.0, 500), 1e-9)
        assertTrue(DiscoveryEngine.bayesianQualityPrior(4.5, 5000) in -0.22..0.28)
        assertTrue(DiscoveryEngine.bayesianQualityPrior(1.2, 5000) in -0.22..0.28)
    }

    @Test
    fun bugB06_hardSciFiFormatsCleanlyWithoutDoubleFi() {
        assertEquals("Hard Sci-Fi", ThemeTaxonomy.formatTagLabel("hard-sci-fi"))
        assertEquals("Sci-Fi", ThemeTaxonomy.formatTagLabel("science-fiction"))
        assertEquals("Historical Fiction", ThemeTaxonomy.formatTagLabel("historical-fiction"))
    }

    @Test
    fun bugB09_toReadAuthorsRemainEligibleUnderNewAuthorsFilter() {
        val graph = syntheticSciFiGraph()
        val tbrSimmons = Book(id = "tbr", title = "Endymion", author = "Dan Simmons", status = ReadingStatus.TO_READ)
        val readHerbert = Book(id = "r1", title = "Dune", author = "Frank Herbert", status = ReadingStatus.READ)
        val candidates = listOf(
            DiscoveryRecommendation(id = "1", title = "Hyperion", author = "Dan Simmons"),
            DiscoveryRecommendation(id = "2", title = "Dune Messiah", author = "Frank Herbert"),
        )
        val guard = SeriesGuard.fromLibrary(listOf(tbrSimmons, readHerbert), graph)
        val filtered = DiversityReranker.filterCandidates(candidates, DiscoveryFilter.NEW_AUTHORS, listOf(tbrSimmons, readHerbert), guard)
        assertEquals(listOf("Hyperion"), filtered.map { it.title })
    }

    @Test
    fun bugB12_editionLocalizer_handlesMergedTasteGraphOpenLibrarySource() = runTest {
        val fakeSource = object : BookDiscoverySource {
            override suspend fun searchBooksWithStatus(query: String, limit: Int, language: String) =
                BookSearchOutcome.Success(emptyList())
            override suspend fun searchBySubject(subject: String, limit: Int, language: String) = emptyList<BookSearchResult>()
            override suspend fun findCoverUrl(title: String, author: String, isbn: String) = null
            override suspend fun localizeEdition(title: String, author: String, workKey: String, targetLanguage: String) =
                LocalizedEdition(title = "Dune (IT)", author = author, language = targetLanguage, sourceLabel = "Open Library")
        }
        val input = listOf(
            DiscoveryRecommendation(
                id = "1",
                title = "Dune",
                author = "Frank Herbert",
                sourceLabel = "Taste Graph · Open Library",
                language = "en",
            ),
        )
        val out = EditionLocalizer.localizeRecommendations(input, "it", fakeSource)
        assertEquals("Dune (IT)", out.first().title)
        assertEquals("it", out.first().language)
    }

    @Test
    fun classicsFilter_includesBceWorksAndLiveRefreshDetectsZeroRemoteUpdates() = runTest {
        val bceRec = DiscoveryRecommendation(
            id = "bce",
            title = "Ancient Epic",
            author = "Ancient Poet",
            firstPublishYear = -800,
        )
        val modernRec = DiscoveryRecommendation(
            id = "mod",
            title = "Modern Novel",
            author = "Modern Author",
            firstPublishYear = 2022,
        )
        val graph = syntheticSciFiGraph()
        val guard = SeriesGuard.fromLibrary(emptyList(), graph)
        val classics = DiversityReranker.filterCandidates(
            listOf(bceRec, modernRec),
            DiscoveryFilter.CLASSICS,
            emptyList(),
            guard,
        )
        assertEquals(listOf("bce"), classics.map { it.id })

        val emptyRemoteSource = object : BookDiscoverySource {
            override suspend fun searchBooksWithStatus(query: String, limit: Int, language: String) = BookSearchOutcome.Failed
            override suspend fun searchBySubject(subject: String, limit: Int, language: String) = emptyList<BookSearchResult>()
            override suspend fun findCoverUrl(title: String, author: String, isbn: String) = null
        }
        val shelf = listOf(Book("1", "Dune", "Frank Herbert", "9780441172719", status = ReadingStatus.READ, rating = 1700.0))
        val cf = CfScorer.score(shelf, graph)
        val model = SignedPreferenceModel.fit(shelf, emptyList(), graph, cf.matchedNodeByBookId)
        val res = DiscoveryEngine.refreshLiveDiscoveryWithStatus(
            books = shelf,
            graph = graph,
            cfResult = cf,
            preferenceModel = model,
            topTags = listOf("science-fiction"),
            dismissals = emptyList(),
            source = emptyRemoteSource,
        )
        assertFalse("Empty remote responses must report remoteUpdated=false", res.remoteUpdated)
    }

    @Test
    fun dnfRepulsionAndReadingPlanBuilder_unifiedAffinityAndConstraints() {
        val graph = syntheticSciFiGraph()
        val books = listOf(
            Book(id = "1", title = "Dune", author = "Frank Herbert", isbn = "9780441172719", status = ReadingStatus.READ, rating = 1710.0, comparisonCount = 6),
            Book(id = "2", title = "The Alchemist", author = "Paulo Coelho", isbn = "9780062315007", status = ReadingStatus.DID_NOT_FINISH, rating = 1350.0),
            Book(id = "3", title = "The Left Hand of Darkness", author = "Ursula K. Le Guin", isbn = "9780441478125", status = ReadingStatus.TO_READ),
        )
        val cf = CfScorer.score(books, graph)
        val model = SignedPreferenceModel.fit(books, emptyList(), graph, cf.matchedNodeByBookId)
        val profile = SignedPreferenceModel.buildTasteProfile(books, model, graph, cf.matchedNodeByBookId)

        // DNF author/tags generate negative signals with referenceNote
        assertTrue(profile.dislikedSignals.isNotEmpty())
        assertTrue(profile.dislikedSignals.any { it.referenceNote.contains("The Alchemist") })

        // Stale out-of-bounds cfNodeIndex dismissal must not crash
        val staleDismissals = listOf(DismissedRecommendation("stale", "author", cfNodeIndex = 999_999))
        val plan = ReadingPlanBuilder.buildPlan(
            config = ReadingPlanConfig(count = 4, targetFictionRatio = 0.5, includeTbr = true, minAwardWinners = 1, maxPerAuthor = 1),
            books = books,
            graph = graph,
            cfResult = cf,
            preferenceModel = model,
            dismissals = staleDismissals,
        )
        assertEquals(4, plan.items.size)
        assertTrue(plan.nonFictionCount >= 1)
        assertTrue(plan.awardWinnerCount >= 1)
        // TBR book on unified affinity scale should be included cleanly
        assertTrue(plan.tbrCount >= 1)
    }

    @Test
    fun cc0Asset_satisfiesStructuralInvariantsAndDrivesRecommendationsAndPlan() {
        val assetFile = listOf(
            File("src/main/assets/stet_taste_graph.fcfg"),
            File("app/src/main/assets/stet_taste_graph.fcfg"),
        ).firstOrNull { it.isFile && it.length() > 100_000L }
        assertNotNull("Bundled CC0 graph asset must exist", assetFile)

        val graph = assetFile!!.inputStream().use { TasteGraph.loadFromStream(it) }
        assertTrue("Expected >= 10,000 books in CC0 graph, got ${graph.size}", graph.size >= 10_000)
        assertTrue("Expected > 100,000 edges", graph.totalEdges > 100_000)

        var isolated = 0
        var blankMeta = 0
        var nonFictionCount = 0
        for (i in 0 until graph.size) {
            if (graph.degreeOf(i) == 0) isolated++
            val node = graph.nodeAt(i)
            if (node.title.isBlank() || node.author.isBlank()) blankMeta++
            if (node.isNonFiction) nonFictionCount++
        }
        assertEquals("CC0 graph must have 0 isolated nodes", 0, isolated)
        assertEquals("CC0 graph must have 0 blank titles/authors", 0, blankMeta)

        val nonFictionRatio = nonFictionCount.toDouble() / graph.size
        assertTrue("Expected realistic Non-Fiction ratio (0.10..0.24), got $nonFictionRatio", nonFictionRatio in 0.10..0.24)

        val sampleSeedNodes = (0 until graph.size)
            .filter { !graph.nodeAt(it).isBoxSetOrNoise }
            .take(4)
            .map { graph.nodeAt(it) }
        val shelf = listOf(
            Book("1", sampleSeedNodes[0].title, sampleSeedNodes[0].author, sampleSeedNodes[0].isbn, sampleSeedNodes[0].workKey, status = ReadingStatus.READ, rating = 1710.0, comparisonCount = 5),
            Book("2", sampleSeedNodes[1].title, sampleSeedNodes[1].author, sampleSeedNodes[1].isbn, sampleSeedNodes[1].workKey, status = ReadingStatus.READ, rating = 1660.0, comparisonCount = 4),
            Book("3", sampleSeedNodes[2].title, sampleSeedNodes[2].author, sampleSeedNodes[2].isbn, sampleSeedNodes[2].workKey, status = ReadingStatus.READ, rating = 1580.0, comparisonCount = 3),
            Book("4", sampleSeedNodes[3].title, sampleSeedNodes[3].author, sampleSeedNodes[3].isbn, sampleSeedNodes[3].workKey, status = ReadingStatus.TO_READ),
        )
        val cf = CfScorer.score(shelf, graph)
        assertEquals("All 3 read graph seeds must match", 3, cf.matchedReadCount)
        val model = SignedPreferenceModel.fit(shelf, emptyList(), graph, cf.matchedNodeByBookId)
        val recs = DiscoveryEngine.generateGraphRecommendations(shelf, graph, cf, model, limit = 16)
        assertTrue("Expected >= 12 recommendations from CC0 graph", recs.size >= 12)
        assertNotNull(recs.first().reason)

        val plan = ReadingPlanBuilder.buildPlan(
            config = ReadingPlanConfig(count = 6, targetFictionRatio = 0.65, includeTbr = true),
            books = shelf,
            graph = graph,
            cfResult = cf,
            preferenceModel = model,
        )
        assertEquals(6, plan.items.size)
        assertTrue(plan.fictionCount >= 1 && plan.nonFictionCount >= 1)
    }
}
