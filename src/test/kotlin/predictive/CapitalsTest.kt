// src/test/kotlin/predictive/CapitalsTest.kt
package predictive

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The capitalised forms (dictionaries/capitals.txt, built into en.txt) and the texting and regional words
 * (dictionaries/extras.txt, also built into en.txt).
 */
class CapitalsTest {

    private fun capitalsFile() = File("dictionaries/capitals.txt").readLines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }

    private fun engineWithCapitals() = PredictiveEngine().apply { File("dictionaries/en.txt").inputStream().use { loadFrom(it) } }

    /** The words en.txt gives one spelling: a line tagged for the other spelling is skipped. */
    private fun words(uk: Boolean) =
        File("dictionaries/en.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }
            .filter { line -> val tags = line.split(' ').filter { it == "@us" || it == "@gb" }; tags.isEmpty() || tags[0] == (if (uk) "@gb" else "@us") }
            .map { it.substringBefore(' ') }.toSet()

    @Test
    fun properFormsAreShownForNamesPlacesAndBrands() {
        val e = engineWithCapitals()
        assertEquals("London", e.properForm("london"))
        assertEquals("Monday", e.properForm("monday"))
        assertEquals("iPhone", e.properForm("iphone"))
        assertEquals("BBC", e.properForm("bbc"))
        assertEquals("TV", e.properForm("tv"))
        assertEquals("Mr", e.properForm("mr"))
        assertEquals("English", e.properForm("english"))
    }

    @Test
    fun ordinaryWordsAreNeverCapitalised() {
        val e = engineWithCapitals()
        for (w in listOf("will", "may", "march", "august", "mark", "bill", "rose", "grace", "hope", "faith", "turkey", "polish", "apple",
            "jack", "frank", "nick", "rob", "max", "guy", "carol", "lima", "stoke", "us", "ok", "i", "the", "mercury", "earth", "guinea", "windows")) {
            assertEquals(w, e.properForm(w), w)
        }
    }

    @Test
    fun aWordWithNoSpecialFormComesBackAsItIs() {
        assertEquals("hello", PredictiveEngine().properForm("hello"))
    }

    @Test
    fun theListIsTidy() {
        val forms = capitalsFile()
        assertTrue(forms.isNotEmpty())
        assertEquals(forms.size, forms.map { it.lowercase() }.toSet().size, "a word is listed twice")
        for (f in forms) {
            assertTrue(f.all { it in 'A'..'Z' || it in 'a'..'z' }, "$f must be plain letters")
            assertTrue(f != f.lowercase(), "$f has no capital letter, so it does nothing")
        }
    }

    @Test
    fun everyCapitalisedWordIsInBothDictionaries() {
        val us = words(uk = false)
        val uk = words(uk = true)
        for (f in capitalsFile()) {
            assertTrue(f.lowercase() in us, "${f.lowercase()} missing from the US list (rebuild the dictionary)")
            assertTrue(f.lowercase() in uk, "${f.lowercase()} missing from the UK list (rebuild the dictionary)")
        }
    }

    @Test
    fun textingWordsAreInBothDictionariesAndRegionalWordsOnlyWhereTheyBelong() {
        val us = words(uk = false)
        val uk = words(uk = true)
        for (w in listOf("lol", "omg", "brb", "idk", "tbh", "btw", "wtf", "lmao", "selfie", "emoji", "tiktok")) {
            assertTrue(w in us && w in uk, w)
        }
        for (w in listOf("brolly", "minging", "naff", "sarnie")) {
            assertTrue(w in uk, "$w should be in the UK list")
            assertFalse(w in us, "$w should not be in the US list")
        }
        assertTrue("yall" in us)
        assertFalse("yall" in uk)
    }
}
