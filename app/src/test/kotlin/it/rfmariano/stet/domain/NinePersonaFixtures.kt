package it.rfmariano.stet.domain

import it.rfmariano.stet.data.LibraryBackupCodec
import it.rfmariano.stet.model.Book
import it.rfmariano.stet.model.ComparisonOutcome
import it.rfmariano.stet.model.ComparisonRecord
import it.rfmariano.stet.model.ReadingStatus
import java.io.File

data class ReaderPersona(
    val id: String,
    val name: String,
    val language: String,
    val expectedMacroMode: String, // "PURE_FICTION", "PURE_NF", "BALANCED", "COLD_START"
    val books: List<Book>,
    val comparisons: List<ComparisonRecord> = emptyList(),
    val expectedRejectedAuthors: Set<String> = emptySet(),
    val expectedAllowedAuthors: Set<String> = emptySet(),
    val expectedDislikedTags: Set<String> = emptySet(),
    val expectedTopThemesAnyOf: Set<String> = emptySet(),
    val targetPlanFictionRatio: Double = 0.65,
)

object NinePersonaFixtures {

    private const val REAL_BACKUP_PATH =
        "/home/mr/.t3/userdata/attachments/b6062909-d0fe-4834-8cef-e060d9906f27-4bff7e9b-41dd-4bab-ba74-adedcf09e07a-json.json"

    private fun readBook(
        id: String,
        title: String,
        author: String,
        rating: Double,
        comparisons: Int = 6,
        rd: Double = 85.0,
        language: String = "en",
        tags: List<String> = emptyList(),
        year: Int = 0,
        isbn: String = "",
        starRating: Double? = null,
    ) = Book(
        id = id,
        title = title,
        author = author,
        isbn = isbn,
        status = ReadingStatus.READ,
        rating = rating,
        ratingDeviation = rd,
        comparisonCount = comparisons,
        wins = (comparisons / 2).coerceAtLeast(0),
        losses = (comparisons - comparisons / 2).coerceAtLeast(0),
        starRating = starRating,
        tags = tags,
        firstPublishYear = year,
        language = language,
    )

    private fun tbrBook(
        id: String,
        title: String,
        author: String,
        language: String = "en",
        tags: List<String> = emptyList(),
        year: Int = 0,
        isbn: String = "",
    ) = Book(
        id = id,
        title = title,
        author = author,
        isbn = isbn,
        status = ReadingStatus.TO_READ,
        tags = tags,
        firstPublishYear = year,
        language = language,
    )

    private fun dnfBook(
        id: String,
        title: String,
        author: String,
        language: String = "en",
        tags: List<String> = emptyList(),
        year: Int = 0,
    ) = Book(
        id = id,
        title = title,
        author = author,
        status = ReadingStatus.DID_NOT_FINISH,
        rating = 1320.0,
        ratingDeviation = 220.0,
        tags = tags,
        firstPublishYear = year,
        language = language,
    )

    private fun crBook(
        id: String,
        title: String,
        author: String,
        language: String = "en",
        tags: List<String> = emptyList(),
    ) = Book(
        id = id,
        title = title,
        author = author,
        status = ReadingStatus.CURRENTLY_READING,
        tags = tags,
        language = language,
    )

    private fun synthDuels(books: List<Book>): List<ComparisonRecord> {
        val reads = books.filter { it.status == ReadingStatus.READ && it.comparisonCount > 0 }
            .sortedByDescending { it.rating }
        val out = ArrayList<ComparisonRecord>()
        var idx = 0
        for (i in reads.indices) {
            for (j in i + 1 until minOf(reads.size, i + 4)) {
                if (reads[i].rating > reads[j].rating + 15.0) {
                    out.add(
                        ComparisonRecord(
                            id = "c-${idx++}",
                            bookAId = reads[i].id,
                            bookBId = reads[j].id,
                            outcome = ComparisonOutcome.BOOK_A,
                        ),
                    )
                }
            }
        }
        return out
    }

    fun allPersonas(): List<ReaderPersona> = listOf(
        persona1PureSciFiFantasyEn(),
        persona2PureNonFictionEn(),
        persona3PureNonFictionDe(),
        persona4LiteraryClassicsFr(),
        persona5MysteryThrillerSeriesEs(),
        persona6aColdStartFreshSlateEn(),
        persona6bColdStartFreshSlateIt(),
        persona7HeavyDnfPickyEn(),
        persona8BalancedMultilingualMixed(),
        persona9RealItalianBackup(),
    )

    /** 1. Pure Sci-Fi & Fantasy (EN) */
    fun persona1PureSciFiFantasyEn(): ReaderPersona {
        val books = listOf(
            readBook("p1-1", "Dune", "Frank Herbert", 1890.0, tags = listOf("Science Fiction", "Space Opera"), year = 1965),
            readBook("p1-2", "Hyperion", "Dan Simmons", 1840.0, tags = listOf("Science Fiction"), year = 1989),
            readBook("p1-3", "Project Hail Mary", "Andy Weir", 1810.0, tags = listOf("Hard science-fiction"), year = 2021),
            readBook("p1-4", "The Left Hand of Darkness", "Ursula K. Le Guin", 1775.0, tags = listOf("Science Fiction"), year = 1969),
            readBook("p1-5", "Foundation", "Isaac Asimov", 1740.0, tags = listOf("Science Fiction"), year = 1951),
            readBook("p1-6", "The Way of Kings", "Brandon Sanderson", 1710.0, tags = listOf("Fantasy"), year = 2010),
            readBook("p1-7", "The Name of the Wind", "Patrick Rothfuss", 1680.0, tags = listOf("Fantasy"), year = 2007),
            readBook("p1-8", "Neuromancer", "William Gibson", 1640.0, tags = listOf("Cyberpunk", "Science Fiction"), year = 1984),
            readBook("p1-9", "The Martian", "Andy Weir", 1615.0, tags = listOf("Hard science-fiction"), year = 2011),
            readBook("p1-10", "Ender's Game", "Orson Scott Card", 1560.0, tags = listOf("Science Fiction"), year = 1985),
            readBook("p1-11", "The Blade Itself", "Joe Abercrombie", 1530.0, tags = listOf("Fantasy"), year = 2006),
            readBook("p1-12", "Snow Crash", "Neal Stephenson", 1495.0, tags = listOf("Cyberpunk"), year = 1992),
            readBook("p1-13", "The Colour of Magic", "Terry Pratchett", 1465.0, tags = listOf("Fantasy", "Humor"), year = 1983),
            readBook("p1-14", "Ready Player One", "Ernest Cline", 1360.0, tags = listOf("Science Fiction"), year = 2011),
            readBook("p1-15", "Twilight", "Stephenie Meyer", 1290.0, tags = listOf("Romance", "Young Adult"), year = 2005),
            crBook("p1-cr", "Children of Time", "Adrian Tchaikovsky", tags = listOf("Science Fiction")),
            dnfBook("p1-dnf1", "The Alchemist", "Paulo Coelho", tags = listOf("Self-Help", "Spirituality")),
            tbrBook("p1-tbr1", "The Dispossessed", "Ursula K. Le Guin", tags = listOf("Science Fiction"), year = 1974),
            tbrBook("p1-tbr2", "A Wizard of Earthsea", "Ursula K. Le Guin", tags = listOf("Fantasy"), year = 1968),
            tbrBook("p1-tbr3", "Solaris", "Stanislaw Lem", tags = listOf("Science Fiction"), year = 1961),
        )
        return ReaderPersona(
            id = "p1_scifi_fantasy_en",
            name = "Pure Sci-Fi & Fantasy (EN)",
            language = "en",
            expectedMacroMode = "PURE_FICTION",
            books = books,
            comparisons = synthDuels(books),
            expectedRejectedAuthors = setOf("Paulo Coelho"),
            expectedDislikedTags = setOf("self-help", "romance"),
            expectedTopThemesAnyOf = setOf("science-fiction", "fantasy", "space-opera", "hard-sci-fi"),
            targetPlanFictionRatio = 0.85,
        )
    }

    /** 2. Pure Non-Fiction — History/Science/Econ/Philosophy (EN) */
    fun persona2PureNonFictionEn(): ReaderPersona {
        val books = listOf(
            readBook("p2-1", "Thinking, Fast and Slow", "Daniel Kahneman", 1880.0, tags = listOf("Psychology", "Economics"), year = 2011),
            readBook("p2-2", "Why We Sleep", "Matthew Walker", 1845.0, tags = listOf("Neurosciences", "Brain", "Medical"), year = 2017),
            readBook("p2-3", "The Selfish Gene", "Richard Dawkins", 1810.0, tags = listOf("Biology", "Science"), year = 1976),
            readBook("p2-4", "Guns, Germs, and Steel", "Jared Diamond", 1775.0, tags = listOf("History", "Social Science"), year = 1997),
            readBook("p2-5", "The Righteous Mind", "Jonathan Haidt", 1740.0, tags = listOf("Social Science", "Applied Psychology"), year = 2012),
            readBook("p2-6", "Sapiens", "Yuval Noah Harari", 1705.0, tags = listOf("History", "Anthropology"), year = 2011),
            readBook("p2-7", "The Structure of Scientific Revolutions", "Thomas S. Kuhn", 1670.0, tags = listOf("Philosophy", "Science"), year = 1962),
            readBook("p2-8", "Meditations", "Marcus Aurelius", 1640.0, tags = listOf("Philosophy"), year = 180),
            readBook("p2-9", "The Blank Slate", "Steven Pinker", 1605.0, tags = listOf("Psychology", "Social Science"), year = 2002),
            readBook("p2-10", "Antifragile", "Nassim Nicholas Taleb", 1575.0, tags = listOf("Economics", "Philosophy"), year = 2012),
            readBook("p2-11", "Cosmos", "Carl Sagan", 1545.0, tags = listOf("Astronomy", "Science"), year = 1980),
            readBook("p2-12", "Capital in the Twenty-First Century", "Thomas Piketty", 1510.0, tags = listOf("Business & Economics"), year = 2013),
            readBook("p2-13", "Educated", "Tara Westover", 1470.0, tags = listOf("Biography & Autobiography"), year = 2018),
            readBook("p2-14", "Outliers", "Malcolm Gladwell", 1380.0, tags = listOf("Social Science"), year = 2008),
            readBook("p2-15", "The Secret", "Rhonda Byrne", 1260.0, tags = listOf("Self-Help", "Spirituality"), year = 2006),
            crBook("p2-cr", "The Demon-Haunted World", "Carl Sagan", tags = listOf("Science")),
            dnfBook("p2-dnf1", "The 48 Laws of Power", "Robert Greene", tags = listOf("Self-Help")),
            tbrBook("p2-tbr1", "The Gene", "Siddhartha Mukherjee", tags = listOf("Science", "History"), year = 2016),
            tbrBook("p2-tbr2", "The Better Angels of Our Nature", "Steven Pinker", tags = listOf("History", "Psychology"), year = 2011),
            tbrBook("p2-tbr3", "Predictably Irrational", "Dan Ariely", tags = listOf("Economics", "Psychology"), year = 2008),
        )
        return ReaderPersona(
            id = "p2_nonfiction_en",
            name = "Pure Non-Fiction: History/Science/Econ/Phil (EN)",
            language = "en",
            expectedMacroMode = "PURE_NF",
            books = books,
            comparisons = synthDuels(books),
            expectedRejectedAuthors = setOf("Robert Greene"),
            expectedDislikedTags = setOf("self-help"),
            expectedTopThemesAnyOf = setOf("popular-science", "psychology", "history", "philosophy", "economics"),
            targetPlanFictionRatio = 0.0,
        )
    }

    /** 3. Pure Non-Fiction — Psychology/Science (DE) */
    fun persona3PureNonFictionDe(): ReaderPersona {
        val books = listOf(
            readBook("p3-1", "Schnelles Denken, langsames Denken", "Daniel Kahneman", 1860.0, language = "de", tags = listOf("Psychologie", "Wirtschaft"), year = 2011),
            readBook("p3-2", "Das egoistische Gen", "Richard Dawkins", 1820.0, language = "de", tags = listOf("Wissenschaft", "Biologie"), year = 1976),
            readBook("p3-3", "Das große Buch vom Schlaf", "Matthew Walker", 1785.0, language = "de", tags = listOf("Neurosciences", "Wissenschaft"), year = 2017),
            readBook("p3-4", "Der Gotteswahn", "Richard Dawkins", 1740.0, language = "de", tags = listOf("Wissenschaft", "Philosophie"), year = 2006),
            readBook("p3-5", "Eine kurze Geschichte der Menschheit", "Yuval Noah Harari", 1700.0, language = "de", tags = listOf("Geschichte", "Soziologie"), year = 2011),
            readBook("p3-6", "Trotzdem Ja zum Leben sagen", "Viktor Emil Frankl", 1665.0, language = "de", tags = listOf("Psychologie", "Philosophie"), year = 1946),
            readBook("p3-7", "Aufklärung jetzt", "Steven Pinker", 1620.0, language = "de", tags = listOf("Philosophie", "Wissenschaft"), year = 2018),
            readBook("p3-8", "Das unbeschriebene Blatt", "Steven Pinker", 1580.0, language = "de", tags = listOf("Psychologie"), year = 2002),
            readBook("p3-9", "21 Lektionen für das 21. Jahrhundert", "Yuval Noah Harari", 1530.0, language = "de", tags = listOf("Politik", "Geschichte"), year = 2018),
            readBook("p3-10", "Der Zauber der Wirklichkeit", "Richard Dawkins", 1480.0, language = "de", tags = listOf("Wissenschaft"), year = 2011),
            readBook("p3-11", "Die Kunst des Liebens", "Erich Fromm", 1365.0, language = "de", tags = listOf("Psychologie", "Self-Help"), year = 1956),
            dnfBook("p3-dnf1", "Also sprach Zarathustra", "Friedrich Nietzsche", language = "de", tags = listOf("Philosophie")),
            tbrBook("p3-tbr1", "Gewalt: Eine neue Geschichte der Menschheit", "Steven Pinker", language = "de", tags = listOf("Geschichte"), year = 2011),
            tbrBook("p3-tbr2", "Eine kurze Geschichte der Zeit", "Stephen Hawking", language = "de", tags = listOf("Wissenschaft"), year = 1988),
        )
        return ReaderPersona(
            id = "p3_nonfiction_de",
            name = "Pure Non-Fiction: Psychology/Science (DE)",
            language = "de",
            expectedMacroMode = "PURE_NF",
            books = books,
            comparisons = synthDuels(books),
            expectedRejectedAuthors = setOf("Friedrich Nietzsche"),
            expectedTopThemesAnyOf = setOf("popular-science", "psychology", "philosophy", "history"),
            targetPlanFictionRatio = 0.0,
        )
    }

    /** 4. Literary Fiction & World Classics (FR — Russian/French/translated classics) */
    fun persona4LiteraryClassicsFr(): ReaderPersona {
        val books = listOf(
            readBook("p4-1", "L'Étranger", "Albert Camus", 1880.0, language = "fr", tags = listOf("Literary Fiction", "Classics"), year = 1942),
            readBook("p4-2", "Les Misérables", "Victor Hugo", 1835.0, language = "fr", tags = listOf("Classics", "Historical Fiction"), year = 1862),
            readBook("p4-3", "Crime et Châtiment", "Fiodor Dostoïevski", 1795.0, language = "fr", tags = listOf("Classics", "Literary Fiction"), year = 1866),
            readBook("p4-4", "Le Comte de Monte-Cristo", "Alexandre Dumas", 1760.0, language = "fr", tags = listOf("Classics", "Adventure"), year = 1844),
            readBook("p4-5", "Le Petit Prince", "Antoine de Saint-Exupéry", 1720.0, language = "fr", tags = listOf("Classics"), year = 1943),
            readBook("p4-6", "La Peste", "Albert Camus", 1685.0, language = "fr", tags = listOf("Classics", "Philosophy"), year = 1947),
            readBook("p4-7", "Guerre et Paix", "Léon Tolstoï", 1650.0, language = "fr", tags = listOf("Classics", "Historical Fiction"), year = 1869),
            readBook("p4-8", "Madame Bovary", "Gustave Flaubert", 1615.0, language = "fr", tags = listOf("Classics", "Literary Fiction"), year = 1856),
            readBook("p4-9", "L'Homme qui rit", "Victor Hugo", 1580.0, language = "fr", tags = listOf("Classics"), year = 1869),
            readBook("p4-10", "Les Pauvres Gens", "Fiodor Dostoïevski", 1545.0, language = "fr", tags = listOf("Classics"), year = 1846),
            readBook("p4-11", "Germinal", "Émile Zola", 1510.0, language = "fr", tags = listOf("Classics"), year = 1885),
            readBook("p4-12", "Au cœur des ténèbres", "Joseph Conrad", 1470.0, language = "fr", tags = listOf("Classics", "Literary Fiction"), year = 1899),
            readBook("p4-13", "Le Rouge et le Noir", "Stendhal", 1390.0, language = "fr", tags = listOf("Classics"), year = 1830),
            dnfBook("p4-dnf1", "Ulysse", "James Joyce", language = "fr", tags = listOf("Classics", "Literary Fiction")),
            tbrBook("p4-tbr1", "Anna Karénine", "Léon Tolstoï", language = "fr", tags = listOf("Classics"), year = 1878),
            tbrBook("p4-tbr2", "La Métamorphose", "Franz Kafka", language = "fr", tags = listOf("Classics"), year = 1915),
        )
        return ReaderPersona(
            id = "p4_literary_classics_fr",
            name = "Literary Fiction & World Classics (FR)",
            language = "fr",
            expectedMacroMode = "PURE_FICTION",
            books = books,
            comparisons = synthDuels(books),
            expectedRejectedAuthors = setOf("James Joyce"),
            expectedTopThemesAnyOf = setOf("classics", "literary-fiction", "historical-fiction"),
            targetPlanFictionRatio = 0.85,
        )
    }

    /** 5. Mystery / Thriller / Multi-Series Reader (ES) */
    fun persona5MysteryThrillerSeriesEs(): ReaderPersona {
        val books = listOf(
            readBook("p5-1", "Los hombres que no amaban a las mujeres", "Stieg Larsson", 1870.0, language = "es", tags = listOf("Thriller", "Mystery"), year = 2005),
            readBook("p5-2", "El asesinato de Roger Ackroyd", "Agatha Christie", 1825.0, language = "es", tags = listOf("Mystery"), year = 1926),
            readBook("p5-3", "Asesinato en el Orient Express", "Agatha Christie", 1785.0, language = "es", tags = listOf("Mystery"), year = 1934),
            readBook("p5-4", "El código Da Vinci", "Dan Brown", 1740.0, language = "es", tags = listOf("Thriller", "Mystery"), year = 2003),
            readBook("p5-5", "Ángeles y demonios", "Dan Brown", 1705.0, language = "es", tags = listOf("Thriller"), year = 2000),
            readBook("p5-6", "Muerte en la vicaría", "Agatha Christie", 1665.0, language = "es", tags = listOf("Mystery"), year = 1930),
            readBook("p5-7", "Zona peligrosa", "Lee Child", 1630.0, language = "es", tags = listOf("Thriller"), year = 1997),
            readBook("p5-8", "El misterio de la guía de ferrocarriles", "Agatha Christie", 1595.0, language = "es", tags = listOf("Mystery"), year = 1936),
            readBook("p5-9", "En el hotel Bertram", "Agatha Christie", 1555.0, language = "es", tags = listOf("Mystery"), year = 1965),
            readBook("p5-10", "El silencio de los corderos", "Thomas Harris", 1525.0, language = "es", tags = listOf("Thriller", "Horror"), year = 1988),
            readBook("p5-11", "Perdida", "Gillian Flynn", 1490.0, language = "es", tags = listOf("Thriller", "Mystery"), year = 2012),
            readBook("p5-12", "El resplandor", "Narrador Español, Stephen King", 1465.0, language = "es", tags = listOf("Horror", "Thriller"), year = 1977),
            readBook("p5-13", "La chica del tren", "Paula Hawkins", 1370.0, language = "es", tags = listOf("Thriller"), year = 2015),
            dnfBook("p5-dnf1", "Cincuenta sombras de Grey", "E. L. James", language = "es", tags = listOf("Romance")),
            tbrBook("p5-tbr1", "Diez negritos", "Agatha Christie", language = "es", tags = listOf("Mystery"), year = 1939),
            tbrBook("p5-tbr2", "La sombra del viento", "Carlos Ruiz Zafón", language = "es", tags = listOf("Mystery", "Historical Fiction"), year = 2001),
        )
        return ReaderPersona(
            id = "p5_mystery_thriller_es",
            name = "Mystery / Thriller / Multi-Series (ES)",
            language = "es",
            expectedMacroMode = "PURE_FICTION",
            books = books,
            comparisons = synthDuels(books),
            expectedRejectedAuthors = setOf("E. L. James"),
            expectedTopThemesAnyOf = setOf("mystery", "thriller", "horror"),
            targetPlanFictionRatio = 0.85,
        )
    }

    /** 6a. Cold-Start 3-book FRESH_SLATE (EN) */
    fun persona6aColdStartFreshSlateEn(): ReaderPersona {
        val books = listOf(
            readBook("p6a-1", "Dune", "Frank Herbert", rating = 1500.0, comparisons = 0, rd = 350.0, language = "en", year = 1965),
            readBook("p6a-2", "Sapiens", "Yuval Noah Harari", rating = 1500.0, comparisons = 0, rd = 350.0, language = "en", year = 2011),
            readBook("p6a-3", "Project Hail Mary", "Andy Weir", rating = 1500.0, comparisons = 0, rd = 350.0, language = "en", year = 2021),
            crBook("p6a-cr", "The Kite Runner", "Khaled Hosseini", language = "en"),
            tbrBook("p6a-tbr", "Thinking, Fast and Slow", "Daniel Kahneman", language = "en", year = 2011),
        )
        return ReaderPersona(
            id = "p6a_cold_start_en",
            name = "Cold-Start 3-Book FRESH_SLATE (EN)",
            language = "en",
            expectedMacroMode = "COLD_START",
            books = books,
            comparisons = emptyList(),
            targetPlanFictionRatio = 0.65,
        )
    }

    /** 6b. Cold-Start 3-book FRESH_SLATE (IT) */
    fun persona6bColdStartFreshSlateIt(): ReaderPersona {
        val books = listOf(
            readBook("p6b-1", "1984", "George Orwell", rating = 1500.0, comparisons = 0, rd = 350.0, language = "it", year = 1949),
            readBook("p6b-2", "Pensieri lenti e veloci", "Daniel Kahneman", rating = 1500.0, comparisons = 0, rd = 350.0, language = "it", year = 2011),
            readBook("p6b-3", "Il nome della rosa", "Umberto Eco", rating = 1500.0, comparisons = 0, rd = 350.0, language = "it", year = 1980),
            crBook("p6b-cr", "Il cacciatore di aquiloni", "Khaled Hosseini", language = "it"),
            tbrBook("p6b-tbr", "Il piccolo principe", "Antoine de Saint-Exupéry", language = "it", year = 1943),
        )
        return ReaderPersona(
            id = "p6b_cold_start_it",
            name = "Cold-Start 3-Book FRESH_SLATE (IT)",
            language = "it",
            expectedMacroMode = "COLD_START",
            books = books,
            comparisons = emptyList(),
            targetPlanFictionRatio = 0.65,
        )
    }

    /** 7. Heavy-DNF Picky Reader (4 rejected DNF authors + 1 loved author with 1 DNF) */
    fun persona7HeavyDnfPickyEn(): ReaderPersona {
        val books = listOf(
            // Loved author Stephen King (3 high READ + 1 DNF -> MUST stay eligible!)
            readBook("p7-1", "11/22/63", "Stephen King", 1875.0, tags = listOf("Science Fiction", "Thriller"), year = 2011),
            readBook("p7-2", "The Shining", "Stephen King", 1820.0, tags = listOf("Horror"), year = 1977),
            readBook("p7-3", "The Green Mile", "Frank Muller, Stephen King", 1780.0, tags = listOf("Horror", "Fantasy"), year = 1996),
            dnfBook("p7-dnf-loved", "Carrie", "Stephen King", tags = listOf("Horror")),
            // Other loved books (mixed Fiction + NF)
            readBook("p7-4", "The Selfish Gene", "Richard Dawkins", 1850.0, tags = listOf("Popular Science"), year = 1976),
            readBook("p7-5", "Thinking, Fast and Slow", "Daniel Kahneman", 1800.0, tags = listOf("Psychology"), year = 2011),
            readBook("p7-6", "Dune", "Frank Herbert", 1750.0, tags = listOf("Science Fiction"), year = 1965),
            readBook("p7-7", "Sapiens", "Yuval Noah Harari", 1700.0, tags = listOf("History"), year = 2011),
            readBook("p7-8", "The Demon-Haunted World", "Carl Sagan", 1660.0, tags = listOf("Science"), year = 1995),
            readBook("p7-9", "The Left Hand of Darkness", "Ursula K. Le Guin", 1610.0, tags = listOf("Science Fiction"), year = 1969),
            readBook("p7-10", "The Martian", "Andy Weir", 1560.0, tags = listOf("Science Fiction"), year = 2011),
            readBook("p7-11", "The Road", "Cormac McCarthy", 1470.0, tags = listOf("Dystopia", "Literary Fiction"), year = 2006),
            // 4 strictly rejected DNF authors across distinct disliked genres
            dnfBook("p7-dnf1", "Also sprach Zarathustra", "Friedrich Nietzsche", tags = listOf("Philosophy")),
            dnfBook("p7-dnf2", "The Alchemist", "Paulo Coelho", tags = listOf("Self-Help")),
            dnfBook("p7-dnf3", "The Power of Now", "Eckhart Tolle", tags = listOf("Self-Help", "Religion")),
            dnfBook("p7-dnf4", "Fifty Shades of Grey", "E. L. James", tags = listOf("Romance")),
            // TBR
            tbrBook("p7-tbr1", "Hyperion", "Dan Simmons", tags = listOf("Science Fiction"), year = 1989),
            tbrBook("p7-tbr2", "The Blank Slate", "Steven Pinker", tags = listOf("Psychology"), year = 2002),
            tbrBook("p7-tbr3", "Guns, Germs, and Steel", "Jared Diamond", tags = listOf("History"), year = 1997),
        )
        return ReaderPersona(
            id = "p7_heavy_dnf_picky_en",
            name = "Heavy-DNF Picky Reader (EN)",
            language = "en",
            expectedMacroMode = "BALANCED",
            books = books,
            comparisons = synthDuels(books),
            expectedRejectedAuthors = setOf("Friedrich Nietzsche", "Paulo Coelho", "Eckhart Tolle", "E. L. James"),
            expectedAllowedAuthors = setOf("Stephen King"),
            expectedDislikedTags = setOf("self-help", "romance"),
            expectedTopThemesAnyOf = setOf("science-fiction", "popular-science", "psychology", "horror"),
            targetPlanFictionRatio = 0.5,
        )
    }

    /** 8. Balanced Multilingual Mixed Shelf (ES+EN / IT+EN) */
    fun persona8BalancedMultilingualMixed(): ReaderPersona {
        val books = listOf(
            // Non-Fiction (10 READ, ES + EN + IT)
            readBook("p8-1", "Pensar rápido, pensar despacio", "Daniel Kahneman", 1875.0, language = "es", tags = listOf("Psychology", "Economics"), year = 2011),
            readBook("p8-2", "Why We Sleep", "Matthew Walker", 1840.0, language = "en", tags = listOf("Neurosciences", "Brain"), year = 2017),
            readBook("p8-3", "El mundo y sus demonios", "Carl Sagan", 1805.0, language = "es", tags = listOf("Science"), year = 1995),
            readBook("p8-4", "Sapiens: De animales a dioses", "Yuval Noah Harari", 1770.0, language = "es", tags = listOf("History"), year = 2011),
            readBook("p8-5", "En defensa de la Ilustración", "Steven Pinker", 1730.0, language = "es", tags = listOf("Social Science", "Philosophy"), year = 2018),
            readBook("p8-6", "El hombre en busca de sentido", "Viktor Emil Frankl", 1695.0, language = "es", tags = listOf("Psychology", "Memoir"), year = 1946),
            readBook("p8-7", "The Selfish Gene", "Richard Dawkins", 1660.0, language = "en", tags = listOf("Biology"), year = 1976),
            readBook("p8-8", "El espejismo de Dios", "Richard Dawkins", 1615.0, language = "es", tags = listOf("Science", "Philosophy"), year = 2006),
            readBook("p8-9", "Educated", "Tara Westover", 1560.0, language = "en", tags = listOf("Biography & Autobiography"), year = 2018),
            readBook("p8-10", "Outliers", "Malcolm Gladwell", 1410.0, language = "en", tags = listOf("Social Science"), year = 2008),
            // Fiction (10 READ, ES + EN + IT)
            readBook("p8-11", "Dune", "Frank Herbert", 1860.0, language = "es", tags = listOf("Science Fiction"), year = 1965),
            readBook("p8-12", "Fundación", "Isaac Asimov", 1815.0, language = "es", tags = listOf("Science Fiction"), year = 1951),
            readBook("p8-13", "1984", "George Orwell", 1785.0, language = "es", tags = listOf("Dystopia", "Classics"), year = 1949),
            readBook("p8-14", "Project Hail Mary", "Andy Weir", 1745.0, language = "en", tags = listOf("Hard science-fiction"), year = 2021),
            readBook("p8-15", "El fin de la eternidad", "Isaac Asimov", 1710.0, language = "es", tags = listOf("Science Fiction"), year = 1955),
            readBook("p8-16", "La sombra del viento", "Carlos Ruiz Zafón", 1675.0, language = "es", tags = listOf("Mystery", "Historical Fiction"), year = 2001),
            readBook("p8-17", "El camino de los reyes", "Brandon Sanderson", 1635.0, language = "es", tags = listOf("Fantasy"), year = 2010),
            readBook("p8-18", "El resplandor", "Narrator Name, Stephen King", 1590.0, language = "es", tags = listOf("Horror"), year = 1977),
            readBook("p8-19", "Contacto", "Carl Sagan", 1530.0, language = "es", tags = listOf("Science Fiction"), year = 1985),
            readBook("p8-20", "Rebelión en la granja", "George Orwell", 1420.0, language = "es", tags = listOf("Dystopia", "Classics"), year = 1945),
            // Currently reading + DNF + Duplicate-work TBR
            crBook("p8-cr", "Cometas en el cielo", "Khaled Hosseini", language = "es"),
            dnfBook("p8-dnf1", "El alquimista", "Paulo Coelho", language = "es", tags = listOf("Self-Help")),
            dnfBook("p8-dnf2", "Así habló Zaratustra", "Friedrich Nietzsche", language = "es", tags = listOf("Philosophy")),
            tbrBook("p8-tbr1", "Tabla rasa", "Steven Pinker", language = "es", tags = listOf("Psychology"), year = 2002),
            tbrBook("p8-tbr2", "The Blank Slate", "Steven Pinker", language = "en", tags = listOf("Psychology"), year = 2002),
            tbrBook("p8-tbr3", "Los ángeles que llevamos dentro", "Steven Pinker", language = "es", tags = listOf("History"), year = 2011),
            tbrBook("p8-tbr4", "Hyperion", "Dan Simmons", language = "en", tags = listOf("Science Fiction"), year = 1989),
        )
        return ReaderPersona(
            id = "p8_balanced_multilingual",
            name = "Balanced Multilingual Mixed Shelf (ES+EN)",
            language = "es",
            expectedMacroMode = "BALANCED",
            books = books,
            comparisons = synthDuels(books),
            expectedRejectedAuthors = setOf("Paulo Coelho", "Friedrich Nietzsche"),
            expectedDislikedTags = setOf("self-help"),
            expectedTopThemesAnyOf = setOf("science-fiction", "popular-science", "psychology", "history"),
            targetPlanFictionRatio = 0.5,
        )
    }

    /** 9. Real-world Italian Balanced Backup (1 of 9 cases) */
    fun persona9RealItalianBackup(): ReaderPersona {
        val file = File(REAL_BACKUP_PATH)
        val snap = if (file.isFile) {
            LibraryBackupCodec.decode(file.readText())
        } else {
            // Fallback lightweight IT shelf if running outside local environment
            val fallback = persona8BalancedMultilingualMixed().books
            return ReaderPersona(
                id = "p9_real_italian_backup",
                name = "Real-World Italian Backup (Fallback)",
                language = "it",
                expectedMacroMode = "BALANCED",
                books = fallback,
                comparisons = synthDuels(fallback),
                expectedRejectedAuthors = setOf("Friedrich Nietzsche", "Paulo Coelho"),
                targetPlanFictionRatio = 0.5,
            )
        }
        return ReaderPersona(
            id = "p9_real_italian_backup",
            name = "Real-World Italian Balanced Backup (73 books)",
            language = "it",
            expectedMacroMode = "BALANCED",
            books = snap.books,
            comparisons = snap.comparisons,
            expectedRejectedAuthors = setOf(
                "Friedrich Nietzsche",
                "Paul Auster",
                "Luigi Pirandello",
                "Ray Bradbury",
                "Fyodor Dostoevsky",
            ),
            expectedAllowedAuthors = setOf("Stephen King"),
            expectedDislikedTags = setOf("self-help"),
            expectedTopThemesAnyOf = setOf("popular-science", "psychology", "science-fiction", "horror", "thriller"),
            targetPlanFictionRatio = 0.5,
        )
    }
}
