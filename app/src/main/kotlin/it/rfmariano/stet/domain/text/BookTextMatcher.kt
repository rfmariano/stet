package it.rfmariano.stet.domain.text

import java.text.Normalizer

/**
 * Single source of truth for ISBN canonicalization, fast ASCII title/author normalization,
 * Slavic/European phonetic surname blocking, ligature/elided-article folding, series-aware
 * cognate checks, multilingual box-set/adaptation filtering, and general multilingual
 * installment extraction.
 *
 * 100% general pure-JVM linguistic rules — zero hardcoded book titles or author names.
 */
object BookTextMatcher {

    private val MULTI_SPACE_RE = Regex("\\s+")
    private val MULTI_NEWLINE_RE = Regex("\n{3,}")

    // Split on `:`, em/en-dash, space-hyphen-space (after >=3 non-space chars), non-leading `(`/ `[`,
    // European `. ` after >= 4 non-dot chars (preserving abbreviations/dates/ellipses),
    // or sentence-ending `! ` / `? ` followed by >= 3 words.
    private val SUBTITLE_SPLIT_RE = Regex(
        "(?:\\s*[:—–]\\s*|(?<=\\S{3})\\s+-\\s+|(?<=\\S)\\s*[(\\[]\\s*|" +
            "(?<=[^\\s.]{4})(?<!\\b(?:dept|prof|capt|genl|mons|pres|supt|vols|nums))\\.\\s+|" +
            "(?<=[^\\s.!?]{4})[!?]\\s+(?=\\S+\\s+\\S+\\s+\\S+)).*$",
        RegexOption.IGNORE_CASE,
    )

    // Delimiters that introduce a real subtitle (excluding parenthetical/bracket edition or series tags).
    private val REAL_SUBTITLE_DELIMITER_RE = Regex(
        "(?:\\s*[:—–]\\s*|(?<=\\S{3})\\s+-\\s+|" +
            "(?<=[^\\s.]{4})(?<!\\b(?:dept|prof|capt|genl|mons|pres|supt|vols|nums))\\.\\s+)",
        RegexOption.IGNORE_CASE,
    )

    private val TRAILING_PARENS_BRACKETS_RE = Regex("(?<=\\S)\\s*[(\\[][^)\\]]*[)\\]]")
    // Elided Romance articles stripped before space/punctuation folding (matches .fcfg v4 alias spec).
    private val ELIDED_ARTICLE_RE = Regex("^(?:l|d|un|dell|all)['’`]\\s*", RegexOption.IGNORE_CASE)

    // Unambiguous leading articles across en/it/es/fr/de/pt (excludes "i" and "die" which collide with English words).
    private val LEADING_ARTICLE_RE = Regex("^(?:the|a|an|il|lo|la|gli|le|un|uno|una|el|los|las|der|das|les|des|ein|eine|os|as)\\s+")

    // Multilingual trailing anthology suffixes (e.g. "and other stories", "e altri racconti", etc.).
    private val ANTHOLOGY_SUFFIX_RE = Regex(
        "\\s+(?:and\\s+other\\s+(?:stories|tales|essays|poems|writings|works|novellas)|" +
            "and\\s+others|" +
            "e\\s+altri\\s+(?:racconti|scritti|saggi|testi|romanzi)|" +
            "y\\s+otros\\s+(?:cuentos|relatos|ensayos|escritos|poemas)|" +
            "et\\s+autres\\s+(?:nouvelles|contes|r[eé]cits|textes|essais)|" +
            "und\\s+andere\\s+(?:erz[aä]hlungen|geschichten|essays|schriften)|" +
            "e\\s+outros\\s+(?:contos|ensaios|textos|poemas))\\s*$",
        RegexOption.IGNORE_CASE,
    )
    private val GENERIC_SUBTITLES = setOf(
        "novel", "memoir", "biography", "autobiography", "stories", "short stories",
        "poems", "poetry", "essays", "play", "plays", "romanzo", "novela", "racconti",
        "cuentos", "thriller", "mystery", "fable", "trilogy", "chronicle", "chronicles",
        "unabridged", "abridged", "illustrated", "illustrated edition", "anniversary edition",
        "roman", "erzahlung", "erzaehlung", "edizione integrale", "edicion especial",
    )
    private val COMBINING_MARKS_RE = Regex("\\p{Mn}+")
    private val HTML_TAG_RE = Regex("<[^>]+>")
    private val PAREN_SERIES_RE = Regex("\\s*\\([^)]*(?:#\\d+|book\\s+\\d+|vol\\.?\\s+\\d+|trilogy|series|saga|chronicles)[^)]*\\)", RegexOption.IGNORE_CASE)
    private val PAREN_SINGLE_INSTALLMENT_RE = Regex(
        "\\s*\\([^)]*(?:#\\s*\\d+|(?:book|libro|tome|band|vol\\.?|volume|part|parte|tomo|livro)\\s+(?:\\d+|[ivx]+))[^)]*\\)",
        RegexOption.IGNORE_CASE,
    )
    private val EDITION_SUFFIX_RE = Regex("\\s*(?:adapted\\s+for\\s+young\\s+(?:adults|readers)|young\\s+readers'?\\s+edition|anniversary\\s+edition|illustrated\\s+edition|graphic\\s+novel\\s+adaptation).*$", RegexOption.IGNORE_CASE)
    private val AUTHOR_SPLIT_RE = Regex("\\s*(?:,|;|&|\\band\\b)\\s*", RegexOption.IGNORE_CASE)
    private val AUTHOR_SUFFIXES = setOf("jr", "sr", "ii", "iii", "iv")
    private val ROMAN_NUMERALS = mapOf(
        "i" to 1, "ii" to 2, "iii" to 3, "iv" to 4, "v" to 5,
        "vi" to 6, "vii" to 7, "viii" to 8, "ix" to 9, "x" to 10,
        "xi" to 11, "xii" to 12, "xiii" to 13, "xiv" to 14, "xv" to 15,
        "xvi" to 16, "xvii" to 17, "xviii" to 18, "xix" to 19, "xx" to 20,
    )

    // Multilingual box sets, omnibuses, collections, bundles, and study guides across EN/IT/ES/FR/DE/PT
    private val SPAM_OR_BOX_SET_RE = Regex(
        """(?i)(?:\b(""" +
            // English box sets / omnibuses / ranges
            """box\s*set|boxed\s*set|boxset|collector'?s\s+set|omnibus|""" +
            """complete\s+(?:series|trilogy|quartet|tetralogy|collection|works|novels|stories|saga|box)|""" +
            """all\s+\d+\s+books|books?\s+\d+\s*(?:[-–—]|to|through|and|&)\s*\d+|""" +
            """volumes?\s+\d+\s*(?:[-–—]|to|through|and|&)\s*\d+|(?:[2-9]|10)-in-1|""" +
            """\d+\s*[-–—]\s*\d+\s+(?:book\s+)?(?:box\s*set|set|collection|bundle)|""" +
            // Italian box sets / collections
            """trilogia|quadrilogia|tetralogia|pentalogia|esalogia|cofanetto|""" +
            """(?:saga|serie|ciclo|raccolta|collezione)\s+completa|tutti\s+i\s+(?:romanzi|libri)|""" +
            """edizione\s+integrale|integrale|""" +
            """(?:libri|volumi)\s+\d+\s*(?:[-–—]|a|e)\s*\d+|""" +
            // Spanish box sets / collections
            """trilog[ií]a|tetralog[ií]a|cuatrilog[ií]a|pentalog[ií]a|estuche|cofre|""" +
            """obras?\s+completas?|colecci[oó]n\s+completa|edici[oó]n\s+integral|pack\s+(?:trilog[ií]a|completo|\d+)|""" +
            """(?:libros?|vol[uú]menes)\s+\d+\s*(?:[-–—]|a|al|y)\s*\d+|""" +
            // French box sets / collections
            """trilogie|t[eé]tralogie|quadrilogie|pentalogie|coffret|int[eé]grale|[eé]dition\s+int[eé]grale|""" +
            """(?:s[eé]rie|saga)\s+compl[eè]te|(?:œ|oe)uvres?\s+compl[eè]tes?|""" +
            """(?:tomes?|livres?)\s+\d+\s*(?:[-–—]|[aà]|et)\s*\d+|""" +
            // German box sets / collections
            """tetralogie|sammelband|gesamtausgabe|gesammelte\s+werke|schuber|""" +
            """komplette\s+(?:reihe|serie|trilogie|saga)|alle\s+\d+\s+b[aä]nde|""" +
            """(?:b[aä]nde|b[uü]cher)\s+\d+\s*(?:[-–—]|bis|und)\s*\d+|""" +
            // Portuguese box sets / collections
            """box\s+completo|cole[cç][aã]o\s+completa|s[eé]rie\s+completa|""" +
            """(?:livros?|volumes?)\s+\d+\s*(?:[-–—]|a|e)\s*\d+|""" +
            // English study guides / summaries / companion / adaptation noise
            """study\s+guide|reading\s+guide|quick\s+guide|concise\s+guide|collected\s+works|""" +
            """sparknotes|cliffsnotes|cliff'?s\s+notes|york\s+notes|monarch\s+notes|critical\s+commentary|""" +
            """macat\s+analysis|litcharts|supersummary|bookcaps|bright\s+summaries|""" +
            """summary\s+(?:of|&|and)\s+analysis|book\s+summary|chapter\s+by\s+chapter\s+summary|""" +
            """companion\s+(?:workbook|guide)|unauthorized\s+guide|unofficial\s+guide|workbook\s+for|""" +
            """coloring\s+book|colouring\s+book|activity\s+book|trivia\s+book|teacher'?s\s+(?:guide|edition)|test\s+prep|exam\s+prep|""" +
            """adapted\s+for\s+young|graphic\s+novel\s+adaptation|movie\s+tie[- ]?in|poster\s+annual|original\s+screenplay|""" +
            // Italian / Spanish / French / German / Portuguese study guides & summaries
            """riepilogo|riassunto|analisi\s+del\s+libro|guida\s+rapida|guida\s+all[ao]\s+(?:lettura|studio)|sintesi\s+e\s+analisi|""" +
            """resumen(?:\s+y\s+an[aá]lisis|\s+completo|\s+del\s+libro)?|gu[ií]a\s+r[aá]pida|gu[ií]a\s+de\s+(?:estudio|lectura)|an[aá]lisis\s+literario|""" +
            """r[eé]sum[eé](?:\s+et\s+analyse|\s+complet|\s+du\s+livre)?|guide\s+rapide|fiche\s+de\s+lecture|guide\s+de\s+lecture|commentaire\s+compos[eé]|""" +
            """zusammenfassung|lekt[uü]rehilfe|lekt[uü]reschl[uü]ssel|interpretationshilfe|textanalyse|""" +
            """resumo(?:\s+e\s+an[aá]lise|\s+do\s+livro)?|guia\s+de\s+(?:estudo|leitura))\b|""" +
            """^summary\s+of\b|^(?:works|novels|collected\s+works)\s*(?:\(|\[)|""" +
            """--\s*the\s+graphic\s+novel|[\(\[]\s*(?:graphic\s+novel|adaptation|collection/set)\s*[\)\]]|""" +
            """\(series\)\s*\d+\s*[-–—]\s*\d+|-(?:japanese|chinese|korean|russian|arabic|hebrew)$)""",
    )
    // Catch trilogy/quadrilogy/tetralogy box sets without false-positiving on single works like "The New York Trilogy"
    private val STANDALONE_TRILOGY_RE = Regex(
        """(?i)(?:[:.—–-]\s*(?:the\s+)?trilogy\b|\btrilogy\s*(?:\(|\[|box|set|collection|omnibus|edition|pack|bundle|books?\s*\d)|\b(?:quadrilogy|tetralogy|pentalogy)\b)""",
    )
    // Matches single-slash AND multi-slash omnibuses (e.g. "A / B" or "Works (A / B / C / D)")
    private val MULTI_SLASH_OMNIBUS_RE = Regex("""[\p{L}]{3,}[^/]*\s+/\s+[\p{L}]{3,}""")
    private val SLASH_OMNIBUS_RE = Regex("^[^/]{4,}\\s+/\\s+[^/]{4,}$")
    private val PAREN_SLASH_OMNIBUS_RE = Regex("\\([^)]{3,}\\s+/\\s+[^)]{3,}\\)")
    private val INTERVOCALIC_I_RE = Regex("(?<=[aeiou])i(?=[aeiou])")
    private val CONSONANT_IE_RE = Regex("(?<=[^aeiou])ie")
    private val SPECIAL_LIGATURE_CHARS = "ßẞœŒæÆøØłŁđĐðÐþÞ"
    private val ORD_SUFFIX_RE = Regex("^(\\d+)(?:st|nd|rd|th)$")

    // Graphic novel / comic / manga / abridged adaptations across EN/IT/ES/FR/DE/PT
    private val GRAPHIC_ADAPTATION_RE = Regex(
        """(?i)\b(?:graphic\s+novel(?:\s+adaptation)?|graphic\s+adaptation|fumetto|""" +
            """romanzo\s+a\s+fumetti|edizione\s+a\s+fumetti|novela\s+gr[aá]fica|adaptaci[oó]n\s+gr[aá]fica|""" +
            """bande\s+dessin[eé]e|comic(?:\s+book)?\s+adaptation|manga\s+edition|""" +
            """adapted\s+for\s+young\s+(?:adults|readers))\b""",
    )

    // General multilingual installment extraction (EN / IT / ES / FR / DE / PT)
    private val DATE_LITERAL_RE = Regex("""\b\d{1,2}[./-]\d{1,2}[./-]\d{2,4}\b""")
    private val PAREN_YEAR_RE = Regex("""\(\s*(?:1[0-9]{3}|20[0-9]{2})\s*\)""")

    private val ORDINAL_AND_CARDINAL_WORDS: Map<String, Int> = mapOf(
        // English ordinals & cardinals 1..12
        "first" to 1, "second" to 2, "third" to 3, "fourth" to 4, "fifth" to 5, "sixth" to 6,
        "seventh" to 7, "eighth" to 8, "ninth" to 9, "tenth" to 10, "eleventh" to 11, "twelfth" to 12,
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
        "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12,
        // Italian ordinals & cardinals 1..12
        "primo" to 1, "prima" to 1, "secondo" to 2, "seconda" to 2, "terzo" to 3, "terza" to 3,
        "quarto" to 4, "quarta" to 4, "quinto" to 5, "quinta" to 5, "sesto" to 6, "sesta" to 6,
        "settimo" to 7, "settima" to 7, "ottavo" to 8, "ottava" to 8, "nono" to 9, "nona" to 9,
        "decimo" to 10, "decima" to 10, "undicesimo" to 11, "undicesima" to 11, "dodicesimo" to 12, "dodicesima" to 12,
        "uno" to 1, "due" to 2, "tre" to 3, "quattro" to 4, "cinque" to 5, "sei" to 6,
        "sette" to 7, "otto" to 8, "nove" to 9, "dieci" to 10, "undici" to 11, "dodici" to 12,
        // Spanish ordinals & cardinals 1..12
        "primer" to 1, "primero" to 1, "primera" to 1, "segundo" to 2, "segunda" to 2,
        "tercer" to 3, "tercero" to 3, "tercera" to 3, "cuarto" to 4, "cuarta" to 4,
        "sexto" to 6, "sexta" to 6, "septimo" to 7, "septima" to 7, "octavo" to 8, "octava" to 8,
        "noveno" to 9, "novena" to 9, "undecimo" to 11, "undecima" to 11, "duodecimo" to 12, "duodecima" to 12,
        "dos" to 2, "tres" to 3, "cuatro" to 4, "cinco" to 5, "seis" to 6,
        "siete" to 7, "ocho" to 8, "nueve" to 9, "diez" to 10, "once" to 11, "doce" to 12,
        // French ordinals & cardinals 1..12
        "premier" to 1, "premiere" to 1, "deuxieme" to 2, "seconde" to 2, "troisieme" to 3,
        "quatrieme" to 4, "cinquieme" to 5, "sixieme" to 6, "septieme" to 7, "huitieme" to 8,
        "neuvieme" to 9, "dixieme" to 10, "onzieme" to 11, "douzieme" to 12,
        "un" to 1, "deux" to 2, "trois" to 3, "quatre" to 4, "cinq" to 5,
        "sept" to 7, "huit" to 8, "neuf" to 9, "dix" to 10, "onze" to 11, "douze" to 12,
        // German ordinals & cardinals 1..12
        "erste" to 1, "erster" to 1, "erstes" to 1, "ersten" to 1,
        "zweite" to 2, "zweiter" to 2, "zweites" to 2, "zweiten" to 2,
        "dritte" to 3, "dritter" to 3, "drittes" to 3, "dritten" to 3,
        "vierte" to 4, "vierter" to 4, "viertes" to 4, "vierten" to 4,
        "funfte" to 5, "funfter" to 5, "funftes" to 5, "funften" to 5,
        "sechste" to 6, "sechster" to 6, "sechstes" to 6, "sechsten" to 6,
        "siebte" to 7, "siebter" to 7, "siebtes" to 7, "siebten" to 7,
        "siebente" to 7, "siebenter" to 7,
        "achte" to 8, "achter" to 8, "achtes" to 8, "achten" to 8,
        "neunte" to 9, "neunter" to 9, "neuntes" to 9, "neunten" to 9,
        "zehnte" to 10, "zehnter" to 10, "zehntes" to 10, "zehnten" to 10,
        "elfte" to 11, "elfter" to 11, "elftes" to 11, "elften" to 11,
        "zwolfte" to 12, "zwolfter" to 12, "zwolftes" to 12, "zwolften" to 12,
        "eins" to 1, "zwei" to 2, "drei" to 3, "vier" to 4, "funf" to 5, "sechs" to 6,
        "sieben" to 7, "acht" to 8, "neun" to 9, "zehn" to 10, "elf" to 11, "zwolf" to 12,
        // Portuguese ordinals & cardinals 1..12
        "primeiro" to 1, "primeira" to 1, "terceiro" to 3, "terceira" to 3,
        "setimo" to 7, "setima" to 7, "oitavo" to 8, "oitava" to 8,
        "um" to 1, "dois" to 2, "quatro" to 4, "sete" to 7, "oito" to 8, "dez" to 10, "doze" to 12,
    )

    private val INSTALLMENT_MARKER_PATTERN =
        """(?:#\s*|\b(?:book|bk\.?|vol\.?|volume|part|pt\.?|libro|tomo|parte|tome|livre|band|teil|buch|livro|n[uú]mero|n[°º]|nr\.?|no\.?)\s+)"""

    // Pattern 1: Marker followed by Arabic 1..25, Roman numeral, or multilingual ordinal/cardinal word
    private val POST_MARKER_INSTALLMENT_RE = Regex(
        """(?i)$INSTALLMENT_MARKER_PATTERN([1-9]|1\d|2[0-5]|(?:[IVX]{1,5})|[\p{L}]{2,14})(?:\b|[.)\]])""",
    )
    // Pattern 2: Ordinal (word or numeric 1st/2./2º/3e) immediately followed by installment marker
    private val PRE_MARKER_INSTALLMENT_RE = Regex(
        """(?i)\b([1-9](?:st|nd|rd|th|[°ºªe]|\.)|1\d(?:th|[°ºªe]|\.)|2[0-5](?:st|nd|rd|th|[°ºªe]|\.)|[\p{L}]{4,14})\s+(?:book|volume|vol\.?|part|libro|tomo|parte|tome|livre|band|teil|buch|livro)\b""",
    )
    // Pattern 3a: Series-title followed by Arabic volume + dot (e.g. "Il trono di spade 2. Il regno...")
    private val TITLE_DOT_VOLUME_RE = Regex("""[\p{L}]{3,}\s+([1-9]|1\d|2[0-5])\.(?:\s|$)""")
    // Pattern 3b: Explicit separator followed by Arabic volume 1..25 (excludes hyphenated compounds like "Catch-22")
    private val SEP_ARABIC_VOLUME_RE = Regex(
        """(?:[:—–]\s*|\s+[-—–]\s+|\(\s*|\[\s*)([1-9]|1\d|2[0-5])(?:\.(?:\s|$)|\s*[)\]]|\s*$|\s*[:—–-])""",
    )
    // Pattern 3c: Explicit separator followed by UPPERCASE Roman numeral I..XX (e.g. " - II. ", ": IV", "(III)")
    private val SEP_ROMAN_VOLUME_RE = Regex(
        """(?:\s+[-—–]\s+|[:—–]\s*|,\s*|\(\s*|\[\s*)(X{0,2}(?:IX|IV|V?I{0,3}))(?=\.(?:\s|$)|\s*[:—–)\]]|\s*$)""",
    )
    // Pattern 4: Parenthetical series position like "(Series Name, 2)" or "(Series 3)"
    private val PAREN_TRAILING_NUM_RE = Regex("""\([^)]*[\p{L}]\s*,?\s*([1-9]|1\d|2[0-5])\s*\)""")

    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "from", "into", "that", "this", "your", "about",
        "book", "novel", "story", "stories", "edition", "series",
        "della", "delle", "degli", "dello", "nella", "nelle", "con", "per", "una",
        "del", "las", "los", "por", "para",
    )

    fun isAllAscii(s: CharSequence): Boolean {
        for (i in 0 until s.length) {
            if (s[i].code >= 128) return false
        }
        return true
    }

    fun hasLatinLetters(text: String): Boolean {
        for (i in 0 until text.length) {
            val code = text[i].code
            if (code in 0x0041..0x005A || code in 0x0061..0x007A ||
                code in 0x00C0..0x024F || code in 0x1E00..0x1EFF
            ) {
                return true
            }
        }
        return false
    }

    fun isPredominantlyLatin(text: String): Boolean {
        var letters = 0
        var latin = 0
        for (i in 0 until text.length) {
            val c = text[i]
            if (Character.isLetter(c)) {
                letters++
                val code = c.code
                if (code in 0x0041..0x024F || code in 0x1E00..0x1EFF) {
                    latin++
                }
            }
        }
        return letters == 0 || latin.toDouble() / letters >= 0.65
    }

    fun stripDiacritics(s: String): String {
        if (s.isEmpty() || isAllAscii(s)) return s
        val folded = foldSpecialLatin(s)
        val nfd = Normalizer.normalize(folded, Normalizer.Form.NFD)
        return COMBINING_MARKS_RE.replace(nfd, "")
    }

    internal fun stripDiacriticsLegacyDrop(s: String): String {
        if (s.isEmpty() || isAllAscii(s)) return s
        val nfd = Normalizer.normalize(s, Normalizer.Form.NFD)
        return COMBINING_MARKS_RE.replace(nfd, "")
    }

    private fun foldSpecialLatin(s: String): String {
        var needsFold = false
        for (i in 0 until s.length) {
            if (s[i] in SPECIAL_LIGATURE_CHARS) {
                needsFold = true
                break
            }
        }
        if (!needsFold) return s
        val sb = StringBuilder(s.length + 4)
        for (i in 0 until s.length) {
            when (val c = s[i]) {
                'ß', 'ẞ' -> sb.append("ss")
                'œ', 'Œ' -> sb.append("oe")
                'æ', 'Æ' -> sb.append("ae")
                'ø', 'Ø' -> sb.append('o')
                'ł', 'Ł' -> sb.append('l')
                'đ', 'Đ', 'ð', 'Ð' -> sb.append('d')
                'þ', 'Þ' -> sb.append("th")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    fun normalizeSpaceLower(s: String): String {
        if (s.isEmpty()) return ""
        val ascii = stripDiacritics(s)
        return compactAsciiSpaceLower(ascii)
    }

    private fun compactAsciiSpaceLower(ascii: String): String {
        val sb = StringBuilder(ascii.length)
        var lastWasSpace = true
        for (i in 0 until ascii.length) {
            val c = ascii[i]
            val lower = if (c in 'A'..'Z') (c.code + 32).toChar() else c
            if (lower in 'a'..'z' || lower in '0'..'9') {
                sb.append(lower)
                lastWasSpace = false
            } else if (!lastWasSpace) {
                sb.append(' ')
                lastWasSpace = true
            }
        }
        if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
            sb.setLength(sb.length - 1)
        }
        return sb.toString()
    }

    /**
     * Canonical compact title key (lowercase alphanumeric; subtitle, parenthetical series tag,
     * trailing anthology suffix, and elided/leading articles stripped; ligatures folded).
     */
    fun normalizeTitleKey(title: String): String {
        if (title.isBlank()) return ""
        val base = extractCoreTitleText(title)
        val withoutElided = ELIDED_ARTICLE_RE.replaceFirst(base, "")
        val cleaned = normalizeSpaceLower(withoutElided)
        val stripped = LEADING_ARTICLE_RE.replaceFirst(cleaned, "")
        return stripped.replace(" ", "")
    }

    /**
     * Returns backward-compatible v3 alias lookup variants when a title uses elided Romance articles
     * (`l'`/`d'`, which v3 glued onto the first word) or non-decomposing ligatures (`ß`/`œ`/`ł`,
     * which v3 Python ASCII-encoding dropped).
     */
    internal fun legacyV3TitleKeys(title: String): List<String> {
        if (title.isBlank()) return emptyList()
        val base = extractCoreTitleText(title)
        val out = ArrayList<String>(3)
        // 1. Elided article glued directly onto the next word (v3 style: "L'Homme qui rit" -> "lhommequirit")
        if (ELIDED_ARTICLE_RE.containsMatchIn(base)) {
            val glued = normalizeSpaceLower(base.replace("'", "").replace("’", "").replace("`", ""))
            val k = LEADING_ARTICLE_RE.replaceFirst(glued, "").replace(" ", "")
            if (k.isNotEmpty()) out.add(k)
        }
        // 2. Legacy NFD-only drop (v3 style: "Das große Buch" -> "groebuch")
        var hasSpecial = false
        for (i in 0 until base.length) {
            if (base[i] in SPECIAL_LIGATURE_CHARS) {
                hasSpecial = true
                break
            }
        }
        if (hasSpecial) {
            val legacyAscii = stripDiacriticsLegacyDrop(base)
            val cleaned = compactAsciiSpaceLower(legacyAscii)
            val k = LEADING_ARTICLE_RE.replaceFirst(cleaned, "").replace(" ", "")
            if (k.isNotEmpty() && k !in out) out.add(k)
        }
        return out
    }

    private fun extractCoreTitleText(title: String): String {
        val withoutSeries = PAREN_SERIES_RE.replace(title, "")
        val withoutEdition = EDITION_SUFFIX_RE.replace(withoutSeries, "")
        val withoutSub = SUBTITLE_SPLIT_RE.replace(withoutEdition, "")
        return ANTHOLOGY_SUFFIX_RE.replace(withoutSub, "").trim()
    }

    private fun extractRawSubtitle(title: String): String {
        if (title.isBlank()) return ""
        val withoutSeries = PAREN_SERIES_RE.replace(title, "")
        val withoutEdition = EDITION_SUFFIX_RE.replace(withoutSeries, "")
        val withoutParens = TRAILING_PARENS_BRACKETS_RE.replace(withoutEdition, "").trim()
        val delim = REAL_SUBTITLE_DELIMITER_RE.find(withoutParens) ?: return ""
        return withoutParens.substring(delim.range.last + 1).trim()
    }

    /**
     * Extracts normalized non-generic subtitle after `:`, `—`, `–`, ` - `, or European `. ` separator,
     * ignoring parenthetical/bracket series or edition notes.
     */
    fun extractSubtitle(title: String): String {
        val rawSub = extractRawSubtitle(title)
        if (rawSub.isEmpty()) return ""
        val norm = normalizeSpaceLower(rawSub)
        val stripped = LEADING_ARTICLE_RE.replaceFirst(norm, "").trim()
        if (stripped.isEmpty() || stripped in GENERIC_SUBTITLES) return ""
        return stripped
    }

    /**
     * Returns true when BOTH titles have non-generic subtitles in the same language that denote
     * different works (e.g. "Star Wars: Thrawn" vs "Star Wars: Heir to the Empire"), while
     * allowing genuine cross-lingual translated subtitles (e.g. Italian vs English).
     */
    fun hasConflictingSubtitles(titleA: String, titleB: String): Boolean {
        val rawSubA = extractRawSubtitle(titleA)
        val rawSubB = extractRawSubtitle(titleB)
        if (rawSubA.isEmpty() || rawSubB.isEmpty()) return false
        val subA = LEADING_ARTICLE_RE.replaceFirst(normalizeSpaceLower(rawSubA), "").trim()
        val subB = LEADING_ARTICLE_RE.replaceFirst(normalizeSpaceLower(rawSubB), "").trim()
        if (subA.isEmpty() || subB.isEmpty() || subA in GENERIC_SUBTITLES || subB in GENERIC_SUBTITLES) return false
        val subKeyA = subA.replace(" ", "")
        val subKeyB = subB.replace(" ", "")
        if (subKeyA == subKeyB) return false
        if (subKeyA.length >= 6 && subKeyB.length >= 6 && isCloseTitleSpell(subKeyA, subKeyB)) {
            return false
        }
        val wordsA = contentWords(subA)
        val wordsB = contentWords(subB)
        if (wordsA.size >= 2 && wordsB.size >= 2) {
            val inter = wordsA.count { it in wordsB }
            val union = wordsA.size + wordsB.size - inter
            if (union > 0 && inter.toDouble() / union >= 0.85) return false
            if (isCognateTitleMatch(wordsA, wordsB)) return false
        }
        // Cross-lingual translated subtitles (check raw subtitles preserving diacritics like è/ä/ñ!)
        val langA = LanguageDetector.detectLanguageFromText(rawSubA)
        val langB = LanguageDetector.detectLanguageFromText(rawSubB)
        if (langA.isNotEmpty() && langB.isNotEmpty() && langA != langB) {
            return false
        }
        return true
    }

    /**
     * Compact title key that retains non-generic subtitles (e.g. `"starwars:thrawn"`)
     * so distinct entries sharing a series prefix do not collide in maps or caches.
     */
    fun normalizeDistinctTitleKey(title: String): String {
        val base = normalizeTitleKey(title)
        if (base.isEmpty()) return ""
        val sub = extractSubtitle(title).replace(" ", "")
        return if (sub.isEmpty()) base else "$base:$sub"
    }

    /**
     * Full normalized title with spaces (keeps subtitle for exact matching).
     */
    fun normalizeFullTitle(title: String): String {
        val withoutSeries = PAREN_SERIES_RE.replace(title, "")
        return normalizeSpaceLower(withoutSeries)
    }

    /**
     * Cautiously inverts `"Last, First"` format (`"King, Larry"` -> `"Larry King"`,
     * `"Tolkien, J. R. R."` -> `"J. R. R. Tolkien"`) ONLY when there is a single comma and
     * the left segment is a single non-suffix token — never breaking multi-author strings
     * like `"Frank Muller, Stephen King"` or `"Jane Doe, John Smith"`.
     */
    fun normalizeInvertedAuthor(author: String): String {
        val trimmed = author.trim()
        if (trimmed.isEmpty()) return ""
        if (';' in trimmed || '&' in trimmed) return trimmed
        val firstComma = trimmed.indexOf(',')
        if (firstComma <= 0 || trimmed.indexOf(',', firstComma + 1) >= 0) return trimmed
        if (trimmed.contains(" and ", ignoreCase = true)) return trimmed

        val left = trimmed.substring(0, firstComma).trim()
        val right = trimmed.substring(firstComma + 1).trim()
        if (left.isEmpty() || right.isEmpty()) return trimmed

        val leftTokens = normalizeSpaceLower(left).split(' ').filter { it.isNotEmpty() }
        val rightTokens = normalizeSpaceLower(right).split(' ').filter { it.isNotEmpty() }
        if (leftTokens.size != 1 || leftTokens[0].length < 2 || leftTokens[0] in AUTHOR_SUFFIXES) {
            return trimmed
        }
        if (rightTokens.isEmpty() || rightTokens.size > 3 || rightTokens[0] in AUTHOR_SUFFIXES) {
            return trimmed
        }
        return "$right $left"
    }

    /**
     * Splits an author string into individual normalized-order author segments, applying
     * cautious `"Last, First"` inversion before splitting multi-author lists.
     */
    fun splitAuthors(author: String): List<String> {
        val trimmed = author.trim()
        if (trimmed.isEmpty()) return emptyList()
        val maybeInverted = normalizeInvertedAuthor(trimmed)
        if (maybeInverted !== trimmed && ',' !in maybeInverted) {
            return listOf(maybeInverted)
        }
        return AUTHOR_SPLIT_RE.split(trimmed).map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun normalizeAuthorKey(author: String): String = normalizeSpaceLower(normalizeInvertedAuthor(author))

    fun authorSurname(author: String): String {
        val norm = normalizeSpaceLower(normalizeInvertedAuthor(author))
        if (norm.isEmpty()) return ""
        val parts = norm.split(' ')
        for (i in parts.lastIndex downTo 0) {
            if (parts[i] !in AUTHOR_SUFFIXES) return parts[i]
        }
        return parts.last()
    }

    /**
     * Returns all distinct author surnames in a possibly multi-author string
     * (e.g. "Frank Muller, Stephen King" -> ["muller", "king"], "King, Larry" -> ["king"]).
     */
    fun authorSurnames(author: String): List<String> {
        if (author.isBlank()) return emptyList()
        val segments = splitAuthors(author)
        val out = ArrayList<String>(segments.size)
        for (seg in segments) {
            val sur = authorSurname(seg)
            if (sur.length >= 2 && sur !in out) {
                out.add(sur)
            }
        }
        return out
    }

    /**
     * General Slavic & European orthographic/phonetic surname key for cross-script/cross-language
     * blocking (e.g. Dostoevsky/Dostoyevsky/Dostoievski/Dostojewski -> "dostoevsk",
     * Tolstoy/Tolstoi/Tolstoj -> "tolstoi", Chekhov/Tchekhov/Tschechow/Cechov -> "cecov",
     * Bulgakov/Boulgakov -> "bulgakov", Pushkin/Pouchkine/Puschkin -> "puckin").
     */
    fun phoneticSurname(raw: String): String {
        var s = normalizeSpaceLower(raw).replace(" ", "")
        if (s.length < 3) return s
        s = s.replace("ou", "u")
            .replace("gue", "ge")
            .replace("gui", "gi")
            .replace("tsch", "c")
            .replace("tch", "c")
            .replace("cz", "c")
            .replace("tz", "c")
            .replace("ts", "c")
            .replace("sch", "c")
            .replace("sh", "c")
            .replace("zh", "c")
            .replace("ch", "c")
            .replace("kh", "c")
            .replace("ph", "f")
            .replace("ck", "k")
            .replace("qu", "k")
            .replace("x", "ks")
            .replace('w', 'v')
            .replace('y', 'i')
            .replace('j', 'i')

        if (s.endsWith("off") && s.length > 4) s = s.dropLast(3) + "ov"
        if (s.endsWith("eff") && s.length > 4) s = s.dropLast(3) + "ev"
        if (s.length > 5) {
            s = when {
                s.endsWith("skii") -> s.dropLast(2)
                s.endsWith("skij") -> s.dropLast(2)
                s.endsWith("ski") -> s.dropLast(1)
                else -> s
            }
        }
        if (s.length > 5 && s.endsWith("ine")) {
            s = s.dropLast(1)
        }
        s = INTERVOCALIC_I_RE.replace(s, "")
        if (s.length >= 6) {
            s = CONSONANT_IE_RE.replace(s, "e")
        }
        // Collapse consecutive duplicate letters
        val sb = StringBuilder(s.length)
        var prev = '\u0000'
        for (i in 0 until s.length) {
            val c = s[i]
            if (c != prev) {
                sb.append(c)
                prev = c
            }
        }
        return sb.toString()
    }

    /**
     * Emits phonetic surname blocking keys for every author segment, including both the
     * last token and joined hyphenated surnames (e.g. "Saint-Exupéry" -> ["eksuperi", "sainteksuperi"]).
     */
    fun phoneticSurnames(author: String): List<String> {
        if (author.isBlank()) return emptyList()
        val segments = splitAuthors(author)
        val out = ArrayList<String>(segments.size * 2)
        for (seg in segments) {
            val sur = authorSurname(seg)
            if (sur.length >= 3) {
                val ph = phoneticSurname(sur)
                if (ph.length >= 3 && ph !in out) out.add(ph)
            }
            // Emit joined hyphenated surname if present (e.g. "Saint-Exupéry")
            val hyphenIdx = seg.lastIndexOf('-')
            if (hyphenIdx > 0 && hyphenIdx < seg.lastIndex) {
                val beforeSpace = seg.lastIndexOf(' ', hyphenIdx - 1)
                val compound = seg.substring(beforeSpace + 1).replace("-", "")
                val phCompound = phoneticSurname(compound)
                if (phCompound.length >= 5 && phCompound !in out) out.add(phCompound)
            }
        }
        return out
    }

    fun contentWords(text: String): Set<String> {
        val norm = normalizeSpaceLower(text)
        if (norm.isEmpty()) return emptySet()
        val out = LinkedHashSet<String>()
        var start = 0
        for (i in 0..norm.length) {
            if (i == norm.length || norm[i] == ' ') {
                if (i - start >= 3) {
                    val word = norm.substring(start, i)
                    if (word !in STOP_WORDS) out.add(word)
                }
                start = i + 1
            }
        }
        return out
    }

    /**
     * Canonical clean ISBN-10 or ISBN-13 string (uppercase, hyphens/spaces stripped, valid format & checksum),
     * or empty string if invalid (e.g., StoryGraph UIDs or malformed strings).
     */
    fun cleanIsbn(raw: String): String {
        val cleaned = raw.trim().removePrefix("=\"").removeSuffix("\"")
        if (cleaned.isEmpty()) return ""
        val digits = StringBuilder(13)
        for (i in 0 until cleaned.length) {
            val c = cleaned[i]
            when {
                c in '0'..'9' -> digits.append(c)
                (c == 'X' || c == 'x') && digits.length == 9 -> digits.append('X')
                c == '-' || c == ' ' -> Unit
                else -> return "" // Reject non-ISBN tokens like StoryGraph UIDs
            }
        }
        val s = digits.toString()
        return when (s.length) {
            10 -> if (isValidIsbn10(s)) s else ""
            13 -> if ((s.startsWith("978") || s.startsWith("979")) && isValidIsbn13(s)) s else ""
            else -> ""
        }
    }

    private fun isValidIsbn10(isbn: String): Boolean {
        if (isbn.length != 10) return false
        var sum = 0
        for (i in 0 until 10) {
            val c = isbn[i]
            val v = when {
                c in '0'..'9' -> c - '0'
                i == 9 && c == 'X' -> 10
                else -> return false
            }
            sum += v * (10 - i)
        }
        return sum % 11 == 0
    }

    private fun isValidIsbn13(isbn: String): Boolean {
        if (isbn.length != 13) return false
        var sum = 0
        for (i in 0 until 13) {
            val c = isbn[i]
            if (c !in '0'..'9') return false
            val v = c - '0'
            sum += if (i % 2 == 0) v else v * 3
        }
        return sum % 10 == 0
    }

    /**
     * Canonical ISBN core string:
     * - ISBN-10 -> first 9 digits
     * - ISBN-13 starting with `978` -> digits 3..11 (9 digits, matches ISBN-10 core)
     * - ISBN-13 starting with `979` -> first 12 digits (never collides with 978/ISBN-10!)
     */
    fun isbnCore(rawIsbn: String): String {
        if (rawIsbn.isBlank()) return ""
        val digits = StringBuilder(13)
        for (i in 0 until rawIsbn.length) {
            val c = rawIsbn[i]
            if (c in '0'..'9') {
                digits.append(c)
            } else if ((c == 'X' || c == 'x') && digits.length == 9) {
                digits.append('X')
            }
        }
        val s = digits.toString()
        return when {
            s.length == 13 && s.startsWith("978") -> s.substring(3, 12)
            s.length == 13 && s.startsWith("979") -> s.substring(0, 12)
            s.length == 10 -> s.substring(0, 9)
            s.length == 9 -> s
            else -> ""
        }
    }

    /**
     * Packs `isbnCore` into a positive Long for allocation-free binary search in `TasteGraph`.
     * Returns -1L if invalid.
     */
    fun isbnCoreToLong(rawIsbn: String): Long {
        val core = isbnCore(rawIsbn)
        if (core.isEmpty()) return -1L
        return core.toLongOrNull() ?: -1L
    }

    fun normalizeWorkKey(workKey: String): String {
        val trimmed = workKey.trim()
        if (trimmed.isEmpty()) return ""
        return trimmed.removePrefix("/works/").trim()
    }

    /**
     * General multilingual box-set, omnibus, collection, and study-guide filter across EN/IT/ES/FR/DE/PT.
     * Preserves legitimate single-book series parentheticals like "(First Law Trilogy, Book 1)".
     */
    fun isSpamOrBoxSetTitle(title: String): Boolean {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return true
        val withoutSingleInstallmentParen = PAREN_SINGLE_INSTALLMENT_RE.replace(trimmed, "")
        if (SPAM_OR_BOX_SET_RE.containsMatchIn(withoutSingleInstallmentParen)) return true
        if (STANDALONE_TRILOGY_RE.containsMatchIn(withoutSingleInstallmentParen)) return true
        if (MULTI_SLASH_OMNIBUS_RE.containsMatchIn(trimmed)) return true
        if (SLASH_OMNIBUS_RE.matches(trimmed)) return true
        if (PAREN_SLASH_OMNIBUS_RE.containsMatchIn(trimmed)) return true
        return false
    }

    fun isGraphicOrComicAdaptation(title: String): Boolean {
        if (title.isBlank()) return false
        return GRAPHIC_ADAPTATION_RE.containsMatchIn(title)
    }

    fun isAdaptationMismatch(
        sourceTitle: String,
        sourceTags: Collection<String>,
        candidateTitle: String,
    ): Boolean {
        if (!isGraphicOrComicAdaptation(candidateTitle)) return false
        if (isGraphicOrComicAdaptation(sourceTitle)) return false
        return sourceTags.none { it.equals("graphic-novels", ignoreCase = true) }
    }

    /**
     * General multilingual installment / volume / part number extractor across EN/IT/ES/FR/DE/PT.
     * Detects explicit markers (`Book 2`, `Libro quinto`, `Tome 4`, `Band 5`, `Parte 2`, `#3`),
     * pre-marker ordinals (`Secondo libro`, `2nd Book`, `Zweiter Band`), and series-separator
     * ordinals (`Title 2. Subtitle`, `Title - II. Subtitle`, `Title (Series, 3)`).
     *
     * Designed with ZERO false positives on standalone numeric/ordinal titles such as
     * "1984", "Catch-22", "The Fifth Season", "Gideon the Ninth", "The Three-Body Problem",
     * "4 3 2 1", "22.11.63", "Station Eleven", "I, Robot", and "Henry IV".
     */
    fun extractInstallmentNumbers(title: String): List<Int> {
        if (title.isBlank()) return emptyList()
        val sanitized = PAREN_YEAR_RE.replace(DATE_LITERAL_RE.replace(title, " "), " ")
        val found = LinkedHashSet<Int>(4)

        // 1. Post-marker: "Libro quinto", "Book 2", "Vol. III", "Tome 4", "Band 5", "#3"
        for (match in POST_MARKER_INSTALLMENT_RE.findAll(sanitized)) {
            val rawVal = match.groupValues[1]
            parseInstallmentToken(rawVal, allowLowercaseSingleI = false)?.let { found.add(it) }
        }

        // 2. Pre-marker: "Secondo libro", "2nd Book", "Zweiter Band", "Deuxième tome"
        for (match in PRE_MARKER_INSTALLMENT_RE.findAll(sanitized)) {
            val rawVal = match.groupValues[1]
            val digitsOnly = rawVal.takeWhile { it in '0'..'9' }
            if (digitsOnly.isNotEmpty()) {
                val n = digitsOnly.toIntOrNull()
                if (n != null && n in 1..25) found.add(n)
            } else {
                val normWord = stripDiacritics(rawVal).lowercase()
                ORDINAL_AND_CARDINAL_WORDS[normWord]?.let { found.add(it) }
            }
        }

        // 3a. Title + Arabic volume + period: "Il trono di spade 2. Il regno..."
        for (match in TITLE_DOT_VOLUME_RE.findAll(sanitized)) {
            val n = match.groupValues[1].toIntOrNull()
            if (n != null && n in 1..25) found.add(n)
        }

        // 3b. Separator + Arabic volume: "Title: 2", "Title - 3", "Title (4)"
        for (match in SEP_ARABIC_VOLUME_RE.findAll(sanitized)) {
            val n = match.groupValues[1].toIntOrNull()
            if (n != null && n in 1..25) found.add(n)
        }

        // 3c. Separator + UPPERCASE Roman numeral: "Title - II. Subtitle", "Title: IV", "(III)"
        for (match in SEP_ROMAN_VOLUME_RE.findAll(sanitized)) {
            val roman = match.groupValues[1]
            if (roman.isNotEmpty()) {
                ROMAN_NUMERALS[roman.lowercase()]?.let { found.add(it) }
            }
        }

        // 4. Parenthetical trailing number: "Title (Series Name, 2)"
        for (match in PAREN_TRAILING_NUM_RE.findAll(sanitized)) {
            val n = match.groupValues[1].toIntOrNull()
            if (n != null && n in 1..25) found.add(n)
        }

        return found.toList()
    }

    private fun parseInstallmentToken(raw: String, allowLowercaseSingleI: Boolean): Int? {
        if (raw.isEmpty()) return null
        raw.toIntOrNull()?.let { n ->
            return if (n in 1..25) n else null
        }
        val normWord = stripDiacritics(raw).lowercase()
        ORDINAL_AND_CARDINAL_WORDS[normWord]?.let { return it }
        // Roman numeral: for single "I", require uppercase so lowercase Italian article "i" is never matched
        if (normWord == "i" && !allowLowercaseSingleI && raw != "I") return null
        return ROMAN_NUMERALS[normWord]
    }

    /**
     * Extracts ordered Arabic integers and standalone Roman numerals (`i..xx`) from the
     * core title (after removing parenthetical series tags like `(Series #1)`).
     * Excludes a standalone leading `"i"` at token index 0 so English pronoun titles
     * (`"I, Robot"`, `"I Am Legend"`) are not mistaken for Roman numeral 1.
     */
    fun extractOrdinalSignature(title: String): List<Int> {
        if (title.isBlank()) return emptyList()
        val withoutSeries = PAREN_SERIES_RE.replace(title, "")
        val norm = normalizeSpaceLower(withoutSeries)
        if (norm.isEmpty()) return emptyList()
        val tokens = norm.split(' ')
        val out = ArrayList<Int>(4)
        for (idx in tokens.indices) {
            val tok = tokens[idx]
            if (tok.isEmpty()) continue
            val asInt = tok.toIntOrNull()
                ?: ORD_SUFFIX_RE.matchEntire(tok)?.groupValues?.get(1)?.toIntOrNull()
            if (asInt != null) {
                out.add(asInt)
                continue
            }
            if (tok == "i" && idx == 0) continue
            ROMAN_NUMERALS[tok]?.let { out.add(it) }
        }
        return out
    }

    /**
     * Tier 1 — Strict library identity check used when importing CSVs or adding books to the user's shelf.
     */
    fun isSameLibraryTitle(
        titleA: String,
        titleB: String,
        requireSubtitleMatch: Boolean = false,
    ): Boolean {
        val keyA = normalizeTitleKey(titleA)
        val keyB = normalizeTitleKey(titleB)
        if (keyA.isEmpty() || keyB.isEmpty()) return false
        if (extractOrdinalSignature(titleA) != extractOrdinalSignature(titleB)) return false
        if (hasConflictingSubtitles(titleA, titleB)) return false
        if (requireSubtitleMatch) {
            return normalizeDistinctTitleKey(titleA) == normalizeDistinctTitleKey(titleB)
        }
        return keyA == keyB || normalizeFullTitle(titleA) == normalizeFullTitle(titleB)
    }

    /**
     * Tier 2 — Cross-edition / cross-language work identity check (for discovery deduplication,
     * graph matching, and cover/edition matching).
     */
    fun isSameWorkTitle(titleA: String, titleB: String): Boolean {
        val keyA = normalizeTitleKey(titleA)
        val keyB = normalizeTitleKey(titleB)
        if (keyA.isEmpty() || keyB.isEmpty()) return false
        if (extractOrdinalSignature(titleA) != extractOrdinalSignature(titleB)) return false
        if (hasConflictingSubtitles(titleA, titleB)) return false
        if (keyA == keyB) return true

        val fullA = normalizeFullTitle(titleA)
        val fullB = normalizeFullTitle(titleB)
        if (fullA == fullB) return true

        val wordsA = contentWords(extractCoreTitleText(titleA))
        val wordsB = contentWords(extractCoreTitleText(titleB))

        // Close spelling match for long titles (e.g. transliterations) without merging distinct tokens
        if (keyA.length >= 6 && keyB.length >= 6 &&
            wordsA.size == wordsB.size &&
            isCloseTitleSpell(keyA, keyB)
        ) {
            return true
        }

        // High Jaccard overlap or cross-lingual bijective cognate match on content words
        if (wordsA.size >= 2 && wordsB.size >= 2) {
            val inter = wordsA.count { it in wordsB }
            val union = wordsA.size + wordsB.size - inter
            if (union > 0 && inter.toDouble() / union >= 0.85) {
                return true
            }
            if (isCognateTitleMatch(wordsA, wordsB)) {
                return true
            }
        }
        return false
    }

    internal fun isCloseTitleSpell(a: String, b: String): Boolean {
        if (a == b) return true
        if (extractDigits(a) != extractDigits(b)) return false
        val maxDist = if (minOf(a.length, b.length) < 12) 1 else 2
        if (kotlin.math.abs(a.length - b.length) > maxDist) return false
        val dist = levenshteinDistance(a, b)
        val maxLen = maxOf(a.length, b.length)
        return dist <= maxDist && (1.0 - dist.toDouble() / maxLen) >= 0.90
    }

    private fun extractDigits(s: String): String {
        var hasDigit = false
        for (i in 0 until s.length) {
            if (s[i] in '0'..'9') {
                hasDigit = true
                break
            }
        }
        if (!hasDigit) return ""
        val sb = StringBuilder(4)
        for (i in 0 until s.length) {
            val c = s[i]
            if (c in '0'..'9') sb.append(c)
        }
        return sb.toString()
    }

    internal fun isCognateTitleMatch(wordsA: Set<String>, wordsB: Set<String>): Boolean {
        val listA = wordsA.toList()
        val listB = wordsB.toList()
        if (listA.size < 2 || listB.size < 2) return false
        if (kotlin.math.abs(listA.size - listB.size) > 1) return false

        val usedB = BooleanArray(listB.size)
        var matched = 0
        var strongMatches = 0
        var nonIdenticalMatches = 0

        val matchedA = BooleanArray(listA.size)
        for (i in listA.indices) {
            val wa = listA[i]
            for (j in listB.indices) {
                if (!usedB[j] && wa == listB[j]) {
                    usedB[j] = true
                    matchedA[i] = true
                    matched++
                    strongMatches++
                    break
                }
            }
        }

        for (i in listA.indices) {
            if (matchedA[i]) continue
            val wa = listA[i]
            var bestJ = -1
            var bestStrong = false
            var bestSim = -1.0
            for (j in listB.indices) {
                if (usedB[j]) continue
                val wb = listB[j]
                val strong = isStrongCognate(wa, wb)
                val weak = strong || isWeakCognate(wa, wb)
                if (!weak) continue
                val sim = levenshteinSimilarity(wa, wb)
                if (bestJ < 0 || (strong && !bestStrong) || (strong == bestStrong && sim > bestSim)) {
                    bestJ = j
                    bestStrong = strong
                    bestSim = sim
                }
            }
            if (bestJ >= 0) {
                usedB[bestJ] = true
                matchedA[i] = true
                matched++
                nonIdenticalMatches++
                if (bestStrong) strongMatches++
            }
        }

        if (nonIdenticalMatches == 0 || strongMatches == 0) return false
        val maxWords = maxOf(listA.size, listB.size)
        return matched.toDouble() / maxWords >= 0.85
    }

    private fun commonPrefixLength(a: String, b: String): Int {
        val n = minOf(a.length, b.length)
        var i = 0
        while (i < n && a[i] == b[i]) i++
        return i
    }

    private fun levenshteinDistance(a: String, b: String): Int {
        if (a == b) return 0
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
            }
            System.arraycopy(curr, 0, prev, 0, b.length + 1)
        }
        return prev[b.length]
    }

    private fun levenshteinSimilarity(a: String, b: String): Double {
        val maxLen = maxOf(a.length, b.length)
        if (maxLen == 0) return 1.0
        return 1.0 - (levenshteinDistance(a, b).toDouble() / maxLen)
    }

    private fun isStrongCognate(a: String, b: String): Boolean {
        if (a == b) return true
        val prefix = commonPrefixLength(a, b)
        if (prefix >= 6 && minOf(a.length, b.length) >= 7) return true
        return minOf(a.length, b.length) >= 5 && levenshteinSimilarity(a, b) >= 0.72
    }

    private fun isWeakCognate(a: String, b: String): Boolean {
        if (isStrongCognate(a, b)) return true
        val prefix = commonPrefixLength(a, b)
        if (minOf(a.length, b.length) < 4 || prefix < 2) return false
        return levenshteinSimilarity(a, b) >= 0.55 || lcsRatio(a, b) >= 0.60
    }

    private fun lcsRatio(a: String, b: String): Double {
        val maxLen = maxOf(a.length, b.length)
        if (maxLen == 0) return 1.0
        val prev = IntArray(b.length + 1)
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = 0
            for (j in 1..b.length) {
                curr[j] = if (a[i - 1] == b[j - 1]) prev[j - 1] + 1 else maxOf(prev[j], curr[j - 1])
            }
            System.arraycopy(curr, 0, prev, 0, b.length + 1)
        }
        return prev[b.length].toDouble() / maxLen
    }

    fun isSameAuthor(authorA: String, authorB: String): Boolean {
        if (authorA.isBlank() || authorB.isBlank()) return false
        val fullNormA = normalizeAuthorKey(authorA)
        val fullNormB = normalizeAuthorKey(authorB)
        if (fullNormA.isNotEmpty() && fullNormA == fullNormB) return true
        val segsA = splitAuthors(authorA)
        val segsB = splitAuthors(authorB)
        for (sa in segsA) {
            val surA = authorSurname(sa)
            if (surA.length < 2) continue
            val normA = normalizeAuthorKey(sa)
            val givenA = firstGivenToken(normA, surA)
            val phSurA = if (surA.length >= 5) phoneticSurname(surA) else ""
            for (sb in segsB) {
                val surB = authorSurname(sb)
                if (surB.length < 2) continue
                val exactSur = surA == surB
                val phoneticSur = !exactSur &&
                    surA.length >= 5 && surB.length >= 5 &&
                    phSurA.length >= 4 && phSurA == phoneticSurname(surB)
                if (!exactSur && !phoneticSur) continue

                val normB = normalizeAuthorKey(sb)
                if (normA == normB) return true
                val givenB = firstGivenToken(normB, surB)
                if (givenA.isEmpty() || givenB.isEmpty()) return true
                if (givenA == givenB) return true
                // Initial-only match when at least one side is a 1-char initial
                if ((givenA.length == 1 && givenB.startsWith(givenA)) ||
                    (givenB.length == 1 && givenA.startsWith(givenB))
                ) {
                    return true
                }
                // Cross-language given-name transliteration (e.g. Fyodor/Fiodor/Fjodor, Léon/Leo/Lev, Mikhail/Michail)
                if (givenA.length >= 3 && givenB.length >= 3) {
                    if (phoneticSurname(givenA) == phoneticSurname(givenB)) return true
                    if (phoneticSur && givenA.take(2) == givenB.take(2)) return true
                }
            }
        }
        return false
    }

    private fun firstGivenToken(normalizedAuthor: String, surname: String): String {
        val parts = normalizedAuthor.split(' ').filter { it.isNotEmpty() && it !in AUTHOR_SUFFIXES }
        if (parts.size <= 1) return ""
        val first = parts.first()
        return if (first == surname && parts.size == 2) parts[1] else first
    }

    fun stripHtmlPreservingParagraphs(raw: String): String {
        if (raw.isBlank()) return ""
        val withBreaks = raw
            .replace("<br/>", "\n", ignoreCase = true)
            .replace("<br />", "\n", ignoreCase = true)
            .replace("<br>", "\n", ignoreCase = true)
            .replace("</p>", "\n\n", ignoreCase = true)
            .replace("</div>", "\n", ignoreCase = true)
        val plain = HTML_TAG_RE.replace(withBreaks, "")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
        return MULTI_NEWLINE_RE.replace(
            plain
                .replace("\r\n", "\n")
                .replace("\r", "\n")
                .split('\n')
                .joinToString("\n") { line -> MULTI_SPACE_RE.replace(line.trim(), " ") },
            "\n\n",
        ).trim()
    }

    fun formatDateSortable(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val normalized = trimmed.replace('/', '-')
        val parts = normalized.split('-')
        if (parts.size == 3 && parts[0].length == 4 && parts[0].all { it in '0'..'9' }) {
            val m = parts[1].toIntOrNull()
            val d = parts[2].toIntOrNull()
            if (m != null && d != null && m in 1..12 && d in 1..31) {
                return "%s-%02d-%02d".format(parts[0], m, d)
            }
        }
        return normalized
    }
}
