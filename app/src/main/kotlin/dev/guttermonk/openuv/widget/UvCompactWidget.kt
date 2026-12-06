package dev.guttermonk.openuv.widget

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.glance.GlanceId
import androidx.glance.LocalContext
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.LocalSize
import dev.guttermonk.openuv.UvGraph
import dev.guttermonk.openuv.core.ui.WidgetAppearance
import dev.guttermonk.openuv.work.RefreshScheduler

/**
 * 2x1: everything the full face shows, in one cell of height.
 *
 * A separate provider rather than relying on [UvWidget] being resized down, for the same
 * reason the 1x1 is: `minWidth`/`minHeight` are declared per provider, so a widget that
 * defaults to 4x2 only reaches this size if the user drags it there. This one starts there.
 *
 * It renders [UvFace] with `compact = true`, which is exactly what [UvWidget] shows in its
 * narrow bucket — one implementation, two ways to place it.
 */
class UvCompactWidget : GlanceAppWidget() {

    // Exact rather than Single or Responsive: there is only one layout at this size, but it
    // needs the real height to know how much room its four lines have. Single would report
    // the provider's minimum and force the same guesswork the 1x1 had.
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val graph = UvGraph.from(context)
        val initial = graph.snapshot()
        provideContent {
            // Collected inside the composition: Glance recomposes a live session rather
            // than calling provideGlance again, so a value captured out here would never
            // change for a widget already on screen.
            val snapshots = remember { graph.snapshots() }
            val snapshot by snapshots.collectAsState(initial = initial)
            UvFace(
                snapshot,
                compact = true,
                fitLimit = minOf(
                    FaceStyle.SMALL_FACE_MAX_SCALE,
                    WidgetAppearance.fitScale(
                        requested = snapshot.appearance.effectiveTextScale,
                        available = LocalSize.current.height.value,
                        neededAtUnitScale = FaceStyle.compactContentDp(
                            snapshot.appearance.rows,
                            LocalContext.current.resources.configuration.fontScale,
                        ),
                    ),
                ),
            )
        }
    }
}

class UvCompactWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = UvCompactWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        RefreshScheduler.onWidgetPresenceChanged(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        RefreshScheduler.onWidgetPresenceChanged(context)
    }
}
