package dev.guttermonk.uvwidget.core.source

import dev.guttermonk.uvwidget.core.DangerWindows
import dev.guttermonk.uvwidget.core.SourceId
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class CurrentUvIndexSourceTest {

    private val sydney = ZoneId.of("Australia/Sydney")
    private val request = UvRequest(-33.8688, 151.2093, sydney)

    private fun source(body: String) = CurrentUvIndexSource(RecordingTransport(body), Fixtures.clock)

    @Test
    fun `history, now and forecast are merged into one series`() = runBlocking {
        val forecast = source(Fixtures.load(Fixtures.CURRENT_UV_INDEX_SYDNEY)).fetch(request)

        // 14 history + 1 now + 105 forecast.
        assertEquals(120, forecast.points.size)
        assertEquals(SourceId.CURRENT_UV_INDEX, forecast.source)
        assertFalse(forecast.clearSkyOnly)
        // No timezone in the response, so the request's zone is authoritative.
        assertEquals(sydney, forecast.zone)
    }

    @Test
    fun `merging history is what lets an afternoon fetch see the morning`() = runBlocking {
        val forecast = source(Fixtures.load(Fixtures.CURRENT_UV_INDEX_SYDNEY)).fetch(request)

        // Captured at 14:00 Sydney time: `forecast` alone would have begun at 15:00 and the
        // window's start would have been reported hours late. History reaches back to local
        // midnight exactly, so the day is fully covered.
        val firstLocal = forecast.points.first().time.atZone(sydney)
        assertEquals(LocalDate.of(2026, 12, 6), firstLocal.toLocalDate())
        assertEquals(LocalTime.MIDNIGHT, firstLocal.toLocalTime())

        val window = assertNotNull(DangerWindows.compute(forecast, LocalDate.of(2026, 12, 6)))
        assertTrue(window.bounded, "the morning is present, so nothing should be clipped")
    }

    @Test
    fun `real Sydney forecast yields the expected window`() = runBlocking {
        val forecast = source(Fixtures.load(Fixtures.CURRENT_UV_INDEX_SYDNEY)).fetch(request)
        val window = assertNotNull(DangerWindows.compute(forecast, LocalDate.of(2026, 12, 6)))

        // 08:00 reads 1.6 and 09:00 reads 3.7, so 3.0 falls two thirds along.
        assertEquals(LocalTime.of(8, 40), window.start.toLocalTime())
        // 17:00 reads 3.3 and 18:00 reads 1.4 — only 15.8% along.
        assertEquals(
            LocalTime.of(17, 9, 28),
            window.end.toLocalTime().truncatedTo(ChronoUnit.SECONDS),
        )

        assertEquals(12.411, window.peak, 0.01)
        assertEquals(LocalTime.of(12, 53, 20), window.peakAt.toLocalTime())
        assertEquals(8.469, window.average, 0.01)
        assertEquals(8, window.compactStartHour)
        assertEquals(18, window.compactEndHour)
    }

    @Test
    fun `an overlapping now entry collapses into the series`() = runBlocking {
        // The captured fixture happens not to overlap, but `now` can coincide with the
        // adjacent history or forecast entry — UvForecast.of must reconcile that.
        val body = """
            {"ok":true,
             "now":{"time":"2026-12-06T03:00:00Z","uvi":11.3},
             "history":[{"time":"2026-12-06T02:00:00Z","uvi":12.4},
                        {"time":"2026-12-06T03:00:00Z","uvi":11.3}],
             "forecast":[{"time":"2026-12-06T03:00:00Z","uvi":11.3},
                         {"time":"2026-12-06T04:00:00Z","uvi":9.1}]}
        """.trimIndent()

        val forecast = source(body).fetch(request)

        assertEquals(3, forecast.points.size)
        assertEquals(listOf(12.4, 11.3, 9.1), forecast.points.map { it.uv })
    }

    @Test
    fun `out-of-order entries are sorted`() = runBlocking {
        val body = """
            {"ok":true,
             "history":[{"time":"2026-12-06T04:00:00Z","uvi":9.1},
                        {"time":"2026-12-06T02:00:00Z","uvi":12.4}],
             "forecast":[{"time":"2026-12-06T03:00:00Z","uvi":11.3}]}
        """.trimIndent()

        val forecast = source(body).fetch(request)

        assertEquals(listOf(12.4, 11.3, 9.1), forecast.points.map { it.uv })
    }

    @Test
    fun `ok false reports NO_DATA`() = runBlocking {
        val failure = assertFailsWith<UvSourceException> {
            source("""{"ok":false}""").fetch(request)
        }
        assertEquals(UvSourceException.Kind.NO_DATA, failure.kind)
        assertEquals(SourceId.CURRENT_UV_INDEX, failure.source)
    }

    @Test
    fun `an empty but successful response reports NO_DATA`() = runBlocking {
        val failure = assertFailsWith<UvSourceException> {
            source("""{"ok":true,"forecast":[],"history":[]}""").fetch(request)
        }
        assertEquals(UvSourceException.Kind.NO_DATA, failure.kind)
    }

    @Test
    fun `the request carries no headers and locale-safe coordinates`() = runBlocking {
        val transport = RecordingTransport(Fixtures.load(Fixtures.CURRENT_UV_INDEX_SYDNEY))
        CurrentUvIndexSource(transport, Fixtures.clock).fetch(request)

        val url = assertNotNull(transport.url)
        assertTrue(url.startsWith(CurrentUvIndexSource.ENDPOINT), url)
        assertTrue(url.contains("latitude=-33.8688"), url)
        assertTrue(url.contains("longitude=151.2093"), url)
    }
}
