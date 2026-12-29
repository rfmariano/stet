package it.rfmariano.stet.domain.discovery

import it.rfmariano.stet.domain.text.BookTextMatcher
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.DismissedRecommendation

/**
 * Author-aware library & dismissal deduplicator.
 *
 * Fixes:
 * - Bug #2: Never uses substring containment (`fullCand.contains(ownedKey)`) that let "Dune"
 *   block "Dune Messiah" or "Foundation" block "Foundation and Empire".
 * - Bug B-08: Requires author match on title collisions ("The Outsider" by Camus never blocks
 *   "The Outsider" by Stephen King).
 * - P5: Defers word-set allocation until surname matches.
 */
class LibraryDeduplicator(
    books: List<Book>,
    dismissals: List<DismissedRecommendation> = emptyList(),
    matchedNodeByBookId: Map<String, Int> = emptyMap(),
) {
    private val ownedIsbnCores = HashSet<String>(books.size)
    private val ownedWorkKeys = HashSet<String>(books.size)
    private val ownedNodeIndices = HashSet<Int>(matchedNodeByBookId.size)
    private val ownedBySurname = HashMap<String, MutableList<OwnedTitle>>(books.size)
    private val dismissedNodeIndices = HashSet<Int>(dismissals.size)
    private val dismissedBySurname = HashMap<String, MutableList<String>>(dismissals.size)
    private val dismissedTitleOnly = ArrayList<String>()

    private data class OwnedTitle(
        val rawTitle: String,
        val rawAuthor: String,
        val workKey: String,
    )

    init {
        for (book in books) {
            matchedNodeByBookId[book.id]?.let { idx ->
                if (idx >= 0) ownedNodeIndices.add(idx)
            }
            val isbnCore = BookTextMatcher.isbnCore(book.isbn)
            if (isbnCore.isNotEmpty()) ownedIsbnCores.add(isbnCore)
            val wk = BookTextMatcher.normalizeWorkKey(book.workKey)
            if (wk.isNotEmpty()) ownedWorkKeys.add(wk)

            val tk = BookTextMatcher.normalizeTitleKey(book.title)
            if (tk.isNotEmpty()) {
                val ownedEntry = OwnedTitle(book.title, book.author, wk)
                for (sur in BookTextMatcher.authorSurnames(book.author)) {
                    ownedBySurname.getOrPut(sur) { ArrayList(2) }.add(ownedEntry)
                }
            }
        }
        for (d in dismissals) {
            if (d.cfNodeIndex >= 0) dismissedNodeIndices.add(d.cfNodeIndex)
            val rawTitle = d.titleKey.trim()
            if (rawTitle.isNotEmpty()) {
                val surnames = BookTextMatcher.authorSurnames(d.authorSurname)
                if (surnames.isNotEmpty()) {
                    for (sur in surnames) {
                        dismissedBySurname.getOrPut(sur) { ArrayList(2) }.add(rawTitle)
                    }
                } else {
                    dismissedTitleOnly.add(rawTitle)
                }
            }
        }
    }

    fun isOwnedOrDismissed(
        title: String,
        author: String,
        isbn: String = "",
        workKey: String = "",
        cfNodeIndex: Int = -1,
    ): Boolean {
        if (cfNodeIndex >= 0 && (cfNodeIndex in dismissedNodeIndices || cfNodeIndex in ownedNodeIndices)) {
            return true
        }
        val wk = BookTextMatcher.normalizeWorkKey(workKey)
        if (wk.isNotEmpty() && wk in ownedWorkKeys) return true
        val core = BookTextMatcher.isbnCore(isbn)
        if (core.isNotEmpty() && core in ownedIsbnCores) return true

        val candKey = BookTextMatcher.normalizeTitleKey(title)
        if (candKey.isEmpty()) return false

        if (dismissedTitleOnly.any { BookTextMatcher.isSameWorkTitle(it, title) }) return true
        val surnames = BookTextMatcher.authorSurnames(author)
        for (sur in surnames) {
            if (dismissedBySurname[sur]?.any { BookTextMatcher.isSameWorkTitle(it, title) } == true) return true
            val sameAuthorBooks = ownedBySurname[sur] ?: continue
            for (owned in sameAuthorBooks) {
                if (wk.isNotEmpty() && owned.workKey.isNotEmpty() && wk != owned.workKey) continue
                if (!BookTextMatcher.isSameAuthor(owned.rawAuthor, author)) continue
                if (BookTextMatcher.isSameWorkTitle(owned.rawTitle, title)) {
                    return true
                }
            }
        }
        return false
    }
}
