package dev.guttermonk.openuv.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import dev.guttermonk.openuv.UvGraph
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

    // Single rather than Responsive: the layout has one job at this size, and widening it
    // should stretch the same content rather than switch to a different face.
    override val sizeMode: SizeMode = SizeMode.Single

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = UvGraph.from(context).snapshot()
        provideContent { UvFace(snapshot, compact = true) }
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
