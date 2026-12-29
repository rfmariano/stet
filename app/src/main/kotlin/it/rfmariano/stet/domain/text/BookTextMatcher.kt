package it.rfmariano.stet.domain.text

import java.text.Normalizer

/**
 * Single source of truth for ISBN canonicalization, fast ASCII title/author normalization,
 * series-aware cognate checks, and spam/box-set filtering.
 *
 * Fixes:
 * - Bug #9: Only strip `978` prefix on ISBN-13; preserve `979` as 12-digit core so Italian
 *   `979-12-...` ISBNs never collide with `978-`/ISBN-10 keys.
 * - P5: All Regexes hoisted to top-level constants + zero-allocation ASCII fastpath.
 */
object BookTextMatcher {

    private val MULTI_SPACE_RE = Regex("\\s+")
    private val MULTI_NEWLINE_RE = Regex("\n{3,}")
    // Split on `:`, em/en-dash, non-leading `(`/ `[`, OR European `. ` after >= 4 non-dot chars
    // while preserving abbreviations (Dept., Prof., Vol., etc.), dates ("22.11.63"), and ellipses.
    private val SUBTITLE_SPLIT_RE = Regex(
        "(?:\\s*[:—–]\\s*|(?<=\\S)\\s*[(\\[]\\s*|(?<=[^\\s.]{4})(?<!\\b(?:dept|prof|capt|genl|mons|pres|supt|vols|nums))\\.\\s+).*$",
        RegexOption.IGNORE_CASE,
    )
    // Delimiters that introduce a real subtitle (excluding parenthetical/bracket edition or series tags).
    private val REAL_SUBTITLE_DELIMITER_RE = Regex(
        "(?:\\s*[:—–]\\s*|(?<=[^\\s.]{4})(?<!\\b(?:dept|prof|capt|genl|mons|pres|supt|vols|nums))\\.\\s+)",
        RegexOption.IGNORE_CASE,
    )
    private val TRAILING_PARENS_BRACKETS_RE = Regex("(?<=\\S)\\s*[(\\[][^)\\]]*[)\\]]")
    // Unambiguous leading articles across en/it/es/fr/de (excludes "i" and "die" which collide with English words).
    private val LEADING_ARTICLE_RE = Regex("^(?:the|a|an|il|lo|la|gli|le|un|uno|una|el|los|las|der|das|les|des|ein|eine)\\s+")
    private val GENERIC_SUBTITLES = setOf(
        "novel", "memoir", "biography", "autobiography", "stories", "short stories",
        "poems", "poetry", "essays", "play", "plays", "romanzo", "novela", "racconti",
        "cuentos", "thriller", "mystery", "fable", "trilogy", "chronicle", "chronicles",
        "unabridged", "abridged", "illustrated", "illustrated edition", "anniversary edition",
    )
    private val COMBINING_MARKS_RE = Regex("\\p{Mn}+")
    private val HTML_TAG_RE = Regex("<[^>]+>")
    private val PAREN_SERIES_RE = Regex("\\s*\\([^)]*(?:#\\d+|book\\s+\\d+|vol\\.?\\s+\\d+|trilogy|series|saga|chronicles)[^)]*\\)", RegexOption.IGNORE_CASE)
    private val EDITION_SUFFIX_RE = Regex("\\s*(?:adapted\\s+for\\s+young\\s+(?:adults|readers)|young\\s+readers'?\\s+edition|anniversary\\s+edition|illustrated\\s+edition|graphic\\s+novel\\s+adaptation).*$", RegexOption.IGNORE_CASE)
    private val AUTHOR_SPLIT_RE = Regex("\\s*(?:,|;|&|\\band\\b)\\s*", RegexOption.IGNORE_CASE)
    private val AUTHOR_SUFFIXES = setOf("jr", "sr", "ii", "iii", "iv")
    private val ROMAN_NUMERALS = mapOf(
        "i" to 1, "ii" to 2, "iii" to 3, "iv" to 4, "v" to 5,
        "vi" to 6, "vii" to 7, "viii" to 8, "ix" to 9, "x" to 10,
        "xi" to 11, "xii" to 12, "xiii" to 13, "xiv" to 14, "xv" to 15,
        "xvi" to 16, "xvii" to 17, "xviii" to 18, "xix" to 19, "xx" to 20,
    )

    private val SPAM_OR_BOX_SET_RE = Regex(
        """(?i)\b(box\s*set|boxed\s*set|complete\s+(?:series|trilogy|collection|works|novels|stories)|""" +
            """omnibus|books?\s+\d+\s*[-–—to]+\s*\d+|volumes?\s+\d+\s*[-–—to]+\s*\d+|""" +
            """study\s+guide|sparknotes|cliffsnotes|cliff'?s\s+notes|york\s+notes|macat\s+analysis|""" +
            """litcharts|supersummary|bookcaps|bright\s+summaries|summary\s+(?:of|&|and)\s+analysis|""" +
            """workbook\s+for|coloring\s+book|colouring\s+book|activity\s+book|trivia\s+book|""" +
            """teacher'?s\s+(?:guide|edition)|test\s+prep|exam\s+prep|3-in-1|2-in-1|4-in-1)\b""",
    )
    private val SLASH_OMNIBUS_RE = Regex("^[^/]{4,}\\s+/\\s+[^/]{4,}$")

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

    fun stripDiacritics(s: String): String {
        if (s.isEmpty() || isAllAscii(s)) return s
        val nfd = Normalizer.normalize(s, Normalizer.Form.NFD)
        return COMBINING_MARKS_RE.replace(nfd, "")
    }

    fun normalizeSpaceLower(s: String): String {
        if (s.isEmpty()) return ""
        val ascii = stripDiacritics(s)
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
     * Canonical compact title key (lowercase alphanumeric, subtitle and parenthetical series tag stripped).
     */
    fun normalizeTitleKey(title: String): String {
        if (title.isBlank()) return ""
        val withoutSeries = PAREN_SERIES_RE.replace(title, "")
        val withoutEdition = EDITION_SUFFIX_RE.replace(withoutSeries, "")
        val base = SUBTITLE_SPLIT_RE.replace(withoutEdition, "")
        val cleaned = normalizeSpaceLower(base)
        val stripped = LEADING_ARTICLE_RE.replaceFirst(cleaned, "")
        return stripped.replace(" ", "")
    }

    /**
     * Extracts normalized non-generic subtitle after `:`, `—`, `–`, or European `. ` separator,
     * ignoring parenthetical/bracket series or edition notes.
     */
    fun extractSubtitle(title: String): String {
        if (title.isBlank()) return ""
        val withoutSeries = PAREN_SERIES_RE.replace(title, "")
        val withoutEdition = EDITION_SUFFIX_RE.replace(withoutSeries, "")
        val withoutParens = TRAILING_PARENS_BRACKETS_RE.replace(withoutEdition, "").trim()
        val delim = REAL_SUBTITLE_DELIMITER_RE.find(withoutParens) ?: return ""
        val rawSub = withoutParens.substring(delim.range.last + 1).trim()
        if (rawSub.isEmpty()) return ""
        val norm = normalizeSpaceLower(rawSub)
        val stripped = LEADING_ARTICLE_RE.replaceFirst(norm, "").trim()
        if (stripped.isEmpty() || stripped in GENERIC_SUBTITLES) return ""
        return stripped
    }

    /**
     * Returns true when BOTH titles have non-generic subtitles that denote different works
     * (e.g. "Star Wars: Thrawn" vs "Star Wars: Heir to the Empire").
     */
    fun hasConflictingSubtitles(titleA: String, titleB: String): Boolean {
        val subA = extractSubtitle(titleA)
        val subB = extractSubtitle(titleB)
        if (subA.isEmpty() || subB.isEmpty()) return false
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

    fun normalizeAuthorKey(author: String): String = normalizeSpaceLower(author)

    fun authorSurname(author: String): String {
        val norm = normalizeSpaceLower(author)
        if (norm.isEmpty()) return ""
        val parts = norm.split(' ')
        for (i in parts.lastIndex downTo 0) {
            if (parts[i] !in AUTHOR_SUFFIXES) return parts[i]
        }
        return parts.last()
    }

    /**
     * Returns all distinct author surnames in a possibly multi-author string
     * (e.g. "Frank Muller, Stephen King" -> ["muller", "king"]).
     */
    fun authorSurnames(author: String): List<String> {
        if (author.isBlank()) return emptyList()
        val segments = AUTHOR_SPLIT_RE.split(author)
        val out = ArrayList<String>(segments.size)
        for (seg in segments) {
            val sur = authorSurname(seg)
            if (sur.length >= 2 && sur !in out) {
                out.add(sur)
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

    fun isSpamOrBoxSetTitle(title: String): Boolean {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return true
        if (SPAM_OR_BOX_SET_RE.containsMatchIn(trimmed)) return true
        if (SLASH_OMNIBUS_RE.matches(trimmed)) return true
        return false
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
     * Never uses fuzzy edit distance or partial word overlap so distinct books in a series
     * (e.g. "Adventures/Memoirs/Return of...", "Part I" vs "Part II") are never silently dropped.
     *
     * @param requireSubtitleMatch when true (e.g., both records carry distinct valid ISBNs),
     *   also requires non-generic subtitles to match exactly.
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
     * graph matching, and cover/edition matching). Guards against installment/ordinal mismatches,
     * conflicting subtitles, and same-language partial series overlap while supporting genuine
     * cross-language cognate translations and close transliteration variants.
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

        val wordsA = contentWords(SUBTITLE_SPLIT_RE.replace(PAREN_SERIES_RE.replace(titleA, ""), ""))
        val wordsB = contentWords(SUBTITLE_SPLIT_RE.replace(PAREN_SERIES_RE.replace(titleB, ""), ""))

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

    /**
     * Cross-lingual bijective cognate check.
     * Requires near-complete 1-to-1 coverage of the LONGER title (`>= 0.85`), at least one
     * strong cognate, and at least one non-identical cognate pair (`wa != wb`) so same-language
     * partial overlaps (such as two books in the same series) never collide.
     */
    internal fun isCognateTitleMatch(wordsA: Set<String>, wordsB: Set<String>): Boolean {
        val listA = wordsA.toList()
        val listB = wordsB.toList()
        if (listA.size < 2 || listB.size < 2) return false
        if (kotlin.math.abs(listA.size - listB.size) > 1) return false

        val usedB = BooleanArray(listB.size)
        var matched = 0
        var strongMatches = 0
        var nonIdenticalMatches = 0

        // Pass 1: exact matches first so identical tokens pair 1-to-1 cleanly.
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

        // Pass 2: best non-identical cognate match per remaining word.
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
        val segsA = AUTHOR_SPLIT_RE.split(authorA)
        val segsB = AUTHOR_SPLIT_RE.split(authorB)
        for (sa in segsA) {
            val surA = authorSurname(sa)
            if (surA.length < 2) continue
            val normA = normalizeAuthorKey(sa)
            val givenA = firstGivenToken(normA, surA)
            for (sb in segsB) {
                val surB = authorSurname(sb)
                if (surA != surB) continue
                val normB = normalizeAuthorKey(sb)
                if (normA == normB) return true
                val givenB = firstGivenToken(normB, surB)
                if (givenA.isEmpty() || givenB.isEmpty()) return true
                if (givenA == givenB) return true
                // Allow initial-only match ONLY when at least one side is actually a 1-char initial
                if ((givenA.length == 1 && givenB.startsWith(givenA)) ||
                    (givenB.length == 1 && givenA.startsWith(givenB))
                ) {
                    return true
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
