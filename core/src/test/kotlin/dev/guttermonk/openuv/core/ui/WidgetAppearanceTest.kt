package dev.guttermonk.openuv.core.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WidgetAppearanceTest {

    @Test
    fun `automatic text contrasts with an explicit background`() {
        assertEquals(
            ResolvedTone.DARK,
            WidgetAppearance(background = WidgetBackground.LIGHT).resolvedTextTone,
        )
        assertEquals(
            ResolvedTone.LIGHT,
            WidgetAppearance(background = WidgetBackground.DARK).resolvedTextTone,
        )
    }

    @Test
    fun `automatic text follows the system when the background does`() {
        // Nothing here can know what the wallpaper looks like behind a transparent widget,
        // so it defers to the same assumption the launcher makes.
        assertEquals(
            ResolvedTone.FOLLOW_SYSTEM,
            WidgetAppearance(background = WidgetBackground.FOLLOW_APP).resolvedTextTone,
        )
        assertEquals(
            ResolvedTone.FOLLOW_SYSTEM,
            WidgetAppearance(background = WidgetBackground.NONE).resolvedTextTone,
        )
    }

    @Test
    fun `an explicit text tone overrides the background entirely`() {
        // Light text on a light background is a legitimate thing to ask for — over a dark
        // wallpaper with a translucent backdrop, for instance.
        WidgetBackground.entries.forEach { background ->
            assertEquals(
                ResolvedTone.LIGHT,
                WidgetAppearance(background = background, textTone = WidgetTextTone.LIGHT)
                    .resolvedTextTone,
                "background=$background",
            )
            assertEquals(
                ResolvedTone.DARK,
                WidgetAppearance(background = background, textTone = WidgetTextTone.DARK)
                    .resolvedTextTone,
                "background=$background",
            )
        }
    }

    @Test
    fun `no background means no opacity, whatever the slider was left at`() {
        // Otherwise a stored opacity gets applied to a backdrop that is meant to be absent,
        // and "none" renders as a faint box.
        val appearance = WidgetAppearance(background = WidgetBackground.NONE, opacity = 0.8f)

        assertEquals(0f, appearance.effectiveOpacity)
    }

    @Test
    fun `opacity is clamped to a drawable range`() {
        assertEquals(1f, WidgetAppearance(opacity = 4f).effectiveOpacity)
        assertEquals(0f, WidgetAppearance(opacity = -1f).effectiveOpacity)
        assertEquals(0.5f, WidgetAppearance(opacity = 0.5f).effectiveOpacity)
    }

    @Test
    fun `text scale is clamped to a legible range`() {
        // Below the floor the 1x1's smallest line stops being readable; above the ceiling
        // the large face's longest line wraps.
        assertEquals(WidgetAppearance.MIN_TEXT_SCALE, WidgetAppearance(textScale = 0.1f).effectiveTextScale)
        assertEquals(WidgetAppearance.MAX_TEXT_SCALE, WidgetAppearance(textScale = 9f).effectiveTextScale)
        assertEquals(1.15f, WidgetAppearance(textScale = 1.15f).effectiveTextScale)
    }

    @Test
    fun `the defaults change nothing about how the widget already looks`() {
        val defaults = WidgetAppearance()

        assertEquals(WidgetBackground.FOLLOW_APP, defaults.background)
        assertEquals(WidgetTextTone.AUTOMATIC, defaults.textTone)
        assertEquals(1f, defaults.effectiveOpacity)
        assertEquals(1f, defaults.effectiveTextScale)
        assertEquals(ResolvedTone.FOLLOW_SYSTEM, defaults.resolvedTextTone)
    }

    @Test
    fun `a face shrinks to fit before it considers dropping anything`() {
        // 140% requested, but only enough room for about 105%. Scaling down keeps all the
        // content; the previous behaviour dropped a line and left "1 safe" in a cell with
        // room for more.
        val fitted = WidgetAppearance.fitScale(
            requested = 1.4f,
            available = 75f,
            neededAtUnitScale = 71f,
        )

        assertTrue(fitted < 1.4f, "should have been limited, was $fitted")
        assertTrue(WidgetAppearance.showsMiniPeak(fitted), "and so keeps its third line")
    }

    @Test
    fun `a generous cell honours the requested scale`() {
        // The point of measuring rather than guessing: a launcher with taller cells should
        // actually give the larger text that was asked for.
        assertEquals(
            1.4f,
            WidgetAppearance.fitScale(requested = 1.4f, available = 200f, neededAtUnitScale = 71f),
        )
    }

    @Test
    fun `fitting never goes below the legible floor`() {
        // A cell too small for the content at any size still stops at the floor, and the
        // shedding rules take over from there.
        val fitted = WidgetAppearance.fitScale(
            requested = 1.4f,
            available = 10f,
            neededAtUnitScale = 71f,
        )

        assertEquals(WidgetAppearance.MIN_TEXT_SCALE, fitted)
    }

    @Test
    fun `an unmeasurable face keeps what it asked for`() {
        // Faces that cannot measure themselves pass nothing, and guessing a cell size for
        // them would be worse than the shedding rules they fall back on.
        assertEquals(
            1.4f,
            WidgetAppearance.fitScale(requested = 1.4f, available = 0f, neededAtUnitScale = 71f),
        )
    }

    @Test
    fun `small faces shed lines rather than truncate at larger type`() {
        // The bug this exists for: at 140% the 2x1 rendered "Safe today" as "Sa…" and
        // every other line likewise, because a face with four fixed lines cannot absorb
        // bigger type. Shedding the least important line keeps the rest readable.
        val normal = WidgetAppearance(textScale = 1f)
        assertTrue(normal.showsBandLabel)
        assertTrue(normal.showsFooter)
        assertTrue(normal.showsMiniPeak)

        val large = WidgetAppearance(textScale = WidgetAppearance.MAX_TEXT_SCALE)
        assertTrue(!large.showsBandLabel)
        assertTrue(!large.showsFooter)
        assertTrue(!large.showsMiniPeak)
    }

    @Test
    fun `lines are shed in order of how little they are missed`() {
        // The band is first to go: the number is already coloured by it. The footer and
        // the 1x1's peak line follow. The status line and the number itself never go.
        val scales = listOf(1.0f, 1.1f, 1.2f, 1.25f, 1.3f, 1.4f)
        val bandGone = scales.indexOfFirst { !WidgetAppearance(textScale = it).showsBandLabel }
        val footerGone = scales.indexOfFirst { !WidgetAppearance(textScale = it).showsFooter }

        assertTrue(bandGone in 1 until footerGone, "band should go before the footer")
    }

    @Test
    fun `shedding is driven by the clamped scale, not the raw one`() {
        // A stored value beyond the range must not shed lines the clamped scale can afford.
        assertEquals(
            WidgetAppearance(textScale = 1f).showsBandLabel,
            WidgetAppearance(textScale = 0.2f).showsBandLabel,
        )
    }

    @Test
    fun `slugs round-trip and are distinct`() {
        // These are the persisted storage format, so a duplicate or a typo would silently
        // map a saved setting onto the wrong value or reset it to the default.
        WidgetBackground.entries.forEach {
            assertEquals(it, WidgetBackground.fromSlug(it.slug))
        }
        WidgetTextTone.entries.forEach {
            assertEquals(it, WidgetTextTone.fromSlug(it.slug))
        }

        assertEquals(
            WidgetBackground.entries.size,
            WidgetBackground.entries.map { it.slug }.distinct().size,
        )
        assertEquals(
            WidgetTextTone.entries.size,
            WidgetTextTone.entries.map { it.slug }.distinct().size,
        )
    }

    @Test
    fun `slugs do not depend on the constant names`() {
        // The point of slugs is that renaming a constant, or R8 obfuscating one, cannot
        // change what is on disk. Asserting the literals keeps that promise checkable.
        assertEquals("none", WidgetBackground.NONE.slug)
        assertEquals("follow-app", WidgetBackground.FOLLOW_APP.slug)
        assertEquals("light", WidgetBackground.LIGHT.slug)
        assertEquals("dark", WidgetBackground.DARK.slug)

        assertEquals("automatic", WidgetTextTone.AUTOMATIC.slug)
        assertEquals("light", WidgetTextTone.LIGHT.slug)
        assertEquals("dark", WidgetTextTone.DARK.slug)
    }

    @Test
    fun `an unknown slug is rejected rather than guessed at`() {
        assertNull(WidgetBackground.fromSlug("retired-option"))
        assertNull(WidgetBackground.fromSlug(null))
        assertNull(WidgetTextTone.fromSlug(""))
    }

    @Test
    fun `every background resolves to some tone`() {
        WidgetBackground.entries.forEach { background ->
            WidgetTextTone.entries.forEach { tone ->
                assertTrue(
                    WidgetAppearance(background = background, textTone = tone)
                        .resolvedTextTone in ResolvedTone.entries,
                )
            }
        }
    }
}
