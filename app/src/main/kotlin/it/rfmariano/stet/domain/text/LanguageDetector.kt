package it.rfmariano.stet.domain.text

import it.rfmariano.stet.model.Book

data class LanguageProfile(
    val primaryLanguage: String = "en",
    val preferredLanguages: List<String> = listOf("en"),
    val languageShares: Map<String, Double> = mapOf("en" to 1.0),
)

/**
 * Shared ISBN and text language inference used by both domain recommendation scoring
 * and data/source edition localization.
 */
object LanguageDetector {

    private val ITALIAN_WORDS = setOf(
        "il", "lo", "la", "gli", "una", "delle", "degli", "della", "dello", "nella", "nelle",
        "storia", "vita", "mondo", "tempo", "notte", "uomo", "donna", "senza", "verso",
        "libro", "romanzo", "ragazzo", "ragazza", "citta", "giorno", "cuore",
    )
    private val SPANISH_WORDS = setOf(
        "el", "los", "las", "del", "una", "para", "sobre", "historia", "vida", "mundo",
        "tiempo", "noche", "hombre", "mujer", "ciudad", "corazon", "libro", "novela",
    )
    private val FRENCH_WORDS = setOf(
        "le", "les", "des", "une", "dans", "pour", "avec", "histoire", "monde", "temps",
        "nuit", "homme", "femme", "livre", "roman", "coeur", "petit", "grand",
    )
    private val GERMAN_WORDS = setOf(
        "der", "die", "das", "ein", "eine", "und", "von", "mit", "uber", "geschichte",
        "welt", "zeit", "nacht", "mann", "frau", "buch", "roman",
    )
    private val PORTUGUESE_WORDS = setOf(
        "os", "as", "um", "uma", "dos", "das", "para", "com", "sobre", "historia",
        "vida", "mundo", "tempo", "noite", "homem", "mulher", "cidade", "coracao", "livro", "romance",
    )
    private val ENGLISH_WORDS = setOf(
        "the", "and", "of", "in", "to", "for", "with", "from", "book", "story", "life",
        "world", "time", "night", "house", "secret", "history", "dark", "shadow",
    )

    fun detectLanguageFromIsbn(rawIsbn: String): String {
        val digits = rawIsbn.filter { it in '0'..'9' }
        if (digits.length == 13) {
            return when {
                digits.startsWith("9780") || digits.startsWith("9781") -> "en"
                digits.startsWith("97888") || digits.startsWith("97912") -> "it"
                digits.startsWith("97884") -> "es"
                digits.startsWith("9782") || digits.startsWith("97910") -> "fr"
                digits.startsWith("9783") -> "de"
                digits.startsWith("97885") || digits.startsWith("978972") || digits.startsWith("978989") -> "pt"
                else -> ""
            }
        }
        if (digits.length == 10) {
            return when {
                digits.startsWith("0") || digits.startsWith("1") -> "en"
                digits.startsWith("88") -> "it"
                digits.startsWith("84") -> "es"
                digits.startsWith("2") -> "fr"
                digits.startsWith("3") -> "de"
                else -> ""
            }
        }
        return ""
    }

    fun detectLanguageFromText(text: String): String {
        if (text.isBlank()) return ""
        val lower = text.lowercase()
        // Unambiguous single-language diacritic cues
        if ('ñ' in lower || '¿' in lower || '¡' in lower) return "es"
        if ('ß' in lower) return "de"
        if ('ã' in lower || 'õ' in lower) return "pt"
        if ('œ' in lower || 'ê' in lower || 'î' in lower) return "fr"

        val words = BookTextMatcher.normalizeSpaceLower(text).split(' ')
        if (words.isEmpty()) return ""
        var en = 0
        var it = 0
        var es = 0
        var fr = 0
        var de = 0
        var pt = 0
        for (w in words) {
            if (w in ENGLISH_WORDS) en++
            if (w in ITALIAN_WORDS) it++
            if (w in SPANISH_WORDS) es++
            if (w in FRENCH_WORDS) fr++
            if (w in GERMAN_WORDS) de++
            if (w in PORTUGUESE_WORDS) pt++
        }
        // Weighted shared-diacritic cues (avoid hard-returning wrong languages)
        if ('ä' in lower || 'ö' in lower) de += 2
        if ('ü' in lower) {
            de += 1
            es += 1
        }
        if ('ç' in lower) {
            fr += 1
            pt += 1
        }
        if ('à' in lower || 'è' in lower || 'ù' in lower) {
            it += 1
            fr += 1
        }
        if ('ì' in lower || 'ò' in lower) {
            it += 2
        }
        val best = listOf("en" to en, "it" to it, "es" to es, "fr" to fr, "de" to de, "pt" to pt).maxBy { it.second }
        return if (best.second > 0) best.first else ""
    }

    fun inferBookLanguage(book: Book): String {
        if (book.language.isNotBlank()) return book.language.lowercase().take(2)
        val fromIsbn = detectLanguageFromIsbn(book.isbn)
        if (fromIsbn.isNotEmpty()) return fromIsbn
        val fromTitle = detectLanguageFromText(book.title)
        if (fromTitle.isNotEmpty()) return fromTitle
        return "en"
    }

    fun inferUserProfile(books: List<Book>, fallbackLocale: String = "en"): LanguageProfile {
        if (books.isEmpty()) {
            val lang = fallbackLocale.lowercase().take(2).ifBlank { "en" }
            return LanguageProfile(
                primaryLanguage = lang,
                preferredLanguages = listOf(lang),
                languageShares = mapOf(lang to 1.0),
            )
        }
        val counts = LinkedHashMap<String, Int>()
        for (book in books) {
            val lang = inferBookLanguage(book)
            counts[lang] = (counts[lang] ?: 0) + 1
        }
        val total = counts.values.sum().coerceAtLeast(1).toDouble()
        val shares = counts.entries
            .sortedByDescending { it.value }
            .associate { it.key to (it.value / total) }
        val preferred = shares.entries
            .filter { it.value >= 0.15 }
            .map { it.key }
            .ifEmpty { listOf(shares.keys.first()) }
        return LanguageProfile(
            primaryLanguage = preferred.first(),
            preferredLanguages = preferred,
            languageShares = shares,
        )
    }

    fun normalizeIsoLanguage(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return when (raw.trim().lowercase()) {
            "eng", "en", "en-us", "en-gb", "english" -> "en"
            "ita", "it", "it-it", "italian", "italiano" -> "it"
            "spa", "es", "es-es", "spanish", "español" -> "es"
            "fre", "fra", "fr", "fr-fr", "french" -> "fr"
            "ger", "deu", "de", "de-de", "german" -> "de"
            "por", "pt", "pt-br", "pt-pt", "portuguese" -> "pt"
            else -> raw.trim().lowercase().take(2)
        }
    }
}
