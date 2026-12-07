package dev.guttermonk.openuv.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager

/**
 * Each provider paired with the face it draws — the same pairing the receivers declare.
 *
 * Adding a widget means adding one line here, and nothing else needs auditing.
 */
private val FACES: List<Pair<Class<*>, () -> GlanceAppWidget>> = listOf(
    UvWidgetReceiver::class.java to { UvWidget() },
    UvCompactWidgetReceiver::class.java to { UvCompactWidget() },
    UvWideWidgetReceiver::class.java to { UvWideWidget() },
    UvMiniWidgetReceiver::class.java to { UvMiniWidget() },
)

/**
 * Redraws every face.
 *
 * Deliberately not `GlanceAppWidget.updateAll()`. That resolves which widget ids belong to
 * a given face by consulting a receiver-to-provider map GlanceAppWidgetManager persists in
 * its own DataStore, and when that map is stale — after an upgrade that adds a provider,
 * for instance — it hands back ids belonging to a different provider. The face is then
 * drawn into the wrong widget: a 1x1 rendering the 2x1's layout, which is what happened
 * here. The symptom is confusing because placing a widget looks right (the system routes
 * that through the correct receiver) and only a later redraw goes wrong.
 *
 * Asking AppWidgetManager which ids belong to a ComponentName avoids the cache entirely.
 * It is the system's own record, it cannot be stale, and the pairing above is ours rather
 * than something inferred.
 */
internal suspend fun redrawAllWidgets(context: Context) {
    val appWidgets = AppWidgetManager.getInstance(context) ?: return
    // getGlanceIdBy(Int) only wraps the id; it does not consult the provider map.
    val glance = GlanceAppWidgetManager(context)

    FACES.forEach { (receiver, face) ->
        val ids = appWidgets.getAppWidgetIds(ComponentName(context, receiver))
        if (ids.isEmpty()) return@forEach

        val widget = face()
        ids.forEach { id -> widget.update(context, glance.getGlanceIdBy(id)) }
    }
}
