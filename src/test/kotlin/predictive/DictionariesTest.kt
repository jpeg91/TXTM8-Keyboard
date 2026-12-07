// src/test/kotlin/predictive/DictionariesTest.kt
package predictive

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Loads the real word list, dictionaries/en.txt, as the US list and as the UK list (one file holds both). */
class DictionariesTest {

    private fun load(uk: Boolean) = PredictiveEngine().apply { File("dictionaries/en.txt").inputStream().use { loadFrom(it, uk) } }

    private fun has(e: PredictiveEngine, word: String): Boolean {
        val digits = KeypadMap.encode(word) ?: return false
        return e.lookup(digits).any { it.word == word }
    }

    /** The words the file gives one spelling, read straight from the text (a line tagged for the other spelling is skipped). */
    private fun wordsFor(uk: Boolean): Set<String> =
        File("dictionaries/en.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }
            .filter { line -> val tags = line.split(' ').filter { it == "@us" || it == "@gb" }; tags.isEmpty() || tags[0] == (if (uk) "@gb" else "@us") }
            .map { it.substringBefore(' ') }.toSet()

    @Test
    fun usListKeepsAmericanSpellings() {
        val us = load(uk = false)
        for (w in listOf("color", "favorite", "center", "realize", "organization", "gray", "mom", "traveling", "defense")) {
            assertTrue(has(us, w), w)
        }
        // the US list is the subtitle list as it stands, so it may also hold some British spellings people really type
    }

    @Test
    fun ukListHasBritishSpellingsInstead() {
        val uk = load(uk = true)
        for (w in listOf("colour", "favourite", "centre", "realise", "organisation", "grey", "mum", "travelling", "defence")) {
            assertTrue(has(uk, w), w)
        }
        for (w in listOf("color", "favorite", "center", "realize", "organization", "gray", "mom", "traveling", "defense")) {
            assertFalse(has(uk, w), w)
        }
    }

    @Test
    fun bothListsKeepWordsThatAreRightInBothCountries() {
        for (uk in listOf(false, true)) {
            val e = load(uk)
            for (w in listOf("the", "hello", "size", "prize", "seized", "tire", "check", "license", "program")) {
                assertTrue(has(e, w), "$w (uk=$uk)")
            }
        }
    }

    @Test
    fun theTwoListsAreTheSameSizeAndShareNearlyEveryWord() {
        val us = wordsFor(false)
        val uk = wordsFor(true)
        assertTrue(kotlin.math.abs(us.size - uk.size) <= us.size / 100, "the two lists should be about the same size")
        assertTrue((us intersect uk).size > us.size * 99 / 100, "more than 1% of the words differ")
    }

    @Test
    fun ukPredictionPicksTheBritishSpelling() {
        val digits = KeypadMap.encode("colour") ?: error("colour has no keys")
        assertEquals("colour", load(uk = true).lookup(digits).first().word)
    }

    @Test
    fun taggedLinesAndCapitalFormsAreReadByTheEngine() {
        val lines = sequenceOf(
            "# comment",
            "the 900",
            "color 700 @us",
            "colour 700 @gb",
            "gray 650 @us",
            "grey 650 @gb",
            "good 800 @us",
            "good 805 @gb",
            "london 500 London",
            "monday 600 Monday @us",
            "monday 600 Monday @gb",
            "uk 400 UK",
        )
        val us = PredictiveEngine().apply { load(lines, uk = false) }
        val uk = PredictiveEngine().apply { load(lines, uk = true) }
        fun has(e: PredictiveEngine, w: String) = e.lookup(KeypadMap.encode(w)!!).any { it.word == w }
        assertTrue(has(us, "color") && !has(us, "colour") && has(us, "gray") && !has(us, "grey"))
        assertTrue(has(uk, "colour") && !has(uk, "color") && has(uk, "grey") && !has(uk, "gray"))
        assertTrue(has(us, "the") && has(uk, "the"))
        assertEquals("London", us.properForm("london"))
        assertEquals("London", uk.properForm("london"))
        assertEquals("Monday", us.properForm("monday"))
        assertEquals("UK", uk.properForm("uk"))
        assertEquals("color", us.properForm("color"))
        // the same word with two scores: each spelling gets its own
        assertEquals("good", us.lookup(KeypadMap.encode("good")!!).first().word)
    }
}
