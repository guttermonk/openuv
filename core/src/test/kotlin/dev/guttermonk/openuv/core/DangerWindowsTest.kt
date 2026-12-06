package dev.guttermonk.openuv.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DangerWindowsTest {

    private val denver: ZoneId = ZoneId.of("America/Denver")
    private val midsummer: LocalDate = LocalDate.of(2026, 6, 21)

    /**
     * Builds an hourly forecast whose first sample sits at local midnight on [date].
     *
     * Samples are spaced in absolute time, exactly as the real upstream grids are — so on a
     * DST day the local hour of sample `i` is deliberately not `i`.
     */
    private fun hourly(
        uv: List<Double>,
        date: LocalDate = midsummer,
        zone: ZoneId = denver,
        stepMinutes: Long = 60,
    ): UvForecast {
        val base = date.atStartOfDay(zone).toInstant()
        return UvForecast.of(
            points = uv.mapIndexed { i, value ->
                UvPoint(base.plus(Duration.ofMinutes(stepMinutes * i)), value)
            },
            source = SourceId.OPEN_METEO,
            fetchedAt = base,
            zone = zone,
        )
    }

    /** A clean symmetric day peaking at 9.0 at noon, crossing 3.0 at 08:30 and 15:30. */
    private val symmetricDay = listOf(
        0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
        2.0, 4.0, 6.0, 8.0, 9.0, 8.0, 6.0, 4.0, 2.0,
        0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
    )

    private fun localTime(forecast: UvForecast, instant: Instant): LocalTime =
        instant.atZone(forecast.zone).toLocalTime()

    @Test
    fun `winter day that never reaches the threshold has no window`() {
        // Real Open-Meteo output for Denver on 2026-12-05 — peaks at 2.25.
        val forecast = hourly(
            date = LocalDate.of(2026, 12, 5),
            uv = listOf(
                0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                0.15, 0.90, 1.60, 2.25, 1.95, 1.45, 2.15, 1.30, 0.35,
                0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
            ),
        )

        assertNull(DangerWindows.compute(forecast, LocalDate.of(2026, 12, 5)))
    }

    @Test
    fun `crossings are interpolated between hourly samples`() {
        val forecast = hourly(symmetricDay)
        val window = assertNotNull(DangerWindows.compute(forecast, midsummer))

        // 08:00 is 2.0 and 09:00 is 4.0, so UV 3.0 is reached halfway between them.
        assertEquals(LocalTime.of(8, 30), window.start.toLocalTime())
        assertEquals(LocalTime.of(15, 30), window.end.toLocalTime())
    }

    @Test
    fun `peak and time-weighted average are computed over the window`() {
        val forecast = hourly(symmetricDay)
        val window = assertNotNull(DangerWindows.compute(forecast, midsummer))

        // Neighbours are symmetric (8.0, 9.0, 8.0) so the parabola adds no offset.
        assertEquals(9.0, window.peak, 1e-9)
        assertEquals(LocalTime.NOON, window.peakAt.toLocalTime())

        // Trapezoids over 08:30..15:30 total 44.5 UV-hours across 7.0 hours.
        assertEquals(44.5 / 7.0, window.average, 1e-9)
        assertTrue(window.average > window.threshold)
        assertTrue(window.average < window.peak)
    }

    @Test
    fun `the peak is the measured maximum and never more`() {
        // Interpolating a higher peak than any sample puts it on a different curve from
        // the window, which reads the samples linearly. The two could then straddle a
        // threshold — the face reporting a peak above it beside "safe all day".
        val curve = listOf(
            0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
            1.0, 3.0, 5.0, 6.5, 7.0, 8.0, 7.6, 5.0, 2.0,
            0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
        )
        val window = assertNotNull(DangerWindows.compute(hourly(curve), midsummer))

        assertEquals(8.0, window.peak, 1e-9)
        assertEquals(LocalTime.of(13, 0), window.peakAt.toLocalTime())
    }

    @Test
    fun `a peak reaching the threshold always comes with a window`() {
        // The contract the widget depends on: "peak 2.2" and "safe all day" must never
        // appear together. A fitted peak broke this for shoulders like (0.0, 1.95, 1.90),
        // which interpolated to 2.18 while no sample reached a threshold of 2.0.
        val shapes = listOf(
            listOf(0.0, 1.95, 1.90),
            listOf(0.0, 2.20, 0.10),
            listOf(1.90, 1.95, 0.00),
            listOf(0.0, 0.3, 1.1, 1.70, 1.95, 1.30, 0.6, 0.2),
            listOf(2.1, 2.1, 2.1),
            symmetricDay,
        )

        for (shape in shapes) {
            val padded = shape + List((24 - shape.size).coerceAtLeast(0)) { 0.0 }
            val forecast = hourly(padded.take(24))
            val peak = assertNotNull(DangerWindows.dayPeak(forecast, midsummer))

            // Step across thresholds either side of the peak.
            for (step in 1..40) {
                val threshold = step * 0.25
                val window = DangerWindows.compute(forecast, midsummer, threshold)
                if (peak >= threshold) {
                    assertNotNull(window, "peak $peak >= $threshold but no window: $shape")
                } else {
                    assertNull(window, "peak $peak < $threshold but a window appeared: $shape")
                }
            }
        }
    }

    @Test
    fun `a flat-topped curve is not refined into a higher peak`() {
        // Two adjacent samples sharing the maximum is a plateau, not a peak. Fitting a
        // parabola through the edge of one overshoots — 4.0 became 4.5 — which would
        // overstate the day's exposure and could even push it into the next WHO band.
        val plateau = listOf(
            0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
            0.0, 4.0, 4.0, 4.0, 4.0, 4.0, 4.0, 4.0, 0.0,
            0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
        )
        val window = assertNotNull(DangerWindows.compute(hourly(plateau), midsummer))

        assertEquals(4.0, window.peak, 1e-9)
    }

    @Test
    fun `the day's peak is reported even with no window`() {
        // Below the threshold there is no window, but the day still has a maximum — and
        // that number is all the widget can say about such a day.
        val quiet = List(24) { if (it in 9..15) 2.1 else 0.0 }
        val forecast = hourly(quiet)

        assertNull(DangerWindows.compute(forecast, midsummer))
        assertEquals(2.1, assertNotNull(DangerWindows.dayPeak(forecast, midsummer)), 1e-9)
    }

    @Test
    fun `the day's peak matches the window's peak when there is one`() {
        val forecast = hourly(symmetricDay)
        val window = assertNotNull(DangerWindows.compute(forecast, midsummer))

        assertEquals(
            window.peak,
            assertNotNull(DangerWindows.dayPeak(forecast, midsummer)),
            1e-9,
        )
    }

    @Test
    fun `midday cloud dip does not split the window`() {
        val clouded = symmetricDay.toMutableList().apply { this[12] = 1.0 }
        val forecast = hourly(clouded)
        val window = assertNotNull(DangerWindows.compute(forecast, midsummer))

        // The envelope is unchanged: an hour of cloud at noon is not an hour of safety.
        assertEquals(LocalTime.of(8, 30), window.start.toLocalTime())
        assertEquals(LocalTime.of(15, 30), window.end.toLocalTime())

        val clear = assertNotNull(DangerWindows.compute(hourly(symmetricDay), midsummer))
        assertTrue(
            window.average < clear.average,
            "the dip should pull the average down (${window.average} vs ${clear.average})",
        )
    }

    @Test
    fun `window already above the threshold at midnight is clipped to the day`() {
        // Arctic midsummer: UV is still above 3.0 as the local day begins.
        val forecast = hourly(
            zone = ZoneId.of("Europe/Oslo"),
            uv = listOf(
                4.0, 3.5, 3.2, 3.4, 4.0, 5.0, 6.0, 7.0,
                8.0, 8.5, 9.0, 9.0, 8.5, 8.0, 7.0, 6.0, 5.0, 4.0, 3.5,
                2.0, 1.0, 0.5, 0.0, 0.0,
            ),
        )
        val window = assertNotNull(DangerWindows.compute(forecast, midsummer))

        assertEquals(LocalTime.MIDNIGHT, window.start.toLocalTime())
        assertEquals(midsummer, window.start.toLocalDate())
        // 18:00 is 3.5 and 19:00 is 2.0, so 3.0 is crossed a third of the way along.
        assertEquals(LocalTime.of(18, 20), window.end.toLocalTime())
    }

    @Test
    fun `spring-forward day is 23 local hours long`() {
        // DST starts 2026-03-08 at 02:00 in Denver, so local 02:xx does not exist.
        val dstDay = LocalDate.of(2026, 3, 8)
        val uv = MutableList(23) { 0.0 }
        uv[9] = 2.0
        uv[10] = 4.0
        uv[11] = 2.0
        val forecast = hourly(uv, date = dstDay)

        val window = assertNotNull(DangerWindows.compute(forecast, dstDay))

        // Sample 10 is ten absolute hours after local midnight, which is 11:00 local
        // because an hour was skipped — the crossings shift with it.
        assertEquals(LocalTime.of(10, 30), window.start.toLocalTime())
        assertEquals(LocalTime.of(11, 0), window.peakAt.toLocalTime())
        assertEquals(LocalTime.of(11, 30), window.end.toLocalTime())
        assertEquals(4.0, window.peak, 1e-9)
    }

    @Test
    fun `fall-back day is 25 local hours long`() {
        // DST ends 2026-11-01 at 02:00 in Denver; 01:xx local happens twice.
        val dstDay = LocalDate.of(2026, 11, 1)
        val uv = MutableList(25) { 0.0 }
        uv[12] = 2.0
        uv[13] = 4.0
        uv[14] = 2.0
        val forecast = hourly(uv, date = dstDay)

        val window = assertNotNull(DangerWindows.compute(forecast, dstDay))

        // Thirteen absolute hours past local midnight is 12:00 local, the repeated hour
        // having absorbed one. A fixed +24h day span would have mis-sliced this.
        assertEquals(LocalTime.of(12, 0), window.peakAt.toLocalTime())
        assertEquals(dstDay, window.end.toLocalDate())
        assertEquals(Duration.ofHours(1), Duration.between(window.start, window.end))
    }

    @Test
    fun `uneven cadence suppresses peak refinement rather than inventing precision`() {
        // MET Norway drops from hourly to 6-hourly after about three days.
        val base = midsummer.atStartOfDay(denver).toInstant()
        val forecast = UvForecast.of(
            points = listOf(
                UvPoint(base.plus(Duration.ofHours(6)), 1.0),
                UvPoint(base.plus(Duration.ofHours(12)), 8.0),
                UvPoint(base.plus(Duration.ofHours(13)), 6.0),
                UvPoint(base.plus(Duration.ofHours(19)), 0.0),
            ),
            source = SourceId.MET_NO,
            fetchedAt = base,
            zone = denver,
        )

        val window = assertNotNull(DangerWindows.compute(forecast, midsummer))

        // Spacing around the maximum is 6h then 1h, so the raw sample stands.
        assertEquals(8.0, window.peak, 1e-9)
        assertEquals(LocalTime.NOON, window.peakAt.toLocalTime())
    }

    @Test
    fun `compact hours round outward for the 1x1 widget`() {
        val forecast = hourly(symmetricDay)
        val window = assertNotNull(DangerWindows.compute(forecast, midsummer))

        // 08:30 floors to 8; 15:30 ceilings to 16. Never report a shorter window.
        assertEquals(8, window.compactStartHour)
        assertEquals(16, window.compactEndHour)
    }

    @Test
    fun `compact end hour does not round a time already on the hour`() {
        // 15:00 is exactly 3.0, so the window ends on the sample with no interpolation.
        val onTheHour = listOf(
            0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
            3.0, 5.0, 7.0, 8.0, 9.0, 8.0, 6.0, 3.0, 1.0,
            0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
        )
        val window = assertNotNull(DangerWindows.compute(hourly(onTheHour), midsummer))

        assertEquals(LocalTime.of(8, 0), window.start.toLocalTime())
        assertEquals(LocalTime.of(15, 0), window.end.toLocalTime())
        assertEquals(8, window.compactStartHour)
        assertEquals(15, window.compactEndHour)
    }

    @Test
    fun `forDisplay rolls to tomorrow once today's window has ended`() {
        val tomorrow = midsummer.plusDays(1)
        val twoDays = symmetricDay + symmetricDay
        val forecast = hourly(twoDays)

        val evening = midsummer.atTime(20, 0).atZone(denver).toInstant()
        val shown = assertNotNull(DangerWindows.forDisplay(forecast, evening))

        assertEquals(tomorrow, shown.date)
        assertEquals(LocalTime.of(8, 30), shown.value.start.toLocalTime())
    }

    @Test
    fun `forDisplay keeps today's window while it is still open`() {
        val forecast = hourly(symmetricDay + symmetricDay)
        val noon = midsummer.atTime(12, 0).atZone(denver).toInstant()

        val shown = assertNotNull(DangerWindows.forDisplay(forecast, noon))

        assertEquals(midsummer, shown.date)
        assertTrue(shown.value.isOpenAt(noon.atZone(denver)))
    }

    @Test
    fun `forDisplay returns null when no day in range crosses the threshold`() {
        val forecast = hourly(List(48) { 1.0 }, date = LocalDate.of(2026, 12, 5))
        val morning = LocalDate.of(2026, 12, 5).atTime(9, 0).atZone(denver).toInstant()

        assertNull(DangerWindows.forDisplay(forecast, morning))
    }

    @Test
    fun `uvAt interpolates inside the grid and refuses to extrapolate`() {
        val forecast = hourly(symmetricDay)
        val base = midsummer.atStartOfDay(denver).toInstant()

        assertEquals(5.0, DangerWindows.uvAt(forecast, base.plus(Duration.ofMinutes(570)))!!, 1e-9)
        assertEquals(9.0, DangerWindows.uvAt(forecast, base.plus(Duration.ofHours(12)))!!, 1e-9)
        assertNull(DangerWindows.uvAt(forecast, base.minus(Duration.ofHours(1))))
        assertNull(DangerWindows.uvAt(forecast, base.plus(Duration.ofHours(25))))
    }

    @Test
    fun `a non-positive threshold is rejected`() {
        val forecast = hourly(symmetricDay)
        assertFailsWith<IllegalArgumentException> {
            DangerWindows.compute(forecast, midsummer, threshold = 0.0)
        }
    }
}
