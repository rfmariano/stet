package it.rfmariano.stet.domain

import it.rfmariano.stet.data.FileLibraryStorage
import it.rfmariano.stet.data.source.AppleBooksClient
import it.rfmariano.stet.data.source.CompositeBookDiscoverySource
import it.rfmariano.stet.data.source.GoogleBooksClient
import it.rfmariano.stet.data.source.HttpJsonClient
import it.rfmariano.stet.data.source.OpenLibraryClient
import it.rfmariano.stet.data.source.PlayBooksPreviewResolver
import it.rfmariano.stet.domain.discovery.CfScorer
import it.rfmariano.stet.domain.discovery.DiscoveryEngine
import it.rfmariano.stet.domain.discovery.EditionCandidate
import it.rfmariano.stet.domain.discovery.EditionLocalizationRequest
import it.rfmariano.stet.domain.discovery.EditionLocalizer
import it.rfmariano.stet.domain.discovery.EditionVerifier
import it.rfmariano.stet.domain.graph.TasteBookNode
import it.rfmariano.stet.domain.graph.TasteGraph
import it.rfmariano.stet.domain.preference.SignedPreferenceModel
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.domain.text.LanguageDetector
import it.rfmariano.stet.domain.text.ReadingLanguagePolicy
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.BookSearchResult
import it.rfmariano.stet.model.BookSourcePreference
import it.rfmariano.stet.model.DiscoveryRecommendation
import it.rfmariano.stet.model.LocalizedEdition
import it.rfmariano.stet.model.ReadingStatus
import it.rfmariano.stet.model.RecommendationReasonSpec
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LocalizationAndLiveRefreshTest {

    private fun mockHttp(handler: (url: String, method: String) -> Pair<Int, String>): HttpJsonClient {
        val client = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val (code, body) = handler(req.url.toString(), req.method)
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(code)
                        .message(if (code in 200..299) "OK" else "ERR")
                        .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                },
            )
            .build()
        return HttpJsonClient(client)
    }

    @Test
    fun languageDetector_iso639_2_neverTruncatesToInvalidCodesAndDetectsLatAmAndForeignIsbns() {
        // Never .take(2) on 3-letter ISO-639-2 codes (fixes lang="ch", "jp", "du", "po", "ru")
        assertEquals("zh", LanguageDetector.normalizeIsoLanguage("chi"))
        assertEquals("zh", LanguageDetector.normalizeIsoLanguage("zho"))
        assertEquals("ja", LanguageDetector.normalizeIsoLanguage("jpn"))
        assertEquals("nl", LanguageDetector.normalizeIsoLanguage("dut"))
        assertEquals("nl", LanguageDetector.normalizeIsoLanguage("nld"))
        assertEquals("pl", LanguageDetector.normalizeIsoLanguage("pol"))
        assertEquals("sv", LanguageDetector.normalizeIsoLanguage("swe"))
        assertEquals("ro", LanguageDetector.normalizeIsoLanguage("rum"))
        assertEquals("ro", LanguageDetector.normalizeIsoLanguage("ron"))
        assertEquals("tr", LanguageDetector.normalizeIsoLanguage("tur"))
        assertEquals("cs", LanguageDetector.normalizeIsoLanguage("cze"))
        assertEquals("el", LanguageDetector.normalizeIsoLanguage("gre"))
        assertEquals("he", LanguageDetector.normalizeIsoLanguage("heb"))
        assertEquals("ca", LanguageDetector.normalizeIsoLanguage("cat"))
        assertEquals("cy", LanguageDetector.normalizeIsoLanguage("wel"))
        assertEquals("fr", LanguageDetector.normalizeIsoLanguage("fre"))
        assertEquals("de", LanguageDetector.normalizeIsoLanguage("ger"))
        assertEquals("pt", LanguageDetector.normalizeIsoLanguage("pt-BR"))
        assertEquals("", LanguageDetector.normalizeIsoLanguage("und"))
        assertEquals("", LanguageDetector.normalizeIsoLanguage("mul"))
        assertEquals("", LanguageDetector.normalizeIsoLanguage("xyz"))

        // LatAm Spanish ISBN groups
        assertEquals("es", LanguageDetector.detectLanguageFromIsbn("978-607-07-0462-8"))
        assertEquals("es", LanguageDetector.detectLanguageFromIsbn("978-950-12-9602-0"))
        assertEquals("es", LanguageDetector.detectLanguageFromIsbn("978-956-12-3456-7"))
        assertEquals("es", LanguageDetector.detectLanguageFromIsbn("978-958-42-1234-5"))
        assertEquals("es", LanguageDetector.detectLanguageFromIsbn("978-987-580-123-4"))

        // Foreign contradiction ISBN groups
        assertEquals("zh", LanguageDetector.detectLanguageFromIsbnExtended("9787544812467"))
        assertEquals("pl", LanguageDetector.detectLanguageFromIsbnExtended("9788377588178"))
        assertEquals("nl", LanguageDetector.detectLanguageFromIsbnExtended("9789000372058"))
        assertEquals("tr", LanguageDetector.detectLanguageFromIsbnExtended("9789757638636"))
        assertEquals("tr", LanguageDetector.detectLanguageFromIsbnExtended("9786051715124"))
        assertEquals("ru", LanguageDetector.detectLanguageFromIsbnExtended("9785961410297"))
        assertEquals("ja", LanguageDetector.detectLanguageFromIsbnExtended("9784915512407"))
        assertEquals("sv", LanguageDetector.detectLanguageFromIsbnExtended("9789170017780"))
        assertEquals("he", LanguageDetector.detectLanguageFromIsbnExtended("9789651234567"))

        // Script dominance guard
        assertFalse(LanguageDetector.isLatinScriptDominant("ההיסטוריה של המחר"))
        assertFalse(LanguageDetector.isLatinScriptDominant("Метро 2033"))
        assertFalse(LanguageDetector.isLatinScriptDominant("Τρῳάδες"))
        assertTrue(LanguageDetector.isLatinScriptDominant("1984"))
        assertTrue(LanguageDetector.isLatinScriptDominant("4 3 2 1"))
        assertTrue(LanguageDetector.isLatinScriptDominant("Le città invisibili"))

        // Undetermined books must NOT inflate "en"
        val ambiguous = Book("a", "Sapiens", "Yuval Noah Harari")
        assertNull(LanguageDetector.inferBookLanguageOrNull(ambiguous))
        val profile = LanguageDetector.inferUserProfile(
            listOf(
                ambiguous,
                Book("b", "Il nome della rosa", "Umberto Eco", isbn = "9788845292613"),
            ),
            fallbackLocale = "it",
        )
        assertEquals(1, profile.knownCount)
        assertEquals("it", profile.primaryLanguage)
    }

    @Test
    fun readingLanguagePolicy_matrixCoversAllSixLanguagesBilingualAndColdStart() {
        val itBooks = (1..5).map { Book("it$it", "Libro $it", "Autore", isbn = "9788804632245") }
        val enBooks = (1..5).map { Book("en$it", "The Story $it", "Author", isbn = "9780441172719") }
        val frBooks = (1..4).map { Book("fr$it", "Le roman $it", "Auteur", isbn = "9782290107096") }
        val deBooks = (1..4).map { Book("de$it", "Die Geschichte $it", "Autor", isbn = "9783499613401") }
        val ptBooks = (1..4).map { Book("pt$it", "O livro $it", "Autor", isbn = "9788550807560") }
        val esBooks = (1..4).map { Book("es$it", "La historia $it", "Autor", isbn = "9788420412146") }

        // 1. Explicit IT overrides EN system locale
        val p1 = ReadingLanguagePolicy.resolve(enBooks, explicitAppLanguage = "it", systemLocaleLanguage = "en")
        assertEquals("it", p1.uiLanguage)
        assertEquals("it", p1.editionTargetLanguage)

        // 2. Explicit EN UI preserves dominant FR/DE/PT shelf (languages not offered in app UI)
        assertEquals("fr", ReadingLanguagePolicy.resolve(frBooks + enBooks.take(1), "en", "en").editionTargetLanguage)
        assertEquals("de", ReadingLanguagePolicy.resolve(deBooks + enBooks.take(1), "en", "en").editionTargetLanguage)
        assertEquals("pt", ReadingLanguagePolicy.resolve(ptBooks + enBooks.take(1), "en", "en").editionTargetLanguage)

        // 3. SYSTEM UI + dominant 83% IT shelf on en_US phone -> IT editions
        val p3 = ReadingLanguagePolicy.resolve(itBooks + enBooks.take(1), explicitAppLanguage = null, systemLocaleLanguage = "en")
        assertEquals("en", p3.uiLanguage)
        assertEquals("it", p3.editionTargetLanguage)

        // 4. SYSTEM UI + balanced bilingual shelf (55% EN / 45% IT) respects system locale
        val balanced = enBooks + itBooks.take(4)
        assertEquals("it", ReadingLanguagePolicy.resolve(balanced, null, "it").editionTargetLanguage)
        assertEquals("en", ReadingLanguagePolicy.resolve(balanced, null, "en").editionTargetLanguage)

        // 5. SYSTEM UI + cold-start (< 3 known books) follows system locale (never hardcoded "en")
        val p5 = ReadingLanguagePolicy.resolve(emptyList(), explicitAppLanguage = null, systemLocaleLanguage = "es")
        assertEquals("es", p5.uiLanguage)
        assertEquals("es", p5.editionTargetLanguage)

        // 6. Explicit ES on ES shelf
        val p6 = ReadingLanguagePolicy.resolve(esBooks, explicitAppLanguage = "es", systemLocaleLanguage = "en")
        assertEquals("es", p6.editionTargetLanguage)
    }

    @Test
    fun installmentExtractor_handlesSixLanguagesWithZeroFalsePositivesOnNumericTitles() {
        // Standalone numeric/ordinal titles MUST return emptyList()
        val safeTitles = listOf(
            "1984",
            "Catch-22",
            "The Fifth Season",
            "La quinta stagione",
            "La quinta estación",
            "Gideon the Ninth",
            "Gideon la nona",
            "Gideon la Novena",
            "The Three-Body Problem",
            "Il problema dei tre corpi",
            "4 3 2 1",
            "22.11.63",
            "11/22/63",
            "Station Eleven",
            "Fahrenheit 451",
            "2001: A Space Odyssey",
            "The Seven Husbands of Evelyn Hugo",
            "Six of Crows",
            "I, Robot",
            "Henry IV",
            "The Book of Five Rings",
            "The 7 Habits of Highly Effective People",
            "21 Lessons for the 21st Century",
        )
        for (title in safeTitles) {
            assertEquals("False positive installment extracted from '$title'", emptyList<Int>(), BookTextMatcher.extractInstallmentNumbers(title))
        }

        // Explicit multilingual installment patterns MUST extract exact numbers
        assertEquals(listOf(5), BookTextMatcher.extractInstallmentNumbers("Il trono di spade. Libro quinto delle Cronache del ghiaccio e del fuoco"))
        assertEquals(listOf(1), BookTextMatcher.extractInstallmentNumbers("Il trono di spade 1. Il trono di spade, Il grande inverno"))
        assertEquals(listOf(2), BookTextMatcher.extractInstallmentNumbers("Il trono di spade 2. Il regno dei lupi"))
        assertEquals(listOf(2), BookTextMatcher.extractInstallmentNumbers("Il Trono di Spade - II. Il Grande Inverno"))
        assertEquals(listOf(6), BookTextMatcher.extractInstallmentNumbers("Il Trono di Spade - VI. I fiumi della guerra"))
        assertEquals(listOf(3), BookTextMatcher.extractInstallmentNumbers("Messenger (The Giver #3)"))
        assertEquals(listOf(4), BookTextMatcher.extractInstallmentNumbers("Harry Potter, Tome 4"))
        assertEquals(listOf(2), BookTextMatcher.extractInstallmentNumbers("Deuxième tome"))
        assertEquals(listOf(5), BookTextMatcher.extractInstallmentNumbers("Das Lied von Eis und Feuer, Band 5"))
        assertEquals(listOf(2), BookTextMatcher.extractInstallmentNumbers("Zweiter Band"))
        assertEquals(listOf(3), BookTextMatcher.extractInstallmentNumbers("Crónicas, Libro tercero"))
        assertEquals(listOf(3), BookTextMatcher.extractInstallmentNumbers("As Crônicas, Terceiro Livro"))
        assertEquals(listOf(2), BookTextMatcher.extractInstallmentNumbers("Dune: Part Two"))
        assertEquals(listOf(3), BookTextMatcher.extractInstallmentNumbers("Foundation, Vol. III"))
    }

    @Test
    fun boxSetAndAdaptationFilters_blockMultilingualTrilogiesMultiSlashAndGraphicNovels() {
        val boxSets = listOf(
            "Hunger games. La trilogia",
            "The Hunger Games Trilogy (Hunger Games / Catching Fire / Mockingjay)",
            "Works (Carrie / Night Shift / 'Salem's Lot / Shining)",
            "Cofanetto saga completa",
            "Los juegos del hambre: La trilogía",
            "Estuche Trilogía Completa",
            "Coffret intégrale Tomes 1-3",
            "Die Tribute von Panem - Sammelband Bände 1-3",
            "Box completo Trilogia",
            "Riassunto e analisi del libro",
            "Resumen y análisis completo",
            "Fiche de lecture et résumé",
            "Zusammenfassung und Lektürehilfe",
        )
        for (t in boxSets) {
            assertTrue("Expected box-set/spam detection for '$t'", BookTextMatcher.isSpamOrBoxSetTitle(t))
        }

        // Legitimate single-book series parenthetical must NOT be flagged as box set
        assertFalse(BookTextMatcher.isSpamOrBoxSetTitle("The Blade Itself (The First Law Trilogy, Book 1)"))

        // Graphic novel adaptations blocked unless source itself is a graphic novel
        assertTrue(BookTextMatcher.isAdaptationMismatch("A Game of Thrones", listOf("fantasy"), "A Game of Thrones: The Graphic Novel"))
        assertTrue(BookTextMatcher.isAdaptationMismatch("Dune", listOf("science-fiction"), "Dune. Romanzo a fumetti"))
        assertFalse(BookTextMatcher.isAdaptationMismatch("Watchmen", listOf("graphic-novels"), "Watchmen: The Graphic Novel"))
    }

    @Test
    fun googleBooksClient_rejectsRealPhoneTrilogyWrongVolumeUmbrellaTrapAndGraphicNovel() = runTest {
        val http = mockHttp { url, _ ->
            when {
                url.contains("Ballad") -> 200 to """
                    {
                      "items": [
                        {
                          "volumeInfo": {
                            "title": "Hunger games. La trilogia",
                            "authors": ["Suzanne Collins"],
                            "language": "it",
                            "imageLinks": {"thumbnail": "https://books.google.com/trilogy.jpg"}
                          }
                        },
                        {
                          "volumeInfo": {
                            "title": "Hunger Games",
                            "subtitle": "La ragazza di fuoco",
                            "authors": ["Suzanne Collins"],
                            "language": "it"
                          }
                        }
                      ]
                    }
                """.trimIndent()
                url.contains("Game+of+Thrones") -> 200 to """
                    {
                      "items": [
                        {
                          "volumeInfo": {
                            "title": "Il trono di spade",
                            "subtitle": "Libro quinto delle Cronache del ghiaccio e del fuoco",
                            "authors": ["George R. R. Martin"],
                            "language": "it"
                          }
                        },
                        {
                          "volumeInfo": {
                            "title": "Il Trono di Spade - II. Il Grande Inverno",
                            "authors": ["George R. R. Martin"],
                            "language": "it"
                          }
                        },
                        {
                          "volumeInfo": {
                            "title": "Il trono di spade: La danza dei draghi",
                            "authors": ["George R. R. Martin"],
                            "language": "it"
                          }
                        },
                        {
                          "volumeInfo": {
                            "title": "A Game of Thrones: The Graphic Novel",
                            "authors": ["George R. R. Martin"],
                            "language": "it"
                          }
                        }
                      ]
                    }
                """.trimIndent()
                url.contains("Il+trono+di+spade") -> 200 to """
                    {
                      "items": [
                        {
                          "volumeInfo": {
                            "title": "Il trono di spade: La danza dei draghi",
                            "authors": ["George R. R. Martin"],
                            "language": "it"
                          }
                        },
                        {
                          "volumeInfo": {
                            "title": "Il trono di spade 1. Il trono di spade, Il grande inverno",
                            "authors": ["George R. R. Martin"],
                            "language": "it",
                            "industryIdentifiers": [{"type": "ISBN_13", "identifier": "9788804719151"}],
                            "imageLinks": {"thumbnail": "https://books.google.com/got1.jpg"}
                          }
                        }
                      ]
                    }
                """.trimIndent()
                else -> 200 to """{"items":[]}"""
            }
        }
        val gb = GoogleBooksClient(http, apiKeyProvider = { "test-key" })

        val ballad = gb.localizeEdition(
            EditionLocalizationRequest(
                title = "The Ballad of Songbirds and Snakes",
                author = "Suzanne Collins",
                workKey = "OL20646635W",
                targetLanguage = "it",
                series = "The Hunger Games",
                expectedSeriesPosition = 4.0,
            ),
        )
        assertNull("Trilogy box set and unrelated #2 must NEVER overwrite Ballad #4", ballad)

        val gotBad = gb.localizeEdition(
            EditionLocalizationRequest(
                title = "A Game of Thrones",
                author = "George R. R. Martin",
                workKey = "OL257943W",
                targetLanguage = "it",
                series = "A Song of Ice and Fire",
                expectedSeriesPosition = 1.0,
                sourceTags = listOf("fantasy"),
            ),
        )
        assertNull("Libro quinto, - II., umbrella subtitle trap, and Graphic Novel must ALL be rejected", gotBad)

        // With verified localized hint, Book 1 passes while umbrella trap is still rejected!
        val gotGood = gb.localizeEdition(
            EditionLocalizationRequest(
                title = "A Game of Thrones",
                author = "George R. R. Martin",
                workKey = "OL257943W",
                targetLanguage = "it",
                localizedTitleHint = "Il trono di spade",
                series = "Il trono di spade",
                expectedSeriesPosition = 1.0,
                sourceTags = listOf("fantasy"),
            ),
        )
        assertNotNull(gotGood)
        assertTrue(gotGood!!.title.contains("Il trono di spade 1"))
        assertEquals("https://books.google.com/got1.jpg", gotGood.coverUrl)
    }

    @Test
    fun appleBooksClient_verifiesDescriptionLanguageRejectsEnDeInItStoreAndAcceptsItTheGiver() = runTest {
        val http = mockHttp { url, _ ->
            when {
                url.contains("Lost+Symbol") -> 200 to """
                    {
                      "results": [
                        {
                          "trackName": "The Lost Symbol",
                          "artistName": "Dan Brown",
                          "artworkUrl100": "https://mzstatic.com/en/100x100bb.jpg",
                          "description": "Robert Langdon is summoned unexpectedly to deliver an evening lecture in the U.S. Capitol Building in this bestselling thriller."
                        },
                        {
                          "trackName": "Das verlorene Symbol",
                          "artistName": "Dan Brown",
                          "artworkUrl100": "https://mzstatic.com/de/100x100bb.jpg",
                          "description": "Robert Langdon wird unerwartet nach Washington gerufen und entdeckt eine dunkle Geschichte durch die Stadt."
                        }
                      ]
                    }
                """.trimIndent()
                url.contains("The+Giver") -> 200 to """
                    {
                      "results": [
                        {
                          "trackName": "The Giver",
                          "artistName": "Lois Lowry",
                          "artworkUrl100": "https://mzstatic.com/it/giver_100x100bb.jpg",
                          "description": "Jonas vive in un mondo perfetto e senza dolore, ma quando diventa il nuovo Custode della Memoria scopre la storia nascosta della sua comunità."
                        }
                      ]
                    }
                """.trimIndent()
                url.contains("Sei+di+corvi") -> 200 to """
                    {
                      "results": [
                        {
                          "trackName": "GrishaVerse - Sei di corvi",
                          "artistName": "Leigh Bardugo",
                          "artworkUrl100": "https://mzstatic.com/it/crows_100x100bb.jpg",
                          "description": "Kaz Brekker è un ladro geniale che accetta una missione impossibile nella città di Ketterdam insieme alla sua banda."
                        }
                      ]
                    }
                """.trimIndent()
                else -> 200 to """{"results":[]}"""
            }
        }
        val apple = AppleBooksClient(http)

        // EN and DE ebooks in IT store MUST be rejected
        assertNull(
            apple.localizeEdition(
                EditionLocalizationRequest(
                    title = "The Lost Symbol",
                    author = "Dan Brown",
                    targetLanguage = "it",
                ),
            ),
        )

        // Untranslated English title with verified Italian synopsis MUST be accepted
        val giver = apple.localizeEdition(
            EditionLocalizationRequest(
                title = "The Giver",
                author = "Lois Lowry",
                targetLanguage = "it",
                series = "The Giver Quartet",
                expectedSeriesPosition = 1.0,
            ),
        )
        assertNotNull(giver)
        assertEquals("The Giver", giver!!.title)
        assertEquals("it", giver.language)
        assertEquals("https://mzstatic.com/it/giver_600x900bb.jpg", giver.coverUrl)

        // Series-prefixed Italian title with localized hint MUST be accepted
        val crows = apple.localizeEdition(
            EditionLocalizationRequest(
                title = "Six of Crows",
                author = "Leigh Bardugo",
                targetLanguage = "it",
                localizedTitleHint = "Sei di corvi",
                series = "Six of Crows",
                expectedSeriesPosition = 1.0,
            ),
        )
        assertNotNull(crows)
        assertEquals("GrishaVerse - Sei di corvi", crows!!.title)
        assertEquals("https://mzstatic.com/it/crows_600x900bb.jpg", crows.coverUrl)
    }

    @Test
    fun openLibraryClient_batchTwoStageSkipsDeletedCoverSentinelsDirtyIsbnsAndLangCh() = runTest {
        val solrCalls = AtomicInteger(0)
        val edCalls = AtomicInteger(0)

        val http = mockHttp { url, method ->
            if (method == "HEAD") return@mockHttp 200 to ""
            when {
                url.contains("/search.json?q=key") -> {
                    solrCalls.incrementAndGet()
                    200 to """
                        {
                          "docs": [
                            {
                              "key": "/works/OL1W",
                              "title": "Dune",
                              "editions": {
                                "numFound": 3,
                                "docs": [
                                  {"key": "/books/OL1M", "title": "Dune", "language": ["ita"], "cover_i": 11111, "isbn": ["9788834739679"]}
                                ]
                              }
                            },
                            {
                              "key": "/works/OL2W",
                              "title": "The Lightning Thief",
                              "editions": {
                                "numFound": 5,
                                "docs": [
                                  {"key": "/books/OL2M", "title": "The Lightning Thief", "language": ["ita"], "cover_i": 22222, "isbn": ["9787544812467"]}
                                ]
                              }
                            }
                          ]
                        }
                    """.trimIndent()
                }
                url.contains("/works/OL2W/editions.json") -> {
                    edCalls.incrementAndGet()
                    200 to """
                        {
                          "entries": [
                            {
                              "title": "Il ladro di fulmini",
                              "languages": [{"key": "/languages/ita"}],
                              "isbn_13": ["9788804606024"],
                              "covers": [-1, 15088435]
                            }
                          ]
                        }
                    """.trimIndent()
                }
                url.contains("subject:science_fiction") -> 200 to """
                    {
                      "docs": [
                        {
                          "key": "/works/OL2163649W",
                          "title": "The Hitchhiker's Guide to the Galaxy",
                          "author_name": ["Douglas Adams"],
                          "first_publish_year": 1979,
                          "cover_i": 8406786,
                          "language": ["chi", "fre", "por", "pol"]
                        }
                      ]
                    }
                """.trimIndent()
                url.contains("title=The+Giver") -> 200 to """
                    {
                      "docs": [
                        {
                          "key": "/works/OL1846079W",
                          "title": "Messenger (The Giver #3)",
                          "author_name": ["Lois Lowry"],
                          "language": ["ita"],
                          "cover_i": 99999
                        }
                      ]
                    }
                """.trimIndent()
                else -> 200 to """{"docs":[]}"""
            }
        }
        val ol = OpenLibraryClient(http)

        val batch = ol.localizeEditionsBatch(
            requests = listOf(
                EditionLocalizationRequest("Dune", "Frank Herbert", "OL1W", "it"),
                EditionLocalizationRequest("The Lightning Thief", "Rick Riordan", "OL2W", "it"),
            ),
            targetLanguage = "it",
        )
        assertEquals(1, solrCalls.get())
        assertEquals(1, edCalls.get()) // Only dirty OL2W triggered Stage 2!
        assertEquals("Dune", batch["OL1W"]?.title)
        assertEquals("https://covers.openlibrary.org/b/id/11111-L.jpg?default=false", batch["OL1W"]?.coverUrl)
        assertEquals("Il ladro di fulmini", batch["OL2W"]?.title)
        assertEquals("https://covers.openlibrary.org/b/id/15088435-L.jpg?default=false", batch["OL2W"]?.coverUrl)

        // searchBySubject with langs=['chi','fre','por','pol'] must NEVER produce lang="ch"
        val subj = ol.searchBySubject("science_fiction", limit = 5, language = "it")
        assertEquals(1, subj.size)
        assertFalse("Must never emit corrupted lang='ch'", subj[0].language == "ch")

        // OL fallback without workKey must NEVER accept Messenger #3 for The Giver #1
        val giverFallback = ol.localizeEdition(
            EditionLocalizationRequest(
                title = "The Giver",
                author = "Lois Lowry",
                workKey = "",
                targetLanguage = "it",
                series = "The Giver Quartet",
                expectedSeriesPosition = 1.0,
            ),
        )
        assertNull("Messenger #3 must be rejected for The Giver #1", giverFallback)
    }

    @Test
    fun editionLocalizer_dropsForeignDutchCoverOnCoverlessLocalizationAndMergePreservesLanguage() = runTest {
        val graph = TasteGraph.fromSynthetic(
            nodes = listOf(
                TasteBookNode(0, "Dune", "Frank Herbert", "9780441172719", "OL1W", 1965, 4.3, 5000, "US", "Dune", 1.0, 0),
                TasteBookNode(1, "The Ballad of Songbirds and Snakes", "Suzanne Collins", "9789000372058", "OL2W", 2020, 4.1, 3000, "US", "The Hunger Games", 1.0, 0),
            ),
            tagsPerNode = listOf(listOf("science-fiction"), listOf("dystopia")),
            edgesPerNode = listOf(listOf(1 to 0.9), listOf(0 to 0.9)),
        )
        val shelf = listOf(Book("b1", "Dune", "Frank Herbert", "9780441172719", status = ReadingStatus.READ, rating = 1700.0))
        val cf = CfScorer.score(shelf, graph)
        val model = SignedPreferenceModel.fit(shelf, emptyList(), graph, cf.matchedNodeByBookId)

        // Graph node with Dutch ISBN 9789000372058 must NOT pre-populate an OL cover URL for ES/IT/EN!
        val recs = DiscoveryEngine.generateGraphRecommendations(
            books = shelf,
            graph = graph,
            cfResult = cf,
            preferenceModel = model,
            targetLanguage = "es",
            coverSource = BookSourcePreference.OPEN_LIBRARY,
        )
        val balladRec = recs.first { it.workKey == "OL2W" }
        assertEquals("Foreign Dutch ISBN cover must be dropped at generation time", "", balladRec.coverUrl)

        // Even if a recommendation already carried a Dutch cover URL, localizing to ES with blank cover MUST drop it!
        val withDutchCover = balladRec.copy(
            coverUrl = "https://covers.openlibrary.org/b/isbn/9789000372058-L.jpg?default=false",
            language = "en",
        )
        val localized = EditionLocalizer.applyLocalizedEdition(
            rec = withDutchCover,
            edition = LocalizedEdition(
                title = "Balada de pájaros cantores y serpientes",
                author = "Suzanne Collins",
                isbn = "9788427248496",
                workKey = "OL2W",
                coverUrl = "",
                language = "es",
                sourceLabel = "Open Library",
            ),
            targetLanguage = "es",
        )
        assertEquals("Balada de pájaros cantores y serpientes", localized.title)
        assertEquals("Foreign Dutch cover MUST NOT be retained after ES localization", "", localized.coverUrl)

        // mergeCfAndLiveCandidates must NEVER overwrite existing.language with unrelated live.language
        val merged = DiscoveryEngine.mergeCfAndLiveCandidates(
            cfCandidates = listOf(balladRec.copy(language = "en")),
            liveResults = listOf(
                BookSearchResult(
                    title = balladRec.title,
                    author = balladRec.author,
                    workKey = "OL2W",
                    language = "zh",
                    sourceLabel = "Open Library",
                ),
            ),
            books = shelf,
            preferenceModel = model,
        )
        assertEquals("en", merged.first { it.workKey == "OL2W" }.language)
    }

    @Test
    fun compositeSource_andPreviewResolver_honorNoneOfflineGuaranteeAndRejectAuthorOnlyPreview() = runTest {
        val requestsMade = AtomicInteger(0)
        val strictNoNetHttp = mockHttp { url, _ ->
            requestsMade.incrementAndGet()
            throw AssertionError("Unexpected network request in NONE mode: $url")
        }
        val composite = CompositeBookDiscoverySource(
            openLibrary = OpenLibraryClient(strictNoNetHttp),
            appleBooks = AppleBooksClient(strictNoNetHttp),
            googleBooks = GoogleBooksClient(strictNoNetHttp, apiKeyProvider = { "key" }),
            searchSourceProvider = { BookSourcePreference.NONE },
            coverSourceProvider = { BookSourcePreference.NONE },
        )
        assertTrue(
            composite.localizeEditionsBatch(
                listOf(EditionLocalizationRequest("Dune", "Frank Herbert", "OL1W", "it")),
                "it",
            ).isEmpty(),
        )
        assertNull(composite.localizeEdition("Dune", "Frank Herbert", "OL1W", "it"))
        assertNull(composite.findCoverUrl("Dune", "Frank Herbert", "9780441172719"))
        assertEquals(0, requestsMade.get())

        // PlayBooksPreviewResolver must NEVER pick an unrelated same-author volume (dropped unsafe step 3!)
        val wrongBookHttp = mockHttp { _, _ ->
            200 to """
                {
                  "items": [
                    {
                      "id": "wrongBookId",
                      "volumeInfo": {
                        "title": "Hunger games. La trilogia",
                        "authors": ["Suzanne Collins"],
                        "language": "it"
                      },
                      "saleInfo": {"isEbook": true},
                      "accessInfo": {"viewability": "PARTIAL"}
                    },
                    {
                      "id": "otherBookId",
                      "volumeInfo": {
                        "title": "Gregor: La prima profezia",
                        "authors": ["Suzanne Collins"],
                        "language": "it"
                      },
                      "saleInfo": {"isEbook": true},
                      "accessInfo": {"viewability": "PARTIAL"}
                    }
                  ]
                }
            """.trimIndent()
        }
        val previewResolver = PlayBooksPreviewResolver(
            http = wrongBookHttp,
            apiKeyProvider = { "fake-key" },
            allowNetworkProvider = { true },
            preferredLanguageProvider = { "it" },
        )
        val previewUrl = previewResolver.resolvePreviewUrl(
            title = "The Ballad of Songbirds and Snakes",
            author = "Suzanne Collins",
            language = "en",
            series = "The Hunger Games",
            expectedSeriesPosition = 4.0,
        )
        assertNotNull(previewUrl)
        assertTrue(
            "Must fall back to Play Books search URL rather than open wrong book or trilogy: $previewUrl",
            previewUrl!!.startsWith("https://play.google.com/store/search?"),
        )
        assertTrue(previewUrl.contains("hl=it"))
    }

    @Test
    fun fileLibraryStorage_survivesLegacyV1CachedDiscoveryAndCorruptCacheEntriesWithoutDataLoss() = runTest {
        val tempDir = Files.createTempDirectory("stet_defensive_storage").toFile()
        try {
            val file = File(tempDir, "stet_library.json")
            val storage = FileLibraryStorage(file, UnconfinedTestDispatcher(testScheduler))

            // 1. Legacy v1 snapshot containing populated cachedDiscovery WITHOUT reasonSpec
            file.writeText(
                """
                {
                  "version": 1,
                  "books": [
                    {"id": "b1", "title": "Dune", "author": "Frank Herbert", "status": "READ", "rating": 1720.0}
                  ],
                  "comparisons": [
                    {"id": "c1", "bookAId": "b1", "bookBId": "b1", "outcome": "BOOK_A"}
                  ],
                  "cachedDiscovery": [
                    {
                      "id": "cf-OL4W",
                      "title": "Hyperion",
                      "author": "Dan Simmons",
                      "reason": "Because you liked Dune",
                      "matchScore": 88,
                      "tags": ["science-fiction"],
                      "language": "en"
                    }
                  ]
                }
                """.trimIndent(),
            )
            val legacy = storage.load()
            assertEquals(1, legacy.books.size)
            assertEquals("Dune", legacy.books[0].title)
            assertEquals(1, legacy.cachedDiscovery.size)
            assertNull(legacy.cachedDiscovery[0].reasonSpec)

            // rescoreCachedDiscovery backfills R8-safe flat reasonSpec cleanly
            val model = SignedPreferenceModel.fit(legacy.books, emptyList())
            val rescored = DiscoveryEngine.rescoreCachedDiscovery(
                cached = legacy.cachedDiscovery,
                books = legacy.books,
                graph = null,
                cfResult = null,
                preferenceModel = model,
            )
            assertEquals(RecommendationReasonSpec.KIND_BECAUSE_YOU_LIKED, rescored[0].reasonSpec?.kind)
            assertEquals("Dune", rescored[0].reasonSpec?.arg)

            // 2. Corrupt cachedDiscovery entry MUST NOT wipe user books & comparisons!
            file.writeText(
                """
                {
                  "version": 1,
                  "books": [
                    {"id": "b1", "title": "Dune", "author": "Frank Herbert", "status": "READ", "rating": 1720.0}
                  ],
                  "comparisons": [
                    {"id": "c1", "bookAId": "b1", "bookBId": "b2", "outcome": "BOOK_A"}
                  ],
                  "cachedDiscovery": [
                    {"id": "valid-1", "title": "Piranesi", "author": "Susanna Clarke"},
                    {"id": 12345, "title": ["CORRUPT_ARRAY_NOT_STRING"], "matchScore": "NaN"}
                  ]
                }
                """.trimIndent(),
            )
            val recovered = storage.load()
            assertEquals("User books MUST survive corrupt cachedDiscovery!", 1, recovered.books.size)
            assertEquals("Dune", recovered.books[0].title)
            assertEquals(1, recovered.comparisons.size)
            assertEquals(1, recovered.cachedDiscovery.size)
            assertEquals("Piranesi", recovered.cachedDiscovery[0].title)
            val backups = tempDir.listFiles { _, name -> name.contains(".corrupt-") }
            assertEquals(0, backups?.size ?: 0)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun stringsXml_coversAllCanonicalThemesReasonsAndTasteDnaWithZeroEnglishLeaksInItAndEs() {
        fun locateRes(rel: String): File = listOf(
            File("src/main/res/$rel"),
            File("app/src/main/res/$rel"),
        ).first { it.isFile }

        fun parseStringValues(file: File): Map<String, String> {
            val content = file.readText(Charsets.UTF_8)
            val re = Regex("""<string\s+name="([^"]+)">([^<]*)</string>""")
            return re.findAll(content).associate { it.groupValues[1] to it.groupValues[2] }
        }

        val en = parseStringValues(locateRes("values/strings.xml"))
        val itMap = parseStringValues(locateRes("values-it/strings.xml"))
        val esMap = parseStringValues(locateRes("values-es/strings.xml"))

        val requiredThemeKeys = listOf(
            "theme_hard_sci_fi", "theme_science_fiction", "theme_space_opera", "theme_cyberpunk",
            "theme_dystopia", "theme_fantasy", "theme_magical_realism", "theme_horror",
            "theme_gothic", "theme_mystery", "theme_thriller", "theme_historical_fiction",
            "theme_literary_fiction", "theme_classics", "theme_romance", "theme_adventure",
            "theme_humor", "theme_short_stories", "theme_poetry", "theme_drama",
            "theme_young_adult", "theme_graphic_novels", "theme_mythology", "theme_war",
            "theme_philosophy", "theme_history", "theme_biography", "theme_memoir",
            "theme_popular_science", "theme_psychology", "theme_economics", "theme_politics",
            "theme_sociology", "theme_technology", "theme_essays", "theme_true_crime",
            "theme_nature", "theme_travel", "theme_art", "theme_music", "theme_religion",
            "theme_self_help", "theme_food", "theme_fiction", "theme_non_fiction",
        )
        val requiredReasonAndDnaKeys = listOf(
            "era_pre_1900", "taste_summary_empty", "taste_summary_themes", "taste_summary_themes_era",
            "taste_disliked_example", "taste_disliked_dnf",
            "reason_next_in_series", "reason_because_you_liked", "reason_award_winning_theme",
            "reason_fits_theme", "reason_matches_theme", "reason_fresh_from_source",
            "reason_taste_graph_pick", "reason_similar_to_seed", "reason_from_tbr",
            "reason_lower_match_theme", "reason_lower_match_recent",
            "source_google_books_key_required",
            "settings_graph_attribution",
        )

        for (key in requiredThemeKeys + requiredReasonAndDnaKeys) {
            assertTrue("Missing EN string: $key", !en[key].isNullOrBlank())
            assertTrue("Missing IT string: $key", !itMap[key].isNullOrBlank())
            assertTrue("Missing ES string: $key", !esMap[key].isNullOrBlank())
        }

        val forbiddenEnglishLeaks = listOf(
            "Drawn to", "Because you liked", "Next in", "Fits your", "Award-winning",
            "DNF:", "e.g.", "Space Opera", "Self-Help", "Young Adult", "Pre-1900",
        )
        val itText = (requiredThemeKeys + requiredReasonAndDnaKeys).joinToString("\n") { itMap[it].orEmpty() }
        val esText = (requiredThemeKeys + requiredReasonAndDnaKeys).joinToString("\n") { esMap[it].orEmpty() }
        for (leak in forbiddenEnglishLeaks) {
            assertFalse("English leak '$leak' found in values-it/strings.xml", itText.contains(leak))
            assertFalse("English leak '$leak' found in values-es/strings.xml", esText.contains(leak))
        }
    }

    @Test
    fun `Catalan edition in Spanish storefront is rejected while genuine Spanish passes`() {
        val req = EditionLocalizationRequest(
            title = "The Lost Symbol",
            author = "Dan Brown",
            workKey = "OL82560W",
            targetLanguage = "es",
            localizedTitleHint = "El símbolo perdido",
            series = "Robert Langdon series",
            expectedSeriesPosition = 3.0,
        )
        val catalanCandidate = EditionCandidate(
            title = "El símbol perdut",
            author = "Dan Brown",
            description = "Robert Langdon, professor de simbologia, és convocat d'urgència amb un misteri dels maçons però descobreix la veritat.",
            coverUrl = "https://is1-ssl.mzstatic.com/image/thumb/example/600x900bb.jpg",
            sourceLabel = "Apple Books",
        )
        val spanishCandidate = EditionCandidate(
            title = "El símbolo perdido",
            author = "Dan Brown",
            description = "Robert Langdon, profesor de simbología, es convocado de urgencia pero descubre un secreto entre las calles de Washington.",
            coverUrl = "https://is1-ssl.mzstatic.com/image/thumb/example2/600x900bb.jpg",
            sourceLabel = "Apple Books",
        )
        val olMislabeledCatalan = EditionCandidate(
            title = "El símbol perdut",
            author = "Dan Brown",
            isbn = "9788499300917",
            workKey = "OL82560W",
            language = "es",
            allLanguages = listOf("es"),
            hasWorkKeyAnchor = true,
            sourceLabel = "Open Library",
        )
        assertEquals("ca", LanguageDetector.detectLanguageFromText(catalanCandidate.title))
        assertEquals("ca", LanguageDetector.detectLanguageFromSynopsis(catalanCandidate.description))
        assertFalse(EditionVerifier.verify(req, catalanCandidate, requirePositiveLanguageEvidence = true))
        assertFalse(EditionVerifier.verify(req, olMislabeledCatalan, requirePositiveLanguageEvidence = false))
        assertTrue(EditionVerifier.verify(req, spanishCandidate, requirePositiveLanguageEvidence = true))
    }

    @Test
    fun `bundled v4 taste graph loads cleanly without placeholder or macron-transliterated titles`() {
        val candidates = listOf(
            File("src/main/assets/stet_taste_graph.fcfg"),
            File("app/src/main/assets/stet_taste_graph.fcfg"),
        )
        val asset = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate stet_taste_graph.fcfg")
        val graph = asset.inputStream().use { stream -> TasteGraph.loadFromStream(stream) }
        assertEquals(4, graph.formatVersion)
        assertEquals(11_200, graph.size)
        val placeholderRe = Regex("""^(?:no,\s*original|untitled|unknown\s+title|n/a|none|not\s+applicable)\b""", RegexOption.IGNORE_CASE)
        val macronRe = Regex("""[īūĭŭʹʺ]""")
        for (i in 0 until graph.size) {
            val title = graph.nodes[i].title
            assertFalse("Placeholder title leaked into bundled graph: $title", placeholderRe.containsMatchIn(title))
        }
        val psychMoneyIdx = graph.findByWorkKey("OL21640039W")
        assertTrue("Expected OL21640039W in graph", psychMoneyIdx >= 0)
        assertEquals("The Psychology of Money", graph.nodes[psychMoneyIdx].title)
        val resurrectionIdx = graph.findByWorkKey("OL457760W")
        assertTrue("Expected OL457760W in graph", resurrectionIdx >= 0)
        assertEquals("Resurrection", graph.nodes[resurrectionIdx].title)
        assertFalse("Macron title should be replaced", macronRe.containsMatchIn(graph.nodes[resurrectionIdx].title))
    }
}
