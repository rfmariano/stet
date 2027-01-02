package it.rfmariano.stet.domain

import it.rfmariano.stet.domain.discovery.CfScorer
import it.rfmariano.stet.domain.discovery.DiscoveryEngine
import it.rfmariano.stet.domain.discovery.LibraryDeduplicator
import it.rfmariano.stet.domain.graph.TasteGraph
import it.rfmariano.stet.domain.planner.ReadingPlanBuilder
import it.rfmariano.stet.domain.preference.SignedPreferenceModel
import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.model.DiscoveryFilter
import it.rfmariano.stet.model.DiscoveryRecommendation
import it.rfmariano.stet.model.ReadingPlanConfig
import it.rfmariano.stet.model.ReadingStatus
import java.io.File
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM 9-Persona Benchmark Harness measuring Matching, Taste DNA, all 7 Discovery Categories,
 * Reading Plan Builder, and mobile-relevant JVM latency across diverse general reader personas.
 *
 * Supports optional system properties:
 * - `-Dstet.benchmark.graph=/abs/path/to/graph.fcfg`
 * - `-Dstet.benchmark.out=/abs/path/to/output.json`
 * - `-Dstet.benchmark.label=baseline_v3`
 */
class NinePersonaBenchmarkTest {

    private val multiSlashOrBoxSetRe = Regex(
        """(?i)(?:[^/]{3,}\s+/\s+[^/]{3,}|box\s*set|boxed\s*set|boxset|omnibus|""" +
            """complete\s+(?:series|trilogy|quartet|collection|works|novels|stories)|""" +
            """\btrilogy\s*\(|^(?:works|novels|collected\s+works)\s*(?:\(|\[)|""" +
            """\bla\s+trilog[ií]a\b|\bcofanetto\b|\bcoffret\b|\bsammelband\b|\bintegrale\b|""" +
            """^summary\s+of\b|study\s+guide|adapted\s+for\s+young|graphic\s+novel\s+adaptation)""",
    )

    private fun isPredominantlyLatinCheck(text: String): Boolean {
        var letters = 0
        var latin = 0
        for (c in text) {
            if (Character.isLetter(c)) {
                letters++
                if (c.code in 0x0041..0x024F || c.code in 0x1E00..0x1EFF) latin++
            }
        }
        return letters == 0 || latin.toDouble() / letters >= 0.65
    }

    private fun propOrEnv(prop: String, env: String): String =
        System.getProperty(prop)?.takeIf { it.isNotBlank() }
            ?: System.getenv(env)?.takeIf { it.isNotBlank() }
            ?: ""

    private fun resolveGraphFile(): File {
        val override = propOrEnv("stet.benchmark.graph", "STET_BENCHMARK_GRAPH").trim()
        if (override.isNotEmpty()) {
            val f = File(override)
            require(f.isFile) { "Override graph file does not exist: $override" }
            return f
        }
        return listOf(
            File("src/main/assets/stet_taste_graph.fcfg"),
            File("app/src/main/assets/stet_taste_graph.fcfg"),
        ).first { it.isFile }
    }

    private fun jsonEscape(s: String): String = buildString(s.length + 2) {
        append('"')
        for (c in s) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(c)
            }
        }
        append('"')
    }

    private fun isSameAuthorLoose(a: String, b: String): Boolean {
        if (BookTextMatcher.isSameAuthor(a, b)) return true
        // Fallback check for Russian/European surname variants in benchmark evaluator
        val sa = BookTextMatcher.authorSurname(a)
        val sb = BookTextMatcher.authorSurname(b)
        if (sa.length >= 6 && sb.length >= 6 && sa.take(5) == sb.take(5)) return true
        return false
    }

    @Test
    fun runNinePersonaBenchmarkSuite() {
        val graphFile = resolveGraphFile()
        val label = propOrEnv("stet.benchmark.label", "STET_BENCHMARK_LABEL").ifBlank { graphFile.nameWithoutExtension }

        val loadStart = System.nanoTime()
        val graph = graphFile.inputStream().use { TasteGraph.loadFromStream(it) }
        val loadMs = (System.nanoTime() - loadStart) / 1_000_000.0

        val personas = NinePersonaFixtures.allPersonas()
        val personaJsonBlocks = ArrayList<String>(personas.size)

        // Warmup JIT once
        run {
            val warm = personas.first()
            val cf = CfScorer.score(warm.books, graph)
            val model = SignedPreferenceModel.fit(warm.books, warm.comparisons, graph, cf.matchedNodeByBookId)
            DiscoveryEngine.generateGraphRecommendations(warm.books, graph, cf, model, filter = DiscoveryFilter.ALL, limit = 24)
        }

        val latenciesMs = ArrayList<Double>()

        for (persona in personas) {
            val t0 = System.nanoTime()
            val cf = CfScorer.score(persona.books, graph)
            val model = SignedPreferenceModel.fit(persona.books, persona.comparisons, graph, cf.matchedNodeByBookId)
            val profile = SignedPreferenceModel.buildTasteProfile(persona.books, model, graph, cf.matchedNodeByBookId)
            val dedup = LibraryDeduplicator(persona.books, emptyList(), cf.matchedNodeByBookId)

            val recsByFilter = LinkedHashMap<DiscoveryFilter, List<DiscoveryRecommendation>>()
            for (filter in DiscoveryFilter.entries) {
                recsByFilter[filter] = DiscoveryEngine.generateGraphRecommendations(
                    books = persona.books,
                    graph = graph,
                    cfResult = cf,
                    preferenceModel = model,
                    filter = filter,
                    limit = 24,
                )
            }

            val planConfig = ReadingPlanConfig(
                count = 6,
                targetFictionRatio = persona.targetPlanFictionRatio,
                maxPerAuthor = 1,
                includeTbr = true,
                minAwardWinners = 1,
                enforceSeriesOrder = true,
            )
            val plan42 = ReadingPlanBuilder.buildPlan(planConfig, persona.books, graph, cf, model, seed = 42L)
            val plan43 = ReadingPlanBuilder.buildPlan(planConfig, persona.books, graph, cf, model, seed = 43L)
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
            latenciesMs.add(elapsedMs)

            // Compute ground-truth metrics
            val readBooks = persona.books.filter { it.status == ReadingStatus.READ }
            val crTitles = persona.books.filter { it.status == ReadingStatus.CURRENTLY_READING }.map { it.title }.toSet()
            val meanReadRating = if (readBooks.isNotEmpty()) readBooks.map { it.rating }.average() else 1500.0
            val lowRatedTitles = readBooks.filter { it.comparisonCount > 0 && it.rating < meanReadRating - 20.0 }
                .map { it.title }.toSet()

            val matchedTotal = cf.matchedNodeByBookId.values.count { it >= 0 }
            val matchedRead = readBooks.count { (cf.matchedNodeByBookId[it.id] ?: -1) >= 0 }
            val nonZeroPositiveCf = cf.scores.count { it > 0.01 }

            val narratorDupInTopAuthors = profile.topAuthors.count { it.author.contains(",") }

            val catJsonBlocks = ArrayList<String>()
            for ((filter, recs) in recsByFilter) {
                val top15 = recs.take(15)
                val top12 = recs.take(12)
                val top5 = recs.take(5)
                val nfCountAll = recs.count { it.isNonFiction }
                val nfShareTop15 = if (top15.isEmpty()) 0.0 else top15.count { it.isNonFiction }.toDouble() / top15.size
                val nfShareTop12 = if (top12.isEmpty()) 0.0 else top12.count { it.isNonFiction }.toDouble() / top12.size
                val inversions = (0 until (recs.size - 1)).count { i -> recs[i].matchScore < recs[i + 1].matchScore }
                val maxPerAuthorTop5 = top5.groupingBy { BookTextMatcher.normalizeAuthorKey(it.author) }.eachCount().values.maxOrNull() ?: 0
                val maxPerAuthorTop12 = top12.groupingBy { BookTextMatcher.normalizeAuthorKey(it.author) }.eachCount().values.maxOrNull() ?: 0
                val maxPerAuthorAll = recs.groupingBy { BookTextMatcher.normalizeAuthorKey(it.author) }.eachCount().values.maxOrNull() ?: 0
                val ownedLeaks = recs.count { dedup.isOwnedOrDismissed(it.title, it.author, it.isbn, it.workKey, it.cfNodeIndex) }
                val dnfAuthorLeaks = recs.count { rec ->
                    persona.expectedRejectedAuthors.any { rej -> isSameAuthorLoose(rec.author, rej) }
                }
                val boxSetLeaks = recs.count { rec -> multiSlashOrBoxSetRe.containsMatchIn(rec.title) }
                val nonLatinLeaks = recs.count { rec -> !isPredominantlyLatinCheck(rec.title) }
                val crReasonLeaks = recs.count { rec ->
                    rec.reason.startsWith("Because you liked ") && crTitles.any { rec.reason.contains(it, ignoreCase = true) }
                }
                val lowRatedReasonLeaks = recs.count { rec ->
                    rec.reason.startsWith("Because you liked ") && lowRatedTitles.any { rec.reason.contains(it, ignoreCase = true) }
                }
                val post1975ClassicsLeaks = if (filter == DiscoveryFilter.CLASSICS) {
                    recs.count { it.firstPublishYear > 1975 }
                } else {
                    0
                }
                val readAuthorLeaksInNew = if (filter == DiscoveryFilter.NEW_AUTHORS) {
                    val readAuthors = persona.books.filter { it.status != ReadingStatus.TO_READ }.map { it.author }
                    recs.count { rec -> readAuthors.any { ra -> BookTextMatcher.isSameAuthor(rec.author, ra) } }
                } else {
                    0
                }
                val dislikedTagTop3 = recs.take(3).count { rec ->
                    persona.expectedDislikedTags.any { dt -> dt in rec.tags }
                }
                val top5AvgMatch = if (top5.isEmpty()) 0.0 else top5.map { it.matchScore }.average()
                val top5MinMatch = top5.minOfOrNull { it.matchScore } ?: 0
                val maxMatch = recs.maxOfOrNull { it.matchScore } ?: 0
                val minMatch = recs.minOfOrNull { it.matchScore } ?: 0

                val sampleTop5 = top5.joinToString(", ") { rec ->
                    "{\"title\":${jsonEscape(rec.title)},\"author\":${jsonEscape(rec.author)},\"match\":${rec.matchScore},\"nf\":${rec.isNonFiction},\"year\":${rec.firstPublishYear},\"reason\":${jsonEscape(rec.reason)}}"
                }

                catJsonBlocks.add(
                    """
                    ${jsonEscape(filter.name)}: {
                      "count": ${recs.size},
                      "nfCountAll": $nfCountAll,
                      "nfShareTop15": ${"%.4f".format(Locale.US, nfShareTop15)},
                      "nfShareTop12": ${"%.4f".format(Locale.US, nfShareTop12)},
                      "top5AvgMatch": ${"%.2f".format(Locale.US, top5AvgMatch)},
                      "top5MinMatch": $top5MinMatch,
                      "minMatch": $minMatch,
                      "maxMatch": $maxMatch,
                      "monotonicInversions": $inversions,
                      "maxPerAuthorTop5": $maxPerAuthorTop5,
                      "maxPerAuthorTop12": $maxPerAuthorTop12,
                      "maxPerAuthorAll": $maxPerAuthorAll,
                      "ownedLeaks": $ownedLeaks,
                      "dnfAuthorLeaks": $dnfAuthorLeaks,
                      "boxSetLeaks": $boxSetLeaks,
                      "nonLatinLeaks": $nonLatinLeaks,
                      "crReasonLeaks": $crReasonLeaks,
                      "lowRatedReasonLeaks": $lowRatedReasonLeaks,
                      "post1975ClassicsLeaks": $post1975ClassicsLeaks,
                      "readAuthorLeaksInNew": $readAuthorLeaksInNew,
                      "dislikedTagTop3": $dislikedTagTop3,
                      "top5": [$sampleTop5]
                    }
                    """.trimIndent(),
                )
            }

            // Reading plan metrics
            val planDnfLeaks = plan42.items.count { item ->
                persona.expectedRejectedAuthors.any { rej -> isSameAuthorLoose(item.author, rej) }
            }
            val planAuthorDup = plan42.items.groupingBy { BookTextMatcher.normalizeAuthorKey(it.author) }
                .eachCount().values.count { it > 1 }
            val planDuplicateWorks = run {
                val keys = plan42.items.map { item ->
                    val idx = graph.matchBook(item.title, item.author, item.isbn)
                    if (idx >= 0) "node:$idx" else DiscoveryEngine.canonicalDedupKey(item.title, item.author)
                }
                keys.size - keys.toSet().size
            }
            val regenDiffers = plan42.items.map { it.title } != plan43.items.map { it.title }
            val planTitlesJson = plan42.items.joinToString(", ") { item ->
                "{\"title\":${jsonEscape(item.title)},\"author\":${jsonEscape(item.author)},\"tbr\":${item.isFromTbr},\"nf\":${item.isNonFiction},\"aff\":${"%.3f".format(Locale.US, item.affinityScore)}}"
            }

            val topThemesJson = profile.topThemes.joinToString(", ") { jsonEscape("${it.tag}:${it.label}") }
            val topAuthorsJson = profile.topAuthors.joinToString(", ") { jsonEscape("${it.author}(${it.readCount})") }
            val dislikedJson = profile.dislikedSignals.joinToString(", ") { jsonEscape("${it.label}|${it.referenceNote}") }

            personaJsonBlocks.add(
                """
                {
                  "id": ${jsonEscape(persona.id)},
                  "name": ${jsonEscape(persona.name)},
                  "language": ${jsonEscape(persona.language)},
                  "expectedMacroMode": ${jsonEscape(persona.expectedMacroMode)},
                  "latencyMs": ${"%.2f".format(Locale.US, elapsedMs)},
                  "matching": {
                    "totalBooks": ${persona.books.size},
                    "matchedTotal": $matchedTotal,
                    "readBooks": ${readBooks.size},
                    "matchedRead": $matchedRead,
                    "positiveSeeds": ${cf.matchedReadCount},
                    "nonZeroPositiveCfNodes": $nonZeroPositiveCf
                  },
                  "tasteDna": {
                    "fictionShare": ${"%.4f".format(Locale.US, profile.fictionShare)},
                    "narratorDupCount": $narratorDupInTopAuthors,
                    "topThemes": [$topThemesJson],
                    "topAuthors": [$topAuthorsJson],
                    "dislikedSignals": [$dislikedJson]
                  },
                  "categories": {
                    ${catJsonBlocks.joinToString(",\n")}
                  },
                  "readingPlan": {
                    "count": ${plan42.items.size},
                    "fictionCount": ${plan42.fictionCount},
                    "nonFictionCount": ${plan42.nonFictionCount},
                    "tbrCount": ${plan42.tbrCount},
                    "awardWinnerCount": ${plan42.awardWinnerCount},
                    "dnfAuthorLeaks": $planDnfLeaks,
                    "authorDupViolations": $planAuthorDup,
                    "duplicateWorks": $planDuplicateWorks,
                    "regenerateDiffers": $regenDiffers,
                    "items": [$planTitlesJson]
                  }
                }
                """.trimIndent(),
            )
        }

        val sortedLat = latenciesMs.sorted()
        val medianLat = sortedLat[sortedLat.size / 2]
        val maxLat = sortedLat.last()
        val fullJson = """
        {
          "label": ${jsonEscape(label)},
          "graphPath": ${jsonEscape(graphFile.absolutePath)},
          "graphBytes": ${graphFile.length()},
          "graphNodes": ${graph.size},
          "graphEdges": ${graph.totalEdges},
          "coldLoadMs": ${"%.2f".format(Locale.US, loadMs)},
          "medianPersonaFullRefreshMs": ${"%.2f".format(Locale.US, medianLat)},
          "maxPersonaFullRefreshMs": ${"%.2f".format(Locale.US, maxLat)},
          "personas": [
            ${personaJsonBlocks.joinToString(",\n")}
          ]
        }
        """.trimIndent()

        val outPath = propOrEnv("stet.benchmark.out", "STET_BENCHMARK_OUT").trim()
        if (outPath.isNotEmpty()) {
            val outFile = File(outPath)
            outFile.parentFile?.mkdirs()
            outFile.writeText(fullJson)
            println("BENCHMARK_SAVED: ${outFile.absolutePath} (coldLoad=${"%.1f".format(Locale.US, loadMs)}ms, medianRefresh=${"%.1f".format(Locale.US, medianLat)}ms)")
        }

        assertTrue("Graph must have >= 5000 nodes", graph.size >= 5000)
        assertTrue("All 10 persona runs must complete", personaJsonBlocks.size == 10)
    }
}
