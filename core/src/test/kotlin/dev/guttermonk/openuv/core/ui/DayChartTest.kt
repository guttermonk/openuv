package dev.guttermonk.openuv.core.ui

import dev.guttermonk.openuv.core.T0
import dev.guttermonk.openuv.core.UvBand
import dev.guttermonk.openuv.core.forecastOf
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DayChartTest {

    @Test
    fun `the chart spans daylight rather than the whole day`() {
        // Most of a day is zero. Plotting midnight to midnight spends the width on a flat
        // line and squeezes the part worth reading into the middle third.
        val chart = assertNotNull(DayChart.of(DAY, T0.plus(Duration.ofHours(12))))

        assertTrue(chart.start.hour >= 5, "started at ${chart.start.hour}")
        assertTrue(chart.end.hour <= 20, "ended at ${chart.end.hour}")
    }

    @Test
    fun `a short day is not stretched to look like a long one`() {
        // Two hours of winter sun across the full width would read as a summer afternoon.
        val winter = forecastOf(
            startAt = T0.plus(Duration.ofHours(11)),
            uv = listOf(0.0, 0.4, 0.9, 0.4, 0.0),
        )

        val chart = assertNotNull(DayChart.of(winter, T0.plus(Duration.ofHours(12))))

        assertTrue(
            Duration.between(chart.start, chart.end).toHours() >= 8,
            "spanned only ${Duration.between(chart.start, chart.end).toHours()} hours",
        )
    }

    @Test
    fun `positions are fractions the canvas can just multiply out`() {
        val chart = assertNotNull(DayChart.of(DAY, T0.plus(Duration.ofHours(12))))

        chart.points.forEach { point ->
            assertTrue(point.x in 0f..1f, "x out of range at ${point.at}: ${point.x}")
            assertTrue(point.y in 0f..1f, "y out of range at ${point.at}: ${point.y}")
        }
        assertEquals(0f, chart.points.first().x, absoluteTolerance = 0.001f)
    }

    @Test
    fun `the axis clears the peak rather than pressing the curve against it`() {
        val chart = assertNotNull(DayChart.of(DAY, T0.plus(Duration.ofHours(12))))

        assertTrue(chart.maxUv > chart.peak, "axis ${chart.maxUv} under peak ${chart.peak}")
        assertTrue(chart.points.maxOf { it.y } < 1f, "the curve touches the ceiling")
    }

    @Test
    fun `a calm day is not drawn as a dramatic one`() {
        // Scaling the axis to a peak of 0.9 would fill the chart with a curve that means
        // nothing at all. A floor on the axis keeps a quiet day looking quiet.
        val calm = forecastOf(uv = listOf(0.0, 0.3, 0.9, 0.3, 0.0))

        val chart = assertNotNull(DayChart.of(calm, T0.plus(Duration.ofHours(2))))

        assertTrue(chart.maxUv >= 4.0, "axis topped out at ${chart.maxUv}")
        assertTrue(chart.points.maxOf { it.y } < 0.3f, "a 0.9 peak should look small")
    }

    @Test
    fun `band stops cover the axis exactly once, bottom to top`() {
        // These become gradient stops. A gap would leave a colourless slice of the curve
        // and an overlap would blend two bands where the boundary should be.
        val chart = assertNotNull(DayChart.of(DAY, T0.plus(Duration.ofHours(12))))

        assertEquals(0f, chart.bands.first().fromY, absoluteTolerance = 0.001f)
        assertEquals(1f, chart.bands.last().toY, absoluteTolerance = 0.001f)
        assertEquals(UvBand.LOW, chart.bands.first().band)

        chart.bands.zipWithNext().forEach { (lower, upper) ->
            assertEquals(
                lower.toY,
                upper.fromY,
                absoluteTolerance = 0.001f,
                "gap or overlap between ${lower.band} and ${upper.band}",
            )
        }
    }

    @Test
    fun `band stops stop at the top of the axis`() {
        // A calm day's axis tops out at 4, so only Low and Moderate are on it. Charting
        // Extreme on a day that never left Low would be a lie told in colour.
        val calm = forecastOf(uv = listOf(0.0, 0.3, 0.9, 0.3, 0.0))
        val chart = assertNotNull(DayChart.of(calm, T0.plus(Duration.ofHours(2))))

        assertTrue(
            chart.bands.none { it.band == UvBand.EXTREME },
            "charted ${chart.bands.map { it.band }}",
        )
        assertEquals(1f, chart.bands.last().toY, absoluteTolerance = 0.001f)
    }

    @Test
    fun `the threshold and the window agree with the window maths`() {
        val chart = assertNotNull(DayChart.of(DAY, T0.plus(Duration.ofHours(12)), threshold = 3.0))

        assertEquals((3.0 / chart.maxUv).toFloat(), chart.thresholdY, absoluteTolerance = 0.001f)
        assertNotNull(chart.windowFromX)
        assertNotNull(chart.windowToX)
        assertTrue(chart.windowFromX!! < chart.windowToX!!)
    }

    @Test
    fun `a day that never crosses has no window to draw`() {
        val calm = forecastOf(uv = listOf(0.0, 0.3, 0.9, 0.3, 0.0))

        val chart = assertNotNull(DayChart.of(calm, T0.plus(Duration.ofHours(2))))

        assertNull(chart.windowFromX)
        assertNull(chart.windowToX)
    }

    @Test
    fun `now is marked only while it falls inside the charted span`() {
        val inside = assertNotNull(DayChart.of(DAY, T0.plus(Duration.ofHours(10))))
        assertNotNull(inside.nowX)

        // Before first light. The day is still chartable — the span runs from 06:00 — but
        // 03:00 is off its left edge and marking it would put the dot outside the plot.
        val early = assertNotNull(DayChart.of(DAY, T0.plus(Duration.ofHours(3))))
        assertNull(early.nowX, "marked 03:00 on a chart starting ${early.start.hour}:00")
    }

    @Test
    fun `a day the forecast does not reach is absent rather than flat`() {
        // A flat line at zero reads as "no sun today", which is a claim. Nothing is not.
        assertNull(DayChart.of(DAY, T0.plus(Duration.ofDays(9))))
    }

    @Test
    fun `hour ticks stay inside the span and are few enough to read`() {
        val chart = assertNotNull(DayChart.of(DAY, T0.plus(Duration.ofHours(12))))

        assertTrue(chart.hourTicks.isNotEmpty())
        assertTrue(chart.hourTicks.size <= 8, "drew ${chart.hourTicks.size} ticks")
        chart.hourTicks.forEach {
            assertTrue(it.x in 0f..1f, "tick at ${it.hour} sits at ${it.x}")
            assertTrue(it.hour in 0..23)
        }
    }

    private companion object {
        /** Sunrise to sunset over a day that peaks well into the High band. */
        val DAY = forecastOf(
            startAt = T0,
            uv = listOf(
                0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                0.3, 1.4, 3.1, 5.2, 6.8, 7.4,
                7.1, 6.0, 4.3, 2.4, 0.9, 0.1,
                0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
            ),
        )
    }
}
