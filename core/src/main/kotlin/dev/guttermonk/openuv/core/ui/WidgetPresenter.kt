package dev.guttermonk.openuv.core.ui

import dev.guttermonk.openuv.core.DangerWindow
import dev.guttermonk.openuv.core.DangerWindows
import dev.guttermonk.openuv.core.SourceId
import dev.guttermonk.openuv.core.Staleness
import dev.guttermonk.openuv.core.UvBand
import dev.guttermonk.openuv.core.UvProtection
import dev.guttermonk.openuv.core.UvState
import dev.guttermonk.openuv.core.source.Outcome
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor

/** Device clock preference. Only affects how window edges are written out. */
enum class TimeFormat { H24, H12 }

/**
 * A UV figure as a whole number, rounded *away* from [threshold].
 *
 * Nearest-integer rounding moves a figure across the threshold in one direction: 2.6
 * against a threshold of 3 is drawn as 3, and the widget raises an alarm about a day the
 * same widget calls safe, since the window it computed from the real series is empty.
 * Rounding up at or above the threshold and down below it keeps the drawn integer on the
 * side of the line the true reading is on, so the number and the window agree.
 *
 * The cost is a figure that can be a full point off — 2.9 drawn as 2. That is the right
 * trade for a face whose job is to answer "do I need protection", and the user can switch
 * the figure to one decimal place if they would rather see 2.9.
 */
fun wholeNumber(value: Double, threshold: Double): Int {
    val rounded = if (value >= threshold) ceil(value) else floor(value)
    return rounded.toInt().coerceAtLeast(0)
}

/**
 * Everything the widgets draw, as strings and enums.
 *
 * Deriving it here rather than inside the Glance composables means the 4x2 and the 1x1
 * cannot drift apart, and the whole presentation layer is testable on a bare JVM. The
 * composables only lay these values out and colour them.
 */
sealed interface WidgetModel {

    data class Ready(
        /**
         * The reading as a whole number, rounded away from the threshold by
         * [wholeNumber]. Null when the series does not reach the present.
         *
         * Both forms are always present and each face picks one, because a single model
         * serves all four and the choice is a per-widget setting.
         */
        val uvNowWhole: String?,
        /** The same reading to one decimal place. */
        val uvNowDecimal: String?,
        val uvNowExact: Double?,
        val band: UvBand,

        /**
         * What to actually do about it.
         *
         * Keyed to today's *peak* rather than the reading at this instant, because a day is
         * a plan: at 9am with UV 0 and an afternoon peak of 9, "no protection required"
         * would be true and useless. Today's, not the next window's — every face leads with
         * today, and advice about a day that has not started yet does not belong beside the
         * current reading.
         */
        val protection: UvProtection,

        /** Today's danger window, or `null` when today never crosses the threshold. */
        val today: WindowView?,

        /**
         * Tomorrow's danger window. `null` covers two different things, which is why
         * [tomorrowKnown] exists: tomorrow is safe, or the forecast does not reach it.
         */
        val tomorrow: WindowView?,

        /**
         * Whether the forecast covers tomorrow at all.
         *
         * Without this, a series that simply stops cannot be told apart from a forecast
         * day that genuinely stays low — and the face would answer "safe all day" to a
         * question it has no data to answer.
         */
        val tomorrowKnown: Boolean,

        /**
         * Today's highest UV, present even on a day that never crosses the threshold —
         * which is exactly when it carries the most information, since there is no window
         * to describe. `null` only when the forecast does not cover today at all.
         */
        val todayPeakWhole: String?,
        /** The same peak to one decimal place. */
        val todayPeakDecimal: String?,

        /**
         * Today's average. The danger window's own average when today has one, so the
         * figure matches what the other faces show; otherwise the daylight average, which
         * is the only sense in which a day below the threshold has an average at all.
         *
         * The two are never visible at once, so one label never names two statistics on
         * the same day.
         */
        val todayAverage: String?,

        /**
         * Today is forecast and never crosses the threshold.
         *
         * Requires the data to exist. "No window found" and "no forecast" are the same
         * absence to a null check, and only one of them licenses saying a day is safe.
         */
        val todaySafe: Boolean,

        /**
         * When today's window closed, or `null` while it is still ahead, still running, or
         * never existed.
         *
         * Being non-null is what "evening" means here: today's figures have become a
         * record rather than a forecast.
         */
        val todayEndedAt: String?,

        val sourceLabel: String,
        val ageLabel: String,
        val staleness: Staleness,
        /**
         * A one-character source hint, present only when a non-primary source served.
         *
         * Normally absent, because normally the reading came from the source the user put
         * first and the widget has nothing to confess. It appears exactly when the number
         * came from somewhere else — which matters, since the sources can disagree by more
         * than two UV points and even land in different bands.
         */
        val fallbackMarker: String?,
        val clearSkyOnly: Boolean,
    ) : WidgetModel {

        /** Footer for the 4x2 and 2x1 faces. The 1x1 has no room and omits it. */
        val footer: String
            get() = buildString {
                append(sourceLabel)
                append(" · ")
                append(ageLabel)
                if (clearSkyOnly) append(" · clear-sky")
            }
    }

    /** No live data and no usable cache — the only genuinely empty face. */
    data class Blank(val headline: String, val detail: String) : WidgetModel
}

data class WindowView(
    /** `10:42`, or `≤14:00` when the forecast could not see the real start. */
    val start: String,
    val end: String,
    /** Hour-rounded form for the 1x1: `8–18`. Rounds outward. */
    val compact: String,
    /**
     * Hour-rounded like [compact], but keeping am/pm or the 24-hour pair.
     *
     * For the 2x1, where "8:34am → 5:58pm" does not fit but "8–6" alone is ambiguous at
     * exactly the hours that matter — an unqualified 6 beside a UV reading reads as the
     * morning about as readily as the evening.
     */
    val rounded: String,
    val peak: String,
    val average: String,
    val startClipped: Boolean,
    val endClipped: Boolean,
)

class WidgetPresenter(
    private val clock: Clock,
    private val threshold: Double = DangerWindows.DEFAULT_THRESHOLD,
    /** The source the user put first; `null` disables the fallback marker entirely. */
    private val primarySource: SourceId? = null,
    private val timeFormat: TimeFormat = TimeFormat.H24,
) {

    fun present(state: UvState): WidgetModel = when (state) {
        is UvState.Loaded -> present(state)
        is UvState.Unavailable -> blank(state)
    }

    private fun present(state: UvState.Loaded): WidgetModel.Ready {
        val zone = state.forecast.zone
        val now = clock.instant()
        val exact = DangerWindows.uvAt(state.forecast, now)

        val todayDate = now.atZone(zone).toLocalDate()
        val tomorrowDate = todayDate.plusDays(1)

        val todayPeak = DangerWindows.dayPeak(state.forecast, todayDate)
        val todayWindow = DangerWindows.compute(state.forecast, todayDate, threshold)
        // A null peak means the series holds no samples for that date at all, which is the
        // only honest way to tell "forecast, and quiet" from "not forecast".
        val tomorrowPeak = DangerWindows.dayPeak(state.forecast, tomorrowDate)
        val tomorrowWindow = DangerWindows.compute(state.forecast, tomorrowDate, threshold)

        return WidgetModel.Ready(
            uvNowWhole = exact?.let { wholeNumber(it, threshold).toString() },
            uvNowDecimal = exact?.let(::oneDecimal),
            uvNowExact = exact,
            // Band follows the live reading when there is one; otherwise today's peak, so
            // the face is never coloured as Low on an Extreme day.
            band = UvBand.of(exact ?: todayPeak ?: 0.0),
            protection = UvProtection.of(todayPeak ?: exact ?: 0.0),
            today = todayWindow?.let(::view),
            tomorrow = tomorrowWindow?.let(::view),
            tomorrowKnown = tomorrowPeak != null,
            todayPeakWhole = todayPeak?.let { wholeNumber(it, threshold).toString() },
            todayPeakDecimal = todayPeak?.let(::oneDecimal),
            todayAverage = (todayWindow?.average ?: DangerWindows.dayAverage(state.forecast, todayDate))
                ?.let(::oneDecimal),
            todaySafe = todayPeak != null && todayWindow == null,
            todayEndedAt = todayWindow
                ?.takeIf { it.hasEndedBy(now.atZone(zone)) }
                ?.let { time(it.end.toLocalTime()) },
            sourceLabel = state.source.label,
            ageLabel = ageLabel(state.age),
            staleness = state.staleness,
            fallbackMarker = fallbackMarker(state),
            clearSkyOnly = state.clearSkyOnly,
        )
    }

    private fun view(window: DangerWindow) = WindowView(
        // A clipped edge is a floor, not a time. met.no cannot see the morning, so saying
        // "14:00" would assert something the data does not support.
        start = if (window.startClipped) "≤${time(window.start.toLocalTime())}" else time(window.start.toLocalTime()),
        end = if (window.endClipped) "≥${time(window.end.toLocalTime())}" else time(window.end.toLocalTime()),
        compact = "${window.compactStartHour}–${window.compactEndHour}",
        rounded = "${hour(window.compactStartHour)}–${hour(window.compactEndHour)}",
        peak = oneDecimal(window.peak),
        average = oneDecimal(window.average),
        startClipped = window.startClipped,
        endClipped = window.endClipped,
    )

    private fun blank(state: UvState.Unavailable): WidgetModel.Blank {
        val detail = when (state.reason) {
            UvState.Unavailable.Reason.NO_CACHE ->
                if (state.attempts.all { it.outcome == Outcome.FAILED_TRANSPORT }) {
                    "No connection"
                } else {
                    "No sources responded"
                }

            UvState.Unavailable.Reason.CACHE_WRONG_LOCATION -> "Location changed"
            UvState.Unavailable.Reason.CACHE_EXPIRED -> "Forecast expired"
            UvState.Unavailable.Reason.CACHE_CORRUPT -> "Cache unreadable"
            UvState.Unavailable.Reason.STORE_UNREADABLE -> "Storage unavailable"
        }
        return WidgetModel.Blank(headline = "—", detail = detail)
    }

    private fun fallbackMarker(state: UvState.Loaded): String? {
        val primary = primarySource ?: return null
        if (state.source == primary) return null
        return state.source.label.take(1).uppercase(Locale.ROOT)
    }

    // The comparison has to happen in the *location's* zone, not the clock's. A widget set
    // to Sydney while the device clock reads UTC would otherwise label today as tomorrow.

    private fun time(at: LocalTime): String = when (timeFormat) {
        TimeFormat.H24 -> String.format(Locale.ROOT, "%d:%02d", at.hour, at.minute)
        TimeFormat.H12 -> {
            val hour = when (at.hour % 12) {
                0 -> 12
                else -> at.hour % 12
            }
            val suffix = if (at.hour < 12) "am" else "pm"
            String.format(Locale.ROOT, "%d:%02d%s", hour, at.minute, suffix)
        }
    }

    /**
     * A whole hour, qualified: `8am`, `6pm`, or bare on a 24-hour device.
     *
     * Both ends carry the suffix. Dropping the first would save two characters and cost
     * the reading: a window is not always within one half of the day, and "11–6pm" has to
     * be puzzled over in a way "11am–6pm" does not.
     */
    private fun hour(of: Int): String = when (timeFormat) {
        TimeFormat.H24 -> of.toString()
        TimeFormat.H12 -> {
            val twelve = if (of % 12 == 0) 12 else of % 12
            "$twelve${if (of < 12 || of == 24) "am" else "pm"}"
        }
    }

    private fun oneDecimal(value: Double): String = String.format(Locale.ROOT, "%.1f", value)

    /**
     * Compact age: `now`, `12m`, `3h`, `2d`.
     *
     * Deliberately coarse. The exact minute count of a four-hour-old forecast is noise; that
     * it is hours rather than minutes old is the whole signal.
     */
    private fun ageLabel(age: Duration): String {
        val minutes = age.toMinutes()
        return when {
            minutes < 1 -> "now"
            minutes < 60 -> "${minutes}m"
            age.toHours() < 24 -> "${age.toHours()}h"
            else -> "${age.toDays()}d"
        }
    }
}
