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
    fun `every margin the slider offers is honoured in full`() {
        // The regression this replaces: stopping the text at MIN_TEXT_SCALE capped the 1x1
        // at about 15dp a side and the 2x1 at 11, so a background could no longer be taken
        // down to the height of the app icons beside it. The margin is the user saying how
        // big the background should be; the text is what gives way.
        // 20dp a side is roughly what it takes to bring a widget down to the height of the
        // app icons next to it, which is what this is for and what stopped working.
        val needed = 2 * ICON_MATCHING_INSET

        WidgetFace.entries.forEach { face ->
            val resolved = FaceGeometry.layout(
                face = face,
                rows = face.defaults,
                requested = 1f,
                verticalPaddingDp = needed,
            )

            assertEquals(
                needed,
                resolved.verticalPadding,
                absoluteTolerance = TOLERANCE,
                "$face would not take a ${ICON_MATCHING_INSET}dp margin",
            )
            assertTrue(
                FaceGeometry.maxVerticalPadding(face, face.defaults, 1f) >= needed,
                "$face reports a limit below what it in fact accepts",
            )
        }
    }

    @Test
    fun `normal padding is exactly what every face drew before it was adjustable`() {
        // The default has to be invisible. These are the figures each face had hardcoded.
        assertEquals(12f, FaceGeometry.containerPaddingDp(WidgetFace.LARGE))
        assertEquals(8f, FaceGeometry.containerPaddingDp(WidgetFace.COMPACT))
        assertEquals(3f, FaceGeometry.containerPaddingDp(WidgetFace.MINI))

        WidgetFace.entries.forEach { face ->
            assertEquals(WidgetPadding.NORMAL, WidgetAppearance().paddingFor(face), "$face")
        }
        assertEquals(1f, WidgetPadding.NORMAL.factor)
    }

    @Test
    fun `padding is settled per face, like text size and rows`() {
        // All three compete for the same height, and that height differs by a factor of
        // four between the 1x1 and the 4x2, so one shared setting could not serve them.
        val tightened = WidgetAppearance()
            .mapFace(WidgetFace.COMPACT) { it.copy(padding = WidgetPadding.NONE) }

        assertEquals(WidgetPadding.NONE, tightened.paddingFor(WidgetFace.COMPACT))
        assertEquals(WidgetPadding.NORMAL, tightened.paddingFor(WidgetFace.LARGE))
        assertEquals(WidgetPadding.NORMAL, tightened.paddingFor(WidgetFace.MINI))
    }

    @Test
    fun `tightening the padding buys text size back`() {
        // The reason it is adjustable: on the 2x1 this padding is about a fifth of what
        // the face needs, so it is a real lever on how large the text can be.
        val face = WidgetFace.COMPACT
        val rows = face.defaults
        val margin = 2 * ICON_MATCHING_INSET

        val previous = WidgetPadding.entries.map { padding ->
            FaceGeometry.drawnScale(
                face = face,
                rows = rows,
                requested = 1f,
                verticalPaddingDp = margin,
                paddingFactor = padding.factor,
            )
        }

        // Listed loosest-last, so each step up in padding costs type.
        previous.zipWithNext().forEach { (tighter, looser) ->
            assertTrue(tighter > looser, "padding should cost type: $tighter then $looser")
        }
    }

    @Test
    fun `padding counts against the budget wherever it is asked about`() {
        // contentDp, layout and maxVerticalPadding all have to agree, or the settings
        // screen quotes one number and the widget draws another.
        WidgetFace.entries.forEach { face ->
            val none = FaceGeometry.contentDp(face, face.defaults, paddingFactor = 0f)
            val normal = FaceGeometry.contentDp(face, face.defaults, paddingFactor = 1f)

            assertEquals(
                2 * FaceGeometry.containerPaddingDp(face),
                normal - none,
                absoluteTolerance = TOLERANCE,
                "$face padding is not counted consistently",
            )
            assertTrue(
                FaceGeometry.maxVerticalPadding(face, face.defaults, 1f, paddingFactor = 0f) >
                    FaceGeometry.maxVerticalPadding(face, face.defaults, 1f, paddingFactor = 1f),
                "$face should afford a larger margin with no inner padding",
            )
        }
    }

    @Test
    fun `a margin shrinks the text past the floor automatic fitting stops at`() {
        // The two floors are different on purpose. Rows competing for a cell stop at
        // MIN_TEXT_SCALE, because capping the rows was the better answer there. A margin
        // is not automatic, so it may go further.
        val face = WidgetFace.MINI

        val resolved = FaceGeometry.layout(face, face.defaults, 1f, verticalPaddingDp = 40f)

        assertTrue(
            resolved.scale < WidgetAppearance.MIN_TEXT_SCALE,
            "should have gone below the automatic floor, drew ${resolved.scale}",
        )
        assertTrue(
            resolved.scale >= WidgetAppearance.MIN_INSET_TEXT_SCALE,
            "but never below the absolute one",
        )
        assertEquals(40f, resolved.verticalPadding, absoluteTolerance = TOLERANCE)
    }

    @Test
    fun `a margin past even the absolute floor yields rather than clipping`() {
        // Not reachable from the slider, but the arithmetic has to land somewhere, and
        // clipping is the one outcome that is never acceptable.
        val face = WidgetFace.COMPACT
        val absurd = FaceGeometry.budgetDp.getValue(face)

        val resolved = FaceGeometry.layout(face, face.defaults, 1f, verticalPaddingDp = absurd)

        assertEquals(
            WidgetAppearance.MIN_INSET_TEXT_SCALE,
            resolved.scale,
            absoluteTolerance = TOLERANCE,
            "text should have bottomed out",
        )
        assertTrue(resolved.verticalPadding < absurd, "then the margin gives back the rest")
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
    fun `uncapped, the compact face is legible only at the floor`() {
        // Every one of its rows at once fits, but only by being squeezed to 80%, where its
        // smallest line lands at 8sp on a two-cell widget. So the cap earns its place by
        // keeping the result readable rather than by keeping it inside the box — the floor
        // already does that, with about half a dp to spare.
        //
        // That margin is thin enough to be worth watching: one more row here, or one
        // notably taller, and the floor would be asked for more than it can give.
        val needed = FaceGeometry.contentDp(WidgetFace.COMPACT, WidgetRows())
        val budget = FaceGeometry.budgetDp.getValue(WidgetFace.COMPACT)
        val squeezed = needed * WidgetAppearance.MIN_TEXT_SCALE

        assertTrue(squeezed <= budget + TOLERANCE, "$squeezed against $budget")
        assertTrue(
            squeezed > budget * 0.99f,
            "there should be essentially no slack; recheck the cap if this loosens",
        )
    }

    @Test
    fun `the 1x1 has arithmetic room for a third row that was never measured`() {
        // Recorded rather than acted on. Three of its four optional rows compute to about
        // 101%, which would argue for a cap of 3 — but the only measurement ever taken on
        // that face was of two rows, and extrapolating from the line estimates is precisely
        // what has been wrong in both directions before. The cap stays where the evidence
        // is until a third row has actually been looked at on a screen.
        val all = WidgetFace.MINI.optional
            .fold(WidgetRows.NONE) { rows, row -> rows.with(row, true) }

        assertEquals(3, WidgetFace.MINI.optional.size)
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
        // The 4x2 is no longer at its measured 110%, and should not be. Its content has
        // changed on both sides since: a larger footer and advice line, against a headline
        // that pairing the peak took from 56sp to 43. The budget did not move — it
        // describes the cell — so the scale is simply whatever fills that cell now.
        assertEquals(
            191.4f / FaceGeometry.contentDp(WidgetFace.LARGE, WidgetFace.LARGE.defaults),
            FaceGeometry.drawnScale(WidgetFace.LARGE, WidgetFace.LARGE.defaults, 1.4f),
            absoluteTolerance = TOLERANCE,
        )
    }

    @Test
    fun `the large headline's height follows what it is drawing`() {
        // Pairing the peak beside the reading takes the headline from 56sp to 43, which is
        // real height the face no longer needs. Reserving the tall figure regardless was
        // what left it holding back room it could not spend; reserving the short one
        // regardless would clip whenever someone turned the pairing off.
        val rows = WidgetFace.LARGE.defaults

        val solo = FaceGeometry.contentDp(WidgetFace.LARGE, rows, shape = HeadlineShape.SOLO)
        val paired = FaceGeometry.contentDp(WidgetFace.LARGE, rows, shape = HeadlineShape.PAIRED)

        assertTrue(solo > paired, "solo $solo should need more than paired $paired")
        assertTrue(
            FaceGeometry.drawnScale(WidgetFace.LARGE, rows, 1.4f, shape = HeadlineShape.SOLO) <
                FaceGeometry.drawnScale(
                    WidgetFace.LARGE,
                    rows,
                    1.4f,
                    shape = HeadlineShape.PAIRED,
                ),
            "the taller headline should leave less room for type",
        )
    }

    @Test
    fun `the large face still fits at every scale with the taller headline`() {
        // The case that would clip if the estimate followed only the paired shape.
        val budget = FaceGeometry.budgetDp.getValue(WidgetFace.LARGE)

        legalRowSets(WidgetFace.LARGE).forEach { rows ->
            SCALES.forEach { requested ->
                val drawn = FaceGeometry.drawnScale(
                    WidgetFace.LARGE,
                    rows,
                    requested,
                    shape = HeadlineShape.SOLO,
                )
                val needed = FaceGeometry.contentDp(
                    WidgetFace.LARGE,
                    rows,
                    shape = HeadlineShape.SOLO,
                ) * drawn

                assertTrue(needed <= budget + TOLERANCE, "$rows at $requested needs $needed")
            }
        }
    }

    @Test
    fun `a stacked reading counts towards the compact face's height`() {
        // The bug: the reading sits beside the rows there, so it was modelled as costing
        // nothing — true while it was a single figure shorter than any row set worth
        // drawing, and false once it became two lines and a rule. With few rows on, the
        // face was sized from a column the reading was already taller than, and the
        // padding and margin settings moved everything except the reading.
        val sparse = WidgetRows.NONE.with(WidgetRows.Row.WINDOW, true)

        val flat = FaceGeometry.contentDp(WidgetFace.COMPACT, sparse, shape = HeadlineShape.PAIRED)
        val tall = FaceGeometry.contentDp(WidgetFace.COMPACT, sparse, shape = HeadlineShape.STACKED)

        assertTrue(tall > flat, "stacked $tall should exceed inline $flat")
    }

    @Test
    fun `a stacked reading still responds to padding`() {
        // What was actually reported. Loosening the padding has to cost the reading type
        // even when the reading, not the rows, is the tallest thing on the face.
        val sparse = WidgetRows.NONE.with(WidgetRows.Row.WINDOW, true)

        val tight = FaceGeometry.drawnScale(
            face = WidgetFace.COMPACT,
            rows = sparse,
            requested = WidgetAppearance.MAX_TEXT_SCALE,
            paddingFactor = WidgetPadding.NONE.factor,
            shape = HeadlineShape.STACKED,
        )
        val roomy = FaceGeometry.drawnScale(
            face = WidgetFace.COMPACT,
            rows = sparse,
            requested = WidgetAppearance.MAX_TEXT_SCALE,
            paddingFactor = WidgetPadding.ROOMY.factor,
            shape = HeadlineShape.STACKED,
        )

        assertTrue(tight > roomy, "padding should cost type: $tight then $roomy")
    }

    @Test
    fun `counting the reading did not move any face's defaults`() {
        // It is the taller of the two columns, not their sum, so a default row set that
        // already outgrows the reading is unaffected — which is what keeps three measured
        // calibrations describing the faces they were measured against.
        assertEquals(
            FaceGeometry.contentDp(WidgetFace.COMPACT, WidgetFace.COMPACT.defaults),
            FaceGeometry.contentDp(
                WidgetFace.COMPACT,
                WidgetFace.COMPACT.defaults,
                shape = HeadlineShape.STACKED,
            ),
        )
        assertEquals(76f, FaceGeometry.contentDp(WidgetFace.COMPACT, WidgetFace.COMPACT.defaults))
    }

    @Test
    fun `a row drawn on another line is not also reserved height of its own`() {
        // linesUsed knew about attachment and the height estimate did not, so the 4x1
        // reserved 14dp for an average that shares the window's line. A face that believes
        // it needs height it does not shrinks its text to free room never occupied.
        val both = WidgetRows.NONE
            .with(WidgetRows.Row.WINDOW, true)
            .with(WidgetRows.Row.AVERAGE, true)
        val windowOnly = WidgetRows.NONE.with(WidgetRows.Row.WINDOW, true)

        assertEquals(
            FaceGeometry.contentDp(WidgetFace.WIDE, windowOnly),
            FaceGeometry.contentDp(WidgetFace.WIDE, both),
            absoluteTolerance = TOLERANCE,
            "the average should ride the window line for free",
        )

        // On the 2x1 it has a line of its own and must still be paid for.
        assertTrue(
            FaceGeometry.contentDp(WidgetFace.COMPACT, both) >
                FaceGeometry.contentDp(WidgetFace.COMPACT, windowOnly),
        )
    }

    @Test
    fun `a rider whose host is hidden is still reserved for`() {
        // It is drawn where the host would have been rather than dropped with it.
        //
        // Measured against a stack tall enough to be what sets the height: with one or two
        // rows the reading beside them is taller, and the face's height says nothing about
        // the rows at all.
        val base = WidgetRows.NONE
            .with(WidgetRows.Row.ADVICE, true)
            .with(WidgetRows.Row.TOMORROW, true)
        val orphaned = base.with(WidgetRows.Row.AVERAGE, true)

        assertTrue(
            FaceGeometry.contentDp(WidgetFace.WIDE, orphaned) >
                FaceGeometry.contentDp(WidgetFace.WIDE, base),
            "an average with no window to ride takes a line of its own",
        )
    }

    @Test
    fun `a budget describes the cell, not the content put in it`() {
        // The two were coupled: budgetDp was computed from contentDp, so making a line
        // taller grew the budget in step and the face went on permitting the scale it had
        // when its content was shorter — over-permitting by exactly what had been added.
        //
        // Decoupled, a taller row costs headroom, which is the only honest answer when the
        // launcher's cell has not changed.
        WidgetFace.entries.forEach { face ->
            val taller = FaceGeometry.contentDp(face, face.defaults) + 10f
            val budget = FaceGeometry.budgetDp.getValue(face)

            assertTrue(
                budget < taller * 1.2f,
                "$face budget $budget tracks its content rather than its cell",
            )
        }

        // Stated outright: these are measurements, and nothing derives them.
        assertEquals(90.0f, FaceGeometry.budgetDp.getValue(WidgetFace.MINI))
        assertEquals(83.6f, FaceGeometry.budgetDp.getValue(WidgetFace.COMPACT))
        assertEquals(191.4f, FaceGeometry.budgetDp.getValue(WidgetFace.LARGE))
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

        listOf(WidgetRows.Row.BAND, WidgetRows.Row.AVERAGE).forEach { row ->
            assertEquals(
                FaceGeometry.contentDp(WidgetFace.LARGE, full),
                FaceGeometry.contentDp(WidgetFace.LARGE, full.with(row, false)),
                absoluteTolerance = TOLERANCE,
                "$row should be free on the large face",
            )
        }
    }

    /** Every row set a face would actually accept — within its own rows and its own cap. */
    private fun legalRowSets(face: WidgetFace): List<WidgetRows> = (0 until 128)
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

        /**
         * About what it takes to bring a widget down to the height of the app icons it
         * sits beside, per side. Measured off a home screen rather than derived — launcher
         * cells reserve room for a label that a widget cell does not.
         */
        const val ICON_MATCHING_INSET = 20f
    }
}
