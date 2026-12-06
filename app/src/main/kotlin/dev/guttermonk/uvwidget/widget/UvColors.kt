package dev.guttermonk.uvwidget.widget

import androidx.compose.ui.graphics.Color
// The day/night factory and the type it returns share a name across two packages, so the
// factory is aliased. androidx.glance.unit.ColorProvider only has single-colour overloads.
import androidx.glance.color.ColorProvider as dayNight
import androidx.glance.unit.ColorProvider
import dev.guttermonk.uvwidget.core.Staleness
import dev.guttermonk.uvwidget.core.UvBand

/**
 * The WHO exposure palette, given a second set of values for dark mode.
 *
 * The published colours are chosen for print on white. Dropped straight onto a dark widget
 * the green and the violet both lose most of their contrast, so the night variants are
 * lightened versions of the same hues rather than the canonical ones.
 */
object UvColors {

    fun band(band: UvBand): ColorProvider = when (band) {
        UvBand.LOW -> dayNight(Color(0xFF2E7D32), Color(0xFF7CC47F))
        UvBand.MODERATE -> dayNight(Color(0xFF8D6E00), Color(0xFFE8C341))
        UvBand.HIGH -> dayNight(Color(0xFFCF5300), Color(0xFFFF9E4A))
        UvBand.VERY_HIGH -> dayNight(Color(0xFFC62828), Color(0xFFFF7B72))
        UvBand.EXTREME -> dayNight(Color(0xFF7B1FA2), Color(0xFFCE93D8))
    }

    /**
     * The headline colour: the band while the reading is trustworthy, grey once it is not.
     *
     * Desaturating is how the 1x1 reports staleness at all, having no room for a footer.
     * Severity still reads from hue, age from saturation.
     */
    fun headline(band: UvBand, staleness: Staleness): ColorProvider = when (staleness) {
        Staleness.FRESH -> band(band)
        Staleness.STALE, Staleness.VERY_STALE -> muted
    }

    val surface: ColorProvider = dayNight(Color(0xFFFCFCFC), Color(0xFF16181C))
    val primaryText: ColorProvider = dayNight(Color(0xFF1A1C1E), Color(0xFFE4E2E6))
    val secondaryText: ColorProvider = dayNight(Color(0xFF5A5F65), Color(0xFF9AA0A6))
    val muted: ColorProvider = dayNight(Color(0xFF8E949A), Color(0xFF70767C))
    val warning: ColorProvider = dayNight(Color(0xFFA85D00), Color(0xFFE8A33D))
}
