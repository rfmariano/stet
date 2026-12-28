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

    private val NON_ALNUM_SPACE_RE = Regex("[^a-z0-9\\s]")
    private val MULTI_SPACE_RE = Regex("\\s+")
    // Split on `:`, `(`, `[`, em/en-dash, OR Italian period-separated subtitles (`". "` after >= 4 non-dot chars so "Mr.", "Mrs.", "Dr.", "22.11.63", "... Trotzdem" stay intact).
    private val SUBTITLE_SPLIT_RE = Regex("(?:\\s*[:(\\[—–]\\s*|(?<=[^\\s.]{4})\\.\\s+).*$")
    // Delimiters that introduce a real subtitle (excluding parenthetical/bracket edition or series tags).
    private val REAL_SUBTITLE_DELIMITER_RE = Regex("(?:\\s*[:—–]\\s*|(?<=[^\\s.]{4})\\.\\s+)")
    private val TRAILING_PARENS_BRACKETS_RE = Regex("\\s*[(\\[][^)\\]]*[)\\]]")
    private val LEADING_ARTICLE_RE = Regex("^(?:the|a|an|il|lo|la|i|gli|le|un|uno|una|el|los|las|der|die|das|les)\\s+")
    private val GENERIC_SUBTITLES = setOf(
        "novel", "memoir", "biography", "autobiography", "stories", "short stories",
        "poems", "poetry", "essays", "play", "plays", "romanzo", "novela", "racconti",
        "cuentos", "thriller", "mystery", "fable", "trilogy", "chronicle", "chronicles",
    )
    private val COMBINING_MARKS_RE = Regex("\\p{Mn}+")
    private val HTML_TAG_RE = Regex("<[^>]+>")
    private val PAREN_SERIES_RE = Regex("\\s*\\([^)]*(?:#\\d+|book\\s+\\d+|vol\\.?\\s+\\d+|trilogy|series|saga|chronicles)[^)]*\\)", RegexOption.IGNORE_CASE)
    private val EDITION_SUFFIX_RE = Regex("\\s*(?:adapted\\s+for\\s+young\\s+(?:adults|readers)|young\\s+readers'?\\s+edition|anniversary\\s+edition|illustrated\\s+edition|graphic\\s+novel\\s+adaptation).*$", RegexOption.IGNORE_CASE)
    private val AUTHOR_SPLIT_RE = Regex("\\s*(?:,|;|&|\\band\\b)\\s*", RegexOption.IGNORE_CASE)
    private val AUTHOR_SUFFIXES = setOf("jr", "sr", "ii", "iii", "iv")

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
        "book", "novel", "story", "stories", "edition", "volume", "part", "series",
        "della", "delle", "degli", "dello", "nella", "nelle", "con", "per", "una",
        "del", "las", "los", "una", "por", "para", "con",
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
     * Author-aware same-work check. Does NOT allow short substrings like "dune" to match
     * "dunemessiah" (fixes Bug #2!), while supporting cross-language aliases, slight spelling
     * variants, and same-author Romance↔English cognate titles.
     */
    fun isSameWorkTitle(titleA: String, titleB: String): Boolean {
        val keyA = normalizeTitleKey(titleA)
        val keyB = normalizeTitleKey(titleB)
        if (keyA.isEmpty() || keyB.isEmpty()) return false
        if (hasConflictingSubtitles(titleA, titleB)) return false
        if (keyA == keyB) return true

        // Exact token-level match when one has a subtitle and the other doesn't
        val fullA = normalizeFullTitle(titleA)
        val fullB = normalizeFullTitle(titleB)
        if (fullA == fullB) return true

        // Close spelling match for long titles (e.g., transliterations) without colliding short titles
        if (keyA.length >= 6 && keyB.length >= 6 && isCloseTitleSpell(keyA, keyB)) {
            return true
        }

        // High Jaccard overlap or Romance↔English cognate match on content words
        // (both require >= 2 content words on each side so "Dune" never matches "Dune Messiah")
        val wordsA = contentWords(SUBTITLE_SPLIT_RE.replace(PAREN_SERIES_RE.replace(titleA, ""), ""))
        val wordsB = contentWords(SUBTITLE_SPLIT_RE.replace(PAREN_SERIES_RE.replace(titleB, ""), ""))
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
        if (kotlin.math.abs(a.length - b.length) > 4) return false
        return levenshteinSimilarity(a, b) >= 0.84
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
        val longA = wordsA.filter { it.length >= 4 }
        val longB = wordsB.filter { it.length >= 4 }
        if (longA.size < 2 || longB.size < 2) return false
        var strongMatches = 0
        var weakMatches = 0
        for (wa in longA) {
            when {
                longB.any { isStrongCognate(wa, it) } -> {
                    strongMatches++
                    weakMatches++
                }
                longB.any { isWeakCognate(wa, it) } -> {
                    weakMatches++
                }
            }
        }
        val minWords = minOf(longA.size, longB.size)
        return (strongMatches >= 1 && weakMatches >= 2 && weakMatches.toDouble() / minWords >= 0.65) ||
            (strongMatches >= 2 && strongMatches.toDouble() / minWords >= 0.60)
    }

    private fun commonPrefixLength(a: String, b: String): Int {
        val n = minOf(a.length, b.length)
        var i = 0
        while (i < n && a[i] == b[i]) i++
        return i
    }

    private fun levenshteinSimilarity(a: String, b: String): Double {
        val maxLen = maxOf(a.length, b.length)
        if (maxLen == 0) return 1.0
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
        return 1.0 - (prev[b.length].toDouble() / maxLen)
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
        return minOf(a.length, b.length) >= 5 && prefix >= 2 && levenshteinSimilarity(a, b) >= 0.55
    }

    fun isSameAuthor(authorA: String, authorB: String): Boolean {
        if (authorA.isBlank() || authorB.isBlank()) return false
        val segsA = AUTHOR_SPLIT_RE.split(authorA)
        val segsB = AUTHOR_SPLIT_RE.split(authorB)
        for (sa in segsA) {
            val surA = authorSurname(sa)
            if (surA.length < 2) continue
            val normA = normalizeAuthorKey(sa)
            val firstA = normA.firstOrNull()
            for (sb in segsB) {
                val surB = authorSurname(sb)
                if (surA != surB) continue
                val normB = normalizeAuthorKey(sb)
                if (normA == normB) return true
                val firstB = normB.firstOrNull()
                if (firstA == null || firstB == null || firstA == firstB) return true
            }
        }
        return false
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
        // Preserve intentional line breaks while collapsing horizontal whitespace (fixes cleanReview bug!)
        return plain
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .split('\n')
            .map { line -> MULTI_SPACE_RE.replace(line.trim(), " ") }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    fun formatDateSortable(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return trimmed.replace('/', '-')
    }
}
