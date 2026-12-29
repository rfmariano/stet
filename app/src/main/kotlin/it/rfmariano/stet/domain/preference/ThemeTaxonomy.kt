package it.rfmariano.stet.domain.preference

/**
 * Shared theme taxonomy, display-label formatter, era bucketing, and non-fiction inference.
 *
 * Fixes:
 * - Bug B-06: `"hard-sci-fi"` formats cleanly as `"Hard Sci-Fi"` instead of `"Hard Sci-Fi Fi"`.
 * - Single `inferIsNonFiction` shared by PreferenceModel, DiscoveryEngine, and ReadingPlanBuilder.
 */
object ThemeTaxonomy {

    private val DISPLAY_LABELS: Map<String, String> = mapOf(
        "hard-sci-fi" to "Hard Sci-Fi",
        "science-fiction" to "Sci-Fi",
        "sci-fi" to "Sci-Fi",
        "space-opera" to "Space Opera",
        "cyberpunk" to "Cyberpunk",
        "dystopia" to "Dystopia",
        "fantasy" to "Fantasy",
        "magical-realism" to "Magical Realism",
        "horror" to "Horror",
        "gothic" to "Gothic",
        "mystery" to "Mystery",
        "thriller" to "Thriller",
        "historical-fiction" to "Historical Fiction",
        "literary-fiction" to "Literary Fiction",
        "classics" to "Classics",
        "romance" to "Romance",
        "adventure" to "Adventure",
        "humor" to "Humor",
        "short-stories" to "Short Stories",
        "poetry" to "Poetry",
        "drama" to "Drama",
        "young-adult" to "Young Adult",
        "graphic-novels" to "Graphic Novels",
        "mythology" to "Mythology",
        "war" to "War",
        "philosophy" to "Philosophy",
        "history" to "History",
        "biography" to "Biography",
        "memoir" to "Memoir",
        "popular-science" to "Science",
        "psychology" to "Psychology",
        "economics" to "Economics",
        "politics" to "Politics",
        "sociology" to "Sociology",
        "technology" to "Technology",
        "essays" to "Essays",
        "true-crime" to "True Crime",
        "nature" to "Nature",
        "travel" to "Travel",
        "art" to "Art & Design",
        "music" to "Music",
        "religion" to "Religion",
        "self-help" to "Self-Help",
        "food" to "Food & Cooking",
    )

    val FICTION_TAGS: Set<String> = setOf(
        "hard-sci-fi", "science-fiction", "sci-fi", "space-opera", "cyberpunk",
        "dystopia", "fantasy", "magical-realism", "horror", "gothic", "mystery",
        "thriller", "historical-fiction", "literary-fiction", "romance", "adventure",
        "short-stories", "poetry", "drama", "young-adult", "mythology", "fiction",
    )

    val NON_FICTION_TAGS: Set<String> = setOf(
        "philosophy", "history", "biography", "memoir", "popular-science", "science",
        "psychology", "economics", "politics", "sociology", "technology", "essays",
        "true-crime", "nature", "travel", "art", "music", "religion", "self-help",
        "food", "non-fiction", "nonfiction",
    )

    fun normalizeTag(rawTag: String): String = rawTag.trim().lowercase().replace(' ', '-')

    fun formatTagLabel(rawTag: String): String {
        val key = normalizeTag(rawTag)
        DISPLAY_LABELS[key]?.let { return it }
        if (key.contains("sci-fi")) {
            val prefix = key.substringBefore("sci-fi").trim('-')
            val suffix = key.substringAfter("sci-fi").trim('-')
            val parts = buildList {
                if (prefix.isNotEmpty()) add(titleCaseTokens(prefix))
                add("Sci-Fi")
                if (suffix.isNotEmpty()) add(titleCaseTokens(suffix))
            }
            return parts.joinToString(" ")
        }
        return titleCaseTokens(key)
    }

    private fun titleCaseTokens(slug: String): String =
        slug.split('-', '_', ' ')
            .filter { it.isNotEmpty() }
            .joinToString(" ") { token ->
                token.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            }

    fun inferIsNonFiction(tags: Collection<String>, title: String = ""): Boolean {
        var nfScore = 0
        var ficScore = 0
        for (raw in tags) {
            val t = normalizeTag(raw)
            if (t in NON_FICTION_TAGS) nfScore++
            if (t in FICTION_TAGS) ficScore++
        }
        if (nfScore > ficScore) return true
        if (ficScore > nfScore) return false
        val lower = title.lowercase()
        return lower.contains("memoir") ||
            lower.contains("biography") ||
            lower.contains("autobiography") ||
            lower.contains("a brief history") ||
            lower.contains("handbook") ||
            lower.contains("field guide")
    }

    fun eraBucket(year: Int): String = when {
        year == 0 -> ""
        year < 1900 -> "Pre-1900"
        year < 1950 -> "1900–1949"
        year < 1980 -> "1950–1979"
        year < 2000 -> "1980–1999"
        year < 2015 -> "2000–2014"
        else -> "2015+"
    }
}
