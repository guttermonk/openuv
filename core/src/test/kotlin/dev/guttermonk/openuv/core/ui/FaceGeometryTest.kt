package dev.guttermonk.openuv.core.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The claim the caps exist to make true: whatever a user picks, it fits.
 *
 * Worth stating plainly because the cap is a count and the budget is a height, and a count
 * is only a proxy. Rows differ by up to 6dp, so "four rows" is not one number — these tests
 * walk every legal combination instead of trusting that the tallest resembles the default.
 */
class FaceGeometryTest {

    @Test
    fun `every legal row set fits at every scale the slider offers`() {
        // The invariant. Overflow is possible when fitScale hits its floor and still cannot
        // shrink far enough, so what is actually being checked is that the cap keeps each
        // face's worst case inside what the floor can absorb.
        WidgetFace.entries.forEach { face ->
            val budget = FaceGeometry.budgetDp.getValue(face)
            if (budget.isInfinite()) return@forEach

            legalRowSets(face).forEach { rows ->
                SCALES.forEach { requested ->
                    val drawn = FaceGeometry.drawnScale(face, rows, requested)
                    val needed = FaceGeometry.contentDp(face, rows) * drawn

                    assertTrue(
                        needed <= budget + TOLERANCE,
                        "$face at $requested with $rows needs $needed of $budget",
                    )
                }
            }
        }
    }

    @Test
    fun `a margin never clips the content, at any size`() {
        // The bug this test exists for: a 20dp margin top and bottom on the 1x1 took 40dp
        // off a 90dp budget, leaving 50 for content that needs 60 at the smallest type it
        // will draw. Text shrinking alone cannot absorb a margin past that point, so the
        // margin has to give the remainder back.
        WidgetFace.entries.forEach { face ->
            val budget = FaceGeometry.budgetDp.getValue(face)
            if (budget.isInfinite()) return@forEach

            legalRowSets(face).forEach { rows ->
                SCALES.forEach { requested ->
                    (0..2 * WidgetAppearance.MAX_INSET.toInt() step 2).forEach { padding ->
                        val resolved = FaceGeometry.layout(
                            face = face,
                            rows = rows,
                            requested = requested,
                            verticalPaddingDp = padding.toFloat(),
                        )
                        val used = FaceGeometry.contentDp(face, rows) * resolved.scale +
                            resolved.verticalPadding

                        assertTrue(
                            used <= budget + TOLERANCE,
                            "$face at $requested with ${padding}dp margin uses $used of $budget",
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `the text gives way before the margin does`() {
        // Order matters: a margin is set for a reason — matching the icons beside it — so
        // it is honoured as far as the text can be shrunk, and only yields after that.
        val face = WidgetFace.MINI
        val rows = face.defaults

        // 20 of the budget's 90, against content needing 75 at full size: past the 15 of
        // slack there is, so the type shrinks, but nowhere near the floor.
        val modest = FaceGeometry.layout(face, rows, 1f, verticalPaddingDp = 20f)
        assertEquals(20f, modest.verticalPadding, "a margin this size costs only type")
        assertTrue(modest.scale < 1f, "and it did cost type, drew ${modest.scale}")
        assertTrue(modest.scale > WidgetAppearance.MIN_TEXT_SCALE, "but not all of it")

        val excessive = FaceGeometry.layout(face, rows, 1f, verticalPaddingDp = 40f)
        assertEquals(
            WidgetAppearance.MIN_TEXT_SCALE,
            excessive.scale,
            "type should bottom out first",
        )
        assertTrue(
            excessive.verticalPadding < 40f,
            "then the margin yields, kept ${excessive.verticalPadding}",
        )
    }

    @Test
    fun `the reported margin limit is the largest that actually fits`() {
        // What the settings screen quotes. It has to be reachable, not merely close.
        WidgetFace.entries.forEach { face ->
            val budget = FaceGeometry.budgetDp.getValue(face)
            if (budget.isInfinite()) return@forEach

            val limit = FaceGeometry.maxVerticalPadding(face, face.defaults, 1f)
            val atLimit = FaceGeometry.layout(
                face = face,
                rows = face.defaults,
                requested = 1f,
                verticalPaddingDp = limit,
            )

            assertEquals(limit, atLimit.verticalPadding, absoluteTolerance = TOLERANCE)
            assertTrue(
                FaceGeometry.contentDp(face, face.defaults) * atLimit.scale + limit
                    <= budget + TOLERANCE,
                "$face claims $limit but does not fit at it",
            )
        }
    }

    @Test
    fun `an uncapped face is legible only at the floor, which is what the cap buys back`() {
        // The negative control, and not the one expected: six rows on the compact face do
        // not overflow. They fit, at 80%, which puts its smallest line at 8sp on a 2x1.
        //
        // So the cap earns its place by keeping the result readable rather than by keeping
        // it inside the box — the floor already does that here. Worth stating precisely,
        // because "without a cap it would clip" is the more intuitive claim and it is wrong
        // at these numbers.
        val everything = WidgetRows()
        val squeezed = FaceGeometry.drawnScale(WidgetFace.COMPACT, everything, 1.4f)
        val atCap = FaceGeometry.drawnScale(
            WidgetFace.COMPACT,
            WidgetFace.COMPACT.defaults,
            1.4f,
        )

        assertTrue(squeezed < 0.85f, "six rows should sit near the floor, drew $squeezed")
        assertTrue(atCap > squeezed + 0.25f, "the cap should buy real size back, $atCap")
    }

    @Test
    fun `the compact face has almost no slack beyond its cap`() {
        // How narrowly the above holds: six rows need about 104dp of an 83.6dp budget and
        // fit only because the floor permits a 20% squeeze. One further row, or one notably
        // taller, would clip instead of shrinking — so the cap is also what keeps the floor
        // from being asked for more than it can give.
        val needed = FaceGeometry.contentDp(WidgetFace.COMPACT, WidgetRows())
        val budget = FaceGeometry.budgetDp.getValue(WidgetFace.COMPACT)

        assertTrue(
            needed * WidgetAppearance.MIN_TEXT_SCALE <= budget + TOLERANCE,
            "six rows need ${needed * WidgetAppearance.MIN_TEXT_SCALE} of $budget",
        )
        assertTrue(
            needed * WidgetAppearance.MIN_TEXT_SCALE > budget * 0.99f,
            "there should be essentially no slack left; recheck the cap if this loosens",
        )
    }

    @Test
    fun `the 1x1 has arithmetic room for a third row that was never measured`() {
        // Recorded rather than acted on. All three of its optional rows compute to about
        // 101%, which would argue for a cap of 3 — but the only measurement ever taken on
        // that face was of two rows, and extrapolating from the line estimates is precisely
        // what has been wrong in both directions before. The cap stays where the evidence
        // is until a third row has actually been looked at on a screen.
        val all = WidgetFace.MINI.optional.fold(WidgetRows.NONE) { rows, row ->
            rows.with(row, true)
        }

        assertTrue(FaceGeometry.drawnScale(WidgetFace.MINI, all, 1.4f) > 1f)
        assertEquals(2, WidgetFace.MINI.cap)
    }

    @Test
    fun `the defaults draw at exactly the scale they were measured at`() {
        // The calibration, read back. The 1x1 was seen to overflow above 120% and the 2x1
        // above 110%, both showing their defaults — so asking for more than that with the
        // default rows must land on precisely those figures.
        assertEquals(
            1.2f,
            FaceGeometry.drawnScale(WidgetFace.MINI, WidgetFace.MINI.defaults, 1.4f),
            absoluteTolerance = TOLERANCE,
        )
        assertEquals(
            1.1f,
            FaceGeometry.drawnScale(WidgetFace.COMPACT, WidgetFace.COMPACT.defaults, 1.4f),
            absoluteTolerance = TOLERANCE,
        )
        assertEquals(
            1.1f,
            FaceGeometry.drawnScale(WidgetFace.LARGE, WidgetFace.LARGE.defaults, 1.4f),
            absoluteTolerance = TOLERANCE,
        )
    }

    @Test
    fun `the large face still fits at 100 percent, which is where it was reported fine`() {
        // The other half of the same report: fine at 100%, clipped above 110%. A budget
        // read back from the upper figure has to leave the lower one untouched.
        assertEquals(
            1f,
            FaceGeometry.drawnScale(WidgetFace.LARGE, WidgetFace.LARGE.defaults, 1f),
            absoluteTolerance = TOLERANCE,
        )
    }

    @Test
    fun `dropping a row raises the ceiling it was holding down`() {
        // The trade the settings screen promises. Each face's defaults are at their cap, so
        // turning any one row off must buy measurably more type.
        WidgetFace.entries.forEach { face ->
            if (FaceGeometry.budgetDp.getValue(face).isInfinite()) return@forEach

            val full = face.defaults
            val atCap = FaceGeometry.drawnScale(face, full, WidgetAppearance.MAX_TEXT_SCALE)

            WidgetRows.Row.OPTIONAL.filter { full.shows(it) }.forEach { row ->
                val fewer = full.with(row, false)
                // A row that shares a line with another costs no height, so hiding it
                // cannot buy any. Those are covered by their own test.
                if (FaceGeometry.contentDp(face, fewer) >= FaceGeometry.contentDp(face, full)) {
                    return@forEach
                }

                val loosened = FaceGeometry.drawnScale(
                    face,
                    fewer,
                    WidgetAppearance.MAX_TEXT_SCALE,
                )

                assertTrue(
                    loosened > atCap,
                    "$face without $row still draws at $loosened, no better than $atCap",
                )
            }
        }
    }

    @Test
    fun `a cramped cell narrows the budget but a generous one does not widen it`() {
        val face = WidgetFace.COMPACT
        val rows = face.defaults
        val budget = FaceGeometry.budgetDp.getValue(face)

        // Half the height it was calibrated for: shrink further.
        val cramped = FaceGeometry.drawnScale(face, rows, 1.4f, availableDp = budget / 2f)
        assertTrue(cramped < 1.1f, "a half-height cell should shrink, drew $cramped")

        // Twice the height: the line estimates are no more trustworthy for being given more
        // room, so the measured budget still rules.
        val generous = FaceGeometry.drawnScale(face, rows, 1.4f, availableDp = budget * 2f)
        assertEquals(1.1f, generous, absoluteTolerance = TOLERANCE)
    }

    @Test
    fun `a larger system font costs the widget type of its own`() {
        // sp is multiplied by the device setting before any of this applies, so ignoring it
        // made every estimate too small on a phone whose font is already enlarged.
        val face = WidgetFace.MINI
        val rows = face.defaults

        val normal = FaceGeometry.drawnScale(face, rows, 1.4f, fontScale = 1f)
        val enlarged = FaceGeometry.drawnScale(face, rows, 1.4f, fontScale = 1.3f)

        assertTrue(enlarged < normal, "enlarged $enlarged should be under normal $normal")
    }

    @Test
    fun `every face is bounded by a measurement, not by the launcher's word`() {
        // The 4x2 went without a budget on the grounds that nothing had been seen to
        // overflow there, which described what had been looked at rather than the face.
        // Its footer clipped above 110% like the rest.
        WidgetFace.entries.forEach { face ->
            assertTrue(
                FaceGeometry.budgetDp.getValue(face).isFinite(),
                "$face is still trusting the reported cell size",
            )
        }
    }

    @Test
    fun `rows that share a line cost no height, and so buy none back`() {
        // On the 4x2 the band sits beside the number and the peak shares the window's
        // line. Hiding either frees nothing, which is why the general "fewer rows buys
        // larger text" check has to ask what a row actually costs rather than assume.
        val full = WidgetFace.LARGE.defaults

        listOf(WidgetRows.Row.BAND, WidgetRows.Row.PEAK_AVERAGE).forEach { row ->
            assertEquals(
                FaceGeometry.contentDp(WidgetFace.LARGE, full),
                FaceGeometry.contentDp(WidgetFace.LARGE, full.with(row, false)),
                absoluteTolerance = TOLERANCE,
                "$row should be free on the large face",
            )
        }
    }

    /** Every row set a face would actually accept — within its own rows and its own cap. */
    private fun legalRowSets(face: WidgetFace): List<WidgetRows> = (0 until 64)
        .map { bits ->
            WidgetRows.Row.OPTIONAL.foldIndexed(WidgetRows.NONE) { index, rows, row ->
                rows.with(row, bits shr index and 1 == 1)
            }
        }
        .map(face::normalize)
        .distinct()

    private companion object {
        /** Every position the slider can be left in, in 5% steps. */
        val SCALES: List<Float> = (16..28).map { it / 20f }

        /** Floating-point slack only; not a fudge factor for the estimates. */
        const val TOLERANCE = 0.001f
    }
}
