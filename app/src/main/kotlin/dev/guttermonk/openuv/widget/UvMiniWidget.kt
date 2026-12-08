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
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import dev.guttermonk.openuv.R
import dev.guttermonk.openuv.UvGraph
import dev.guttermonk.openuv.WidgetSnapshot
import dev.guttermonk.openuv.core.Staleness
import dev.guttermonk.openuv.core.ui.WidgetFace
import dev.guttermonk.openuv.core.ui.WidgetModel
import dev.guttermonk.openuv.core.ui.WidgetRows
import dev.guttermonk.openuv.work.RefreshScheduler
import java.util.Locale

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
    // Shrink to fit the room two lines leave, rather than dropping a line the user asked
    // for. With at most two of them on, there is usually room to grow instead.
    val style = FaceStyle.of(
        snapshot.appearance,
        face = WidgetFace.MINI,
        availableDp = LocalSize.current.height.value,
        fontScale = LocalContext.current.resources.configuration.fontScale,
    )
    WidgetSurface(style, snapshot, contentPadding = style.contentPadding) {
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

        // Drawn in the order the user arranged, not the order they are written here.
        style.rows.visible().forEach { row ->
            when (row) {
                // ROOT rather than the device locale: the label is a hardcoded English
                // string, and case-mapping one of those under Turkish rules is wrong.
                WidgetRows.Row.BAND -> Text(
                    text = model.band.label.uppercase(Locale.ROOT),
                    style = TextStyle(
                        fontSize = style.sp(11),
                        // The band's own colour, as the number above it carries. It names
                        // the severity, and severity is what this palette is for — drawn
                        // in grey it read as a caption rather than as a reading. Dimmed
                        // with the number when the forecast is stale, for the same reason
                        // the number is: a colour asserts a currency the reading lacks.
                        color = style.headline(model.band, model.staleness),
                    ),
                    maxLines = 1,
                )

                // Hour-rounded and rounded outward: at this size there is no room for
                // 08:34, and under-reporting the window is the one error that burns.
                WidgetRows.Row.WINDOW -> Text(
                    text = when {
                        todayWindow != null -> todayWindow.compact
                        // A word rather than a dash: a dash reads as missing data instead
                        // of a day needing no protection, and those differ.
                        model.todaySafe -> context.getString(R.string.no_window_short)
                        else -> context.getString(R.string.no_forecast_short)
                    },
                    style = TextStyle(
                        fontSize = style.sp(14),
                        fontWeight = FontWeight.Medium,
                        // Dimmed once the window has closed. There is no room for "ended"
                        // at this size, so the hours carry that themselves — at full
                        // strength they read as a window still to come.
                        color = if (model.todayEndedAt != null) {
                            style.muted
                        } else {
                            style.primaryText
                        },
                    ),
                    // A wrap here would push the row below out of the widget.
                    maxLines = 1,
                )

                WidgetRows.Row.AVERAGE -> model.todayAverage?.let { average ->
                    Text(
                        text = "⌀$average",
                        style = TextStyle(fontSize = style.sp(12), color = style.secondaryText),
                        maxLines = 1,
                    )
                }

                // One cell has no room for these, so the face does not offer them.
                else -> Unit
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
