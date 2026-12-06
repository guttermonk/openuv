package dev.guttermonk.openuv.widget

import android.content.Context
import androidx.glance.appwidget.updateAll

/**
 * Redraws every face.
 *
 * One function because the call sites — tap-to-refresh, the scheduled worker, saving
 * settings — all need *all* of them, and a forgotten provider is invisible in testing: that
 * face simply keeps rendering the previous cache and looks broken for no apparent reason.
 * Adding a provider should mean editing one list, not auditing three files.
 */
internal suspend fun redrawAllWidgets(context: Context) {
    UvWidget().updateAll(context)
    UvCompactWidget().updateAll(context)
    UvMiniWidget().updateAll(context)
}
