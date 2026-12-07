package dev.guttermonk.openuv.core

import java.time.Duration
import java.time.Instant

/**
 * When to wake up and refresh next.
 *
 * The shape of the day does the scheduling. Inside the danger window the numbers change
 * fast enough to be worth re-reading often; outside it there is nothing to watch, so rather
 * than ticking along on a fixed cadence the schedule sleeps until shortly before the window
 * opens. A widget showing UV 0 at 3am does not need a fresh forecast — it needs to be
 * correct by breakfast.
 *
 * Pure, so the cadence can be tested across a whole simulated day without a device.
 */
object RefreshSchedule {

    /** While protection is actually needed, and the number is moving. */
    val IN_WINDOW: Duration = Duration.ofMinutes(30)

    /**
     * Floor on any delay. WorkManager will happily accept smaller values for one-time work,
     * but refreshing more often than this spends battery to redraw the same number.
     */
    val MIN: Duration = Duration.ofMinutes(15)

    /** Wake this far ahead of the window opening, so the start time is correct before it matters. */
    val LEAD_IN: Duration = Duration.ofMinutes(20)

    /**
     * Ceiling on any delay, kept under [UvRepository.DEFAULT_STALE_AFTER].
     *
     * This is the one number that is not about battery. Sleeping straight through to dawn
     * would be cheaper, but the forecast would then cross the staleness threshold overnight
     * and the user would be met with a dimmed, amber-footed widget first thing in the
     * morning — reporting a problem that does not exist. Waking a few times a night is the
     * price of the face being trustworthy when it is first looked at.
     */
    val MAX: Duration = UvRepository.DEFAULT_STALE_AFTER.minusMinutes(30)

    /** Used when the cached forecast cannot answer for the present at all. */
    val RETRY: Duration = Duration.ofMinutes(15)

    /**
     * How long after local midnight to wake.
     *
     * Not zero: a wake aimed at exactly midnight can land a moment before it on a device
     * whose clock has drifted, and would then recompute the very day it was meant to leave
     * behind. Two minutes is well inside the margin and costs nothing.
     */
    val MIDNIGHT_MARGIN: Duration = Duration.ofMinutes(2)

    fun next(
        forecast: UvForecast,
        now: Instant,
        threshold: Double = DangerWindows.DEFAULT_THRESHOLD,
    ): Duration {
        // A series that no longer reaches the present says nothing about what happens next.
        if (!forecast.covers(now)) return RETRY

        val zone = forecast.zone

        // Whatever the shape of the day argues for, never sleep through the moment the day
        // itself changes. Everything the face shows is labelled "today", and a widget that
        // last drew at 22:00 would go on calling yesterday's window today until something
        // else happened to wake it — the one kind of staleness the face does not mark,
        // because the reading really is recent. It is the date that has moved.
        return minOf(byDayShape(forecast, now, threshold, zone), untilAfterMidnight(now, zone))
            .coerceAtLeast(MIN)
    }

    private fun byDayShape(
        forecast: UvForecast,
        now: Instant,
        threshold: Double,
        zone: java.time.ZoneId,
    ): Duration {
        val nowLocal = now.atZone(zone)
        val today = DangerWindows.compute(forecast, nowLocal.toLocalDate(), threshold)

        if (today != null) {
            if (today.isOpenAt(nowLocal)) return IN_WINDOW
            if (nowLocal.isBefore(today.start)) return sleepUntilJustBefore(now, today.start.toInstant())
        }

        // Today's window has closed, or today has none: aim at the next day that does.
        val upcoming = DangerWindows.forDisplay(forecast, now, threshold)?.value
        if (upcoming != null && upcoming.start.toInstant().isAfter(now)) {
            return sleepUntilJustBefore(now, upcoming.start.toInstant())
        }

        // Deep winter, or high latitude: nothing will cross the threshold in range.
        return MAX
    }

    /**
     * Time until just after the next local midnight.
     *
     * Built from the zone's own calendar rather than by adding 24 hours, so the clocks
     * going forward or back does not move it off midnight by an hour.
     */
    private fun untilAfterMidnight(now: Instant, zone: java.time.ZoneId): Duration {
        val midnight = now.atZone(zone)
            .toLocalDate()
            .plusDays(1)
            .atStartOfDay(zone)
            .toInstant()

        return Duration.between(now, midnight.plus(MIDNIGHT_MARGIN))
    }

    private fun sleepUntilJustBefore(now: Instant, start: Instant): Duration {
        val until = Duration.between(now, start.minus(LEAD_IN))
        return when {
            // Already inside the lead-in, or so close that sleeping is pointless.
            until < MIN -> MIN
            until > MAX -> MAX
            else -> until
        }
    }
}
