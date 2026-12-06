package dev.guttermonk.uvwidget.core

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ModelTest {

    private val epoch: Instant = Instant.parse("2026-06-21T00:00:00Z")
    private val utc: ZoneId = ZoneId.of("UTC")

    private fun at(hours: Long): Instant = epoch.plus(Duration.ofHours(hours))

    @Test
    fun `of sorts and de-duplicates samples`() {
        // currentuvindex returns `now` separately from `forecast`, so the adapter can
        // easily hand over an out-of-order list with a duplicated hour.
        val forecast = UvForecast.of(
            points = listOf(
                UvPoint(at(3), 5.0),
                UvPoint(at(1), 1.0),
                UvPoint(at(3), 5.0),
                UvPoint(at(2), 3.0),
            ),
            source = SourceId.CURRENT_UV_INDEX,
            fetchedAt = epoch,
            zone = utc,
        )

        assertEquals(listOf(at(1), at(2), at(3)), forecast.points.map { it.time })
    }

    @Test
    fun `the constructor rejects an unsorted series`() {
        // The window math walks consecutive pairs, so ordering is an invariant, not a hint.
        assertFailsWith<IllegalArgumentException> {
            UvForecast(
                points = listOf(UvPoint(at(2), 3.0), UvPoint(at(1), 1.0)),
                source = SourceId.OPEN_METEO,
                fetchedAt = epoch,
                zone = utc,
            )
        }
    }

    @Test
    fun `only met-no is flagged clear-sky`() {
        // MET Norway exposes ultraviolet_index_clear_sky only, which ignores cloud cover.
        assertTrue(SourceId.MET_NO.clearSkyOnly)
        assertFalse(SourceId.OPEN_METEO.clearSkyOnly)
        assertFalse(SourceId.CURRENT_UV_INDEX.clearSkyOnly)
    }

    @Test
    fun `bands follow the WHO boundaries`() {
        assertEquals(UvBand.LOW, UvBand.of(0.0))
        assertEquals(UvBand.LOW, UvBand.of(2.9))
        assertEquals(UvBand.MODERATE, UvBand.of(3.0))
        assertEquals(UvBand.MODERATE, UvBand.of(5.9))
        assertEquals(UvBand.HIGH, UvBand.of(6.0))
        assertEquals(UvBand.HIGH, UvBand.of(7.9))
        assertEquals(UvBand.VERY_HIGH, UvBand.of(8.0))
        assertEquals(UvBand.VERY_HIGH, UvBand.of(10.9))
        assertEquals(UvBand.EXTREME, UvBand.of(11.0))
        assertEquals(UvBand.EXTREME, UvBand.of(15.0))
    }
}
