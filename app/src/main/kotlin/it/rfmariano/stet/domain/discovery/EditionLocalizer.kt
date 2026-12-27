package it.rfmariano.stet.domain.discovery

import it.rfmariano.stet.data.source.BookDiscoverySource
import it.rfmariano.stet.model.DiscoveryRecommendation

/**
 * Localizes English Taste Graph picks into the user's preferred non-English language.
 *
 * Fixes:
 * - Bug B-12: Matches merged source labels like `"Taste Graph · Open Library"` rather than
 *   checking exact `.equals("Open Library")`.
 * - Bug #1: Sets `language = targetLanguage` explicitly on localized cards (including Apple Books
 *   editions that leave `workKey` empty) so `rescoreCachedDiscovery` never rejects them via the
 *   retained English ISBN!
 */
object EditionLocalizer {

    suspend fun localizeRecommendations(
        recommendations: List<DiscoveryRecommendation>,
        targetLanguage: String,
        source: BookDiscoverySource,
        maxToLocalize: Int = 10,
    ): List<DiscoveryRecommendation> {
        val lang = targetLanguage.lowercase().take(2)
        if (lang.isEmpty() || lang == "en") return recommendations

        var localizedCount = 0
        return recommendations.map { rec ->
            val alreadyTarget = rec.language.equals(lang, ignoreCase = true)
            val eligibleSource = rec.sourceLabel.contains("Taste Graph", ignoreCase = true) ||
                rec.sourceLabel.contains("Open Library", ignoreCase = true)
            if (alreadyTarget || !eligibleSource || localizedCount >= maxToLocalize) {
                rec
            } else {
                val edition = source.localizeEdition(
                    title = rec.title,
                    author = rec.author,
                    workKey = rec.workKey,
                    targetLanguage = lang,
                )
                if (edition != null) {
                    localizedCount++
                    rec.copy(
                        title = edition.title.ifBlank { rec.title },
                        author = edition.author.ifBlank { rec.author },
                        isbn = edition.isbn.ifBlank { rec.isbn },
                        workKey = edition.workKey.ifBlank { rec.workKey },
                        coverUrl = edition.coverUrl.ifBlank { rec.coverUrl },
                        language = edition.language.ifBlank { lang },
                        sourceLabel = "Taste Graph · ${edition.sourceLabel}",
                        isLiveSource = true,
                    )
                } else {
                    rec
                }
            }
        }
    }
}
