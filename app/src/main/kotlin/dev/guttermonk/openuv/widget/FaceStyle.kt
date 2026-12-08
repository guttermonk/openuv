package dev.guttermonk.openuv.widget

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.color.ColorProvider as dayNight
import androidx.glance.unit.ColorProvider
import dev.guttermonk.openuv.core.Staleness
import dev.guttermonk.openuv.core.UvBand
import dev.guttermonk.openuv.core.ui.FaceGeometry
import dev.guttermonk.openuv.core.ui.HeadlineShape
import dev.guttermonk.openuv.core.ui.ResolvedTone
import dev.guttermonk.openuv.core.ui.WidgetAppearance
import dev.guttermonk.openuv.core.ui.WidgetBackground
import dev.guttermonk.openuv.core.ui.WidgetFace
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
    /**
     * How far the painted background is held back from the cell. Top and bottom are
     * separate so the box can be nudged as well as shrunk — a launcher does not put
     * widgets on the same baseline as the icons beside them.
     */
    val insetX: Dp,
    val insetTop: Dp,
    val insetBottom: Dp,
    /** `null` leaves the corners to the launcher, which is the default. */
    val cornerRadius: Dp?,
    /** Room between the background and the text, already resolved for this face. */
    val contentPadding: Dp,
    /** Whether the headline carries today's peak beside the current reading. */
    val headlinePeak: Boolean,
    /** Whether the current reading is drawn whole rather than to one decimal place. */
    val roundCurrent: Boolean,
    /** Whether today's peak is drawn whole rather than to one decimal place. */
    val roundPeak: Boolean,
    val scale: Float,
    /**
     * Which rows to draw: the user's choice for this face, already normalised against what
     * the face can render and how many it has room for. A composable can trust it — there
     * is no second gate to consult, and nothing here will be silently dropped later.
     */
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
         * The scale a face will really draw at, which is the requested one only when there
         * is room for it.
         *
         * Shared with the settings screen so it can say so out loud. A slider that reads
         * 140% while the widget draws 110% is the complaint that prompted all of this, and
         * the honest fix is to show the number rather than to quietly clamp the setting.
         *
         * The geometry behind it lives in [FaceGeometry], over in `:core`, where "every row
         * set a face permits actually fits" is a test rather than a hope.
         */
        fun drawnScale(
            appearance: WidgetAppearance,
            face: WidgetFace,
            fontScale: Float,
            availableDp: Float = Float.POSITIVE_INFINITY,
            stacked: Boolean = false,
        ): Float = FaceGeometry.drawnScale(
            face = face,
            rows = appearance.rowsFor(face),
            requested = appearance.textScaleFor(face),
            fontScale = fontScale,
            availableDp = availableDp,
            // Counted here too, so the figure the settings screen quotes is the one the
            // widget will draw at rather than the one it would draw at with no margin.
            verticalPaddingDp = appearance.verticalPadding,
            paddingFactor = appearance.paddingFor(face).factor,
            shape = headlineShape(appearance, face, stacked),
        )

        /**
         * Which of the three headline layouts this face will draw.
         *
         * Derived rather than passed, so the fitting and the renderer cannot disagree
         * about it: both ask this.
         */
        private fun headlineShape(
            appearance: WidgetAppearance,
            face: WidgetFace,
            stacked: Boolean,
        ): HeadlineShape = when {
            !appearance.headlinePeakOn(face) -> HeadlineShape.SOLO
            stacked -> HeadlineShape.STACKED
            else -> HeadlineShape.PAIRED
        }

        /**
         * The largest top-and-bottom margin this face can take without clipping, in dp.
         *
         * Shared with the settings screen, which has one margin slider covering three
         * widgets of very different height — the 1x1 runs out of room long before the 4x2.
         */
        fun maxVerticalPadding(
            appearance: WidgetAppearance,
            face: WidgetFace,
            fontScale: Float,
        ): Float = FaceGeometry.maxVerticalPadding(
            face = face,
            rows = appearance.rowsFor(face),
            requested = appearance.textScaleFor(face),
            fontScale = fontScale,
            paddingFactor = appearance.paddingFor(face).factor,
        )

        /**
         * @param availableDp see [drawnScale].
         * @param fontScale the device's system text scale.
         */
        fun of(
            appearance: WidgetAppearance,
            face: WidgetFace,
            availableDp: Float = Float.POSITIVE_INFINITY,
            fontScale: Float = 1f,
            /** Whether this face will draw its reading stacked over the peak. */
            stacked: Boolean = false,
        ): FaceStyle {
            val alpha = appearance.effectiveOpacity
            val rows = appearance.rowsFor(face)

            // Shrink to fit rather than drop a row the user explicitly asked for. Dropping
            // is what the cap is for, and it happens in the settings screen where it is
            // visible, not here where it would look like the setting had been ignored.
            //
            // The margin is settled here too: text shrinking stops at a floor, so a margin
            // past what that floor leaves has to give some back or the content is clipped.
            val layout = FaceGeometry.layout(
                face = face,
                rows = rows,
                requested = appearance.textScaleFor(face),
                fontScale = fontScale,
                availableDp = availableDp,
                verticalPaddingDp = appearance.verticalPadding,
                paddingFactor = appearance.paddingFor(face).factor,
                shape = headlineShape(appearance, face, stacked),
            )
            val scale = layout.scale

            // Scaled in proportion so a clamped margin keeps whatever offset was asked for
            // rather than snapping back to centred.
            val keep = if (appearance.verticalPadding > 0f) {
                layout.verticalPadding / appearance.verticalPadding
            } else {
                1f
            }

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
                insetX = appearance.effectiveInsetX.dp,
                insetTop = (appearance.insetTop * keep).dp,
                insetBottom = (appearance.insetBottom * keep).dp,
                cornerRadius = appearance.effectiveCornerRadius?.dp,
                contentPadding = FaceGeometry
                    .containerPaddingDp(face, appearance.paddingFor(face).factor)
                    .dp,
                headlinePeak = appearance.headlinePeakOn(face),
                roundCurrent = appearance.roundCurrentOn(face),
                roundPeak = appearance.roundPeakOn(face),
                scale = scale,
                rows = rows,
            )
        }
    }
}
