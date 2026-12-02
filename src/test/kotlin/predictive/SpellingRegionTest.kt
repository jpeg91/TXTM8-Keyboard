// src/test/kotlin/predictive/SpellingRegionTest.kt
package predictive

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpellingRegionTest {

    @Test
    fun theUkAndCountriesThatFollowItGetTheUkDictionary() {
        for (r in listOf("GB", "IE", "AU", "NZ", "IN", "ZA", "CA", "HK", "SG", "NG", "KE", "PK", "JM", "MT", "CY", "AE")) {
            assertTrue(SpellingRegion.usesUk(r), r)
        }
    }

    @Test
    fun theUsAndEveryOtherRegionGetTheUsDictionary() {
        for (r in listOf("US", "PR", "PH", "DE", "FR", "JP", "BR", "MX", "CN", "RU", "SE", "NL", "ES")) {
            assertFalse(SpellingRegion.usesUk(r), r)
        }
    }

    @Test
    fun aMissingOrOddRegionGetsTheUsDictionary() {
        assertFalse(SpellingRegion.usesUk(null))
        assertFalse(SpellingRegion.usesUk(""))
        assertFalse(SpellingRegion.usesUk("419")) // a region number, not a country
        assertFalse(SpellingRegion.usesUk("XX"))
    }

    @Test
    fun caseAndSpacesDoNotMatter() {
        assertTrue(SpellingRegion.usesUk("gb"))
        assertTrue(SpellingRegion.usesUk(" Au "))
    }

    @Test
    fun noRegionCodeIsListedTwiceOrMalformed() {
        // Guards a typo in the list: every entry must be two capital letters.
        val src = java.io.File("src/main/kotlin/predictive/SpellingRegion.kt").readText()
        val codes = Regex("\"([A-Za-z0-9]+)\"").findAll(src.substringAfter("setOf(").substringBefore(")")).map { it.groupValues[1] }.toList()
        assertTrue(codes.isNotEmpty())
        assertTrue(codes.all { it.length == 2 && it == it.uppercase() && it.all(Char::isLetter) }, "malformed code in the list")
        assertTrue(codes.size == codes.toSet().size, "a code is listed twice")
        assertFalse("US" in codes)
    }
}
