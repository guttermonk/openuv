package dev.guttermonk.openuv.widget

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.glance.color.ColorProvider as dayNight
import androidx.glance.unit.ColorProvider
import dev.guttermonk.openuv.core.Staleness
import dev.guttermonk.openuv.core.UvBand
import dev.guttermonk.openuv.core.ui.ResolvedTone
import dev.guttermonk.openuv.core.ui.WidgetAppearance
import dev.guttermonk.openuv.core.ui.WidgetBackground
import dev.guttermonk.openuv.core.ui.WidgetRows

/**
 * Appearance settings turned into the handful of values a face actually draws with.
 *
 * Resolved once per draw and passed down, so no composable reaches for a global palette and
 * no font size is written as a bare number. Band colours are deliberately *not* here: they
 * encode severity, and a user-chosen text colour has no business overriding them.
 */
internal data class FaceStyle(
    val surface: ColorProvider,
    val primaryText: ColorProvider,
    val secondaryText: ColorProvider,
    val muted: ColorProvider,
    val warning: ColorProvider,
    val scale: Float,
    /**
     * Which optional lines the small faces still have room for at this scale. Decided in
     * `:core` where it can be tested, rather than by each composable guessing.
     */
    val showsBandLabel: Boolean,
    val showsFooter: Boolean,
    val showsMiniPeak: Boolean,
    /** Which rows the user has asked to see. */
    val rows: WidgetRows,
) {
    /** Every font size on every face goes through here, so one setting moves all of them. */
    fun sp(base: Int): TextUnit = (base * scale).sp

    fun band(band: UvBand): ColorProvider = UvColors.band(band)

    fun headline(band: UvBand, staleness: Staleness): ColorProvider = when (staleness) {
        Staleness.FRESH -> UvColors.band(band)
        Staleness.STALE, Staleness.VERY_STALE -> muted
    }

    companion object {
        /**
         * Line heights at 100%, in dp. Text occupies roughly 1.25x its point size once
         * leading is counted.
         *
         * The small faces deliberately keep their number closer in size to the lines
         * beneath it than they once did. A 32sp number over 11sp and 9sp lines meant the
         * caption was a third the size of what it captioned, so raising the overall scale
         * fed the number first and left the readable content behind.
         */
        private val MINI_LINES = mapOf(
            WidgetRows.Row.NUMBER to 36f,
            WidgetRows.Row.WINDOW to 18f,
            WidgetRows.Row.PEAK_AVERAGE to 15f,
        )

        /**
         * The large face. Band shares the number's row and peak/average share the window
         * line, so neither adds height of its own.
         */
        private val FULL_LINES = mapOf(
            WidgetRows.Row.NUMBER to 68f,
            WidgetRows.Row.ADVICE to 16f,
            WidgetRows.Row.WINDOW to 19f,
            WidgetRows.Row.TOMORROW to 16f,
            WidgetRows.Row.FOOTER to 13f,
        )

        private val COMPACT_LINES = mapOf(
            WidgetRows.Row.BAND to 14f,
            WidgetRows.Row.WINDOW to 19f,
            WidgetRows.Row.PEAK_AVERAGE to 14f,
            WidgetRows.Row.FOOTER to 13f,
        )

        /**
         * What a face's visible rows occupy at 100%, in dp. Turning a row off therefore
         * buys room for the rest rather than just leaving a gap.
         */
        /**
         * @param fontScale the device's own text-size setting. `sp` is multiplied by it
         *   before anything here applies, so leaving it out made every estimate too small
         *   on a phone whose system font is already enlarged.
         */
        fun miniContentDp(rows: WidgetRows, fontScale: Float): Float =
            (rows.contentDp(MINI_LINES) + MINI_PADDING) * fontScale

        fun compactContentDp(rows: WidgetRows, fontScale: Float): Float =
            (rows.contentDp(COMPACT_LINES) + COMPACT_PADDING) * fontScale

        fun fullContentDp(rows: WidgetRows, fontScale: Float): Float =
            (rows.contentDp(FULL_LINES) + FULL_PADDING) * fontScale

        private const val MINI_PADDING: Float = 6f
        private const val COMPACT_PADDING: Float = 16f

        /** Padding plus the three fixed spacers between the large face's blocks. */
        private const val FULL_PADDING: Float = 36f

        /**
         * Hard ceilings on the small faces, observed rather than calculated.
         *
         * These are the points at which each face was seen to overflow on a device: the
         * 1x1 above 120%, the 2x1 above 110%. Several attempts to derive them from line
         * heights and the size the launcher reports were wrong in both directions, so the
         * measurements stand in front of the arithmetic.
         *
         * The fitting still runs and can shrink below these — a smaller cell or a larger
         * system font should still be accommodated — but it cannot raise them. The large
         * face has real room and keeps the full range.
         */
        const val MINI_MAX_SCALE: Float = 1.2f
        const val COMPACT_MAX_SCALE: Float = 1.1f

        /**
         * @param fitLimit the largest scale this face has room for, from
         *   [WidgetAppearance.fitScale]. Omitted by faces that cannot measure themselves,
         *   which then keep the requested scale and fall back on shedding lines.
         */
        fun of(
            appearance: WidgetAppearance,
            fitLimit: Float = Float.POSITIVE_INFINITY,
        ): FaceStyle {
            val alpha = appearance.effectiveOpacity
            // Shrink to fit before considering dropping anything, and judge what still
            // fits against the scale actually being drawn rather than the one requested.
            val scale = minOf(appearance.effectiveTextScale, fitLimit)

            val surface = when (appearance.background) {
                // Transparent still has to be a colour: Glance needs something to set, and
                // alpha 0 is what makes the backdrop disappear rather than go black.
                WidgetBackground.NONE -> ColorProvider(Color.Transparent)
                WidgetBackground.FOLLOW_APP -> dayNight(
                    UvColors.LIGHT_SURFACE.copy(alpha = alpha),
                    UvColors.DARK_SURFACE.copy(alpha = alpha),
                )
                WidgetBackground.LIGHT -> ColorProvider(UvColors.LIGHT_SURFACE.copy(alpha = alpha))
                WidgetBackground.DARK -> ColorProvider(UvColors.DARK_SURFACE.copy(alpha = alpha))
            }

            // FOLLOW_SYSTEM stays a day/night provider rather than being resolved now: the
            // platform swaps it at draw time, so a widget left on screen through a theme
            // change repaints itself without waiting for a refresh.
            fun text(onLight: Color, onDark: Color): ColorProvider =
                when (appearance.resolvedTextTone) {
                    ResolvedTone.DARK -> ColorProvider(onLight)
                    ResolvedTone.LIGHT -> ColorProvider(onDark)
                    ResolvedTone.FOLLOW_SYSTEM -> dayNight(onLight, onDark)
                }

            return FaceStyle(
                surface = surface,
                primaryText = text(UvColors.LIGHT_PRIMARY, UvColors.DARK_PRIMARY),
                secondaryText = text(UvColors.LIGHT_SECONDARY, UvColors.DARK_SECONDARY),
                muted = text(UvColors.LIGHT_MUTED, UvColors.DARK_MUTED),
                warning = text(UvColors.LIGHT_WARNING, UvColors.DARK_WARNING),
                scale = scale,
                showsBandLabel = WidgetAppearance.showsBandLabel(scale),
                showsFooter = WidgetAppearance.showsFooter(scale),
                showsMiniPeak = WidgetAppearance.showsMiniPeak(scale),
                rows = appearance.rows,
            )
        }
    }
}
