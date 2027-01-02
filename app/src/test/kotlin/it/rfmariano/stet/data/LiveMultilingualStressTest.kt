package it.rfmariano.stet.data

import it.rfmariano.stet.data.source.AppleBooksClient
import it.rfmariano.stet.data.source.CompositeBookDiscoverySource
import it.rfmariano.stet.data.source.GoogleBooksClient
import it.rfmariano.stet.data.source.HttpJsonClient
import it.rfmariano.stet.data.source.OpenLibraryClient
import it.rfmariano.stet.domain.discovery.EditionLocalizationRequest
import it.rfmariano.stet.domain.discovery.EditionLocalizer
import it.rfmariano.stet.domain.discovery.EditionVerifier
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.domain.text.LanguageDetector
import it.rfmariano.stet.model.BookSourcePreference
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test

/**
 * Opt-in live multi-language API stress test exercising the real production Kotlin pipeline
 * (OpenLibraryClient two-stage batch Solr + scored editions.json + AppleBooksClient synopsis
 * verification + EditionVerifier + EditionLocalizer) across 50 diverse works in 5 languages
 * (IT, ES, FR, DE, EN = 250 localizations).
 *
 * Skipped during normal offline `./gradlew :app:testDebugUnitTest`.
 * Run with: `./gradlew :app:testDebugUnitTest --tests "*LiveMultilingualStressTest*" -Dstet.liveProbe=true`
 */
class LiveMultilingualStressTest {

    private data class ProbeBook(
        val bucket: String,
        val workKey: String,
        val title: String,
        val author: String,
        val series: String = "",
        val seriesPos: Double = 0.0,
        val tags: List<String> = emptyList(),
    )

    @Serializable
    private data class LangSummary(
        val language: String,
        val totalBooks: Int,
        val resolvedCount: Int,
        val resolvedRatePct: Double,
        val localizedNonEnTitleCount: Int,
        val coverHitCount: Int,
        val coverHitRatePct: Double,
        val wrongVolumeSwaps: Int,
        val boxSetSwaps: Int,
        val adaptationSwaps: Int,
        val falseEnglishStamps: Int,
        val thirdLanguageCovers: Int,
        val batchLatencyMs: Long,
        val byBucketResolved: Map<String, String>,
    )

    @Serializable
    private data class ProbeItemRecord(
        val bucket: String,
        val language: String,
        val workKey: String,
        val sourceTitle: String,
        val author: String,
        val seriesPos: Double,
        val localizedTitle: String,
        val localizedLang: String,
        val sourceLabel: String,
        val coverUrl: String,
        val isbn: String,
        val issues: List<String>,
    )

    @Serializable
    private data class StressReportMetrics(
        val totalWorks: Int,
        val languages: List<String>,
        val totalProbes: Int,
        val totalWrongVolumeSwaps: Int,
        val totalBoxSetSwaps: Int,
        val totalAdaptationSwaps: Int,
        val totalFalseEnglishStamps: Int,
        val totalThirdLanguageCovers: Int,
        val perLanguage: List<LangSummary>,
    )

    // 50 diverse works sampled directly from real Open Library workKeys in stet_taste_graph.fcfg:
    // 10 standalones, 15 numbered series #1-#5, 10 tricky numeric/classic titles, 15 non-fiction.
    private val probeCatalog = listOf(
        // --- 10 Standalones ---
        ProbeBook("standalone", "OL81613W", "It", "Stephen King"),
        ProbeBook("standalone", "OL3335245W", "The Catcher in the Rye", "J. D. Salinger"),
        ProbeBook("standalone", "OL455327W", "Lord of the Flies", "William Golding"),
        ProbeBook("standalone", "OL17091839W", "The Martian", "Andy Weir"),
        ProbeBook("standalone", "OL15936512W", "Ready Player One", "Ernest Cline"),
        ProbeBook("standalone", "OL81633W", "The Shining", "Stephen King"),
        ProbeBook("standalone", "OL3140822W", "To Kill a Mockingbird", "Harper Lee"),
        ProbeBook("standalone", "OL81607W", "Needful Things", "Stephen King"),
        ProbeBook("standalone", "OL15297W", "Invisible Cities", "Italo Calvino"),
        ProbeBook("standalone", "OL18020194W", "It Ends With Us", "Colleen Hoover"),
        // --- 15 Numbered Series (#1-#5) ---
        ProbeBook("series", "OL257943W", "A Game of Thrones", "George R. R. Martin", "A Song of Ice and Fire", 1.0, listOf("fantasy")),
        ProbeBook("series", "OL5735363W", "The Hunger Games", "Suzanne Collins", "The Hunger Games", 1.0, listOf("dystopia")),
        ProbeBook("series", "OL5735360W", "Catching Fire", "Suzanne Collins", "The Hunger Games", 2.0, listOf("dystopia")),
        ProbeBook("series", "OL14908941W", "Mockingjay", "Suzanne Collins", "The Hunger Games", 3.0, listOf("dystopia")),
        ProbeBook("series", "OL20716197W", "The Ballad of Songbirds and Snakes", "Suzanne Collins", "The Hunger Games", 4.0, listOf("dystopia")),
        ProbeBook("series", "OL893414W", "Dune", "Frank Herbert", "Dune", 1.0, listOf("science-fiction")),
        ProbeBook("series", "OL492658W", "The Lightning Thief", "Rick Riordan", "Percy Jackson & the Olympians", 1.0, listOf("fantasy")),
        ProbeBook("series", "OL15270622W", "The Last Olympian", "Rick Riordan", "Percy Jackson & the Olympians", 5.0, listOf("fantasy")),
        ProbeBook("series", "OL49488W", "Ender's Game", "Orson Scott Card", "Ender's Saga", 1.0, listOf("science-fiction")),
        ProbeBook("series", "OL27513W", "The Fellowship of the Ring", "J.R.R. Tolkien", "The Lord of the Rings", 1.0, listOf("fantasy")),
        ProbeBook("series", "OL27479W", "The Two Towers", "J.R.R. Tolkien", "The Lord of the Rings", 2.0, listOf("fantasy")),
        ProbeBook("series", "OL1846076W", "The Giver", "Lois Lowry", "The Giver Quartet", 1.0, listOf("dystopia")),
        ProbeBook("series", "OL46125W", "Foundation", "Isaac Asimov", "Foundation Trilogy", 1.0, listOf("science-fiction")),
        ProbeBook("series", "OL76833W", "Angels & Demons", "Dan Brown", "Robert Langdon series", 1.0, listOf("thriller")),
        ProbeBook("series", "OL8479867W", "The Name of the Wind", "Patrick Rothfuss", "The Kingkiller Chronicle", 1.0, listOf("fantasy")),
        // --- 10 Tricky Numeric / Ordinal / Classic Titles ---
        ProbeBook("tricky_numeric", "OL1168083W", "Nineteen Eighty-Four", "George Orwell"),
        ProbeBook("tricky_numeric", "OL103123W", "Fahrenheit 451", "Ray Bradbury"),
        ProbeBook("tricky_numeric", "OL98459W", "Slaughterhouse-Five", "Kurt Vonnegut"),
        ProbeBook("tricky_numeric", "OL276798W", "Catch-22", "Joseph Heller"),
        ProbeBook("tricky_numeric", "OL17365W", "2001: A Space Odyssey", "Arthur C. Clarke", "Space Odyssey", 1.0),
        ProbeBook("tricky_numeric", "OL16002468W", "11/22/63", "Stephen King"),
        ProbeBook("tricky_numeric", "OL274505W", "One Hundred Years of Solitude", "Gabriel García Márquez"),
        ProbeBook("tricky_numeric", "OL17332479W", "Six of Crows", "Leigh Bardugo", "Six of Crows", 1.0),
        ProbeBook("tricky_numeric", "OL20128158W", "Gideon the Ninth", "Tamsyn Muir", "Locked Tomb series", 1.0),
        ProbeBook("tricky_numeric", "OL17363125W", "The Fifth Season", "N. K. Jemisin", "The Broken Earth", 1.0),
        // --- 15 Non-Fiction ---
        ProbeBook("non_fiction", "OL17930368W", "Atomic Habits", "James Clear"),
        ProbeBook("non_fiction", "OL1968368W", "The 48 Laws of Power", "Robert Greene"),
        ProbeBook("non_fiction", "OL2010879W", "Rich Dad, Poor Dad", "Robert T. Kiyosaki"),
        ProbeBook("non_fiction", "OL17590212W", "The Subtle Art of Not Giving a Fuck", "Mark Manson"),
        ProbeBook("non_fiction", "OL1063267W", "How to Win Friends and Influence People", "Dale Carnegie"),
        ProbeBook("non_fiction", "OL2629977W", "The 7 Habits of Highly Effective People", "Stephen R. Covey"),
        ProbeBook("non_fiction", "OL15992072W", "Thinking, Fast and Slow", "Daniel Kahneman"),
        ProbeBook("non_fiction", "OL1892617W", "A Brief History of Time", "Stephen Hawking"),
        ProbeBook("non_fiction", "OL1268413W", "Man's Search for Meaning", "Viktor Emil Frankl"),
        ProbeBook("non_fiction", "OL17075811W", "Sapiens", "Yuval Noah Harari"),
        ProbeBook("non_fiction", "OL17713267W", "Deep Work", "Cal Newport"),
        ProbeBook("non_fiction", "OL278022W", "Freakonomics", "Steven D. Levitt"),
        ProbeBook("non_fiction", "OL16085155W", "Steve Jobs", "Walter Isaacson"),
        ProbeBook("non_fiction", "OL276558W", "Guns, Germs, and Steel", "Jared Diamond"),
        ProbeBook("non_fiction", "OL16015154W", "The Power of Habit", "Charles Duhigg"),
    )

    @Test
    fun liveApiStressTest_50BooksAcross5Languages() = runBlocking {
        val enabled = System.getenv("STET_LIVE_PROBE") == "1" ||
            System.getProperty("stet.liveProbe") == "true"
        Assume.assumeTrue(
            "Opt-in live API stress test (pass STET_LIVE_PROBE=1 to run)",
            enabled,
        )
        assertEquals(50, probeCatalog.size)

        val okHttp = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
        val http = HttpJsonClient(okHttp)
        val ol = OpenLibraryClient(http)
        val apple = AppleBooksClient(http)
        val gb = GoogleBooksClient(http, apiKeyProvider = { "" })
        val composite = CompositeBookDiscoverySource(
            openLibrary = ol,
            appleBooks = apple,
            googleBooks = gb,
            searchSourceProvider = { BookSourcePreference.OPEN_LIBRARY },
            coverSourceProvider = { BookSourcePreference.OPEN_LIBRARY },
        )

        val languages = listOf("it", "es", "fr", "de", "en")
        val langSummaries = ArrayList<LangSummary>()
        val allRecords = ArrayList<ProbeItemRecord>(250)

        for (lang in languages) {
            val requests = probeCatalog.map { book ->
                EditionLocalizationRequest(
                    title = book.title,
                    author = book.author,
                    workKey = book.workKey,
                    targetLanguage = lang,
                    series = book.series,
                    expectedSeriesPosition = book.seriesPos,
                    sourceTags = book.tags,
                )
            }
            val startNs = System.nanoTime()
            val results = composite.localizeEditionsBatch(requests, lang)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

            var resolvedCount = 0
            var localizedNonEnTitleCount = 0
            var coverHitCount = 0
            var wrongVolumeSwaps = 0
            var boxSetSwaps = 0
            var adaptationSwaps = 0
            var falseEnglishStamps = 0
            var thirdLanguageCovers = 0
            val bucketTotals = LinkedHashMap<String, Int>()
            val bucketResolved = LinkedHashMap<String, Int>()

            for (book in probeCatalog) {
                bucketTotals[book.bucket] = (bucketTotals[book.bucket] ?: 0) + 1
                val ed = results[book.workKey]
                val issues = ArrayList<String>()

                if (ed != null) {
                    resolvedCount++
                    bucketResolved[book.bucket] = (bucketResolved[book.bucket] ?: 0) + 1
                    if (ed.coverUrl.isNotBlank()) coverHitCount++

                    if (lang != "en" && !ed.title.equals(book.title, ignoreCase = true)) {
                        localizedNonEnTitleCount++
                    }

                    // Independent audit checks on returned edition
                    if (!EditionVerifier.matchesExpectedInstallment(book.title, book.seriesPos, ed.title)) {
                        wrongVolumeSwaps++
                        issues.add("WRONG_VOLUME")
                    }
                    if (!BookTextMatcher.isSpamOrBoxSetTitle(book.title) &&
                        BookTextMatcher.isSpamOrBoxSetTitle(ed.title)
                    ) {
                        boxSetSwaps++
                        issues.add("BOX_SET_OR_SPAM")
                    }
                    if (BookTextMatcher.isAdaptationMismatch(book.title, book.tags, ed.title)) {
                        adaptationSwaps++
                        issues.add("GRAPHIC_ADAPTATION")
                    }
                    if (lang != "en" && ed.sourceLabel.contains("Apple Books") &&
                        !ed.sourceLabel.contains("Open Library")
                    ) {
                        val titleLang = LanguageDetector.detectLanguageFromText(ed.title)
                        val isbnLang = LanguageDetector.detectLanguageFromIsbnExtended(ed.isbn)
                        if (titleLang == "en" && isbnLang == "en") {
                            falseEnglishStamps++
                            issues.add("FALSE_EN_STAMP")
                        }
                    }
                    if (ed.coverUrl.isNotBlank() &&
                        EditionLocalizer.isForeignCoverUrl(
                            coverUrl = ed.coverUrl,
                            targetLanguage = lang,
                            allowEnglishFallback = (lang == "en"),
                        )
                    ) {
                        thirdLanguageCovers++
                        issues.add("THIRD_LANG_COVER")
                    }
                    val isbnLang = LanguageDetector.detectLanguageFromIsbnExtended(ed.isbn)
                    if (isbnLang.isNotEmpty() && isbnLang != lang) {
                        thirdLanguageCovers++
                        issues.add("FOREIGN_ISBN_$isbnLang")
                    }
                }

                allRecords.add(
                    ProbeItemRecord(
                        bucket = book.bucket,
                        language = lang,
                        workKey = book.workKey,
                        sourceTitle = book.title,
                        author = book.author,
                        seriesPos = book.seriesPos,
                        localizedTitle = ed?.title.orEmpty(),
                        localizedLang = ed?.language.orEmpty(),
                        sourceLabel = ed?.sourceLabel.orEmpty(),
                        coverUrl = ed?.coverUrl.orEmpty(),
                        isbn = ed?.isbn.orEmpty(),
                        issues = issues,
                    ),
                )
            }

            val byBucket = bucketTotals.entries.associate { (b, tot) ->
                b to "${bucketResolved[b] ?: 0}/$tot"
            }
            langSummaries.add(
                LangSummary(
                    language = lang,
                    totalBooks = probeCatalog.size,
                    resolvedCount = resolvedCount,
                    resolvedRatePct = (resolvedCount * 1000.0 / probeCatalog.size).toInt() / 10.0,
                    localizedNonEnTitleCount = localizedNonEnTitleCount,
                    coverHitCount = coverHitCount,
                    coverHitRatePct = (coverHitCount * 1000.0 / probeCatalog.size).toInt() / 10.0,
                    wrongVolumeSwaps = wrongVolumeSwaps,
                    boxSetSwaps = boxSetSwaps,
                    adaptationSwaps = adaptationSwaps,
                    falseEnglishStamps = falseEnglishStamps,
                    thirdLanguageCovers = thirdLanguageCovers,
                    batchLatencyMs = elapsedMs,
                    byBucketResolved = byBucket,
                ),
            )
            // Polite spacing between language sweeps
            delay(800L)
        }

        val metrics = StressReportMetrics(
            totalWorks = probeCatalog.size,
            languages = languages,
            totalProbes = probeCatalog.size * languages.size,
            totalWrongVolumeSwaps = langSummaries.sumOf { it.wrongVolumeSwaps },
            totalBoxSetSwaps = langSummaries.sumOf { it.boxSetSwaps },
            totalAdaptationSwaps = langSummaries.sumOf { it.adaptationSwaps },
            totalFalseEnglishStamps = langSummaries.sumOf { it.falseEnglishStamps },
            totalThirdLanguageCovers = langSummaries.sumOf { it.thirdLanguageCovers },
            perLanguage = langSummaries,
        )

        val outDirPath = System.getProperty("stet.liveReportDir")
            ?: "/home/mr/.t3/userdata/providers/antigravity/ac0a3dfd6dddb20962cecff6ee5fe65e19d3923be20e52c5ab52ff877f7e4c32/antigravity-acp/brain/24aebc63-55fe-4866-b0c3-bd128002affa/scratch/exp_l10n"
        val outDir = File(outDirPath).apply { mkdirs() }
        val prettyJson = Json { prettyPrint = true }
        File(outDir, "metrics.json").writeText(prettyJson.encodeToString(metrics))
        File(outDir, "probe_details.json").writeText(prettyJson.encodeToString(allRecords))
        File(outDir, "l10n_report.md").writeText(renderMarkdownReport(metrics, allRecords))

        assertEquals("Must have 0 wrong-volume swaps", 0, metrics.totalWrongVolumeSwaps)
        assertEquals("Must have 0 box-set swaps", 0, metrics.totalBoxSetSwaps)
        assertEquals("Must have 0 graphic-novel adaptation swaps", 0, metrics.totalAdaptationSwaps)
        assertEquals("Must have 0 false-English stamps", 0, metrics.totalFalseEnglishStamps)
        assertEquals("Must have 0 third-language covers", 0, metrics.totalThirdLanguageCovers)
        assertTrue(
            "Expected >= 60% overall resolved rate across 5 languages",
            langSummaries.sumOf { it.resolvedCount } >= 150,
        )
    }

    private fun renderMarkdownReport(
        metrics: StressReportMetrics,
        records: List<ProbeItemRecord>,
    ): String = buildString {
        appendLine("# Multilingual Localization, Cover & L10n Live Stress-Test Report")
        appendLine()
        appendLine("- **Catalog:** ${metrics.totalWorks} diverse works (10 standalones, 15 numbered series #1–#5, 10 tricky numeric/classic titles, 15 non-fiction)")
        appendLine("- **Languages:** ${metrics.languages.joinToString(", ") { it.uppercase() }} (${metrics.totalProbes} total probes)")
        appendLine("- **Pipeline:** Real Kotlin `CompositeBookDiscoverySource` (`OpenLibraryClient` 2-stage batch Solr + `editions.json?limit=200` + `AppleBooksClient` synopsis-verified cover/fallback + `EditionVerifier` + `EditionLocalizer`)")
        appendLine()
        appendLine("## Summary Metrics by Language")
        appendLine()
        appendLine("| Lang | Verified Hits | Cover Hit Rate | Wrong-Vol Swaps | Box-Set Swaps | Adaptation Swaps | False EN Stamps | 3rd-Lang Covers | Batch Latency | Buckets (S/Ser/Num/NF) |")
        appendLine("|---|---:|---:|---:|---:|---:|---:|---:|---:|---|")
        for (s in metrics.perLanguage) {
            val b = s.byBucketResolved
            val bucketStr = "${b["standalone"]}/${b["series"]}/${b["tricky_numeric"]}/${b["non_fiction"]}"
            appendLine(
                "| **${s.language.uppercase()}** | ${s.resolvedCount}/${s.totalBooks} (${s.resolvedRatePct}%) " +
                    "| ${s.coverHitCount}/${s.totalBooks} (${s.coverHitRatePct}%) " +
                    "| ${s.wrongVolumeSwaps} | ${s.boxSetSwaps} | ${s.adaptationSwaps} " +
                    "| ${s.falseEnglishStamps} | ${s.thirdLanguageCovers} | ${s.batchLatencyMs} ms | $bucketStr |",
            )
        }
        appendLine()
        appendLine("## Detailed Per-Language Probe Results")
        for (lang in metrics.languages) {
            appendLine()
            appendLine("### ${lang.uppercase()}")
            appendLine()
            appendLine("| Bucket | WorkKey | Source Title | Localized Title | Source | Cover | ISBN | Issues |")
            appendLine("|---|---|---|---|---|---|---|---|")
            for (r in records.filter { it.language == lang }) {
                val cov = if (r.coverUrl.isNotBlank()) "YES" else "—"
                val iss = if (r.issues.isEmpty()) "OK" else r.issues.joinToString(",")
                val loc = r.localizedTitle.ifBlank { "*(unmatched/kept EN)*" }
                appendLine("| ${r.bucket} | ${r.workKey} | ${r.sourceTitle} | $loc | ${r.sourceLabel.ifBlank { "—" }} | $cov | ${r.isbn.ifBlank { "—" }} | $iss |")
            }
        }
    }
}
