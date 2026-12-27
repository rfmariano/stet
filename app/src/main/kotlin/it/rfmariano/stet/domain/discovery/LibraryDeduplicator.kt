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
) {
    private val ownedIsbnCores = HashSet<String>(books.size)
    private val ownedWorkKeys = HashSet<String>(books.size)
    private val ownedBySurname = HashMap<String, MutableList<OwnedTitle>>(books.size)
    private val dismissedNodeIndices = HashSet<Int>(dismissals.size)
    private val dismissedBySurname = HashMap<String, MutableSet<String>>(dismissals.size)
    private val dismissedTitleOnly = HashSet<String>()

    private data class OwnedTitle(
        val rawTitle: String,
        val titleKey: String,
        val rawAuthor: String,
    )

    init {
        for (book in books) {
            val isbnCore = BookTextMatcher.isbnCore(book.isbn)
            if (isbnCore.isNotEmpty()) ownedIsbnCores.add(isbnCore)
            val wk = BookTextMatcher.normalizeWorkKey(book.workKey)
            if (wk.isNotEmpty()) ownedWorkKeys.add(wk)

            val sur = BookTextMatcher.authorSurname(book.author)
            val tk = BookTextMatcher.normalizeTitleKey(book.title)
            if (sur.isNotEmpty() && tk.isNotEmpty()) {
                ownedBySurname.getOrPut(sur) { ArrayList(2) }
                    .add(OwnedTitle(book.title, tk, book.author))
            }
        }
        for (d in dismissals) {
            if (d.cfNodeIndex >= 0) dismissedNodeIndices.add(d.cfNodeIndex)
            val tk = d.titleKey.ifBlank { "" }
            if (tk.isNotEmpty()) {
                if (d.authorSurname.isNotBlank()) {
                    dismissedBySurname.getOrPut(d.authorSurname) { HashSet(2) }.add(tk)
                } else {
                    dismissedTitleOnly.add(tk)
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
        if (cfNodeIndex >= 0 && cfNodeIndex in dismissedNodeIndices) return true
        val wk = BookTextMatcher.normalizeWorkKey(workKey)
        if (wk.isNotEmpty() && wk in ownedWorkKeys) return true
        val core = BookTextMatcher.isbnCore(isbn)
        if (core.isNotEmpty() && core in ownedIsbnCores) return true

        val sur = BookTextMatcher.authorSurname(author)
        val candKey = BookTextMatcher.normalizeTitleKey(title)
        if (candKey.isEmpty()) return false

        if (candKey in dismissedTitleOnly) return true
        if (sur.isNotEmpty()) {
            if (dismissedBySurname[sur]?.contains(candKey) == true) return true
            val sameAuthorBooks = ownedBySurname[sur]
            if (sameAuthorBooks != null) {
                for (owned in sameAuthorBooks) {
                    if (owned.titleKey == candKey && BookTextMatcher.isSameAuthor(owned.rawAuthor, author)) {
                        return true
                    }
                    if (BookTextMatcher.isSameAuthor(owned.rawAuthor, author) &&
                        BookTextMatcher.isSameWorkTitle(owned.rawTitle, title)
                    ) {
                        return true
                    }
                }
            }
        }
        return false
    }
}
