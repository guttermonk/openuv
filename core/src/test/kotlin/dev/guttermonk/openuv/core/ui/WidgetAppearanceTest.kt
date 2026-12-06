package dev.guttermonk.openuv.core.ui

import kotlin.test.Test
import kotlin.test.assertEquals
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
