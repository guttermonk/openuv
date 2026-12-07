package dev.guttermonk.openuv.widget

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.glance.GlanceId
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import dev.guttermonk.openuv.UvGraph
import dev.guttermonk.openuv.core.ui.WidgetFace
import dev.guttermonk.openuv.work.RefreshScheduler

/**
 * 4x1: the compact face, with room for its lines to finish.
 *
 * A separate provider rather than a resize of [UvCompactWidget], for the reason all of
 * these are separate: `minWidth` is declared per provider, so a widget that starts at two
 * cells only reaches four if the user drags it there, and the launcher's picker shows what
 * it is told exists.
 *
 * It reads [WidgetFace.COMPACT]'s settings deliberately. Rows and text size are bounded by
 * *height*, and this is the same single cell tall as the 2x1 — the same four lines, the
 * same budget, the same cap. All the extra width does is stop those lines running out of
 * room, which needs no setting of its own. One configuration covers both.
 */
class UvWideWidget : GlanceAppWidget() {

    // Exact rather than Single, as everywhere else: the face has to know the height it
    // actually got rather than the minimum its provider declares.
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
                face = WidgetFace.COMPACT,
                availableDp = LocalSize.current.height.value,
                fontScale = LocalContext.current.resources.configuration.fontScale,
            )
        }
    }
}

class UvWideWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = UvWideWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        RefreshScheduler.onWidgetPresenceChanged(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        // Presence is judged across every provider, so the last of this one going away
        // must not stop refreshing the others still on screen.
        RefreshScheduler.onWidgetPresenceChanged(context)
    }
}
