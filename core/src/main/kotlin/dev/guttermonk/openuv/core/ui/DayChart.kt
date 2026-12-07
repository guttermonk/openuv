package dev.guttermonk.openuv.core.ui

import dev.guttermonk.openuv.core.DangerWindows
import dev.guttermonk.openuv.core.UvBand
import dev.guttermonk.openuv.core.UvForecast
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.ceil

/**
 * A day's UV curve, reduced to the numbers a renderer needs and nothing more.
 *
 * Positions are fractions rather than pixels: `x` runs 0 to 1 across the charted span and
 * `y` runs 0 at the baseline to 1 at [maxUv]. That keeps every decision that can be
 * reasoned about — where the span starts, how high the axis goes, which colour belongs at
 * which height — in a module that can be tested, and leaves the canvas with nothing to do
 * but multiply by its own size.
 */
data class DayChart(
    val points: List<ChartPoint>,
    /** Left edge of the charted span, in the forecast location's own zone. */
    val start: ZonedDateTime,
    val end: ZonedDateTime,
    /** Top of the y axis. Always above the day's peak, so the curve never touches it. */
    val maxUv: Double,
    val threshold: Double,
    /** Height of the protection threshold, as a fraction of [maxUv]. */
    val thresholdY: Float,
    /** Where "now" falls, or null when the charted day is not today. */
    val nowX: Float?,
    /** The danger window as a span of the chart, absent when the day never crosses. */
    val windowFromX: Float?,
    val windowToX: Float?,
    val peak: Double,
    val peakX: Float?,
    val hourTicks: List<HourTick>,
) {
    data class ChartPoint(val at: ZonedDateTime, val uv: Double, val x: Float, val y: Float)

    data class HourTick(val hour: Int, val x: Float)

    /**
     * Where each band sits on the y axis, bottom-up, clipped to what the axis shows.
     *
     * Given to the renderer as the stops of a gradient: a curve that climbs through the
     * bands is then coloured by the danger it represents at every height, rather than by
     * one colour chosen from its highest point.
     */
    val bands: List<BandStop>
        get() = UvBand.entries
            .filter { it.floor < maxUv }
            .map { band ->
                val top = UvBand.entries.getOrNull(band.ordinal + 1)?.floor ?: maxUv
                BandStop(
                    band = band,
                    fromY = (band.floor / maxUv).toFloat(),
                    toY = (minOf(top, maxUv) / maxUv).toFloat(),
                )
            }

    data class BandStop(val band: UvBand, val fromY: Float, val toY: Float)

    companion object {

        /**
         * The chart for the local day containing [now].
         *
         * Returns null when the forecast has nothing to say about that day, which the
         * caller should render as an absence rather than as a flat line at zero — the two
         * mean very different things and only one of them is reassuring.
         */
        fun of(
            forecast: UvForecast,
            now: Instant,
            threshold: Double = DangerWindows.DEFAULT_THRESHOLD,
        ): DayChart? {
            val zone = forecast.zone
            val today = now.atZone(zone).toLocalDate()
            val onDay = forecast.points
                .map { it.time.atZone(zone) to it.uv }
                .filter { (at, _) -> at.toLocalDate() == today }
                .sortedBy { (at, _) -> at }

            if (onDay.isEmpty()) return null

            val (start, end) = span(onDay, today, zone)
            val totalSeconds = Duration.between(start, end).seconds.toDouble()
            if (totalSeconds <= 0) return null

            val peak = onDay.maxOf { (_, uv) -> uv }
            // Headroom above the peak, so the curve reads as a curve rather than as
            // something pressed against the ceiling. Never below 4, or a genuinely calm
            // day is drawn as though it were dramatic.
            val maxUv = ceil(maxOf(peak, threshold) + 0.6).coerceAtLeast(4.0)

            fun xOf(at: ZonedDateTime): Float =
                (Duration.between(start, at).seconds / totalSeconds).toFloat()

            val window = DangerWindows.compute(forecast, today, threshold)

            return DayChart(
                points = onDay
                    .filter { (at, _) -> !at.isBefore(start) && !at.isAfter(end) }
                    .map { (at, uv) ->
                        ChartPoint(at = at, uv = uv, x = xOf(at), y = (uv / maxUv).toFloat())
                    },
                start = start,
                end = end,
                maxUv = maxUv,
                threshold = threshold,
                thresholdY = (threshold / maxUv).toFloat(),
                nowX = now.atZone(zone)
                    .takeIf { !it.isBefore(start) && !it.isAfter(end) }
                    ?.let(::xOf),
                windowFromX = window?.start?.let(::xOf),
                windowToX = window?.end?.let(::xOf),
                peak = peak,
                peakX = onDay.maxByOrNull { (_, uv) -> uv }?.let { (at, _) -> xOf(at) },
                hourTicks = ticks(start, end, ::xOf),
            )
        }

        /**
         * The hours worth charting: first light to last, rather than midnight to midnight.
         *
         * Most of a day is zero, and plotting it spends the width on a flat line while
         * squeezing the part that matters into the middle third.
         */
        private fun span(
            onDay: List<Pair<ZonedDateTime, Double>>,
            date: LocalDate,
            zone: java.time.ZoneId,
        ): Pair<ZonedDateTime, ZonedDateTime> {
            val lit = onDay.filter { (_, uv) -> uv > DAYLIGHT_FLOOR }

            val from = lit.firstOrNull()?.first?.withMinute(0)?.withSecond(0)?.withNano(0)
                ?: date.atTime(DEFAULT_FROM_HOUR, 0).atZone(zone)
            val to = lit.lastOrNull()?.first?.plusHours(1)?.withMinute(0)?.withSecond(0)?.withNano(0)
                ?: date.atTime(DEFAULT_TO_HOUR, 0).atZone(zone)

            // A short winter day would otherwise be stretched across the full width, which
            // reads as a long one. A floor on the span keeps days comparable.
            if (Duration.between(from, to).toHours() >= MIN_SPAN_HOURS) return from to to

            val short = (MIN_SPAN_HOURS - Duration.between(from, to).toHours()) / 2 + 1
            return from.minusHours(short) to to.plusHours(short)
        }

        /** Five or six labelled hours: enough to read the time off, few enough to fit. */
        private fun ticks(
            start: ZonedDateTime,
            end: ZonedDateTime,
            xOf: (ZonedDateTime) -> Float,
        ): List<DayChart.HourTick> {
            val hours = Duration.between(start, end).toHours().toInt().coerceAtLeast(1)
            val step = ceil(hours / 5.0).toInt().coerceAtLeast(1)

            return generateSequence(start) { it.plusHours(step.toLong()) }
                .takeWhile { !it.isAfter(end) }
                .map { DayChart.HourTick(hour = it.hour, x = xOf(it)) }
                .toList()
        }

        /** Matches the floor the window maths uses, so the two agree on where day begins. */
        private const val DAYLIGHT_FLOOR = 0.05

        private const val DEFAULT_FROM_HOUR = 6
        private const val DEFAULT_TO_HOUR = 18
        private const val MIN_SPAN_HOURS = 8L
    }
}
