package dev.guttermonk.openuv.core

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The tier boundaries are WHO's, and getting one wrong understates sun exposure rather than
 * merely looking wrong — so they are pinned exactly rather than left to the band mapping.
 */
class UvProtectionTest {

    @Test
    fun `below 3 needs no protection`() {
        assertEquals(UvProtection.NONE, UvProtection.of(0.0))
        assertEquals(UvProtection.NONE, UvProtection.of(2.9))
    }

    @Test
    fun `3 through 7 requires protection`() {
        // 3.0 is the boundary the whole app is built around: WHO's "protection required".
        assertEquals(UvProtection.REQUIRED, UvProtection.of(3.0))
        assertEquals(UvProtection.REQUIRED, UvProtection.of(5.9))
        assertEquals(UvProtection.REQUIRED, UvProtection.of(6.0))
        assertEquals(UvProtection.REQUIRED, UvProtection.of(7.9))
    }

    @Test
    fun `8 and above requires extra protection`() {
        assertEquals(UvProtection.EXTRA, UvProtection.of(8.0))
        assertEquals(UvProtection.EXTRA, UvProtection.of(10.9))
        assertEquals(UvProtection.EXTRA, UvProtection.of(11.0))
        assertEquals(UvProtection.EXTRA, UvProtection.of(16.0))
    }

    @Test
    fun `Moderate and High share one tier, Very high and Extreme another`() {
        // Five bands, three tiers. The guidance groups them; splitting them into five
        // distinct recommendations would invent a precision it does not claim.
        assertEquals(UvProtection.of(UvBand.MODERATE), UvProtection.of(UvBand.HIGH))
        assertEquals(UvProtection.of(UvBand.VERY_HIGH), UvProtection.of(UvBand.EXTREME))

        assertEquals(
            3,
            UvBand.entries.map { UvProtection.of(it) }.distinct().size,
            "five bands must collapse to exactly three tiers",
        )
    }

    @Test
    fun `every band maps to a tier`() {
        UvBand.entries.forEach { band ->
            // Exhaustive by construction, but a new band added without revisiting the
            // mapping is exactly the change that would slip through.
            UvProtection.of(band)
        }
    }
}
