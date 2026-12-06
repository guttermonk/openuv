package dev.guttermonk.uvwidget.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.updateAll
import dev.guttermonk.uvwidget.UvGraph

/** Tap-to-refresh, wired to both faces. */
class RefreshAction : ActionCallback {

    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        // Goes to the network and rewrites the cache; the redraws below then pick it up.
        UvGraph.from(context).snapshot(forceRefresh = true)

        // Both providers must be told. Updating only the one that was tapped is the easy
        // bug here — the other face keeps rendering the old cache and looks broken.
        UvWidget().updateAll(context)
        UvMiniWidget().updateAll(context)
    }
}
