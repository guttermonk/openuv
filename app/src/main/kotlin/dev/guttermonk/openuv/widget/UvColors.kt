package dev.guttermonk.openuv.widget

import androidx.compose.ui.graphics.Color
// The day/night factory and the type it returns share a name across two packages, so the
// factory is aliased. androidx.glance.unit.ColorProvider only has single-colour overloads.
import androidx.glance.color.ColorProvider as dayNight
import androidx.glance.unit.ColorProvider
import dev.guttermonk.openuv.core.UvBand

/**
 * The fixed part of the palette.
 *
 * Band colours live here and are never user-configurable: they encode how dangerous the sun
 * is, which is the one thing on the face that must not be a matter of taste. Everything
 * else is a raw colour that [FaceStyle] resolves according to the appearance settings.
 */
object UvColors {

    /**
     * The WHO exposure palette, given a second set of values for dark mode.
     *
     * The published colours are chosen for print on white. Dropped straight onto a dark
     * widget the green and the violet both lose most of their contrast, so the night
     * variants are lightened versions of the same hues rather than the canonical ones.
     */
    fun band(band: UvBand): ColorProvider = onLight(band).let { dayNight(it, onDark(band)) }

    /**
     * The same palette as plain colours, for the app screen.
     *
     * Glance and Compose UI do not share a colour type, and the chart needs real [Color]
     * values to build a gradient from. Taken from here rather than written out again, so
     * the chart and the widget cannot drift into disagreeing about what High looks like.
     */
    fun onLight(band: UvBand): Color = when (band) {
        UvBand.LOW -> Color(0xFF2E7D32)
        UvBand.MODERATE -> Color(0xFF8D6E00)
        UvBand.HIGH -> Color(0xFFCF5300)
        UvBand.VERY_HIGH -> Color(0xFFC62828)
        UvBand.EXTREME -> Color(0xFF7B1FA2)
    }

    fun onDark(band: UvBand): Color = when (band) {
        UvBand.LOW -> Color(0xFF7CC47F)
        UvBand.MODERATE -> Color(0xFFE8C341)
        UvBand.HIGH -> Color(0xFFFF9E4A)
        UvBand.VERY_HIGH -> Color(0xFFFF7B72)
        UvBand.EXTREME -> Color(0xFFCE93D8)
    }

    fun band(band: UvBand, dark: Boolean): Color = if (dark) onDark(band) else onLight(band)

    // Raw surfaces and text tones. "LIGHT_" is the colour used *on a light background*.
    val LIGHT_SURFACE = Color(0xFFFCFCFC)
    val DARK_SURFACE = Color(0xFF16181C)

    val LIGHT_PRIMARY = Color(0xFF1A1C1E)
    val DARK_PRIMARY = Color(0xFFE4E2E6)

    val LIGHT_SECONDARY = Color(0xFF5A5F65)
    val DARK_SECONDARY = Color(0xFF9AA0A6)

    val LIGHT_MUTED = Color(0xFF8E949A)
    val DARK_MUTED = Color(0xFF70767C)

    val LIGHT_WARNING = Color(0xFFA85D00)
    val DARK_WARNING = Color(0xFFE8A33D)
}
