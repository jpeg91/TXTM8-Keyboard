// src/main/kotlin/predictive/SpellingRegion.kt
package predictive

/**
 * Decides which English dictionary the Automatic setting uses, from the region the phone is set to
 * (the two-letter country code of the first language in the phone's language list).
 */
object SpellingRegion {
    /** Regions that get the UK dictionary. Every other region, and a phone with no region set, gets the US one. */
    private val UK_REGIONS = setOf(
        "AC", "AE", "AG", "AI", "AU", "BB", "BD", "BH", "BM", "BN", "BS", "BW", "BZ", "CA", "CC", "CK", "CM", "CX", "CY",
        "DM", "EG", "FJ", "FK", "GB", "GD", "GG", "GH", "GI", "GM", "GS", "GY", "HK", "IE", "IL", "IM", "IN", "IO", "IQ",
        "JE", "JM", "JO", "KE", "KI", "KN", "KW", "KY", "LC", "LK", "LS", "MM", "MS", "MT", "MU", "MV", "MW", "MY", "NA",
        "NF", "NG", "NR", "NU", "NZ", "PG", "PK", "PN", "PS", "QA", "SB", "SC", "SD", "SG", "SH", "SL", "SO", "SS", "SZ",
        "TA", "TC", "TK", "TO", "TT", "TV", "TZ", "UG", "VC", "VG", "VU", "WS", "YE", "ZA", "ZM", "ZW",
    )

    fun usesUk(region: String?): Boolean = region != null && region.trim().uppercase() in UK_REGIONS
}
