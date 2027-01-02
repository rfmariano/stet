package it.rfmariano.stet.domain.text

import it.rfmariano.stet.model.Book

data class LanguageProfile(
    val primaryLanguage: String = "en",
    val preferredLanguages: List<String> = listOf("en"),
    val languageShares: Map<String, Double> = mapOf("en" to 1.0),
    val knownCount: Int = 0,
)

/**
 * Shared ISBN, ISO-639, script, and text language inference used by both domain recommendation
 * scoring and data/source edition localization.
 */
object LanguageDetector {

    /**
     * Comprehensive ISO-639-2 (B & T), ISO-639-1, and common language name normalization map.
     * Never truncates arbitrary 3-letter codes (fixes `"chi" -> "ch"`, `"jpn" -> "jp"`,
     * `"dut" -> "du"`, `"pol" -> "po"`, `"rum" -> "ru"`, etc.).
     */
    private val ISO_LANGUAGE_MAP: Map<String, String> = mapOf(
        // Major reading languages
        "en" to "en", "eng" to "en", "english" to "en",
        "it" to "it", "ita" to "it", "italian" to "it", "italiano" to "it",
        "es" to "es", "spa" to "es", "spanish" to "es", "espanol" to "es", "español" to "es", "castilian" to "es",
        "fr" to "fr", "fre" to "fr", "fra" to "fr", "french" to "fr", "francais" to "fr", "français" to "fr",
        "de" to "de", "ger" to "de", "deu" to "de", "german" to "de", "deutsch" to "de",
        "pt" to "pt", "por" to "pt", "portuguese" to "pt", "portugues" to "pt", "português" to "pt",
        // Extended ISO-639-2/B+T -> ISO-639-1
        "nl" to "nl", "dut" to "nl", "nld" to "nl", "dutch" to "nl", "nederlands" to "nl",
        "zh" to "zh", "chi" to "zh", "zho" to "zh", "chinese" to "zh",
        "ja" to "ja", "jpn" to "ja", "japanese" to "ja",
        "ko" to "ko", "kor" to "ko", "korean" to "ko",
        "ru" to "ru", "rus" to "ru", "russian" to "ru",
        "pl" to "pl", "pol" to "pl", "polish" to "pl",
        "sv" to "sv", "swe" to "sv", "swedish" to "sv",
        "no" to "no", "nor" to "no", "nob" to "no", "nno" to "no", "nb" to "no", "nn" to "no", "norwegian" to "no",
        "da" to "da", "dan" to "da", "danish" to "da",
        "fi" to "fi", "fin" to "fi", "finnish" to "fi",
        "cs" to "cs", "cze" to "cs", "ces" to "cs", "czech" to "cs",
        "sk" to "sk", "slo" to "sk", "slk" to "sk", "slovak" to "sk",
        "hu" to "hu", "hun" to "hu", "hungarian" to "hu",
        "ro" to "ro", "rum" to "ro", "ron" to "ro", "romanian" to "ro",
        "tr" to "tr", "tur" to "tr", "turkish" to "tr",
        "el" to "el", "gre" to "el", "ell" to "el", "greek" to "el",
        "he" to "he", "heb" to "he", "iw" to "he", "hebrew" to "he",
        "ar" to "ar", "ara" to "ar", "arabic" to "ar",
        "uk" to "uk", "ukr" to "uk", "ukrainian" to "uk",
        "bg" to "bg", "bul" to "bg", "bulgarian" to "bg",
        "hr" to "hr", "hrv" to "hr", "scr" to "hr", "croatian" to "hr",
        "sr" to "sr", "srp" to "sr", "scc" to "sr", "serbian" to "sr",
        "sl" to "sl", "slv" to "sl", "slovenian" to "sl",
        "ca" to "ca", "cat" to "ca", "catalan" to "ca",
        "eu" to "eu", "baq" to "eu", "eus" to "eu", "basque" to "eu",
        "gl" to "gl", "glg" to "gl", "galician" to "gl",
        "cy" to "cy", "wel" to "cy", "cym" to "cy", "welsh" to "cy",
        "ga" to "ga", "gle" to "ga", "irish" to "ga",
        "is" to "is", "ice" to "is", "isl" to "is", "icelandic" to "is",
        "lt" to "lt", "lit" to "lt", "lithuanian" to "lt",
        "lv" to "lv", "lav" to "lv", "latvian" to "lv",
        "et" to "et", "est" to "et", "estonian" to "et",
        "hi" to "hi", "hin" to "hi", "hindi" to "hi",
        "bn" to "bn", "ben" to "bn", "bengali" to "bn",
        "vi" to "vi", "vie" to "vi", "vietnamese" to "vi",
        "th" to "th", "tha" to "th", "thai" to "th",
        "id" to "id", "ind" to "id", "in" to "id", "indonesian" to "id",
        "ms" to "ms", "may" to "ms", "msa" to "ms", "malay" to "ms",
        "fa" to "fa", "per" to "fa", "fas" to "fa", "persian" to "fa", "farsi" to "fa",
        "la" to "la", "lat" to "la", "latin" to "la",
        "af" to "af", "afr" to "af", "afrikaans" to "af",
        "sq" to "sq", "alb" to "sq", "sqi" to "sq", "albanian" to "sq",
        "hy" to "hy", "arm" to "hy", "hye" to "hy", "armenian" to "hy",
        "ka" to "ka", "geo" to "ka", "kat" to "ka", "georgian" to "ka",
        "mk" to "mk", "mac" to "mk", "mkd" to "mk", "macedonian" to "mk",
        "bs" to "bs", "bos" to "bs", "bosnian" to "bs",
        "ur" to "ur", "urd" to "ur", "urdu" to "ur",
        "ta" to "ta", "tam" to "ta", "tamil" to "ta",
        "tl" to "tl", "tgl" to "tl", "tagalog" to "tl",
        "sw" to "sw", "swa" to "sw", "swahili" to "sw",
        "bo" to "bo", "tib" to "bo", "bod" to "bo",
        "my" to "my", "bur" to "my", "mya" to "my",
        // Undetermined / non-linguistic sentinels
        "und" to "", "mul" to "", "zxx" to "", "mis" to "", "qaa" to "",
    )

    private val LATIN_SCRIPT_LANGUAGES: Set<String> = setOf(
        "en", "it", "es", "fr", "de", "pt", "nl", "pl", "sv", "no", "da", "fi",
        "cs", "sk", "hu", "ro", "tr", "ca", "eu", "gl", "cy", "ga", "is", "lt",
        "lv", "et", "hr", "sl", "bs", "vi", "id", "ms", "la", "af", "sq", "tl", "sw",
    )

    // Strong language-specific function words (weight +2)
    private val ITALIAN_STRONG = setOf(
        "il", "lo", "gli", "delle", "degli", "della", "dello", "nella", "nelle", "negli", "nel", "nei",
        "dalla", "dalle", "dagli", "dal", "dai", "sulla", "sulle", "sugli", "sul", "sui",
        "alla", "alle", "agli", "che", "sono", "anche", "questo", "questa", "questi", "queste",
        "perche", "attraverso", "senza", "verso", "sempre", "molto", "essere", "stato", "stata",
        "aveva", "viene", "proprio", "tutto", "tutti", "tutte", "dopo", "prima", "quando", "dove",
        "storia", "romanzo", "ragazzo", "ragazza", "citta", "giorno", "cuore", "edizione", "capolavoro",
        "lettore", "lettori", "pagine", "autore", "autrice", "mondo", "vita", "notte", "uomo", "donna",
    )
    private val SPANISH_STRONG = setOf(
        "el", "los", "las", "del", "pero", "tambien", "este", "esta", "estos", "estas",
        "cuando", "donde", "porque", "despues", "siempre", "mucho", "muy", "entre", "hasta",
        "traves", "desde", "hacia", "sin", "todo", "todos", "todas", "quien", "cual", "puede",
        "fueron", "habia", "historia", "novela", "corazon", "ciudad", "hombre", "mujer",
        "edicion", "lector", "lectores", "paginas", "autor", "autora", "noche", "tiempo",
    )
    private val FRENCH_STRONG = setOf(
        "le", "les", "des", "une", "dans", "pour", "avec", "sur", "est", "sont", "mais",
        "vous", "nous", "leur", "leurs", "cette", "cet", "ces", "tout", "tous", "toute", "toutes",
        "aussi", "quand", "apres", "avant", "toujours", "tres", "depuis", "sans", "etre", "avoir",
        "avait", "etait", "fait", "histoire", "nuit", "homme", "femme", "livre", "coeur",
        "petit", "grand", "auteur", "edition", "lecteur", "lecteurs", "monde", "temps",
    )
    private val GERMAN_STRONG = setOf(
        "der", "die", "das", "ein", "eine", "einer", "einem", "einen", "eines", "und", "von", "mit",
        "uber", "nicht", "sich", "auch", "auf", "fur", "dem", "den", "ist", "sind", "war", "waren",
        "wird", "werden", "hat", "haben", "hatte", "wie", "aber", "oder", "wenn", "weil", "nach",
        "vor", "aus", "bei", "durch", "gegen", "ohne", "bis", "zwischen", "seine", "seiner",
        "ihre", "ihrer", "diese", "dieser", "dieses", "alle", "immer", "mehr", "sehr",
        "geschichte", "welt", "zeit", "nacht", "mann", "frau", "buch", "ausgabe", "leser", "seiten",
    )
    private val PORTUGUESE_STRONG = setOf(
        "os", "as", "um", "uma", "dos", "das", "nao", "mais", "mas", "foi", "sao", "seu", "sua",
        "seus", "suas", "tambem", "pela", "pelo", "pelas", "pelos", "numa", "num", "ate", "muito",
        "onde", "depois", "tudo", "voce", "eles", "elas", "essa", "esse", "isso", "isto",
        "coracao", "cidade", "homem", "mulher", "livro", "noite", "edicao", "leitor", "leitores",
        "paginas", "historia", "tempo", "mundo", "vida",
    )
    private val CATALAN_STRONG = setOf(
        "amb", "dels", "els", "quan", "aquest", "aquesta", "aquests", "aquestes",
        "molt", "molta", "molts", "moltes", "aixo", "aixi", "tambe", "perque",
        "seva", "seves", "seus", "despres", "abans", "davant", "llarg", "llarga",
        "llibre", "llibres", "perdut", "perduda", "perduts", "perdudes", "simbol",
        "tots", "totes", "ciutat", "lectors", "pagines", "edicio", "varen",
        "cercar", "trobar", "descobrir", "viatge",
    )
    private val ENGLISH_STRONG = setOf(
        "the", "and", "of", "to", "for", "with", "from", "that", "this", "they", "their", "them",
        "have", "has", "had", "was", "were", "are", "been", "will", "would", "could", "should",
        "about", "into", "over", "after", "before", "through", "between", "against", "without",
        "under", "while", "where", "when", "which", "who", "whose", "what", "more", "most", "very",
        "also", "only", "just", "than", "then", "there", "here", "your", "our", "his", "her", "its",
        "out", "but", "not", "all", "new", "now", "book", "story", "life", "world", "time", "night",
        "house", "secret", "history", "dark", "shadow", "author", "novel", "edition", "bestselling",
        "bestseller", "reader", "readers", "pages",
    )

    // Secondary/shared cues (weight +1)
    private val ITALIAN_SOFT = setOf("la", "una", "con", "per", "come", "suo", "sua", "suoi", "sue", "tra", "fra", "solo", "libro", "tempo")
    private val SPANISH_SOFT = setOf("la", "una", "para", "sobre", "con", "por", "como", "sus", "mas", "solo", "libro", "vida", "mundo", "que")
    private val FRENCH_SOFT = setOf("la", "un", "par", "comme", "qui", "que", "pas", "vers", "roman", "pages")
    private val GERMAN_SOFT = setOf("in", "zu", "im", "am", "es", "er", "sie", "roman", "autor")
    private val PORTUGUESE_SOFT = setOf("para", "com", "sobre", "por", "como", "que", "entre", "desde", "antes", "sempre", "este", "esta", "todos", "todas", "romance", "autor")
    private val ENGLISH_SOFT = setOf("in", "on", "at", "by", "as", "an", "is", "be", "it", "he", "she", "we", "you", "one", "two")

    private val ELIDED_IT_RE = Regex("(?i)\\b(?:dell|nell|sull|all|dall|un|quest)['’]\\p{L}")
    private val ELIDED_FR_RE = Regex("(?i)\\b(?:qu|c|j|n|s|m|t|jusqu)['’]\\p{L}")
    private val CATALAN_ORTHO_RE = Regex(
        """(?i)(?:l·l|ŀ|(?<!\p{L})(?:però|més|només|perquè|també|això|així|símbol|pàgines|edició|història|és|són|està)(?!\p{L}))""",
    )

    private val LATAM_ES_ISBN13_PREFIXES = arrayOf(
        "97884", "978607", "978950", "978956", "978958", "978968", "978970", "978987",
        "9789974", "9789972", "978980", "9789962", "97899922", "9789978", "9789942",
    )
    private val LATAM_ES_ISBN10_PREFIXES = arrayOf(
        "84", "607", "950", "956", "958", "968", "970", "987", "980",
    )

    fun isLatinLanguage(lang: String): Boolean {
        val norm = normalizeIsoLanguage(lang)
        return norm.isNotEmpty() && norm in LATIN_SCRIPT_LANGUAGES
    }

    /**
     * Returns true if at least 75% of Unicode letters in [text] belong to the Latin script
     * (digit/punctuation-only titles such as "1984" or "4 3 2 1" return true).
     */
    fun isLatinScriptDominant(text: String): Boolean {
        if (text.isBlank()) return false
        var totalLetters = 0
        var latinLetters = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (Character.isLetter(cp)) {
                totalLetters++
                if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN) {
                    latinLetters++
                }
            }
        }
        if (totalLetters == 0) return true
        return latinLetters.toDouble() / totalLetters >= 0.75
    }

    /**
     * Detects dominant non-Latin script language code when a text is predominantly non-Latin,
     * or empty string if Latin/numeric.
     */
    fun detectNonLatinScriptLanguage(text: String): String {
        if (text.isBlank() || isLatinScriptDominant(text)) return ""
        var hiraganaKatakana = 0
        var han = 0
        var hangul = 0
        var cyrillic = 0
        var hebrew = 0
        var arabic = 0
        var greek = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when (Character.UnicodeScript.of(cp)) {
                Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> hiraganaKatakana++
                Character.UnicodeScript.HAN -> han++
                Character.UnicodeScript.HANGUL -> hangul++
                Character.UnicodeScript.CYRILLIC -> cyrillic++
                Character.UnicodeScript.HEBREW -> hebrew++
                Character.UnicodeScript.ARABIC -> arabic++
                Character.UnicodeScript.GREEK -> greek++
                else -> Unit
            }
        }
        if (hiraganaKatakana > 0) return "ja"
        val best = listOf(
            "zh" to han,
            "ko" to hangul,
            "ru" to cyrillic,
            "he" to hebrew,
            "ar" to arabic,
            "el" to greek,
        ).maxBy { it.second }
        return if (best.second > 0) best.first else ""
    }

    /**
     * Detects primary reading languages (EN/IT/ES incl. LatAm/FR/DE/PT) from ISBN registration group.
     */
    fun detectLanguageFromIsbn(rawIsbn: String): String {
        val digits = extractIsbnDigits(rawIsbn)
        if (digits.length == 13) {
            return when {
                digits.startsWith("9780") || digits.startsWith("9781") -> "en"
                digits.startsWith("97888") || digits.startsWith("97912") -> "it"
                LATAM_ES_ISBN13_PREFIXES.any { digits.startsWith(it) } -> "es"
                digits.startsWith("9782") || digits.startsWith("97910") -> "fr"
                digits.startsWith("9783") -> "de"
                digits.startsWith("97885") || digits.startsWith("97865") ||
                    digits.startsWith("978972") || digits.startsWith("978989") -> "pt"
                else -> ""
            }
        }
        if (digits.length == 10) {
            return when {
                digits.startsWith("0") || digits.startsWith("1") -> "en"
                digits.startsWith("88") -> "it"
                LATAM_ES_ISBN10_PREFIXES.any { digits.startsWith(it) } -> "es"
                digits.startsWith("2") -> "fr"
                digits.startsWith("3") -> "de"
                digits.startsWith("85") || digits.startsWith("972") || digits.startsWith("989") -> "pt"
                else -> ""
            }
        }
        return ""
    }

    /**
     * Extended ISBN registration-group detector covering both core reading languages (incl. LatAm ES)
     * and foreign-cover / edition contradiction groups (ZH, JA, RU, PL, NL, TR, KO, SV, DA, NO, FI,
     * CS, HU, RO, EL, HE, UK, BG, HR, SR, SL).
     */
    fun detectLanguageFromIsbnExtended(rawIsbn: String): String {
        val core = detectLanguageFromIsbn(rawIsbn)
        if (core.isNotEmpty()) return core
        val digits = extractIsbnDigits(rawIsbn)
        if (digits.length == 13) {
            return when {
                digits.startsWith("9787") || digits.startsWith("978957") ||
                    digits.startsWith("978986") || digits.startsWith("978626") ||
                    digits.startsWith("978962") || digits.startsWith("978988") -> "zh"
                digits.startsWith("9784") -> "ja"
                digits.startsWith("9785") -> "ru"
                digits.startsWith("97883") -> "pl"
                digits.startsWith("97890") || digits.startsWith("97894") -> "nl"
                digits.startsWith("978975") || digits.startsWith("978605") || digits.startsWith("978625") -> "tr"
                digits.startsWith("97889") || digits.startsWith("97911") -> "ko"
                digits.startsWith("97891") -> "sv"
                digits.startsWith("97887") -> "da"
                digits.startsWith("97882") -> "no"
                digits.startsWith("978951") || digits.startsWith("978952") -> "fi"
                digits.startsWith("97880") -> "cs"
                digits.startsWith("978963") || digits.startsWith("978615") -> "hu"
                digits.startsWith("978973") || digits.startsWith("978606") -> "ro"
                digits.startsWith("978960") || digits.startsWith("978618") -> "el"
                digits.startsWith("978965") -> "he"
                digits.startsWith("978966") || digits.startsWith("978617") -> "uk"
                digits.startsWith("978954") || digits.startsWith("978619") -> "bg"
                digits.startsWith("978953") -> "hr"
                digits.startsWith("97886") -> "sr"
                digits.startsWith("978961") -> "sl"
                else -> ""
            }
        }
        if (digits.length == 10) {
            return when {
                digits.startsWith("7") || digits.startsWith("957") ||
                    digits.startsWith("986") || digits.startsWith("962") -> "zh"
                digits.startsWith("4") -> "ja"
                digits.startsWith("5") -> "ru"
                digits.startsWith("83") -> "pl"
                digits.startsWith("90") || digits.startsWith("94") -> "nl"
                digits.startsWith("975") || digits.startsWith("605") -> "tr"
                digits.startsWith("89") -> "ko"
                digits.startsWith("91") -> "sv"
                digits.startsWith("87") -> "da"
                digits.startsWith("82") -> "no"
                digits.startsWith("951") || digits.startsWith("952") -> "fi"
                digits.startsWith("80") -> "cs"
                digits.startsWith("963") -> "hu"
                digits.startsWith("973") -> "ro"
                digits.startsWith("960") -> "el"
                digits.startsWith("965") -> "he"
                digits.startsWith("966") -> "uk"
                digits.startsWith("954") -> "bg"
                digits.startsWith("953") -> "hr"
                digits.startsWith("86") -> "sr"
                digits.startsWith("961") -> "sl"
                else -> ""
            }
        }
        return ""
    }

    private fun extractIsbnDigits(rawIsbn: String): String {
        if (rawIsbn.isBlank()) return ""
        val sb = StringBuilder(13)
        for (i in 0 until rawIsbn.length) {
            val c = rawIsbn[i]
            if (c in '0'..'9') {
                sb.append(c)
            } else if ((c == 'X' || c == 'x') && sb.length == 9) {
                sb.append('X')
            }
        }
        return sb.toString()
    }

    fun detectLanguageFromText(text: String): String {
        val result = scoreTextLanguages(text)
        return result.bestLanguage
    }

    /**
     * High-precision language detector for ebook descriptions/synopses (e.g., Apple Books / Google Books).
     * Strips HTML and requires clear evidence (`score >= 2` and strict lead over runner-up, or
     * unambiguous script/diacritic cue) so stray foreign character names never cause misclassification.
     */
    fun detectLanguageFromSynopsis(rawSynopsis: String): String {
        if (rawSynopsis.isBlank()) return ""
        val plain = BookTextMatcher.stripHtmlPreservingParagraphs(rawSynopsis)
        if (plain.isBlank()) return ""
        val nonLatin = detectNonLatinScriptLanguage(plain)
        if (nonLatin.isNotEmpty()) return nonLatin
        val scored = scoreTextLanguages(plain, allowHardDiacriticShortcut = false)
        if (scored.bestScore < 2) return ""
        if (scored.bestScore <= scored.secondScore) return ""
        return scored.bestLanguage
    }

    private data class TextLanguageScore(
        val bestLanguage: String,
        val bestScore: Int,
        val secondScore: Int,
    )

    private fun scoreTextLanguages(
        text: String,
        allowHardDiacriticShortcut: Boolean = true,
    ): TextLanguageScore {
        if (text.isBlank()) return TextLanguageScore("", 0, 0)
        val nonLatin = detectNonLatinScriptLanguage(text)
        if (nonLatin.isNotEmpty()) return TextLanguageScore(nonLatin, 100, 0)

        val lower = text.lowercase()
        if (allowHardDiacriticShortcut) {
            if ('ñ' in lower || '¿' in lower || '¡' in lower) return TextLanguageScore("es", 10, 0)
            if ('ß' in lower) return TextLanguageScore("de", 10, 0)
            if ('ã' in lower || 'õ' in lower) return TextLanguageScore("pt", 10, 0)
            if ('œ' in lower || 'ê' in lower || 'î' in lower) return TextLanguageScore("fr", 10, 0)
        }

        val words = BookTextMatcher.normalizeSpaceLower(text).split(' ')
        if (words.isEmpty()) return TextLanguageScore("", 0, 0)
        var en = 0
        var it = 0
        var es = 0
        var fr = 0
        var de = 0
        var pt = 0
        var ca = 0
        for (w in words) {
            if (w.isEmpty()) continue
            if (w in ENGLISH_STRONG) en += 2 else if (w in ENGLISH_SOFT) en += 1
            if (w in ITALIAN_STRONG) it += 2 else if (w in ITALIAN_SOFT) it += 1
            if (w in SPANISH_STRONG) es += 2 else if (w in SPANISH_SOFT) es += 1
            if (w in FRENCH_STRONG) fr += 2 else if (w in FRENCH_SOFT) fr += 1
            if (w in GERMAN_STRONG) de += 2 else if (w in GERMAN_SOFT) de += 1
            if (w in PORTUGUESE_STRONG) pt += 2 else if (w in PORTUGUESE_SOFT) pt += 1
            if (w in CATALAN_STRONG) ca += 2
        }
        // Diacritic and elision evidence (weighted so stray author names don't overwhelm long synopses)
        if ('ñ' in lower || '¿' in lower || '¡' in lower) es += 4
        if ('ß' in lower) de += 4
        if ('ã' in lower || 'õ' in lower) pt += 4
        if ('œ' in lower || 'ê' in lower || 'î' in lower) fr += 3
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
        if (ELIDED_IT_RE.containsMatchIn(text)) it += 3
        if (ELIDED_FR_RE.containsMatchIn(text)) fr += 3
        val caOrthoHits = CATALAN_ORTHO_RE.findAll(text).count()
        if (caOrthoHits > 0) ca += minOf(caOrthoHits * 3, 9)

        val ranked = listOf("en" to en, "it" to it, "es" to es, "fr" to fr, "de" to de, "pt" to pt, "ca" to ca)
            .sortedByDescending { it.second }
        val top = ranked[0]
        val second = ranked[1]
        return if (top.second > 0) {
            TextLanguageScore(top.first, top.second, second.second)
        } else {
            TextLanguageScore("", 0, 0)
        }
    }

    /**
     * Infers a book's language when genuine evidence exists (explicit field, ISBN group, or title cues),
     * returning `null` when undetermined so unknown-language books never artificially inflate `"en"`.
     */
    fun inferBookLanguageOrNull(book: Book): String? {
        val explicit = normalizeIsoLanguage(book.language)
        if (explicit.isNotEmpty()) return explicit
        val fromIsbn = detectLanguageFromIsbnExtended(book.isbn)
        if (fromIsbn.isNotEmpty()) return fromIsbn
        val fromTitle = detectLanguageFromText(book.title)
        if (fromTitle.isNotEmpty()) return fromTitle
        return null
    }

    fun inferBookLanguage(book: Book): String = inferBookLanguageOrNull(book) ?: "en"

    fun inferUserProfile(books: List<Book>, fallbackLocale: String = "en"): LanguageProfile {
        val fallback = normalizeIsoLanguage(fallbackLocale).ifBlank { "en" }
        if (books.isEmpty()) {
            return LanguageProfile(
                primaryLanguage = fallback,
                preferredLanguages = listOf(fallback),
                languageShares = mapOf(fallback to 1.0),
                knownCount = 0,
            )
        }
        val counts = LinkedHashMap<String, Int>()
        var knownCount = 0
        for (book in books) {
            val lang = inferBookLanguageOrNull(book) ?: continue
            counts[lang] = (counts[lang] ?: 0) + 1
            knownCount++
        }
        if (knownCount == 0) {
            return LanguageProfile(
                primaryLanguage = fallback,
                preferredLanguages = listOf(fallback),
                languageShares = mapOf(fallback to 1.0),
                knownCount = 0,
            )
        }
        val total = knownCount.toDouble()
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
            knownCount = knownCount,
        )
    }

    fun normalizeIsoLanguage(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val trimmed = raw.trim().lowercase()
        ISO_LANGUAGE_MAP[trimmed]?.let { return it }
        // Handle BCP-47 tags like "en-US", "pt_BR", "zh-Hans", "es-419"
        val primary = trimmed.substringBefore('-').substringBefore('_')
        ISO_LANGUAGE_MAP[primary]?.let { return it }
        // Only accept already-valid 2-letter lowercase ASCII ISO-639-1 codes; never truncate 3-letter codes!
        if (primary.length == 2 && primary[0] in 'a'..'z' && primary[1] in 'a'..'z') {
            return primary
        }
        return ""
    }
}
