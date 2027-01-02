package it.rfmariano.stet.domain.preference

import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.model.EraBucket

/**
 * Shared 43-tag canonical theme taxonomy, general BISAC/OL/Apple/multilingual tag canonicalizer,
 * display-label formatter, era bucketing, and tri-state non-fiction inference.
 *
 * 100% general pure-JVM subject mapping — zero hardcoded book titles or author names.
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

    /** Exact 43 canonical graph tag slugs. */
    val CANONICAL_TAGS: Set<String> = DISPLAY_LABELS.keys - "sci-fi"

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

    private data class TagRule(
        val pattern: Regex,
        val targets: List<String>,
        val exclude: Regex? = null,
    )

    private val CANONICAL_RULES: List<TagRule> = listOf(
        TagRule(Regex("\\b(?:hard\\s+sci[- ]?fi|hard\\s+science\\s+fiction)\\b"), listOf("hard-sci-fi", "science-fiction")),
        TagRule(Regex("\\bspace\\s+opera\\b"), listOf("space-opera", "science-fiction")),
        TagRule(Regex("\\bcyberpunk\\b"), listOf("cyberpunk", "science-fiction")),
        TagRule(Regex("\\b(?:science\\s+fiction|sci[- ]?fi|fantascienza|ciencia\\s+ficcion|time\\s+travel|alternat(?:e|ive)\\s+histor\\w*|uchronie)\\b"), listOf("science-fiction")),
        TagRule(Regex("\\b(?:dystopi\\w*|utopi\\w*|post[- ]?apocalyptic|apocalyptic)\\b"), listOf("dystopia")),
        TagRule(Regex("\\b(?:magical\\s+realism|magic\\s+realism|realismo\\s+magico)\\b"), listOf("magical-realism")),
        TagRule(Regex("\\b(?:fantasy|fantastique|fantasia)\\b"), listOf("fantasy")),
        TagRule(Regex("\\bgothic\\b"), listOf("gothic")),
        TagRule(Regex("\\b(?:horror|ghost\\s+stor\\w*|vampires?|occult\\s+fiction|supernatural\\s+fiction)\\b"), listOf("horror")),
        TagRule(Regex("\\b(?:true\\s+crime)\\b"), listOf("true-crime")),
        TagRule(
            Regex("\\b(?:myster\\w*|detective\\w*|crime\\s+fiction|whodunit|policier|giallo|novela\\s+policiaca|krimi)\\b"),
            listOf("mystery"),
            exclude = Regex("\\btrue\\s+crime\\b"),
        ),
        TagRule(Regex("\\b(?:thriller\\w*|suspense|espionage|spy\\s+fiction)\\b"), listOf("thriller")),
        TagRule(Regex("\\b(?:historical\\s+fiction|fiction\\s*,?\\s*historical|romanzo\\s+storico|novela\\s+historica)\\b"), listOf("historical-fiction")),
        TagRule(Regex("\\b(?:literary\\s+fiction|literary\\s+criticism|modernis\\w*|contemporary\\s+fiction|bildungsroman|fiction\\s+literary)\\b"), listOf("literary-fiction")),
        TagRule(Regex("\\b(?:classics?|classici|clasicos|klassiker|world\\s+literature)\\b"), listOf("classics")),
        TagRule(Regex("\\b(?:romance\\w*|love\\s+stor\\w*|romantic\\s+fiction)\\b"), listOf("romance")),
        TagRule(Regex("\\b(?:adventure\\w*|avventura|aventura|abenteuer)\\b"), listOf("adventure")),
        TagRule(Regex("\\b(?:humor\\w*|humour\\w*|comedy|satire|comic\\s+fiction)\\b"), listOf("humor")),
        TagRule(Regex("\\b(?:short\\s+stor\\w*|novellas?|racconti|cuentos|nouvelles|erzahlungen)\\b"), listOf("short-stories")),
        TagRule(Regex("\\b(?:poetry|poems?|poesia|poesie|gedichte)\\b"), listOf("poetry")),
        TagRule(Regex("\\b(?:drama\\w*|plays|theater|theatre|teatro)\\b"), listOf("drama")),
        TagRule(Regex("\\b(?:young\\s+adult|ya\\s+fiction|teen\\s+fiction|juvenile\\s+fiction)\\b"), listOf("young-adult")),
        TagRule(Regex("\\b(?:graphic\\s+novels?|comics?|manga|fumetti|bande\\s+dessinee)\\b"), listOf("graphic-novels")),
        TagRule(Regex("\\b(?:mytholog\\w*|folklore|fairy\\s+tales?|legends|mitologia)\\b"), listOf("mythology")),
        TagRule(Regex("\\b(?:war|military|world\\s+war|guerra|guerre|krieg)\\b"), listOf("war")),
        TagRule(Regex("\\b(?:philosoph\\w*|filosofia|ethics|stoic\\w*|metaphysics|epistemology|logic)\\b"), listOf("philosophy")),
        TagRule(
            Regex("\\b(?:history|histories|civilization\\w*|archaeolog\\w*|antiquity|medieval|renaissance|storia|historia|histoire|geschichte)\\b"),
            listOf("history"),
            exclude = Regex("\\b(?:historical\\s+fiction|fiction\\s*,?\\s*historical|alternat(?:e|ive)\\s+histor\\w*)\\b"),
        ),
        TagRule(Regex("\\b(?:biograph\\w*|biografia|biographie)\\b"), listOf("biography")),
        TagRule(Regex("\\b(?:autobiograph\\w*|memoirs?|diaries|personal\\s+narratives|autobiografia)\\b"), listOf("memoir")),
        TagRule(Regex("\\b(?:neuroscien\\w*|neurolog\\w*|brain|cognitive\\s+science)\\b"), listOf("popular-science", "psychology")),
        TagRule(
            Regex("\\b(?:popular\\s+science|science\\w*|biolog\\w*|physic\\w*|physik|chemistry|astronom\\w*|cosmolog\\w*|evolution\\w*|genetics|medicine|medical|mathematic\\w*|math|scienza|ciencia|wissenschaft)\\b"),
            listOf("popular-science"),
            exclude = Regex("\\b(?:science\\s+fiction|social\\s+science\\w*|political\\s+science\\w*|computer\\s+science\\w*|library\\s+science\\w*)\\b"),
        ),
        TagRule(Regex("\\b(?:psycholog\\w*|psychiatr\\w*|mental\\s+health|behavio(?:u)?ral|psychoanalysis|cognitive|psicologia)\\b"), listOf("psychology")),
        TagRule(Regex("\\b(?:economic\\w*|financ\\w*|investing|investment\\w*|business|management|entrepreneur\\w*|capitalism|markets|money|economia|wirtschaft)\\b"), listOf("economics")),
        TagRule(Regex("\\b(?:politic\\w*|government|geopolitic\\w*|democracy|law|public\\s+policy|international\\s+relations|politica|politik)\\b"), listOf("politics")),
        TagRule(Regex("\\b(?:social\\s+science\\w*|sociolog\\w*|anthropolog\\w*|cultural\\s+studies|demography|media\\s+studies|linguistics|communication|sociologia|soziologie)\\b"), listOf("sociology")),
        TagRule(Regex("\\b(?:technolog\\w*|computer\\w*|software|programming|artificial\\s+intelligence|cybernetics|engineering|internet|tecnologia|informatik)\\b"), listOf("technology")),
        TagRule(Regex("\\b(?:essays?|language\\s+arts|disciplines|journalism|rhetoric|writing|saggi|ensayos|essais)\\b"), listOf("essays")),
        TagRule(Regex("\\b(?:nature|ecolog\\w*|environment\\w*|climate|wildlife|botany|zoology|earth\\s+sciences|natura|natur)\\b"), listOf("nature")),
        TagRule(Regex("\\b(?:travel\\w*|voyage\\w*|exploration|viaggi|viajes|reisen)\\b"), listOf("travel")),
        TagRule(
            Regex("\\b(?:art|arts|architecture|design|photography|aesthetics|arte|kunst)\\b"),
            listOf("art"),
            exclude = Regex("\\b(?:language\\s+arts|martial\\s+arts|state\\s+of\\s+the\\s+art)\\b"),
        ),
        TagRule(Regex("\\b(?:music\\w*|musica|musique|musik)\\b"), listOf("music")),
        TagRule(Regex("\\b(?:spirituality|spiritual\\s+life|new\\s+age|mindfulness)\\b"), listOf("religion", "self-help")),
        TagRule(Regex("\\b(?:religion\\w*|theolog\\w*|buddhis\\w*|christian\\w*|islam\\w*|judaism|hinduism|religione)\\b"), listOf("religion")),
        TagRule(Regex("\\b(?:self[- ]?help|personal\\s+growth|personal\\s+development|productivity|habits|happiness|motivational|inspirational|body\\s+language|leadership|crescita\\s+personale|autoayuda|ratgeber)\\b"), listOf("self-help")),
        TagRule(Regex("\\b(?:food|cooking|culinary|gastronomy|nutrition|cucina|cocina|kochen)\\b"), listOf("food")),
    )

    private val EXPLICIT_NF_RAW_RE = Regex(
        "\\b(?:non[- ]?fiction|saggistica|no\\s+ficcion|sachbuch|biography\\s*&\\s*autobiography|" +
            "social\\s+science|business\\s*&\\s*economics|language\\s+arts\\s*&\\s*disciplines|" +
            "political\\s+science|study\\s+aids|reference|medical|computers|education|true\\s+crime)\\b",
    )
    private val EXPLICIT_FIC_RAW_RE = Regex(
        "\\b(?:fiction|novels?|romanzo|novela|roman|juvenile\\s+fiction|young\\s+adult\\s+fiction|" +
            "historical\\s+fiction|science\\s+fiction|literary\\s+fiction|short\\s+stories|poetry|drama)\\b",
    )
    private val NF_TITLE_CUES_RE = Regex(
        "\\b(?:memoir|biography|autobiography|a\\s+brief\\s+history|handbook|field\\s+guide|" +
            "breve\\s+storia|breve\\s+historia|storia\\s+del(?:la|lo|l)?|autobiografia|biografia|" +
            "introduzione\\s+a|principi\\s+di|psicologia|neuroscienze|guida\\s+pratica|" +
            "kurze\\s+geschichte|einfuhrung\\s+in|une\\s+breve\\s+histoire)\\b",
    )

    fun normalizeTag(rawTag: String): String = rawTag.trim().lowercase().replace(' ', '-')

    /**
     * Maps any raw BISAC, Google Books, Open Library, Apple Books, or multilingual subject string
     * into zero or more of the 43 canonical graph slugs. Drops unmapped noise tags.
     */
    fun canonicalizeTag(rawTag: String): List<String> {
        if (rawTag.isBlank()) return emptyList()
        val slug = normalizeTag(rawTag)
        if (slug in CANONICAL_TAGS) return listOf(slug)
        if (slug == "sci-fi") return listOf("science-fiction")
        if (slug == "science") return listOf("popular-science")

        val norm = BookTextMatcher.normalizeSpaceLower(rawTag)
        if (norm.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>(2)
        for (rule in CANONICAL_RULES) {
            if (rule.pattern.containsMatchIn(norm) && (rule.exclude == null || !rule.exclude.containsMatchIn(norm))) {
                out.addAll(rule.targets)
            }
        }
        return if (out.isEmpty()) emptyList() else out.toList()
    }

    fun canonicalizeTags(rawTags: Collection<String>): List<String> {
        if (rawTags.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>(rawTags.size)
        for (raw in rawTags) {
            val mapped = canonicalizeTag(raw)
            for (m in mapped) out.add(m)
        }
        return out.toList()
    }

    fun formatTagLabel(rawTag: String): String {
        val key = normalizeTag(rawTag)
        DISPLAY_LABELS[key]?.let { return it }
        val canonical = canonicalizeTag(rawTag).firstOrNull()
        if (canonical != null) {
            DISPLAY_LABELS[canonical]?.let { return it }
        }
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

    /**
     * Tri-state macro-genre inference:
     * - `true`  -> confident Non-Fiction
     * - `false` -> confident Fiction
     * - `null`  -> ambiguous / unknown (prevents untagged unmatched books from falsely training Fiction!)
     */
    fun inferIsNonFictionOrNull(rawTags: Collection<String>, title: String = ""): Boolean? {
        var nfScore = 0
        var ficScore = 0
        for (raw in rawTags) {
            val norm = BookTextMatcher.normalizeSpaceLower(raw)
            if (norm.isEmpty()) continue
            val isExplicitNf = EXPLICIT_NF_RAW_RE.containsMatchIn(norm)
            val isExplicitFic = !isExplicitNf && EXPLICIT_FIC_RAW_RE.containsMatchIn(norm)
            if (isExplicitNf) nfScore += 2
            if (isExplicitFic) ficScore += 2

            val canonical = canonicalizeTag(raw)
            for (c in canonical) {
                if (c in NON_FICTION_TAGS) nfScore++
                if (c in FICTION_TAGS) ficScore++
            }
        }
        if (nfScore > ficScore) return true
        if (ficScore > nfScore) return false

        val normTitle = BookTextMatcher.normalizeSpaceLower(title)
        if (normTitle.isNotEmpty() && NF_TITLE_CUES_RE.containsMatchIn(normTitle)) {
            return true
        }
        return null
    }

    fun inferIsNonFiction(tags: Collection<String>, title: String = ""): Boolean =
        inferIsNonFictionOrNull(tags, title) ?: false

    fun eraBucketEnum(year: Int): EraBucket? = when {
        year == 0 -> null
        year < 1900 -> EraBucket.PRE_1900
        year < 1950 -> EraBucket.ERA_1900_1949
        year < 1980 -> EraBucket.ERA_1950_1979
        year < 2000 -> EraBucket.ERA_1980_1999
        year < 2015 -> EraBucket.ERA_2000_2014
        else -> EraBucket.ERA_2015_PLUS
    }

    fun eraBucket(year: Int): String = eraBucketEnum(year)?.key.orEmpty()
}
