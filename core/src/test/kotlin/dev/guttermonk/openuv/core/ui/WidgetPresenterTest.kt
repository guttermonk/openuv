package dev.guttermonk.openuv.core.ui

import dev.guttermonk.openuv.core.MutableClock
import dev.guttermonk.openuv.core.SourceId
import dev.guttermonk.openuv.core.Staleness
import dev.guttermonk.openuv.core.UvBand
import dev.guttermonk.openuv.core.UvForecast
import dev.guttermonk.openuv.core.UvPoint
import dev.guttermonk.openuv.core.UvProtection
import dev.guttermonk.openuv.core.UvState
import dev.guttermonk.openuv.core.source.Attempt
import dev.guttermonk.openuv.core.source.Outcome
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WidgetPresenterTest {

    private val sydney = ZoneId.of("Australia/Sydney")

    /** Local midnight in Sydney on 2026-12-06. */
    private val dayStart: Instant = LocalDate.of(2026, 12, 6).atStartOfDay(sydney).toInstant()

    /** The real Open-Meteo curve for Sydney that day. */
    private val sydneyCurve = listOf(
        0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.60, 1.95, 3.80, 5.80, 7.50,
        8.75, 9.35, 9.15, 8.30, 6.80, 4.95, 2.95, 1.25, 0.20, 0.0, 0.0, 0.0,
    )

    private val clock = MutableClock(dayStart.plus(Duration.ofHours(13)))

    private fun forecast(
        source: SourceId = SourceId.OPEN_METEO,
        curve: List<Double> = sydneyCurve,
        fetchedAt: Instant = clock.instant(),
    ) = UvForecast.of(
        points = curve.mapIndexed { i, uv -> UvPoint(dayStart.plus(Duration.ofHours(i.toLong())), uv) },
        source = source,
        fetchedAt = fetchedAt,
        zone = sydney,
    )

    private fun loaded(
        source: SourceId = SourceId.OPEN_METEO,
        curve: List<Double> = sydneyCurve,
        age: Duration = Duration.ZERO,
        staleness: Staleness = Staleness.FRESH,
        fromCache: Boolean = false,
        attempts: List<Attempt> = emptyList(),
    ) = UvState.Loaded(
        forecast = forecast(source, curve, clock.instant().minus(age)),
        servedFromCache = fromCache,
        age = age,
        staleness = staleness,
        attempts = attempts,
    )

    private fun presenter(
        primary: SourceId? = SourceId.OPEN_METEO,
        timeFormat: TimeFormat = TimeFormat.H24,
    ) = WidgetPresenter(clock, primarySource = primary, timeFormat = timeFormat)

    @Test
    fun `the headline is the current reading, rounded`() {
        // 13:00 reads 9.35, which is what the big number should round from.
        val model = assertIs<WidgetModel.Ready>(presenter().present(loaded()))

        assertEquals("10", model.uvNowWhole, "9.35 sits above the threshold, so it rounds up")
        assertEquals(9.35, assertNotNull(model.uvNowExact), 1e-9)
        assertEquals(UvBand.VERY_HIGH, model.band)
    }

    @Test
    fun `the window reads out with interpolated edges`() {
        val model = assertIs<WidgetModel.Ready>(presenter().present(loaded()))
        val window = assertNotNull(model.today)

        assertEquals("8:34", window.start)
        assertEquals("17:58", window.end)
        assertEquals("9.4", window.peak)
        assertEquals("6.9", window.average)
    }

    @Test
    fun `the compact form rounds outward for the 1x1`() {
        val model = assertIs<WidgetModel.Ready>(presenter().present(loaded()))

        assertEquals("8–18", assertNotNull(model.today).compact)
    }

    @Test
    fun `a clipped start is shown as a bound, not a time`() {
        // met.no's series begins mid-afternoon, so the real start is unknown. Printing
        // "14:00" would assert something the payload cannot support.
        val afternoonOnly = UvForecast.of(
            points = listOf(10.6, 8.0, 5.1, 2.6, 0.9).mapIndexed { i, uv ->
                UvPoint(dayStart.plus(Duration.ofHours(14L + i)), uv)
            },
            source = SourceId.MET_NO,
            fetchedAt = clock.instant(),
            zone = sydney,
        )
        clock.set(dayStart.plus(Duration.ofHours(14)))

        val state = UvState.Loaded(afternoonOnly, false, Duration.ZERO, Staleness.FRESH, emptyList())
        val model = assertIs<WidgetModel.Ready>(presenter().present(state))
        val window = assertNotNull(model.today)

        assertEquals("≤14:00", window.start)
        assertTrue(window.startClipped)
        assertEquals("16:50", window.end)
        assertTrue(!window.endClipped)
    }

    @Test
    fun `a day that never crosses the threshold has no window but keeps a reading`() {
        // Denver in December: the number is still worth showing, the window is not.
        val winter = List(24) { if (it in 9..15) 2.0 else 0.0 }
        clock.set(dayStart.plus(Duration.ofHours(12)))

        val model = assertIs<WidgetModel.Ready>(presenter().present(loaded(curve = winter)))

        assertNull(model.today)
        assertEquals("2", model.uvNowWhole)
        assertEquals(UvBand.LOW, model.band)
    }

    @Test
    fun `today stays today after its window closes, with tomorrow reported alongside`() {
        // The face no longer rolls forward: every size leads with today, and tomorrow is
        // a separate statement rather than a substitute for it.
        clock.set(dayStart.plus(Duration.ofHours(20)))
        val twoDays = sydneyCurve + sydneyCurve

        val model = assertIs<WidgetModel.Ready>(presenter().present(loaded(curve = twoDays)))

        assertEquals("8:34", assertNotNull(model.today).start)
        assertEquals("17:58", model.todayEndedAt)
        assertEquals("8:34", assertNotNull(model.tomorrow).start)
        assertTrue(model.tomorrowKnown)
    }

    @Test
    fun `the band follows the day's peak when there is no live reading`() {
        // A cached forecast can stop short of the present. Colouring the face Low on an
        // Extreme day would be the worst possible failure mode.
        val endedYesterday = UvForecast.of(
            points = sydneyCurve.mapIndexed { i, uv ->
                UvPoint(dayStart.plus(Duration.ofHours(i.toLong())), uv)
            },
            source = SourceId.OPEN_METEO,
            fetchedAt = dayStart,
            zone = sydney,
        )
        clock.set(dayStart.plus(Duration.ofHours(30)))

        val state = UvState.Loaded(endedYesterday, true, Duration.ofHours(30), Staleness.VERY_STALE, emptyList())
        val model = assertIs<WidgetModel.Ready>(presenter().present(state))

        assertNull(model.uvNowWhole, "the series does not reach the present")
        assertNull(model.today, "nor does it cover the current day")
        assertEquals(UvBand.LOW, model.band)
    }

    @Test
    fun `advice follows the day's peak, not the reading at this instant`() {
        // 07:00 reads 0.6 — "no protection needed" would be true and useless when the same
        // day peaks at 9.35 four hours later. The window is a plan, so it drives the advice.
        clock.set(dayStart.plus(Duration.ofHours(7)))

        val model = assertIs<WidgetModel.Ready>(presenter().present(loaded()))

        assertEquals("0", model.uvNowWhole, "0.60 is below the threshold, so it rounds down")
        assertEquals(UvBand.LOW, model.band)
        assertEquals(UvProtection.EXTRA, model.protection)
    }

    @Test
    fun `today's peak is reported even when today has no window`() {
        // The case from the screenshot: today stays below 3.0 so the window shown belongs
        // to tomorrow. Today's peak is then the only figure describing today at all.
        val quietToday = List(24) { if (it in 9..15) 2.1 else 0.0 }
        val busyTomorrow = List(24) { if (it in 10..13) 3.9 else 0.0 }
        clock.set(dayStart.plus(Duration.ofHours(9)))

        val model = assertIs<WidgetModel.Ready>(
            presenter().present(loaded(curve = quietToday + busyTomorrow)),
        )

        assertEquals("2.1", model.todayPeakDecimal)
        assertTrue(model.todaySafe, "today never reaches the threshold")
        assertNull(model.today, "a safe day has no window")
        // Tomorrow's figures live in their own field, so no face can show them unlabelled.
        assertEquals("3.9", assertNotNull(model.tomorrow).peak)

        // A day below the threshold still has an average — over daylight, since there is
        // no window to average. It has to be below the day's peak and above zero.
        val average = assertNotNull(model.todayAverage).toDouble()
        assertTrue(average > 0.0 && average < 2.1, "daylight average was $average")
    }

    @Test
    fun `what the face shows once today's window has closed`() {
        // 19:00. Today ran 08:34 to 17:58 peaking at 9.4; tomorrow is a quiet 3.9 day.
        val quietTomorrow = List(24) { if (it in 10..13) 3.9 else 0.0 }
        clock.set(dayStart.plus(Duration.ofHours(19)))

        val model = assertIs<WidgetModel.Ready>(
            presenter().present(loaded(curve = sydneyCurve + quietTomorrow)),
        )

        // Tomorrow is reported in its own right, never in place of today.
        assertEquals("3.9", assertNotNull(model.tomorrow).peak)

        // Today's figures stay on the face, marked as a record rather than a forecast —
        // without this they read as live all evening.
        assertTrue(!model.todaySafe)
        assertEquals("17:58", model.todayEndedAt)
        assertEquals("9.4", model.todayPeakDecimal)
        assertEquals("6.9", model.todayAverage)

        // Advice describes today, so it stays at today's 9.4 rather than switching to
        // tomorrow's quieter 3.9. todayEndedAt is what tells the widget to dim it.
        assertEquals(UvProtection.EXTRA, model.protection)

        assertEquals("1", model.uvNowWhole)
        assertEquals(UvBand.LOW, model.band)
    }

    @Test
    fun `todayEndedAt stays null until the window actually closes`() {
        // Marking a window "ended" early would dim live guidance, which is the one
        // direction that matters — so each state before the close is pinned.
        clock.set(dayStart.plus(Duration.ofHours(7)))
        assertNull(
            assertIs<WidgetModel.Ready>(presenter().present(loaded())).todayEndedAt,
            "window still ahead",
        )

        clock.set(dayStart.plus(Duration.ofHours(13)))
        assertNull(
            assertIs<WidgetModel.Ready>(presenter().present(loaded())).todayEndedAt,
            "window still running",
        )

        // 17:58 exactly — the boundary itself is not yet past.
        clock.set(dayStart.plus(Duration.ofHours(17)).plus(Duration.ofMinutes(58)))
        assertNull(
            assertIs<WidgetModel.Ready>(presenter().present(loaded())).todayEndedAt,
            "closing instant is not yet ended",
        )

        val quiet = List(24) { if (it in 9..15) 2.1 else 0.0 }
        clock.set(dayStart.plus(Duration.ofHours(20)))
        assertNull(
            assertIs<WidgetModel.Ready>(presenter().present(loaded(curve = quiet))).todayEndedAt,
            "a safe day has no window to end",
        )
    }

    @Test
    fun `todaySafe is not confused by tomorrow having a window`() {
        // model.today describes tomorrow here, so its nullness says nothing about today.
        val quietToday = List(24) { if (it in 9..15) 2.1 else 0.0 }
        val busyTomorrow = List(24) { if (it in 10..13) 3.9 else 0.0 }
        clock.set(dayStart.plus(Duration.ofHours(9)))

        val model = assertIs<WidgetModel.Ready>(
            presenter().present(loaded(curve = quietToday + busyTomorrow)),
        )

        assertNotNull(model.tomorrow, "tomorrow does have a window")
        assertNull(model.today, "today does not")
        assertTrue(model.todaySafe)
    }

    @Test
    fun `a forecast that stops short says so instead of claiming safety`() {
        // One day of data, asked in the evening. Tomorrow is unknown, not safe — and the
        // difference matters, because only one of them licenses going outside unprotected.
        clock.set(dayStart.plus(Duration.ofHours(19)))

        val model = assertIs<WidgetModel.Ready>(presenter().present(loaded()))

        assertTrue(!model.tomorrowKnown, "there is no data for tomorrow")
        assertNull(model.tomorrow)

        // Today is still fully known, so its own figures remain trustworthy.
        assertEquals("9.4", model.todayPeakDecimal)
        assertTrue(!model.todaySafe)
    }

    @Test
    fun `tomorrow being quiet is distinguished from tomorrow being unknown`() {
        val quiet = List(24) { if (it in 9..15) 2.1 else 0.0 }
        clock.set(dayStart.plus(Duration.ofHours(12)))

        val model = assertIs<WidgetModel.Ready>(
            presenter().present(loaded(curve = sydneyCurve + quiet)),
        )

        assertTrue(model.tomorrowKnown, "tomorrow is forecast")
        assertNull(model.tomorrow, "and it stays below the threshold")
    }

    @Test
    fun `on a day with a window the two peaks agree exactly`() {
        // dayPeak and the window's peak both apply the same parabolic refinement. If they
        // diverged, the face would show two subtly different numbers for one day.
        val model = assertIs<WidgetModel.Ready>(presenter().present(loaded()))

        assertEquals("9.4", model.todayPeakDecimal)
        assertEquals("9.4", assertNotNull(model.today).peak)
        assertTrue(!model.todaySafe)

        // The window's average, not the daylight one — so this figure matches what the
        // other faces show for the same day rather than being a second, lower statistic.
        assertEquals("6.9", model.todayAverage)
        assertEquals(model.today!!.average, model.todayAverage)
    }

    @Test
    fun `advice falls back to the live reading when there is no window`() {
        val winter = List(24) { if (it in 9..15) 2.0 else 0.0 }
        clock.set(dayStart.plus(Duration.ofHours(12)))

        val model = assertIs<WidgetModel.Ready>(presenter().present(loaded(curve = winter)))

        assertNull(model.today)
        assertEquals(UvProtection.NONE, model.protection)
    }

    @Test
    fun `a moderate day asks for protection without escalating`() {
        // Peak 3.9: the case from the screenshot that prompted this.
        val moderate = List(24) { hour ->
            when (hour) {
                in 10..13 -> 3.9
                in 9..14 -> 3.1
                else -> 0.0
            }
        }
        clock.set(dayStart.plus(Duration.ofHours(11)))

        val model = assertIs<WidgetModel.Ready>(presenter().present(loaded(curve = moderate)))

        assertEquals(UvProtection.REQUIRED, model.protection)
    }

    @Test
    fun `no marker appears when the primary source served`() {
        val model = assertIs<WidgetModel.Ready>(presenter().present(loaded()))

        assertNull(model.fallbackMarker, "nothing to confess when the first choice answered")
        assertEquals("open-meteo · now", model.footer)
    }

    @Test
    fun `a fallback source is marked with its initial`() {
        // The sources can disagree by more than two UV points and land in different bands,
        // so the 1x1 needs some signal that the number did not come from the first choice.
        val state = loaded(
            source = SourceId.MET_NO,
            attempts = listOf(
                Attempt(SourceId.OPEN_METEO, Outcome.TIMED_OUT),
                Attempt(SourceId.MET_NO, Outcome.SUCCEEDED),
            ),
        )

        val model = assertIs<WidgetModel.Ready>(presenter().present(state))

        assertEquals("M", model.fallbackMarker)
        assertTrue(model.clearSkyOnly)
        assertEquals("met.no · now · clear-sky", model.footer)
    }

    @Test
    fun `the marker is suppressed when no primary is configured`() {
        val model = assertIs<WidgetModel.Ready>(
            presenter(primary = null).present(loaded(source = SourceId.MET_NO)),
        )

        assertNull(model.fallbackMarker)
    }

    @Test
    fun `age is coarse on purpose`() {
        val presenter = presenter()

        assertEquals("now", ready(presenter, Duration.ZERO).ageLabel)
        assertEquals("1m", ready(presenter, Duration.ofMinutes(1)).ageLabel)
        assertEquals("59m", ready(presenter, Duration.ofMinutes(59)).ageLabel)
        assertEquals("1h", ready(presenter, Duration.ofMinutes(60)).ageLabel)
        assertEquals("4h", ready(presenter, Duration.ofHours(4)).ageLabel)
        assertEquals("2d", ready(presenter, Duration.ofHours(50)).ageLabel)
    }

    private fun ready(presenter: WidgetPresenter, age: Duration): WidgetModel.Ready =
        assertIs(presenter.present(loaded(age = age, staleness = Staleness.FRESH)))

    @Test
    fun `twelve-hour clocks are respected`() {
        val model = assertIs<WidgetModel.Ready>(
            presenter(timeFormat = TimeFormat.H12).present(loaded()),
        )
        val window = assertNotNull(model.today)

        assertEquals("8:34am", window.start)
        assertEquals("5:58pm", window.end)
    }

    @Test
    fun `an unavailable state distinguishes no connection from a dead upstream`() {
        val offline = UvState.Unavailable(
            attempts = listOf(
                Attempt(SourceId.OPEN_METEO, Outcome.FAILED_TRANSPORT),
                Attempt(SourceId.MET_NO, Outcome.FAILED_TRANSPORT),
            ),
            reason = UvState.Unavailable.Reason.NO_CACHE,
        )
        val broken = UvState.Unavailable(
            attempts = listOf(Attempt(SourceId.OPEN_METEO, Outcome.FAILED_MALFORMED)),
            reason = UvState.Unavailable.Reason.NO_CACHE,
        )

        assertEquals("No connection", assertIs<WidgetModel.Blank>(presenter().present(offline)).detail)
        assertEquals(
            "No sources responded",
            assertIs<WidgetModel.Blank>(presenter().present(broken)).detail,
        )
    }

    @Test
    fun `each unavailable reason gets its own wording`() {
        fun detail(reason: UvState.Unavailable.Reason) =
            assertIs<WidgetModel.Blank>(
                presenter().present(UvState.Unavailable(emptyList(), reason)),
            ).detail

        assertEquals("Location changed", detail(UvState.Unavailable.Reason.CACHE_WRONG_LOCATION))
        assertEquals("Forecast expired", detail(UvState.Unavailable.Reason.CACHE_EXPIRED))
        assertEquals("Cache unreadable", detail(UvState.Unavailable.Reason.CACHE_CORRUPT))
        assertEquals("Storage unavailable", detail(UvState.Unavailable.Reason.STORE_UNREADABLE))
    }

    @Test
    fun `staleness is carried straight through for the badge and desaturation`() {
        val model = assertIs<WidgetModel.Ready>(
            presenter().present(loaded(age = Duration.ofHours(5), staleness = Staleness.STALE)),
        )

        assertEquals(Staleness.STALE, model.staleness)
        assertEquals("5h", model.ageLabel)
    }

    @Test
    fun `a whole number never crosses the threshold`() {
        // The whole point of the rule: nearest-integer rounding moves 2.6 to 3, so a face
        // drawing a whole number raises an alarm about a day whose window is empty. Every
        // figure below the threshold has to stay below it once drawn, and vice versa.
        val threshold = 3.0

        assertEquals(2, wholeNumber(2.6, threshold), "2.6 is a safe day and stays one")
        assertEquals(2, wholeNumber(2.9, threshold))
        assertEquals(3, wholeNumber(3.0, threshold), "at the threshold counts as above it")
        assertEquals(4, wholeNumber(3.1, threshold), "3.1 is a dangerous day and stays one")

        // Exact integers are left alone in both directions — rounding a 2 to a 1 or a 4 to
        // a 5 would be the rule inventing a difference that is not there.
        assertEquals(2, wholeNumber(2.0, threshold))
        assertEquals(9, wholeNumber(9.0, threshold))

        // Never negative: the sources occasionally return a hair below zero at night, and
        // "UV -0" is not a reading anybody needs to see.
        assertEquals(0, wholeNumber(-0.2, threshold))
    }

    @Test
    fun `the rule follows the user's threshold rather than a constant`() {
        // A user who sets 5.0 has said 4.9 is a day they do not protect against. The figure
        // has to agree with their line, not with the default.
        assertEquals(4, wholeNumber(4.9, 5.0))
        assertEquals(5, wholeNumber(4.9, 4.0), "above a lower threshold, the same value rounds up")
    }

    @Test
    fun `both forms of each figure are offered, formatted`() {
        // One model serves four faces and each picks a form, so neither can be missing and
        // no face is left formatting a Double itself.
        val model = assertIs<WidgetModel.Ready>(presenter().present(loaded()))

        assertEquals("10", model.uvNowWhole, "9.35 is above the threshold, so it rounds up")
        assertEquals("10", model.todayPeakWhole, "as does the 9.4 peak")
        assertEquals("9.4", model.todayPeakDecimal)
        // Pinned as a shape rather than a value: the reading is interpolated, and which way
        // 9.35 lands at one place is a property of the double, not of this code.
        assertTrue(assertNotNull(model.uvNowDecimal).matches(Regex("""9\.\d""")))
    }
}
