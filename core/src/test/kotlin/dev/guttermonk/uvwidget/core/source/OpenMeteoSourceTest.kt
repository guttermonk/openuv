package dev.guttermonk.uvwidget.core.source

import dev.guttermonk.uvwidget.core.DangerWindows
import dev.guttermonk.uvwidget.core.SourceId
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class OpenMeteoSourceTest {

    private val sydney = ZoneId.of("Australia/Sydney")
    private val denver = ZoneId.of("America/Denver")

    // Deliberately wrong zone: the response's own timezone should win over it.
    private val sydneyRequest = UvRequest(-33.8688, 151.2093, ZoneOffset.UTC)

    private fun source(body: String) = OpenMeteoSource(RecordingTransport(body), Fixtures.clock)

    @Test
    fun `parses the zone the API reports rather than the requested one`() = runBlocking {
        val forecast = source(Fixtures.load(Fixtures.OPEN_METEO_SYDNEY)).fetch(sydneyRequest)

        assertEquals(sydney, forecast.zone)
        assertEquals(SourceId.OPEN_METEO, forecast.source)
        assertEquals(Fixtures.capturedAt, forecast.fetchedAt)
        assertFalse(forecast.clearSkyOnly)
    }

    @Test
    fun `the hourly grid begins at local midnight, covering the whole day`() = runBlocking {
        val forecast = source(Fixtures.load(Fixtures.OPEN_METEO_SYDNEY)).fetch(sydneyRequest)

        // 3 days x 24 hours. Starting at local midnight is the property that lets an
        // afternoon refresh still report when the window opened.
        assertEquals(72, forecast.points.size)
        assertEquals(
            LocalTime.MIDNIGHT,
            forecast.points.first().time.atZone(sydney).toLocalTime(),
        )
        assertEquals(
            LocalDate.of(2026, 12, 6),
            forecast.points.first().time.atZone(sydney).toLocalDate(),
        )
    }

    @Test
    fun `real Sydney forecast yields the expected window`() = runBlocking {
        val forecast = source(Fixtures.load(Fixtures.OPEN_METEO_SYDNEY)).fetch(sydneyRequest)
        val window = assertNotNull(DangerWindows.compute(forecast, LocalDate.of(2026, 12, 6)))

        // 08:00 reads 1.95 and 09:00 reads 3.80, so 3.0 falls 56.8% along.
        assertEquals(
            LocalTime.of(8, 34, 3),
            window.start.toLocalTime().truncatedTo(ChronoUnit.SECONDS),
        )
        // 17:00 reads 4.95 and 18:00 reads 2.95 — 97.5% along, landing exactly on 17:58:30.
        assertEquals(LocalTime.of(17, 58, 30), window.end.toLocalTime())

        // Samples peak at 9.35 at 13:00; the parabola through 8.75/9.35/9.15 nudges the
        // real maximum a quarter-hour later and slightly higher.
        assertEquals(9.375, window.peak, 1e-6)
        assertEquals(LocalTime.of(13, 15), window.peakAt.toLocalTime())

        assertEquals(6.949, window.average, 0.01)
        assertEquals(8, window.compactStartHour)
        assertEquals(18, window.compactEndHour)
        assertTrue(window.bounded, "a full local day of data should not be clipped")
    }

    @Test
    fun `Denver in December never crosses the threshold`() = runBlocking {
        val forecast =
            source(Fixtures.load(Fixtures.OPEN_METEO_DENVER_WINTER))
                .fetch(UvRequest(39.74, -104.99, denver))

        assertEquals(denver, forecast.zone)
        assertNull(DangerWindows.compute(forecast, LocalDate.of(2026, 12, 5)))
    }

    @Test
    fun `the request asks for the fields the parser depends on`() = runBlocking {
        val transport = RecordingTransport(Fixtures.load(Fixtures.OPEN_METEO_SYDNEY))
        OpenMeteoSource(transport, Fixtures.clock).fetch(sydneyRequest)

        val url = assertNotNull(transport.url)
        assertTrue(url.startsWith(OpenMeteoSource.ENDPOINT), url)
        assertTrue(url.contains("hourly=uv_index,uv_index_clear_sky"), url)
        assertTrue(url.contains("timezone=auto"), url)
        assertTrue(url.contains("forecast_days=3"), url)
        assertTrue(transport.headers.isEmpty(), "Open-Meteo needs no headers")
    }

    @Test
    fun `coordinates use a dot even under a comma-decimal locale`() {
        // String.format without Locale.ROOT emits "latitude=-33,8688" under de_DE, which
        // Open-Meteo rejects. Device locale must not be able to break the URL.
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val transport = RecordingTransport(Fixtures.load(Fixtures.OPEN_METEO_SYDNEY))
            runBlocking { OpenMeteoSource(transport, Fixtures.clock).fetch(sydneyRequest) }

            val url = assertNotNull(transport.url)
            assertTrue(url.contains("latitude=-33.8688"), url)
            assertTrue(url.contains("longitude=151.2093"), url)
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun `a missing uv_index is malformed rather than silently clear-sky`() = runBlocking {
        // Substituting uv_index_clear_sky here would file clear-sky numbers under a source
        // the app labels cloud-adjusted — the exact confusion clearSkyOnly exists to stop.
        val body = """
            {"timezone":"Australia/Sydney","hourly":{
              "time":["2026-12-06T00:00"],"uv_index_clear_sky":[5.0]}}
        """.trimIndent()

        val failure = assertFailsWith<UvSourceException> { source(body).fetch(sydneyRequest) }
        assertEquals(UvSourceException.Kind.MALFORMED, failure.kind)
    }

    @Test
    fun `mismatched array lengths are malformed`() = runBlocking {
        val body = """
            {"timezone":"Australia/Sydney","hourly":{
              "time":["2026-12-06T00:00","2026-12-06T01:00"],"uv_index":[1.0]}}
        """.trimIndent()

        val failure = assertFailsWith<UvSourceException> { source(body).fetch(sydneyRequest) }
        assertEquals(UvSourceException.Kind.MALFORMED, failure.kind)
    }

    @Test
    fun `null hourly values are dropped, not treated as zero`() = runBlocking {
        // A null means "no value for this hour". Reading it as 0.0 would invent a cloud
        // dip and could split or shorten a window.
        val body = """
            {"timezone":"Australia/Sydney","hourly":{
              "time":["2026-12-06T00:00","2026-12-06T01:00","2026-12-06T02:00"],
              "uv_index":[1.0,null,3.0]}}
        """.trimIndent()

        val forecast = source(body).fetch(sydneyRequest)

        assertEquals(listOf(1.0, 3.0), forecast.points.map { it.uv })
    }

    @Test
    fun `a well-formed response with no usable samples reports NO_DATA`() = runBlocking {
        val body = """
            {"timezone":"Australia/Sydney","hourly":{"time":["2026-12-06T00:00"],"uv_index":[null]}}
        """.trimIndent()

        val failure = assertFailsWith<UvSourceException> { source(body).fetch(sydneyRequest) }
        assertEquals(UvSourceException.Kind.NO_DATA, failure.kind)
    }

    @Test
    fun `garbage is malformed, not a crash`() = runBlocking {
        val failure = assertFailsWith<UvSourceException> { source("<html>502</html>").fetch(sydneyRequest) }
        assertEquals(UvSourceException.Kind.MALFORMED, failure.kind)
    }

    @Test
    fun `a transport failure is classified as TRANSPORT`() = runBlocking {
        val source = OpenMeteoSource(FailingTransport(IOException("no route")), Fixtures.clock)

        val failure = assertFailsWith<UvSourceException> { source.fetch(sydneyRequest) }
        assertEquals(UvSourceException.Kind.TRANSPORT, failure.kind)
        assertEquals(SourceId.OPEN_METEO, failure.source)
        assertTrue(failure.cause is IOException)
    }

    @Test
    fun `cancellation propagates instead of being reported as a dead source`() = runBlocking {
        // Swallowing this would turn a cancelled refresh into a false "upstream is down"
        // verdict and demote a perfectly healthy source in the fallback chain.
        val source = OpenMeteoSource(
            FailingTransport(CancellationException("widget refresh cancelled")),
            Fixtures.clock,
        )

        assertFailsWith<CancellationException> { source.fetch(sydneyRequest) }
        Unit
    }
}
