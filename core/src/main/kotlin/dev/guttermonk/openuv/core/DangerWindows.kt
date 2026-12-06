package dev.guttermonk.openuv.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Derives the danger window from a normalised forecast.
 *
 * All of it is pure: no Android, no I/O, no clock. That is why this lives in `:core` —
 * the tricky parts (threshold crossings, DST-length days, uneven sample cadence) are
 * testable on a bare JVM without an emulator.
 */
object DangerWindows {

    /**
     * WHO's "Moderate" boundary, where protection is first advised.
     * Configurable in the widget; this is the default.
     */
    const val DEFAULT_THRESHOLD: Double = 3.0

    /** Below this the trapezoid/interpolation maths is treated as degenerate. */
    private const val EPSILON = 1e-9

    /**
     * What counts as daylight for [dayAverage]. Above zero so that rounding noise in the
     * dark hours cannot stretch the span across the whole night and drag the mean to zero.
     */
    private const val DAYLIGHT_FLOOR = 0.05

    /**
     * The danger window for [date] in the forecast's local zone, or `null` when UV never
     * reaches [threshold] that day — the normal winter and high-latitude case, not an error.
     */
    fun compute(
        forecast: UvForecast,
        date: LocalDate,
        threshold: Double = DEFAULT_THRESHOLD,
    ): DangerWindow? {
        require(threshold > 0.0) { "threshold must be positive, was $threshold" }

        val zone = forecast.zone
        val dayStart = date.atStartOfDay(zone).toInstant()
        // Next midnight, not dayStart + 24h: a spring-forward local day is 23 hours long
        // and a fall-back one is 25. Adding a fixed duration would clip or overrun it.
        val dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant()

        val series = clipToSpan(forecast.points, dayStart, dayEnd)
        if (series.size < 2) return null

        val aboveThreshold = series.indices.filter { series[it].uv >= threshold }
        if (aboveThreshold.isEmpty()) return null

        val firstIdx = aboveThreshold.first()
        val lastIdx = aboveThreshold.last()

        // When the series already starts (or still ends) above the threshold there is no
        // crossing to interpolate; the window is bounded by the extent of the data.
        val startsAbove = firstIdx == 0
        val endsAbove = lastIdx == series.lastIndex

        val startAt =
            if (startsAbove) series[0].time
            else crossingTime(series[firstIdx - 1], series[firstIdx], threshold)
        val endAt =
            if (endsAbove) series[lastIdx].time
            else crossingTime(series[lastIdx], series[lastIdx + 1], threshold)

        // Being bounded by the data is only a *clipped* edge when the data stops short of
        // the day itself. A series that starts at local midnight already above the
        // threshold — arctic midsummer — has a real edge there, not a missing one. A series
        // that starts at 14:00, as met.no's does, is hiding the morning.
        val startClipped = startsAbove && series.first().time > dayStart
        val endClipped = endsAbove && series.last().time < dayEnd

        val (peak, peakAt) = refinePeak(series)
        val average = timeWeightedMean(
            windowSeries(
                series = series,
                firstIdx = firstIdx,
                lastIdx = lastIdx,
                startAt = startAt,
                endAt = endAt,
                startUv = if (startsAbove) series[0].uv else threshold,
                endUv = if (endsAbove) series[lastIdx].uv else threshold,
            ),
        ) ?: peak

        return DangerWindow(
            start = startAt.atZone(zone),
            end = endAt.atZone(zone),
            peak = peak,
            // A refined peak can land a few minutes outside the window when the maximum
            // sample is also the first or last one above the threshold.
            peakAt = peakAt.coerceIn(startAt, endAt).atZone(zone),
            average = average,
            threshold = threshold,
            startClipped = startClipped,
            endClipped = endClipped,
        )
    }

    /**
     * The highest UV reached on [date], whether or not it ever crosses the threshold.
     *
     * A day below the threshold has no window but still has a peak, and that number is the
     * only thing distinguishing "barely worth a hat" from "nothing at all". Uses the same
     * parabolic refinement as [compute], so on a day that does have a window this returns
     * exactly the window's peak rather than a second, slightly different figure.
     *
     * `null` when the forecast holds no samples for that day at all.
     */
    fun dayPeak(forecast: UvForecast, date: LocalDate): Double? {
        val zone = forecast.zone
        val series = clipToSpan(
            forecast.points,
            date.atStartOfDay(zone).toInstant(),
            date.plusDays(1).atStartOfDay(zone).toInstant(),
        )
        if (series.isEmpty()) return null
        return refinePeak(series).first
    }

    /**
     * Time-weighted mean UV across the daylit part of [date].
     *
     * Defined on every day, including one that never crosses the protection threshold and
     * so has no window to average over. Implemented by running [compute] against a floor
     * just above zero: the resulting span runs from first light to last, and its average is
     * computed by exactly the same trapezoid rule as a window's.
     *
     * Distinct from a window average, and lower on any day that has one — it includes the
     * weak hours either side. Callers should prefer the window's own average when one
     * exists, so a single label never means two different statistics on the same day.
     */
    fun dayAverage(forecast: UvForecast, date: LocalDate): Double? =
        compute(forecast, date, DAYLIGHT_FLOOR)?.average

    /**
     * The window worth showing right now: today's, unless it has already ended, in which
     * case tomorrow's. Returns `null` only when neither day crosses the threshold.
     *
     * [lookAheadDays] bounds the search so a winter forecast does not scan the whole series.
     */
    fun forDisplay(
        forecast: UvForecast,
        now: Instant,
        threshold: Double = DEFAULT_THRESHOLD,
        lookAheadDays: Int = 1,
    ): Dated<DangerWindow>? {
        val zone = forecast.zone
        val today = now.atZone(zone).toLocalDate()
        for (offset in 0..lookAheadDays) {
            val date = today.plusDays(offset.toLong())
            val window = compute(forecast, date, threshold) ?: continue
            if (offset == 0 && window.hasEndedBy(now.atZone(zone))) continue
            return Dated(date, window)
        }
        return null
    }

    /** A value tagged with the local date it describes. */
    data class Dated<T>(val date: LocalDate, val value: T)

    /**
     * UV at an arbitrary instant, linearly interpolated between samples.
     *
     * The widget's big number needs this: Open-Meteo and MET Norway are hourly grids with
     * no "now" field, so reading the current value means interpolating into the grid.
     * Returns `null` outside the forecast's range rather than extrapolating.
     */
    fun uvAt(forecast: UvForecast, at: Instant): Double? {
        val points = forecast.points
        if (points.isEmpty()) return null
        if (at < points.first().time || at > points.last().time) return null

        points.firstOrNull { it.time == at }?.let { return it.uv }

        val nextIdx = points.indexOfFirst { it.time > at }
        if (nextIdx <= 0) return null
        return interpolateUv(points[nextIdx - 1], points[nextIdx], at)
    }

    /**
     * Restricts the series to `[from, to]`, synthesising interpolated samples exactly on
     * each boundary when the series straddles it. Without this, a window that opens at
     * 00:30 would be measured from the 01:00 sample.
     */
    private fun clipToSpan(points: List<UvPoint>, from: Instant, to: Instant): List<UvPoint> {
        val inside = points.filter { it.time >= from && it.time <= to }
        if (inside.isEmpty()) return emptyList()

        val result = mutableListOf<UvPoint>()

        val before = points.lastOrNull { it.time < from }
        if (before != null && inside.first().time > from) {
            result += UvPoint(from, interpolateUv(before, inside.first(), from))
        }

        result += inside

        val after = points.firstOrNull { it.time > to }
        if (after != null && inside.last().time < to) {
            result += UvPoint(to, interpolateUv(inside.last(), after, to))
        }

        return result
    }

    /** Linear UV at [at], which must lie between [a] and [b]. */
    private fun interpolateUv(a: UvPoint, b: UvPoint, at: Instant): Double {
        val span = Duration.between(a.time, b.time).toNanos()
        if (span <= 0L) return a.uv
        val fraction = Duration.between(a.time, at).toNanos().toDouble() / span
        return a.uv + (b.uv - a.uv) * fraction.coerceIn(0.0, 1.0)
    }

    /** The instant between [a] and [b] where UV equals [threshold]. */
    private fun crossingTime(a: UvPoint, b: UvPoint, threshold: Double): Instant {
        val rise = b.uv - a.uv
        if (abs(rise) < EPSILON) return a.time
        val fraction = ((threshold - a.uv) / rise).coerceIn(0.0, 1.0)
        val span = Duration.between(a.time, b.time).toNanos()
        return a.time.plusNanos((span * fraction).roundToLong())
    }

    /**
     * Peak UV, refined by fitting a parabola through the maximum sample and its neighbours.
     *
     * An hourly grid can miss true solar noon by up to 30 minutes, which understates the
     * peak — the number most worth getting right. The fit is skipped when the neighbours
     * are unevenly spaced (MET Norway drops to a 6-hourly cadence after ~3 days) or when
     * the three points are not concave, since then it would invent precision.
     */
    private fun refinePeak(series: List<UvPoint>): Pair<Double, Instant> {
        val peakIdx = series.indices.maxByOrNull { series[it].uv } ?: return 0.0 to Instant.EPOCH
        val peak = series[peakIdx]
        if (peakIdx == 0 || peakIdx == series.lastIndex) return peak.uv to peak.time

        val prev = series[peakIdx - 1]
        val next = series[peakIdx + 1]

        val leftSpan = Duration.between(prev.time, peak.time)
        val rightSpan = Duration.between(peak.time, next.time)
        if (leftSpan != rightSpan) return peak.uv to peak.time

        // A strict local maximum is the precondition for fitting a parabola at all. On a
        // plateau — two adjacent samples sharing the maximum — there is no single peak to
        // refine, and the fit through (0.0, 2.1, 2.1) returns 2.36: height invented out of
        // a flat top. Curvature alone does not catch that case.
        if (prev.uv >= peak.uv || next.uv >= peak.uv) return peak.uv to peak.time

        val curvature = prev.uv - 2.0 * peak.uv + next.uv
        if (curvature >= -EPSILON) return peak.uv to peak.time

        val offset = 0.5 * (prev.uv - next.uv) / curvature
        if (abs(offset) > 0.5) return peak.uv to peak.time

        val refined = peak.uv - 0.25 * (prev.uv - next.uv) * offset
        val at = peak.time.plusNanos((leftSpan.toNanos() * offset).roundToLong())
        return refined to at
    }

    /**
     * The samples spanning the window, with its interpolated endpoints substituted in.
     * Interior samples keep their own values — including any dips below the threshold.
     */
    private fun windowSeries(
        series: List<UvPoint>,
        firstIdx: Int,
        lastIdx: Int,
        startAt: Instant,
        endAt: Instant,
        startUv: Double,
        endUv: Double,
    ): List<UvPoint> = buildList {
        add(UvPoint(startAt, startUv))
        for (i in firstIdx..lastIdx) {
            val point = series[i]
            if (point.time > startAt && point.time < endAt) add(point)
        }
        if (endAt > startAt) add(UvPoint(endAt, endUv))
    }

    /**
     * Mean UV weighted by time, via the trapezoidal rule.
     *
     * Not the arithmetic mean of the samples: cadence is not uniform across sources, and
     * averaging raw samples would silently over-weight whichever stretch happens to be
     * sampled most densely.
     */
    private fun timeWeightedMean(points: List<UvPoint>): Double? {
        if (points.size < 2) return null
        val totalNanos = Duration.between(points.first().time, points.last().time).toNanos()
        if (totalNanos <= 0L) return null

        var area = 0.0
        for ((a, b) in points.zipWithNext()) {
            val span = Duration.between(a.time, b.time).toNanos().toDouble()
            area += span * (a.uv + b.uv) / 2.0
        }
        return area / totalNanos
    }
}
