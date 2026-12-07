// src/test/kotlin/predictive/DictionariesTest.kt
package predictive

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Loads the two real word lists (dictionaries/en.txt, American, and dictionaries/en_GB.txt, British) through the engine. */
class DictionariesTest {

    private fun load(name: String) = PredictiveEngine().apply { File("dictionaries/$name").inputStream().use { loadFrom(it) } }

    private fun has(e: PredictiveEngine, word: String): Boolean {
        val digits = KeypadMap.encode(word) ?: return false
        return e.lookup(digits).any { it.word == word }
    }

    @Test
    fun usListKeepsAmericanSpellings() {
        val us = load("en.txt")
        for (w in listOf("color", "favorite", "center", "realize", "organization", "gray", "mom", "traveling", "defense")) {
            assertTrue(has(us, w), w)
        }
    }

    @Test
    fun ukListHasBritishSpellingsInstead() {
        val uk = load("en_GB.txt")
        for (w in listOf("colour", "favourite", "centre", "realise", "organisation", "grey", "mum", "travelling", "defence")) {
            assertTrue(has(uk, w), w)
        }
        for (w in listOf("color", "favorite", "center", "realize", "organization", "gray", "mom", "traveling", "defense")) {
            assertFalse(has(uk, w), w)
        }
    }

    @Test
    fun ukListKeepsWordsThatAreRightInBritainToo() {
        val uk = load("en_GB.txt")
        for (w in listOf("the", "hello", "size", "prize", "seized", "tire", "check", "license", "program")) {
            assertTrue(has(uk, w), w)
        }
    }

    @Test
    fun theListsAreTheSameSizeAndShareNearlyEveryWord() {
        val us = File("dictionaries/en.txt").readLines().filter { !it.startsWith("#") }.map { it.substringBefore(' ') }.toSet()
        val uk = File("dictionaries/en_GB.txt").readLines().filter { !it.startsWith("#") }.map { it.substringBefore(' ') }.toSet()
        assertTrue(kotlin.math.abs(us.size - uk.size) <= us.size / 100, "the two lists should be about the same size")
        assertTrue((us intersect uk).size > us.size * 99 / 100, "more than 1% of the words differ")
    }

    @Test
    fun ukPredictionPicksTheBritishSpelling() {
        val uk = load("en_GB.txt")
        val digits = KeypadMap.encode("colour") ?: error("colour has no keys")
        assertEquals("colour", uk.lookup(digits).first().word)
    }
}
