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

/** Device clock preference. Only affects how window edges are written out. */
enum class TimeFormat { H24, H12 }

/** Which day the window being shown belongs to. */
enum class WindowDay { TODAY, TOMORROW }

/**
 * Everything the widgets draw, as strings and enums.
 *
 * Deriving it here rather than inside the Glance composables means the 4x2 and the 1x1
 * cannot drift apart, and the whole presentation layer is testable on a bare JVM. The
 * composables only lay these values out and colour them.
 */
sealed interface WidgetModel {

    data class Ready(
        /** Rounded for display; null when the series does not reach the present. */
        val uvNow: Int?,
        val uvNowExact: Double?,
        val band: UvBand,
        val window: WindowView?,
        val day: WindowDay,
        /**
         * What to actually do about it.
         *
         * Keyed to the window's *peak* rather than the current reading, because the window
         * is a plan for the day: at 9am with UV 0 and an afternoon peak of 9, "no
         * protection required" would be true and useless. Falls back to the live reading
         * only when there is no window to plan around.
         */
        val protection: UvProtection,

        /**
         * Today's highest UV, present even on a day that never crosses the threshold —
         * which is exactly when it carries the most information, since there is no window
         * to describe. Distinct from [window], which may be describing tomorrow.
         */
        val todayPeak: String?,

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
         * Today never crosses the threshold.
         *
         * Not inferable from [window] being null, which only says that *neither* today nor
         * tomorrow has one — the common case here is a safe today alongside a tomorrow
         * that does have a window, and [window] then describes tomorrow.
         */
        val todaySafe: Boolean,

        /**
         * When today's window closed, or `null` while it is still ahead, still running, or
         * never existed.
         *
         * Being non-null is what "evening" means here: today's figures have become a
         * record rather than a forecast, and the guidance now describes tomorrow.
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
        val now = clock.instant()
        val exact = DangerWindows.uvAt(state.forecast, now)
        val dated = DangerWindows.forDisplay(state.forecast, now, threshold)

        // Today specifically, not whichever day `dated` landed on. The two differ exactly
        // when today has no window, and that is the case worth reporting.
        val today = now.atZone(state.forecast.zone).toLocalDate()
        val todayPeak = DangerWindows.dayPeak(state.forecast, today)
        val todayWindow = DangerWindows.compute(state.forecast, today, threshold)

        return WidgetModel.Ready(
            // Integer, matching how the index is published and read aloud. It also hides
            // the sub-point noise the sources disagree about anyway.
            uvNow = exact?.let { Math.round(it).toInt().coerceAtLeast(0) },
            uvNowExact = exact,
            // Band follows the live reading when there is one; otherwise the day's peak,
            // so the face is never coloured as Low on an Extreme day.
            band = UvBand.of(exact ?: dated?.value?.peak ?: 0.0),
            window = dated?.value?.let(::view),
            protection = UvProtection.of(dated?.value?.peak ?: exact ?: 0.0),
            todayPeak = todayPeak?.let(::oneDecimal),
            todayAverage = (todayWindow?.average ?: DangerWindows.dayAverage(state.forecast, today))
                ?.let(::oneDecimal),
            todaySafe = todayWindow == null,
            todayEndedAt = todayWindow
                ?.takeIf { it.hasEndedBy(now.atZone(state.forecast.zone)) }
                ?.let { time(it.end.toLocalTime()) },
            day = dated?.let { dayOf(it.date, now, state.forecast.zone) } ?: WindowDay.TODAY,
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
    private fun dayOf(date: LocalDate, now: Instant, zone: ZoneId): WindowDay =
        if (date == now.atZone(zone).toLocalDate()) WindowDay.TODAY else WindowDay.TOMORROW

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
