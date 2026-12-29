package it.rfmariano.stet.domain.discovery

import it.rfmariano.stet.data.source.BookDiscoverySource
import it.rfmariano.stet.model.DiscoveryRecommendation
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Localizes English Taste Graph picks into the user's preferred non-English language
 * using bounded parallel requests.
 */
object EditionLocalizer {

    suspend fun localizeRecommendations(
        recommendations: List<DiscoveryRecommendation>,
        targetLanguage: String,
        source: BookDiscoverySource,
        maxToLocalize: Int = 10,
    ): List<DiscoveryRecommendation> = coroutineScope {
        val lang = targetLanguage.lowercase().take(2)
        if (lang.isEmpty() || lang == "en" || maxToLocalize <= 0) return@coroutineScope recommendations

        val candidateIndices = ArrayList<Int>(minOf(maxToLocalize, recommendations.size))
        for (i in recommendations.indices) {
            if (candidateIndices.size >= maxToLocalize) break
            val rec = recommendations[i]
            val alreadyTarget = rec.language.equals(lang, ignoreCase = true)
            val eligibleSource = rec.sourceLabel.contains("Taste Graph", ignoreCase = true) ||
                rec.sourceLabel.contains("Open Library", ignoreCase = true)
            if (!alreadyTarget && eligibleSource) {
                candidateIndices.add(i)
            }
        }
        if (candidateIndices.isEmpty()) return@coroutineScope recommendations

        val semaphore = Semaphore(4)
        val localizedByIndex = candidateIndices.map { idx ->
            async {
                val rec = recommendations[idx]
                val edition = semaphore.withPermit {
                    source.localizeEdition(
                        title = rec.title,
                        author = rec.author,
                        workKey = rec.workKey,
                        targetLanguage = lang,
                    )
                }
                idx to edition?.let {
                    rec.copy(
                        title = it.title.ifBlank { rec.title },
                        author = it.author.ifBlank { rec.author },
                        isbn = it.isbn.ifBlank { rec.isbn },
                        workKey = it.workKey.ifBlank { rec.workKey },
                        coverUrl = it.coverUrl.ifBlank { rec.coverUrl },
                        language = it.language.ifBlank { lang },
                        sourceLabel = "Taste Graph · ${it.sourceLabel}",
                        isLiveSource = true,
                    )
                }
            }
        }.awaitAll().toMap()

        recommendations.mapIndexed { idx, rec -> localizedByIndex[idx] ?: rec }
    }
}
