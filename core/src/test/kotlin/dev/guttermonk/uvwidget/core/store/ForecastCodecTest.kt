package dev.guttermonk.uvwidget.core.store

import dev.guttermonk.uvwidget.core.DENVER
import dev.guttermonk.uvwidget.core.SYDNEY
import dev.guttermonk.uvwidget.core.SourceId
import dev.guttermonk.uvwidget.core.T0
import dev.guttermonk.uvwidget.core.forecastOf
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ForecastCodecTest {

    private val sydneyZone = ZoneId.of("Australia/Sydney")

    @Test
    fun `a forecast survives a round trip intact`() {
        val original = forecastOf(
            source = SourceId.MET_NO,
            zone = sydneyZone,
            fetchedAt = T0,
            uv = listOf(0.0, 3.5, 9.4, 4.1, 0.0),
        )

        val restored = assertNotNull(
            ForecastCodec.toForecast(
                assertNotNull(ForecastCodec.decode(ForecastCodec.encode(original, SYDNEY))),
            ),
        )

        assertEquals(original.points, restored.points)
        assertEquals(original.source, restored.source)
        assertEquals(original.zone, restored.zone)
        assertEquals(original.fetchedAt, restored.fetchedAt)
        assertTrue(restored.clearSkyOnly, "the clear-sky flag must survive the cache")
    }

    @Test
    fun `the source is stored as its slug, not its enum name`() {
        // Renaming a constant should not orphan every cached forecast on every device.
        val payload = ForecastCodec.encode(forecastOf(source = SourceId.CURRENT_UV_INDEX), SYDNEY)

        assertTrue(payload.contains("\"currentuvindex\""), payload)
        assertTrue(!payload.contains("CURRENT_UV_INDEX"), payload)
    }

    @Test
    fun `the fetched location is stored, not the forecast's zone alone`() {
        val stored = assertNotNull(
            ForecastCodec.decode(ForecastCodec.encode(forecastOf(zone = sydneyZone), SYDNEY)),
        )

        assertEquals(SYDNEY.latitude, stored.latitude, 1e-9)
        assertEquals(SYDNEY.longitude, stored.longitude, 1e-9)
    }

    @Test
    fun `a cache entry matches a small drift but not a different city`() {
        val stored = assertNotNull(
            ForecastCodec.decode(ForecastCodec.encode(forecastOf(zone = sydneyZone), SYDNEY)),
        )

        assertTrue(stored.matches(SYDNEY))
        // Roughly 3 km away — the same weather, and not worth a refetch.
        assertTrue(stored.matches(SYDNEY.copy(latitude = SYDNEY.latitude + 0.03)))
        // Half a degree is about 55 km: a different forecast.
        assertTrue(!stored.matches(SYDNEY.copy(latitude = SYDNEY.latitude + 0.5)))
        assertTrue(!stored.matches(DENVER), "a Denver widget must never render Sydney's cache")
    }

    @Test
    fun `an absent or blank payload decodes to null`() {
        assertNull(ForecastCodec.decode(null))
        assertNull(ForecastCodec.decode(""))
        assertNull(ForecastCodec.decode("   "))
    }

    @Test
    fun `corrupt or truncated JSON decodes to null rather than throwing`() {
        // DataStore writes are atomic, but a half-written file from an older build or a
        // wiped app directory must degrade to "no cache", not crash the widget.
        assertNull(ForecastCodec.decode("not json at all"))
        assertNull(ForecastCodec.decode("""{"version":1,"latitude":"""))
        assertNull(ForecastCodec.decode("""{"version":1}"""))
    }

    @Test
    fun `a payload from another format version is ignored`() {
        val payload = ForecastCodec.encode(forecastOf(), SYDNEY)
            .replace("\"version\":1", "\"version\":2")

        assertNull(ForecastCodec.decode(payload))
    }

    @Test
    fun `mismatched or empty arrays are rejected`() {
        val base = ForecastCodec.encode(forecastOf(uv = listOf(1.0, 2.0, 3.0)), SYDNEY)

        assertNull(
            ForecastCodec.decode(base.replace(Regex("\"values\":\\[[^]]*]"), "\"values\":[1.0]")),
        )
        assertNull(
            ForecastCodec.decode(
                base
                    .replace(Regex("\"times\":\\[[^]]*]"), "\"times\":[]")
                    .replace(Regex("\"values\":\\[[^]]*]"), "\"values\":[]"),
            ),
        )
    }

    @Test
    fun `an unknown source slug or zone yields no forecast`() {
        val payload = ForecastCodec.encode(forecastOf(zone = sydneyZone), SYDNEY)

        val unknownSource = assertNotNull(
            ForecastCodec.decode(payload.replace("\"open-meteo\"", "\"some-retired-api\"")),
        )
        assertNull(ForecastCodec.toForecast(unknownSource))

        val unknownZone = assertNotNull(
            ForecastCodec.decode(payload.replace("Australia/Sydney", "Mars/Olympus_Mons")),
        )
        assertNull(ForecastCodec.toForecast(unknownZone))
    }

    @Test
    fun `an out-of-order stored series is repaired on the way back in`() {
        // UvForecast enforces strict ascending order, so decoding must go through of().
        val payload = ForecastCodec.encode(forecastOf(uv = listOf(1.0, 2.0, 3.0)), SYDNEY)
        // Reversing only the timestamps re-pairs each value with a different instant, so
        // the series arrives descending and has to be sorted on the way back in.
        val scrambled = assertNotNull(ForecastCodec.decode(payload))
            .let { stored -> stored.copy(times = stored.times.reversed()) }

        val restored = assertNotNull(ForecastCodec.toForecast(scrambled))

        assertEquals(listOf(3.0, 2.0, 1.0), restored.points.map { it.uv })
        assertTrue(restored.points.zipWithNext().all { (a, b) -> a.time < b.time })
    }
}
