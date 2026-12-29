package it.rfmariano.stet.domain

import it.rfmariano.stet.domain.text.LanguageDetector
import it.rfmariano.stet.model.Book
import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageDetectorTest {

    @Test
    fun detectLanguageFromIsbn_handlesCommonPrefixesIncluding979AndSpanish() {
        assertEquals("en", LanguageDetector.detectLanguageFromIsbn("978-0-441-17271-9"))
        assertEquals("it", LanguageDetector.detectLanguageFromIsbn("979-12-5967-123-4"))
        assertEquals("it", LanguageDetector.detectLanguageFromIsbn("978-88-06-12345-6"))
        assertEquals("es", LanguageDetector.detectLanguageFromIsbn("978-84-204-1214-6"))
        assertEquals("fr", LanguageDetector.detectLanguageFromIsbn("979-10-12345-67-8"))
        assertEquals("de", LanguageDetector.detectLanguageFromIsbn("978-3-16-148410-0"))
        assertEquals("pt", LanguageDetector.detectLanguageFromIsbn("978-85-359-0277-8"))
    }

    @Test
    fun detectLanguageFromText_doesNotMisclassifySharedDiacriticsAcrossLanguages() {
        assertEquals("es", LanguageDetector.detectLanguageFromText("El niño y la historia de la ciudad"))
        assertEquals("de", LanguageDetector.detectLanguageFromText("Die Geschichte der Nacht und der Zeit"))
        assertEquals("fr", LanguageDetector.detectLanguageFromText("Le cœur de la nuit dans le monde"))
        assertEquals("it", LanguageDetector.detectLanguageFromText("Una storia della città senza tempo"))
        assertEquals("pt", LanguageDetector.detectLanguageFromText("Uma história do coração da cidade"))
    }

    @Test
    fun inferUserProfile_prefersPrimaryAndSecondaryLanguages() {
        val books = listOf(
            Book("1", "Il nome della rosa", "Umberto Eco", isbn = "9788845292613"),
            Book("2", "Le città invisibili", "Italo Calvino", isbn = "9791259671234"),
            Book("3", "Dune", "Frank Herbert", isbn = "9780441172719"),
        )
        val profile = LanguageDetector.inferUserProfile(books)
        assertEquals("it", profile.primaryLanguage)
        assertEquals(listOf("it", "en"), profile.preferredLanguages)
    }
}
