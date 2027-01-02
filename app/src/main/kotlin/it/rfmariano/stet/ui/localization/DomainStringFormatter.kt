package it.rfmariano.stet.ui.localization

import android.content.res.Resources
import androidx.annotation.StringRes
import it.rfmariano.stet.R
import it.rfmariano.stet.domain.discovery.SeriesGuard
import it.rfmariano.stet.domain.preference.ThemeTaxonomy
import it.rfmariano.stet.model.DiscoveryRecommendation
import it.rfmariano.stet.model.DislikedSignal
import it.rfmariano.stet.model.DislikedSignalKind
import it.rfmariano.stet.model.EraBucket
import it.rfmariano.stet.model.RecommendationReasonSpec
import it.rfmariano.stet.model.TasteProfile
import it.rfmariano.stet.model.TasteSummary
import it.rfmariano.stet.model.TbrNegativeReason

/**
 * UI-layer localization formatter translating pure-JVM domain models ([TasteProfile], themes,
 * [EraBucket], [DislikedSignal], [RecommendationReasonSpec], [TbrNegativeReason]) into Android
 * localized string resources across EN/IT/ES without leaking Android imports into `domain/`.
 */
object DomainStringFormatter {

    @StringRes
    fun themeLabelRes(rawTag: String): Int? = when (ThemeTaxonomy.normalizeTag(rawTag)) {
        "hard-sci-fi" -> R.string.theme_hard_sci_fi
        "science-fiction", "sci-fi" -> R.string.theme_science_fiction
        "space-opera" -> R.string.theme_space_opera
        "cyberpunk" -> R.string.theme_cyberpunk
        "dystopia" -> R.string.theme_dystopia
        "fantasy" -> R.string.theme_fantasy
        "magical-realism" -> R.string.theme_magical_realism
        "horror" -> R.string.theme_horror
        "gothic" -> R.string.theme_gothic
        "mystery" -> R.string.theme_mystery
        "thriller" -> R.string.theme_thriller
        "historical-fiction" -> R.string.theme_historical_fiction
        "literary-fiction" -> R.string.theme_literary_fiction
        "classics" -> R.string.theme_classics
        "romance" -> R.string.theme_romance
        "adventure" -> R.string.theme_adventure
        "humor" -> R.string.theme_humor
        "short-stories" -> R.string.theme_short_stories
        "poetry" -> R.string.theme_poetry
        "drama" -> R.string.theme_drama
        "young-adult" -> R.string.theme_young_adult
        "graphic-novels" -> R.string.theme_graphic_novels
        "mythology" -> R.string.theme_mythology
        "war" -> R.string.theme_war
        "philosophy" -> R.string.theme_philosophy
        "history" -> R.string.theme_history
        "biography" -> R.string.theme_biography
        "memoir" -> R.string.theme_memoir
        "popular-science", "science" -> R.string.theme_popular_science
        "psychology" -> R.string.theme_psychology
        "economics" -> R.string.theme_economics
        "politics" -> R.string.theme_politics
        "sociology" -> R.string.theme_sociology
        "technology" -> R.string.theme_technology
        "essays" -> R.string.theme_essays
        "true-crime" -> R.string.theme_true_crime
        "nature" -> R.string.theme_nature
        "travel" -> R.string.theme_travel
        "art" -> R.string.theme_art
        "music" -> R.string.theme_music
        "religion" -> R.string.theme_religion
        "self-help" -> R.string.theme_self_help
        "food" -> R.string.theme_food
        "fiction" -> R.string.theme_fiction
        "non-fiction", "nonfiction" -> R.string.theme_non_fiction
        else -> null
    }

    fun formatThemeLabel(resources: Resources, rawTag: String): String {
        val resId = themeLabelRes(rawTag)
        return if (resId != null) resources.getString(resId) else ThemeTaxonomy.formatTagLabel(rawTag)
    }

    fun formatEra(resources: Resources, era: EraBucket?): String = when (era) {
        null -> ""
        EraBucket.PRE_1900 -> resources.getString(R.string.era_pre_1900)
        else -> era.key
    }

    fun formatTasteSummary(resources: Resources, profile: TasteProfile): String =
        when (val detail = profile.summaryDetail) {
            TasteSummary.Empty -> resources.getString(R.string.taste_summary_empty)
            is TasteSummary.ThemesAndEra -> {
                val themes = detail.topThemeTags.joinToString(", ") { formatThemeLabel(resources, it) }
                val eraText = formatEra(resources, detail.dominantEra)
                if (eraText.isNotEmpty()) {
                    resources.getString(R.string.taste_summary_themes_era, themes, eraText)
                } else {
                    resources.getString(R.string.taste_summary_themes, themes)
                }
            }
            is TasteSummary.RankedShelfCount -> resources.getQuantityString(
                R.plurals.taste_summary_ranked_count,
                detail.readCount,
                detail.readCount,
            )
        }

    fun formatDislikedSignal(resources: Resources, signal: DislikedSignal): String =
        when (val kind = signal.kind) {
            is DislikedSignalKind.Theme -> {
                val themeLabel = formatThemeLabel(resources, kind.tag)
                if (kind.exampleBookTitle.isNotBlank()) {
                    resources.getString(R.string.taste_disliked_example, themeLabel, kind.exampleBookTitle)
                } else {
                    themeLabel
                }
            }
            is DislikedSignalKind.Author -> {
                if (kind.dnfBookTitle.isNotBlank()) {
                    resources.getString(R.string.taste_disliked_dnf, kind.authorName, kind.dnfBookTitle)
                } else {
                    kind.authorName
                }
            }
            null -> {
                if (signal.referenceNote.isNotBlank()) {
                    "${signal.label} (${signal.referenceNote})"
                } else {
                    signal.label
                }
            }
        }

    fun formatReason(resources: Resources, rec: DiscoveryRecommendation): String {
        val spec = rec.reasonSpec
        if (spec != null && spec.kind.isNotBlank()) {
            formatReasonSpec(resources, spec)?.let { return it }
        }
        return rec.reason
    }

    fun formatReasonSpec(resources: Resources, spec: RecommendationReasonSpec): String? = when (spec.kind) {
        RecommendationReasonSpec.KIND_NEXT_IN_SERIES -> {
            val badge = SeriesGuard.formatBadge(spec.arg, spec.position)
            if (badge.isNotBlank()) resources.getString(R.string.reason_next_in_series, badge) else null
        }
        RecommendationReasonSpec.KIND_BECAUSE_YOU_LIKED -> {
            if (spec.arg.isNotBlank()) resources.getString(R.string.reason_because_you_liked, spec.arg) else null
        }
        RecommendationReasonSpec.KIND_AWARD_WINNING_THEME -> {
            if (spec.arg.isNotBlank()) {
                resources.getString(R.string.reason_award_winning_theme, formatThemeLabel(resources, spec.arg))
            } else {
                null
            }
        }
        RecommendationReasonSpec.KIND_FITS_THEME -> {
            if (spec.arg.isNotBlank()) {
                resources.getString(R.string.reason_fits_theme, formatThemeLabel(resources, spec.arg))
            } else {
                null
            }
        }
        RecommendationReasonSpec.KIND_MATCHES_THEME -> {
            if (spec.arg.isNotBlank()) {
                resources.getString(R.string.reason_matches_theme, formatThemeLabel(resources, spec.arg))
            } else {
                null
            }
        }
        RecommendationReasonSpec.KIND_FRESH_FROM_SOURCE -> {
            if (spec.arg.isNotBlank()) resources.getString(R.string.reason_fresh_from_source, spec.arg) else null
        }
        RecommendationReasonSpec.KIND_TASTE_GRAPH_PICK -> {
            resources.getString(R.string.reason_taste_graph_pick)
        }
        RecommendationReasonSpec.KIND_SIMILAR_TO_SEED -> {
            if (spec.arg.isNotBlank()) resources.getString(R.string.reason_similar_to_seed, spec.arg) else null
        }
        RecommendationReasonSpec.KIND_FROM_TBR -> {
            resources.getString(R.string.reason_from_tbr)
        }
        else -> null
    }

    fun formatTbrNegativeReason(resources: Resources, detail: TbrNegativeReason): String = when (detail) {
        is TbrNegativeReason.LowerMatchForTheme ->
            resources.getString(R.string.reason_lower_match_theme, formatThemeLabel(resources, detail.tag))
        TbrNegativeReason.LowerMatchRecentTaste ->
            resources.getString(R.string.reason_lower_match_recent)
    }
}
