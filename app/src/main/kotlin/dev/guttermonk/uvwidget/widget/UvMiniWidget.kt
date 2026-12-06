package dev.guttermonk.uvwidget.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import dev.guttermonk.uvwidget.R
import dev.guttermonk.uvwidget.UvGraph
import dev.guttermonk.uvwidget.WidgetSnapshot
import dev.guttermonk.uvwidget.config.ConfigActivity
import dev.guttermonk.uvwidget.core.Staleness
import dev.guttermonk.uvwidget.core.ui.WidgetModel
import dev.guttermonk.uvwidget.work.RefreshScheduler

/**
 * The single-cell face.
 *
 * A separate provider rather than another size bucket of [UvWidget], because `minWidth` and
 * `minHeight` are declared per provider in `appwidget-info`: a widget whose minimum is 4x2
 * can never be resized down to one cell. It also means both faces appear in the launcher's
 * picker as distinct choices.
 *
 * Everything comes from the same cache and the same presenter, so the two can never
 * disagree about the forecast.
 */
class UvMiniWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Single

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = UvGraph.from(context).snapshot()
        provideContent { MiniFace(snapshot) }
    }
}

class UvMiniWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = UvMiniWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        RefreshScheduler.onWidgetPresenceChanged(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        // Presence is judged across both providers, so removing every mini while a 4x2 is
        // still placed must not stop the schedule.
        RefreshScheduler.onWidgetPresenceChanged(context)
    }
}

@Composable
private fun MiniFace(snapshot: WidgetSnapshot) {
    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(UvColors.surface)
            .appWidgetBackground()
            .clickable(
                if (snapshot is WidgetSnapshot.NeedsLocation) {
                    actionStartActivity<ConfigActivity>()
                } else {
                    actionRunCallback<RefreshAction>()
                },
            )
            .padding(3.dp),
    ) {
        // Two stacked full-size boxes: Glance's Box aligns every child the same way, so an
        // overlay in the corner needs its own box rather than a per-child alignment.
        Box(
            modifier = GlanceModifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            when (snapshot) {
                WidgetSnapshot.NeedsLocation -> MiniNotice(
                    // A dedicated short string: "Set a location" does not fit in one cell.
                    LocalContext.current.getString(R.string.needs_location_short),
                )

                is WidgetSnapshot.Ready -> when (val model = snapshot.model) {
                    is WidgetModel.Blank -> MiniNotice(model.detail)
                    is WidgetModel.Ready -> MiniReady(model)
                }
            }
        }

        val ready = (snapshot as? WidgetSnapshot.Ready)?.model as? WidgetModel.Ready
        if (ready != null) {
            Box(
                modifier = GlanceModifier.fillMaxSize(),
                contentAlignment = Alignment.TopEnd,
            ) {
                MiniMarkers(ready)
            }
        }
    }
}

@Composable
private fun MiniReady(model: WidgetModel.Ready) {
    val window = model.window

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Headline(model, size = 32)

        // Hour-rounded and rounded outward: at this size there is no room for 08:34, and
        // under-reporting the window would be the one error that actually burns someone.
        Text(
            text = window?.compact ?: "—",
            style = TextStyle(
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = UvColors.primaryText,
            ),
        )

        if (window != null) {
            Text(
                text = "${window.peak} ⌀${window.average}",
                style = TextStyle(fontSize = 9.sp, color = UvColors.secondaryText),
            )
        }
    }
}

/**
 * The corner overlay: a staleness dot and, only when a fallback served, its initial.
 *
 * Dropping the footer took the source label with it, and the sources can disagree by more
 * than two UV points — enough to change the band. Showing the initial only when the reading
 * did *not* come from the user's first choice keeps the normal case uncluttered while making
 * an unexpected source impossible to miss.
 */
@Composable
private fun MiniMarkers(model: WidgetModel.Ready) {
    if (model.staleness == Staleness.FRESH && model.fallbackMarker == null) return

    Row {
        model.fallbackMarker?.let { marker ->
            Text(
                text = marker,
                style = TextStyle(
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    color = UvColors.secondaryText,
                ),
            )
        }
        if (model.staleness != Staleness.FRESH) {
            Text(
                text = "•",
                style = TextStyle(fontSize = 12.sp, color = UvColors.warning),
            )
        }
    }
}

@Composable
private fun MiniNotice(text: String) {
    Text(
        text = text,
        style = TextStyle(
            fontSize = 9.sp,
            fontWeight = FontWeight.Medium,
            color = UvColors.secondaryText,
        ),
    )
}
