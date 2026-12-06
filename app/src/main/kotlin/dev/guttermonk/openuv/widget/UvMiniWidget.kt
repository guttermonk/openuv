package dev.guttermonk.openuv.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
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
import dev.guttermonk.openuv.R
import dev.guttermonk.openuv.UvGraph
import dev.guttermonk.openuv.WidgetSnapshot
import dev.guttermonk.openuv.config.ConfigActivity
import dev.guttermonk.openuv.core.Staleness
import dev.guttermonk.openuv.core.ui.WidgetAppearance
import dev.guttermonk.openuv.core.ui.WidgetModel
import dev.guttermonk.openuv.work.RefreshScheduler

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

    // Exact rather than Single: Single reports the provider's *minimum* size, so the face
    // cannot tell a generous launcher cell from a cramped one and has to guess whether its
    // three lines fit. Exact reports what it actually got.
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
            MiniFace(snapshot)
        }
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
    // Shrink to fit the cell this widget actually got, rather than dropping the peak line
    // the moment the requested scale passes a guessed threshold.
    val style = FaceStyle.of(
        snapshot.appearance,
        fitLimit = minOf(
            FaceStyle.SMALL_FACE_MAX_SCALE,
            WidgetAppearance.fitScale(
                requested = snapshot.appearance.effectiveTextScale,
                available = LocalSize.current.height.value,
                neededAtUnitScale = FaceStyle.miniContentDp(
                    snapshot.appearance.rows,
                    LocalContext.current.resources.configuration.fontScale,
                ),
            ),
        ),
    )
    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(style.surface)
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
                is WidgetSnapshot.NeedsLocation -> MiniNotice(
                    // A dedicated short string: "Set a location" does not fit in one cell.
                    LocalContext.current.getString(R.string.needs_location_short),
                    style,
                )

                is WidgetSnapshot.Ready -> when (val model = snapshot.model) {
                    is WidgetModel.Blank -> MiniNotice(model.detail, style)
                    is WidgetModel.Ready -> MiniReady(model, style)
                }
            }
        }

        val ready = (snapshot as? WidgetSnapshot.Ready)?.model as? WidgetModel.Ready
        if (ready != null) {
            Box(
                modifier = GlanceModifier.fillMaxSize(),
                contentAlignment = Alignment.TopEnd,
            ) {
                MiniMarkers(ready, style)
            }
        }
    }
}

@Composable
private fun MiniReady(model: WidgetModel.Ready, style: FaceStyle) {
    // Today only. There is no room for a day label here, and an unlabelled tomorrow is
    // indistinguishable from today — which is precisely the reading that gets someone burnt.
    val todayWindow = model.today
    val context = LocalContext.current

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Headline(model, size = 28, style = style)

        // Hour-rounded and rounded outward: at this size there is no room for 08:34, and
        // under-reporting the window would be the one error that actually burns someone.
        if (style.rows.window) Text(
            text = when {
                todayWindow != null -> todayWindow.compact
                // A word rather than a dash: a dash reads as missing data instead of as a
                // day that needs no protection, and the two are not the same answer.
                model.todaySafe -> context.getString(R.string.no_window_short)
                else -> context.getString(R.string.no_forecast_short)
            },
            style = TextStyle(
                fontSize = style.sp(14),
                fontWeight = FontWeight.Medium,
                // Dimmed once the window has closed. There is no room for "ended" at this
                // size, so the hours have to carry that themselves — at full strength they
                // read as a window still to come.
                color = if (model.todayEndedAt != null) {
                    style.muted
                } else {
                    style.primaryText
                },
            ),
            // One cell has room for three lines and no more. A wrap here would push the
            // peak line out of the widget.
            maxLines = 1,
        )

        // At larger type the number and the hours take the whole cell, so the third line
        // goes rather than all three being squeezed into something unreadable.
        if (style.showsMiniPeak && style.rows.peakAverage) {
            model.todayPeak?.let { peak ->
                Text(
                    text = peak + (model.todayAverage?.let { " ⌀$it" } ?: ""),
                    style = TextStyle(fontSize = style.sp(12), color = style.secondaryText),
                    maxLines = 1,
                )
            }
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
private fun MiniMarkers(model: WidgetModel.Ready, style: FaceStyle) {
    if (model.staleness == Staleness.FRESH && model.fallbackMarker == null) return

    Row {
        model.fallbackMarker?.let { marker ->
            Text(
                text = marker,
                style = TextStyle(
                    fontSize = style.sp(8),
                    fontWeight = FontWeight.Bold,
                    color = style.secondaryText,
                ),
            )
        }
        if (model.staleness != Staleness.FRESH) {
            Text(
                text = "•",
                style = TextStyle(fontSize = style.sp(12), color = style.warning),
            )
        }
    }
}

@Composable
private fun MiniNotice(text: String, style: FaceStyle) {
    Text(
        text = text,
        style = TextStyle(
            fontSize = style.sp(9),
            fontWeight = FontWeight.Medium,
            color = style.secondaryText,
        ),
    )
}
