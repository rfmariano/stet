package it.rfmariano.stet.data

import it.rfmariano.stet.data.source.AppleBooksClient
import it.rfmariano.stet.data.source.BookSearchOutcome
import it.rfmariano.stet.data.source.CompositeBookDiscoverySource
import it.rfmariano.stet.data.source.GoogleBooksClient
import it.rfmariano.stet.data.source.HttpJsonClient
import it.rfmariano.stet.data.source.OpenLibraryClient
import it.rfmariano.stet.data.source.PlayBooksPreviewResolver
import it.rfmariano.stet.model.BookSourcePreference
import it.rfmariano.stet.model.LocalizedEdition
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BookSourcesTest {

    private val noNetworkClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            throw AssertionError("Unexpected outbound network request: ${chain.request().url}")
        }
        .build()

    private val http = HttpJsonClient(noNetworkClient)

    @Test
    fun openLibraryClient_parsesCompactSearchDocsAndFiltersSpam() {
        val client = OpenLibraryClient(http)
        val json = http.parseJsonObject(
            """
            {
              "docs": [
                {
                  "key": "/works/OL893415W",
                  "title": "Dune",
                  "author_name": ["Frank Herbert"],
                  "first_publish_year": 1965,
                  "cover_i": 123456,
                  "subject": ["Science fiction", "Space opera"],
                  "language": ["eng"]
                },
                {
                  "key": "/works/OL999999W",
                  "title": "Dune Study Guide: Summary and Analysis",
                  "author_name": ["BookCaps"],
                  "first_publish_year": 2015
                }
              ]
            }
            """.trimIndent(),
        )!!
        val parsed = client.parseSearchDocs(json)
        assertEquals(1, parsed.size)
        assertEquals("Dune", parsed[0].title)
        assertEquals("OL893415W", parsed[0].workKey)
        assertEquals(1965, parsed[0].firstPublishYear)
        assertEquals("en", parsed[0].language)
        assertEquals("https://covers.openlibrary.org/b/id/123456-L.jpg?default=false", parsed[0].coverUrl)
    }

    @Test
    fun googleBooksClient_preservesFirstPublishYearAndIsbn13() {
        val client = GoogleBooksClient(http)
        val json = http.parseJsonObject(
            """
            {
              "items": [
                {
                  "volumeInfo": {
                    "title": "Piranesi",
                    "authors": ["Susanna Clarke"],
                    "publishedDate": "2020-09-15",
                    "industryIdentifiers": [
                      {"type": "ISBN_10", "identifier": "163557563X"},
                      {"type": "ISBN_13", "identifier": "9781635575637"}
                    ],
                    "categories": ["Fiction"],
                    "imageLinks": {"thumbnail": "http://books.google.com/cover.jpg&edge=curl"},
                    "language": "en"
                  }
                }
              ]
            }
            """.trimIndent(),
        )!!
        val parsed = client.parseVolumes(json)
        assertEquals(1, parsed.size)
        assertEquals(2020, parsed[0].firstPublishYear)
        assertEquals("9781635575637", parsed[0].isbn)
        assertEquals("https://books.google.com/cover.jpg", parsed[0].coverUrl)
    }

    @Test
    fun appleBooksClient_parsesHighResArtworkAndLanguage() {
        val client = AppleBooksClient(http)
        val json = http.parseJsonObject(
            """
            {
              "results": [
                {
                  "trackName": "Le città invisibili",
                  "artistName": "Italo Calvino",
                  "releaseDate": "1972-11-01T08:00:00Z",
                  "artworkUrl100": "http://is1-ssl.mzstatic.com/image/100x100bb.jpg",
                  "genres": ["Books", "Literary"]
                }
              ]
            }
            """.trimIndent(),
        )!!
        val parsed = client.parseResults(json, "it")
        assertEquals(1, parsed.size)
        assertEquals("https://is1-ssl.mzstatic.com/image/600x900bb.jpg", parsed[0].coverUrl)
        assertEquals("it", parsed[0].language)
        assertEquals(1972, parsed[0].firstPublishYear)
    }

    @Test
    fun compositeSource_honorsNonePreferenceWithoutNetworkCalls() = runTest {
        val composite = CompositeBookDiscoverySource(
            openLibrary = OpenLibraryClient(http),
            appleBooks = AppleBooksClient(http),
            googleBooks = GoogleBooksClient(http),
            searchSourceProvider = { BookSourcePreference.NONE },
            coverSourceProvider = { BookSourcePreference.NONE },
        )
        assertTrue(composite.searchBooks("Dune").isEmpty())
        assertEquals(BookSearchOutcome.OfflineDisabled, composite.searchBooksWithStatus("Dune"))
        assertTrue(composite.searchBySubject("Science Fiction").isEmpty())
        assertEquals(null, composite.findCoverUrl("Dune", "Frank Herbert"))
    }

    @Test
    fun previewResolver_usesFallbackSearchUrlWithoutKeyAndHonorsOfflineMode() = runTest {
        val keylessResolver = PlayBooksPreviewResolver(
            http = http,
            apiKeyProvider = { "" },
            allowNetworkProvider = { true },
        )
        val url = keylessResolver.resolvePreviewUrl("Dune", "Frank Herbert", isbn = "9780441172719")
        assertEquals(
            "https://play.google.com/store/search?q=Dune+Frank+Herbert&c=books",
            url,
        )

        val offlineResolver = PlayBooksPreviewResolver(
            http = http,
            apiKeyProvider = { "some-key" },
            allowNetworkProvider = { false },
        )
        assertEquals(null, offlineResolver.resolvePreviewUrl("Dune", "Frank Herbert"))
    }

    @Test
    fun googleBooksClient_skipsNetworkCallsWithoutApiKey() = runTest {
        val keyless = GoogleBooksClient(http, apiKeyProvider = { "" })
        assertEquals(BookSearchOutcome.Failed, keyless.searchBooksWithStatus("Dune"))
        assertTrue(keyless.searchBySubject("Science Fiction").isEmpty())
        assertEquals(null, keyless.findCoverUrl("Dune", "Frank Herbert", "9780441172719"))
        assertEquals(null, keyless.localizeEdition("Dune", "Frank Herbert", "OL893415W", "it"))
    }

    @Test
    fun previewResolver_localizesUrlsPrefersReadablePreviewsAndBuildsPlayBooksReaderUrl() = runTest {
        val italianResolver = PlayBooksPreviewResolver(
            http = http,
            apiKeyProvider = { "" },
            allowNetworkProvider = { true },
            preferredLanguageProvider = { "it" },
        )
        val searchUrl = italianResolver.resolvePreviewUrl("Dune", "Frank Herbert", isbn = "9780441172719", language = "en")
        assertEquals(
            "https://play.google.com/store/search?q=Dune+Frank+Herbert&c=books&hl=it",
            searchUrl,
        )
        assertEquals(
            "https://play.google.com/store/books/details?id=abc123&hl=it",
            italianResolver.localizePreviewUrl("https://play.google.com/store/books/details?id=abc123"),
        )
        assertEquals(
            "https://play.google.com/store/books/details?id=abc123&hl=it",
            italianResolver.localizePreviewUrl("https://play.google.com/store/books/details?id=abc123&hl=en"),
        )
        assertFalse(
            italianResolver.shouldUseCachedPreviewUrl(
                "https://play.google.com/store/books/details?id=zzjuxQEACAAJ&hl=it",
            ),
        )
        assertTrue(
            italianResolver.shouldUseCachedPreviewUrl(
                "https://play.google.com/store/books/details?id=abc123QBAJ&hl=it",
            ),
        )

        val volumesJson = http.parseJsonObject(
            """
            {
              "items": [
                {
                  "id": "zzjuxQEACAAJ",
                  "volumeInfo": {"title": "It", "authors": ["Stephen King"], "language": "it"},
                  "saleInfo": {"isEbook": false},
                  "accessInfo": {"viewability": "NO_PAGES"}
                },
                {
                  "id": "-rUACwAAQBAJ",
                  "volumeInfo": {"title": "It", "authors": ["Stephen King"], "language": "en"},
                  "saleInfo": {"isEbook": true},
                  "accessInfo": {"viewability": "PARTIAL"}
                },
                {
                  "id": "italianEbook1",
                  "volumeInfo": {"title": "It", "authors": ["Stephen King"], "language": "it"},
                  "saleInfo": {"isEbook": true},
                  "accessInfo": {"viewability": "PARTIAL"}
                }
              ]
            }
            """.trimIndent(),
        )!!
        assertEquals(
            "https://books.google.com/books?id=italianEbook1&printsec=frontcover&hl=it",
            italianResolver.selectBestPreviewUrl(
                root = volumesJson,
                expectedTitle = "It",
                expectedAuthor = "Stephen King",
                expectedLanguage = "it",
                strictTitleMatch = true,
                strictLanguageMatch = true,
            ),
        )

        val noPagesJson = http.parseJsonObject(
            """
            {
              "items": [
                {
                  "id": "italianEbookNoPreview",
                  "volumeInfo": {"title": "It", "authors": ["Stephen King"], "language": "it"},
                  "saleInfo": {"isEbook": true},
                  "accessInfo": {"viewability": "NO_PAGES"}
                }
              ]
            }
            """.trimIndent(),
        )!!
        assertEquals(
            "https://play.google.com/store/books/details?id=italianEbookNoPreview&hl=it",
            italianResolver.selectBestPreviewUrl(
                root = noPagesJson,
                expectedTitle = "It",
                expectedAuthor = "Stephen King",
                expectedLanguage = "it",
                strictTitleMatch = true,
                strictLanguageMatch = true,
            ),
        )

        val localizedResolver = PlayBooksPreviewResolver(
            http = http,
            apiKeyProvider = { "" },
            allowNetworkProvider = { true },
            preferredLanguageProvider = { "it" },
            editionLocalizer = { _, author, workKey, lang ->
                LocalizedEdition(
                    title = "Cose preziose",
                    author = author,
                    isbn = "9788820013479",
                    workKey = workKey,
                    language = lang,
                    sourceLabel = "Open Library",
                )
            },
        )
        assertEquals(
            "https://play.google.com/store/search?q=Cose+preziose+Stephen+King&c=books&hl=it",
            localizedResolver.resolvePreviewUrl(
                title = "Needful Things",
                author = "Stephen King",
                isbn = "9780451172815",
                language = "en",
                workKey = "OL81611W",
            ),
        )

        assertEquals(
            "https://play.google.com/books/reader?id=SZgQEAAAQBAJ&hl=it",
            PlayBooksPreviewResolver.buildPlayBooksAppReaderUrl(
                "https://books.google.com/books?id=SZgQEAAAQBAJ&printsec=frontcover&hl=it",
            ),
        )
        assertEquals(
            null,
            PlayBooksPreviewResolver.buildPlayBooksAppReaderUrl(
                "https://play.google.com/store/search?q=Dune&c=books&hl=it",
            ),
        )
    }
}
