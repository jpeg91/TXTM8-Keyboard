// src/test/kotlin/predictive/CapitalsTest.kt
package predictive

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** dictionaries/capitals.txt (capitalised forms) and dictionaries/extras.txt (texting and regional words). */
class CapitalsTest {

    private fun capitalsFile() = File("dictionaries/capitals.txt").readLines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }

    private fun engineWithCapitals() = PredictiveEngine().apply { File("dictionaries/capitals.txt").inputStream().use { loadCapitalsFrom(it) } }

    private fun words(name: String) =
        File("dictionaries/$name").readLines().filter { !it.startsWith("#") && it.isNotBlank() }.map { it.substringBefore(' ') }.toSet()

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
        val us = words("en.txt")
        val uk = words("en_GB.txt")
        for (f in capitalsFile()) {
            assertTrue(f.lowercase() in us, "${f.lowercase()} missing from en.txt (rebuild the dictionaries)")
            assertTrue(f.lowercase() in uk, "${f.lowercase()} missing from en_GB.txt (rebuild the dictionaries)")
        }
    }

    @Test
    fun textingWordsAreInBothDictionariesAndRegionalWordsOnlyWhereTheyBelong() {
        val us = words("en.txt")
        val uk = words("en_GB.txt")
        for (w in listOf("lol", "omg", "brb", "idk", "tbh", "btw", "wtf", "lmao", "selfie", "emoji", "tiktok")) {
            assertTrue(w in us && w in uk, w)
        }
        for (w in listOf("brolly", "minging", "naff", "sarnie")) {
            assertTrue(w in uk, "$w should be in en_GB.txt")
            assertFalse(w in us, "$w should not be in en.txt")
        }
        assertTrue("yall" in us)
        assertFalse("yall" in uk)
    }
}
