package dev.guttermonk.openuv.core.source

import dev.guttermonk.openuv.core.DangerWindows
import dev.guttermonk.openuv.core.SourceId
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class MetNoSourceTest {

    private val sydney = ZoneId.of("Australia/Sydney")
    private val request = UvRequest(-33.8688, 151.2093, sydney)
    private val userAgent = "openuv/0.1 (+https://github.com/guttermonk/openuv)"

    private fun source(body: String) =
        MetNoSource(RecordingTransport(body), userAgent, Fixtures.clock)

    @Test
    fun `parses the complete endpoint and flags the data as clear-sky`() = runBlocking {
        val forecast = source(Fixtures.load(Fixtures.MET_NO_SYDNEY)).fetch(request)

        assertEquals(SourceId.MET_NO, forecast.source)
        assertTrue(forecast.clearSkyOnly, "met.no publishes clear-sky UV only")
        assertEquals(sydney, forecast.zone)
    }

    @Test
    fun `entries without a UV field are dropped rather than failing the parse`() = runBlocking {
        val forecast = source(Fixtures.load(Fixtures.MET_NO_SYDNEY)).fetch(request)

        // 91 timeseries entries, 27 of which carry no UV at all once the series thins out
        // past ~3 days. Those are expected gaps, not schema drift.
        assertEquals(64, forecast.points.size)
    }

    @Test
    fun `an identifying User-Agent is sent, as the terms of service require`() = runBlocking {
        val transport = RecordingTransport(Fixtures.load(Fixtures.MET_NO_SYDNEY))
        MetNoSource(transport, userAgent, Fixtures.clock).fetch(request)

        assertEquals(userAgent, transport.headers["User-Agent"])
        val url = assertNotNull(transport.url)
        assertTrue(url.startsWith(MetNoSource.ENDPOINT), url)
        // `compact` omits the UV field entirely, so the endpoint choice is load-bearing.
        assertTrue(url.contains("/complete"), url)
        assertTrue(url.contains("lat=-33.8688"), url)
        assertTrue(url.contains("lon=151.2093"), url)
    }

    @Test
    fun `a blank User-Agent is rejected at construction`() {
        // There is deliberately no default: a generic one would put every caller in
        // violation at once, which is exactly the mistake worth making impossible.
        assertFailsWith<IllegalArgumentException> {
            MetNoSource(RecordingTransport("{}"), "   ", Fixtures.clock)
        }
    }

    @Test
    fun `a User-Agent without contact details is rejected`() {
        // A bare product name is a valid header but a terms-of-service violation: MET asks
        // for a way to reach whoever is responsible for the traffic.
        assertFailsWith<IllegalArgumentException> {
            MetNoSource(RecordingTransport("{}"), "openuv/0.1", Fixtures.clock)
        }
    }

    @Test
    fun `either an address or a URL counts as contact details`() {
        // The app itself sends a repository URL rather than a personal address — it reaches
        // the maintainer, survives an address change, and does not publish an inbox on
        // every request. A per-user email would be worse on all three counts, and would
        // give MET someone unable to change the app's behaviour.
        MetNoSource(RecordingTransport("{}"), "openuv/0.1 maintainer@example.com", Fixtures.clock)
        MetNoSource(RecordingTransport("{}"), "openuv/0.1 (+https://example.com/repo)", Fixtures.clock)
    }

    @Test
    fun `an afternoon fetch reports a clipped start instead of inventing one`() = runBlocking {
        val forecast = source(Fixtures.load(Fixtures.MET_NO_SYDNEY)).fetch(request)
        val window = assertNotNull(DangerWindows.compute(forecast, LocalDate.of(2026, 12, 6)))

        // The series begins at 14:00 Sydney time, already at 10.6 — the morning simply is
        // not in the payload and there is no history endpoint to backfill it.
        assertEquals(LocalTime.of(14, 0), window.start.toLocalTime())
        assertTrue(window.startClipped, "the real start is earlier than the data goes")
        assertFalse(window.bounded)

        // The end is a genuine crossing, between 5.1 at 16:00 and 2.6 at 17:00.
        assertEquals(
            LocalTime.of(16, 50, 24),
            window.end.toLocalTime().truncatedTo(ChronoUnit.SECONDS),
        )
        assertFalse(window.endClipped)

        // The peak sits on the first sample, so no parabolic refinement is possible.
        assertEquals(10.6, window.peak, 1e-9)
        assertEquals(LocalTime.of(14, 0), window.peakAt.toLocalTime())

        assertEquals(14, window.compactStartHour)
        assertEquals(17, window.compactEndHour)
    }

    @Test
    fun `a full day of met-no data is not reported as clipped`() = runBlocking {
        val forecast = source(Fixtures.load(Fixtures.MET_NO_SYDNEY)).fetch(request)

        // Tomorrow is covered from midnight onward, so the clipping flag must not be a
        // blanket property of the source — only of the day that lost its morning.
        val window = assertNotNull(DangerWindows.compute(forecast, LocalDate.of(2026, 12, 7)))
        assertTrue(window.bounded, "a day with full coverage should not be clipped")
    }

    @Test
    fun `a missing properties block is malformed`() = runBlocking {
        val failure = assertFailsWith<UvSourceException> { source("""{"type":"Feature"}""").fetch(request) }
        assertEquals(UvSourceException.Kind.MALFORMED, failure.kind)
    }

    @Test
    fun `a timeseries with no UV anywhere reports NO_DATA`() = runBlocking {
        val body = """
            {"properties":{"timeseries":[
              {"time":"2026-12-06T03:00:00Z","data":{"instant":{"details":{"air_temperature":21.3}}}}]}}
        """.trimIndent()

        val failure = assertFailsWith<UvSourceException> { source(body).fetch(request) }
        assertEquals(UvSourceException.Kind.NO_DATA, failure.kind)
        assertEquals(SourceId.MET_NO, failure.source)
    }
}
