package it.rfmariano.stet.data.source

import it.rfmariano.stet.domain.text.BookTextMatcher
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonObject

/**
 * Resolves Google Play Books preview deep links with:
 * - Concurrency capped at 2 (P8a: protects free Google Books quota)
 * - In-memory result cache keyed by ISBN or normalized title+author
 */
class PlayBooksPreviewResolver(
    private val http: HttpJsonClient,
    private val apiKeyProvider: () -> String = { "" },
) {
    private val concurrencyGate = Semaphore(permits = 2)
    private val cache = ConcurrentHashMap<String, String>()

    suspend fun resolvePreviewUrl(
        title: String,
        author: String,
        isbn: String = "",
        language: String = "",
    ): String? {
        val cacheKey = BookTextMatcher.isbnCore(isbn).ifEmpty {
            "${BookTextMatcher.normalizeTitleKey(title)}|${BookTextMatcher.authorSurname(author)}|${language.take(2)}"
        }
        cache[cacheKey]?.let { return it.ifEmpty { null } }

        val resolved = concurrencyGate.withPermit {
            val cleanIsbn = isbn.filter { it in '0'..'9' || it == 'X' || it == 'x' }.uppercase()
            val query = if (cleanIsbn.length == 10 || cleanIsbn.length == 13) {
                "isbn:$cleanIsbn"
            } else {
                listOf(title, author).filter { it.isNotBlank() }.joinToString(" ")
            }
            if (query.isBlank()) return@withPermit null

            val sb = StringBuilder("https://www.googleapis.com/books/v1/volumes?q=")
            sb.append(HttpJsonClient.encodeQuery(query))
            sb.append("&maxResults=3&fields=")
            sb.append(HttpJsonClient.encodeQuery("items(id,volumeInfo(title,authors,previewLink,infoLink))"))
            val lang = language.lowercase().take(2)
            if (lang.isNotEmpty() && cleanIsbn.isEmpty()) {
                sb.append("&langRestrict=").append(lang)
            }
            val key = apiKeyProvider().trim()
            if (key.isNotEmpty()) {
                sb.append("&key=").append(HttpJsonClient.encodeQuery(key))
            }

            val root = http.getJsonObject(sb.toString()) ?: return@withPermit null
            val items = root.arr("items") ?: return@withPermit null
            for (el in items) {
                val item = el as? JsonObject ?: continue
                val id = item.str("id")
                val info = item.obj("volumeInfo") ?: continue
                val itemTitle = info.str("title")
                val itemAuthor = info.arr("authors")?.firstOrNull()?.asStr().orEmpty()
                if (cleanIsbn.isEmpty() && author.isNotBlank() && !BookTextMatcher.isSameAuthor(author, itemAuthor)) {
                    continue
                }
                if (cleanIsbn.isEmpty() && !BookTextMatcher.isSameWorkTitle(title, itemTitle)) {
                    continue
                }
                if (id.isNotBlank()) {
                    return@withPermit "https://play.google.com/store/books/details?id=$id"
                }
                val link = info.str("previewLink").ifBlank { info.str("infoLink") }
                if (link.isNotBlank()) {
                    return@withPermit link.replace("http://", "https://")
                }
            }
            null
        }
        cache[cacheKey] = resolved.orEmpty()
        return resolved
    }
}
