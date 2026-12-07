package dev.guttermonk.openuv.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RefreshScheduleTest {

    @Test
    fun `no wake is ever scheduled past the next local midnight`() {
        // Everything on the face is labelled "today". A widget that last drew in the
        // evening would otherwise go on calling yesterday's window today until something
        // happened to wake it — staleness the face cannot mark, because the reading really
        // is recent. It is the date that moved.
        //
        // Swept across the day rather than probed at one hour: the cap has to hold for
        // every shape the schedule can arrive at, not just the one it takes at 9pm.
        val midnight = dayStart.plus(Duration.ofDays(1))

        (0..23).forEach { hour ->
            val at = dayStart.plus(Duration.ofHours(hour.toLong()))
            val wake = at.plus(RefreshSchedule.next(forecast(), at))

            // The floor still applies: close enough to midnight, the day rolls over a
            // quarter of an hour late rather than the widget waking twice in a minute.
            val latest = maxOf(
                midnight.plus(RefreshSchedule.MIDNIGHT_MARGIN),
                at.plus(RefreshSchedule.MIN),
            )

            assertTrue(!wake.isAfter(latest), "at $hour:00 it woke at ${wake.atZone(sydney)}")
        }
    }

    @Test
    fun `the wake lands after midnight rather than on it`() {
        // A wake aimed at midnight exactly can land a moment before it on a drifting
        // clock, and would then recompute the day it was meant to leave behind.
        val evening = dayStart.plus(Duration.ofHours(23))

        val wake = evening.plus(RefreshSchedule.next(forecast(), evening))
        val midnight = dayStart.plus(Duration.ofDays(1))

        assertTrue(wake.isAfter(midnight), "woke at ${wake.atZone(sydney)}")
    }

    @Test
    fun `the midnight cap never shortens a wake already due sooner`() {
        // Inside the window the cadence is what matters, and midnight is hours away.
        val midday = dayStart.plus(Duration.ofHours(12))

        assertEquals(RefreshSchedule.IN_WINDOW, RefreshSchedule.next(forecast(), midday))
    }

    @Test
    fun `a wake just before midnight still respects the floor`() {
        // Two minutes to midnight is less than the minimum delay, and refreshing that
        // often spends battery redrawing the same number. The floor wins; the day rolls
        // over a quarter of an hour late, which nothing on the face can tell.
        val nearly = dayStart.plus(Duration.ofHours(23)).plus(Duration.ofMinutes(58))

        assertEquals(RefreshSchedule.MIN, RefreshSchedule.next(forecast(), nearly))
    }

    private val sydney = ZoneId.of("Australia/Sydney")
    private val dayStart: Instant = LocalDate.of(2026, 12, 6).atStartOfDay(sydney).toInstant()

    /** Real Open-Meteo output for Sydney: window 08:34 to 17:58, peaking 9.35 at 13:00. */
    private val curve = listOf(
        0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.60, 1.95, 3.80, 5.80, 7.50,
        8.75, 9.35, 9.15, 8.30, 6.80, 4.95, 2.95, 1.25, 0.20, 0.0, 0.0, 0.0,
    )

    private fun forecast(days: Int = 3, uv: List<Double> = curve): UvForecast {
        val series = List(days) { uv }.flatten()
        return UvForecast.of(
            points = series.mapIndexed { i, value ->
                UvPoint(dayStart.plus(Duration.ofHours(i.toLong())), value)
            },
            source = SourceId.OPEN_METEO,
            fetchedAt = dayStart,
            zone = sydney,
        )
    }

    private fun at(hour: Long, minute: Long = 0): Instant =
        dayStart.plus(Duration.ofHours(hour)).plus(Duration.ofMinutes(minute))

    @Test
    fun `inside the danger window it refreshes often`() {
        val forecast = forecast()

        assertEquals(RefreshSchedule.IN_WINDOW, RefreshSchedule.next(forecast, at(9)))
        assertEquals(RefreshSchedule.IN_WINDOW, RefreshSchedule.next(forecast, at(13)))
        assertEquals(RefreshSchedule.IN_WINDOW, RefreshSchedule.next(forecast, at(17, 30)))
    }

    @Test
    fun `overnight it sleeps, but never past the staleness threshold`() {
        // 02:00, with the window opening at 08:34: sleeping right through would be cheaper,
        // and would also hand the user a dimmed amber widget at breakfast.
        val delay = RefreshSchedule.next(forecast(), at(2))

        assertEquals(RefreshSchedule.MAX, delay)
        assertTrue(
            delay < UvRepository.DEFAULT_STALE_AFTER,
            "a scheduled sleep must not itself age the forecast into STALE",
        )
    }

    @Test
    fun `shortly before the window it wakes just ahead of the start`() {
        val forecast = forecast()
        val delay = RefreshSchedule.next(forecast, at(7))

        // The window opens at the interpolated 08:34:03, so the lead-in target carries
        // those seconds too — asserting a round 74 minutes would be asserting the wrong
        // thing. What matters is that the wake lands exactly LEAD_IN before the start.
        val window = assertNotNull(DangerWindows.compute(forecast, LocalDate.of(2026, 12, 6)))
        val expected = Duration.between(
            at(7),
            window.start.toInstant().minus(RefreshSchedule.LEAD_IN),
        )

        assertEquals(expected, delay)
        assertEquals(74L, delay.toMinutes())
    }

    @Test
    fun `inside the lead-in it falls back to the floor`() {
        // 08:20 is already past the 08:14 target; sleeping further would be pointless.
        assertEquals(RefreshSchedule.MIN, RefreshSchedule.next(forecast(), at(8, 20)))
        assertEquals(RefreshSchedule.MIN, RefreshSchedule.next(forecast(), at(8, 30)))
    }

    @Test
    fun `after the window closes it aims at tomorrow's`() {
        // 18:30 today, tomorrow's window opens at 08:34, so the gap is capped.
        val delay = RefreshSchedule.next(forecast(), at(18, 30))

        assertEquals(RefreshSchedule.MAX, delay)
    }

    @Test
    fun `a winter forecast with no window anywhere in range sleeps the maximum`() {
        val flat = List(24) { 1.0 }

        assertEquals(RefreshSchedule.MAX, RefreshSchedule.next(forecast(uv = flat), at(12)))
    }

    @Test
    fun `a forecast that no longer reaches the present retries soon`() {
        // One day of data, asked about two days later: the cache cannot answer for now.
        val stale = forecast(days = 1)

        assertEquals(RefreshSchedule.RETRY, RefreshSchedule.next(stale, at(48)))
    }

    @Test
    fun `every delay across a whole day stays within bounds`() {
        // Walking the day in ten-minute steps catches any branch that forgets to clamp —
        // a zero or negative delay would turn the chain into a refresh loop.
        val forecast = forecast()

        for (step in 0 until 24 * 6) {
            val now = at(0, step * 10L)
            val delay = RefreshSchedule.next(forecast, now)

            assertTrue(delay >= RefreshSchedule.MIN, "at $now the delay was $delay")
            assertTrue(delay <= RefreshSchedule.MAX, "at $now the delay was $delay")
            assertTrue(!delay.isZero && !delay.isNegative, "at $now the delay was $delay")
        }
    }

    @Test
    fun `a higher threshold narrows the window and lengthens the sleep`() {
        val forecast = forecast()

        // At UV 3 the window is open at 09:00; at UV 8 it does not open until past 11:00.
        assertEquals(RefreshSchedule.IN_WINDOW, RefreshSchedule.next(forecast, at(9), threshold = 3.0))
        assertTrue(
            RefreshSchedule.next(forecast, at(9), threshold = 8.0) > RefreshSchedule.IN_WINDOW,
        )
    }

    @Test
    fun `the ceiling is derived from the staleness threshold, not picked independently`() {
        // If DEFAULT_STALE_AFTER is ever retuned, MAX must follow it rather than silently
        // drifting past it and reintroducing the amber-at-breakfast problem.
        assertTrue(RefreshSchedule.MAX < UvRepository.DEFAULT_STALE_AFTER)
        assertEquals(
            UvRepository.DEFAULT_STALE_AFTER.minusMinutes(30),
            RefreshSchedule.MAX,
        )
    }
}
