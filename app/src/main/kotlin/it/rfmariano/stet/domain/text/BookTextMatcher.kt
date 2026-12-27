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
    private val SUBTITLE_SPLIT_RE = Regex("\\s*[:(\\[—–]\\s*.*$")
    private val LEADING_ARTICLE_RE = Regex("^(?:the|a|an|il|lo|la|i|gli|le|un|uno|una|el|los|las|der|die|das|le|les)\\s+")
    private val COMBINING_MARKS_RE = Regex("\\p{Mn}+")
    private val HTML_TAG_RE = Regex("<[^>]+>")
    private val PAREN_SERIES_RE = Regex("\\s*\\([^)]*(?:#\\d+|book\\s+\\d+|vol\\.?\\s+\\d+|trilogy|series|saga|chronicles)[^)]*\\)", RegexOption.IGNORE_CASE)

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
        val base = SUBTITLE_SPLIT_RE.replace(withoutSeries, "")
        val cleaned = normalizeSpaceLower(base)
        val stripped = LEADING_ARTICLE_RE.replaceFirst(cleaned, "")
        return stripped.replace(" ", "")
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
        val lastSpace = norm.lastIndexOf(' ')
        return if (lastSpace >= 0) norm.substring(lastSpace + 1) else norm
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
     * "dunemessiah" (fixes Bug #2!).
     */
    fun isSameWorkTitle(titleA: String, titleB: String): Boolean {
        val keyA = normalizeTitleKey(titleA)
        val keyB = normalizeTitleKey(titleB)
        if (keyA.isEmpty() || keyB.isEmpty()) return false
        if (keyA == keyB) return true

        // Exact token-level match when one has a subtitle and the other doesn't
        val fullA = normalizeFullTitle(titleA)
        val fullB = normalizeFullTitle(titleB)
        if (fullA == fullB) return true

        // High Jaccard overlap on content words (protects against sequel collisions like Dune vs Dune Messiah)
        val wordsA = contentWords(SUBTITLE_SPLIT_RE.replace(titleA, ""))
        val wordsB = contentWords(SUBTITLE_SPLIT_RE.replace(titleB, ""))
        if (wordsA.size >= 2 && wordsB.size >= 2) {
            val inter = wordsA.count { it in wordsB }
            val union = wordsA.size + wordsB.size - inter
            if (union > 0 && inter.toDouble() / union >= 0.85) {
                return true
            }
        }
        return false
    }

    fun isSameAuthor(authorA: String, authorB: String): Boolean {
        val surA = authorSurname(authorA)
        val surB = authorSurname(authorB)
        if (surA.isEmpty() || surB.isEmpty()) return false
        if (surA != surB) return false
        val normA = normalizeAuthorKey(authorA)
        val normB = normalizeAuthorKey(authorB)
        if (normA == normB) return true
        // First initial check when both have first names
        val firstA = normA.firstOrNull()
        val firstB = normB.firstOrNull()
        return firstA == null || firstB == null || firstA == firstB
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
