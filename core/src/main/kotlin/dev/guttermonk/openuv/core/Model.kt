package dev.guttermonk.openuv.core

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** A single UV index sample. */
data class UvPoint(val time: Instant, val uv: Double)

/**
 * The three key-free upstreams, in the order they were verified to work.
 *
 * [clearSkyOnly] matters for display: MET Norway publishes `ultraviolet_index_clear_sky`,
 * which ignores cloud cover and therefore reads high on an overcast day. The widget marks
 * such a reading so a fallback is never mistaken for an equivalent measurement.
 */
enum class SourceId(
    val slug: String,
    val label: String,
    val clearSkyOnly: Boolean,
) {
    OPEN_METEO("open-meteo", "open-meteo", clearSkyOnly = false),
    CURRENT_UV_INDEX("currentuvindex", "currentuvindex", clearSkyOnly = false),
    MET_NO("met-no", "met.no", clearSkyOnly = true),
}

/** WHO / ICNIRP exposure categories. Drives the widget's colour. */
enum class UvBand(val label: String, val short: String) {
    LOW("Low", "LOW"),
    MODERATE("Moderate", "MOD"),
    HIGH("High", "HIGH"),
    VERY_HIGH("Very high", "V HIGH"),
    EXTREME("Extreme", "EXTREME"),
    ;

    /**
     * The lowest UV reading in this band. The published WHO boundaries, stated once so a
     * chart colouring itself by band cannot disagree with [of] about where they fall.
     */
    val floor: Double
        get() = when (this) {
            LOW -> 0.0
            MODERATE -> 3.0
            HIGH -> 6.0
            VERY_HIGH -> 8.0
            EXTREME -> 11.0
        }

    companion object {
        fun of(uv: Double): UvBand = when {
            uv < 3.0 -> LOW
            uv < 6.0 -> MODERATE
            uv < 8.0 -> HIGH
            uv < 11.0 -> VERY_HIGH
            else -> EXTREME
        }
    }
}

/**
 * The protection the WHO advises for a given exposure.
 *
 * Three tiers across five bands, which is how the Global Solar UV Index guide actually
 * reads: Moderate and High carry the same advice, as do Very high and Extreme. Writing a
 * distinct recommendation per band would imply a precision the guidance does not claim.
 */
enum class UvProtection {
    /** UV below 3. No protection required. */
    NONE,

    /** UV 3 to 7. Shade near midday, covering clothing, hat, SPF 30+. */
    REQUIRED,

    /** UV 8 and above. Avoid midday sun outright; the rest becomes essential, not advised. */
    EXTRA,
    ;

    companion object {
        fun of(band: UvBand): UvProtection = when (band) {
            UvBand.LOW -> NONE
            UvBand.MODERATE, UvBand.HIGH -> REQUIRED
            UvBand.VERY_HIGH, UvBand.EXTREME -> EXTRA
        }

        fun of(uv: Double): UvProtection = of(UvBand.of(uv))
    }
}

/**
 * A normalised forecast. Every source is mapped onto this shape so nothing downstream —
 * the window math, the widget, the cache — knows which upstream answered.
 *
 * [zone] is the local zone of the *location*, not of the phone. Open-Meteo reports it
 * directly via `timezone=auto`; the other two return UTC only, so their adapters resolve
 * it from the configured location.
 */
data class UvForecast(
    val points: List<UvPoint>,
    val source: SourceId,
    val fetchedAt: Instant,
    val zone: ZoneId,
) {
    init {
        require(points.zipWithNext().all { (a, b) -> a.time < b.time }) {
            "points must be strictly ascending in time"
        }
    }

    val clearSkyOnly: Boolean get() = source.clearSkyOnly

    /**
     * Whether [instant] falls inside the sampled range.
     *
     * The cache leans on this: a forecast that no longer reaches the present cannot report
     * a current UV reading, however recently it was written.
     */
    fun covers(instant: Instant): Boolean = points.isNotEmpty() &&
        !instant.isBefore(points.first().time) &&
        !instant.isAfter(points.last().time)

    companion object {
        /** Sorts and de-duplicates before enforcing the ordering invariant. */
        fun of(
            points: List<UvPoint>,
            source: SourceId,
            fetchedAt: Instant,
            zone: ZoneId,
        ): UvForecast = UvForecast(
            points = points.sortedBy { it.time }.distinctBy { it.time },
            source = source,
            fetchedAt = fetchedAt,
            zone = zone,
        )
    }
}

/**
 * The stretch of a local day during which UV meets or exceeds [threshold].
 *
 * This is the *envelope* — first crossing to last crossing — not the longest contiguous
 * run above the threshold. Midday cloud can push UV below 3 for an hour without making
 * that hour safe to spend uncovered, so the outer bounds are what the widget reports.
 */
data class DangerWindow(
    val start: ZonedDateTime,
    val end: ZonedDateTime,
    val peak: Double,
    val peakAt: ZonedDateTime,
    val average: Double,
    val threshold: Double,
    val startClipped: Boolean = false,
    val endClipped: Boolean = false,
) {
    val band: UvBand get() = UvBand.of(peak)

    /**
     * True when the forecast ran out of data before the window's real edge, so [start] or
     * [end] is a floor rather than a crossing.
     *
     * This is met.no's weakness made visible: its series begins at the request time, so an
     * afternoon refresh genuinely cannot know when the window opened. The widget shows
     * "≤ 14:00" in that case instead of asserting a start it cannot support. Not to be
     * confused with a window bounded by midnight, which is a real edge and not clipped.
     */
    val bounded: Boolean get() = !startClipped && !endClipped

    /**
     * Start hour for the 1x1 widget, rounded **down**.
     *
     * Both compact accessors round outward on purpose. A widget that says protection ends
     * at 15:00 when it really ends at 15:18 causes a burn; one that says 16:00 costs a few
     * minutes of unnecessary sunscreen. Round toward the safe error.
     */
    val compactStartHour: Int get() = start.hour

    /** End hour for the 1x1 widget, rounded **up**. 24 means "through midnight". */
    val compactEndHour: Int
        get() {
            val exactlyOnTheHour = end.minute == 0 && end.second == 0 && end.nano == 0
            return if (exactlyOnTheHour) end.hour else (end.hour + 1).coerceAtMost(24)
        }

    fun isOpenAt(now: ZonedDateTime): Boolean = !now.isBefore(start) && !now.isAfter(end)

    fun hasEndedBy(now: ZonedDateTime): Boolean = now.isAfter(end)
}
