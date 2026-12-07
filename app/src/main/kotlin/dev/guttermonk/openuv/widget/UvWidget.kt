package dev.guttermonk.openuv.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import dev.guttermonk.openuv.R
import dev.guttermonk.openuv.UvGraph
import dev.guttermonk.openuv.core.ui.WidgetFace
import dev.guttermonk.openuv.WidgetSnapshot
import dev.guttermonk.openuv.config.ConfigActivity
import dev.guttermonk.openuv.home.HomeActivity
import dev.guttermonk.openuv.core.Staleness
import dev.guttermonk.openuv.core.UvProtection
import dev.guttermonk.openuv.core.ui.WidgetModel
import dev.guttermonk.openuv.core.ui.WidgetRows
import dev.guttermonk.openuv.work.RefreshScheduler
import java.util.Locale

/**
 * The resizable face: 4x2 down to 2x1.
 *
 * Drops to [CompactFace] below two cells of height, where the footer and the peak/average
 * line no longer fit. The 1x1 is a separate provider — see [UvMiniWidget] for why.
 */
class UvWidget : GlanceAppWidget() {

    // Exact rather than Responsive. Responsive reports the matched *bucket* size, which is
    // no use for deciding whether the content fits the cell it actually got — and this is
    // the tallest face, so it is the one that overflows first.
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
            Face(snapshot)
        }
    }

}

class UvWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = UvWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        RefreshScheduler.onWidgetPresenceChanged(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        RefreshScheduler.onWidgetPresenceChanged(context)
    }
}

@Composable
private fun Face(snapshot: WidgetSnapshot) {
    // Dragged below two cells of height this draws CompactFace, so it reads that face's
    // settings as well: there is one 2x1 configuration, however a widget arrived at 2x1.
    val compact = LocalSize.current.height < 80.dp

    UvFace(
        snapshot,
        face = if (compact) WidgetFace.COMPACT else WidgetFace.LARGE,
        availableDp = LocalSize.current.height.value,
        fontScale = LocalContext.current.resources.configuration.fontScale,
    )
}

/**
 * The shared chrome: background, tap target, and the choice of face.
 *
 * [UvCompactWidget] renders this as [WidgetFace.COMPACT] unconditionally, so the dedicated
 * 2x1 provider and this widget resized down to 2x1 produce the same thing.
 */
@Composable
internal fun UvFace(
    snapshot: WidgetSnapshot,
    face: WidgetFace,
    availableDp: Float = Float.POSITIVE_INFINITY,
    fontScale: Float = 1f,
) {
    val style = FaceStyle.of(snapshot.appearance, face, availableDp, fontScale)
    val compact = face != WidgetFace.LARGE

    WidgetSurface(style, snapshot, contentPadding = style.contentPadding) {
        when (snapshot) {
            is WidgetSnapshot.NeedsLocation -> SetupFace(style)
            is WidgetSnapshot.Ready -> when (val model = snapshot.model) {
                is WidgetModel.Blank -> BlankFace(model, style)
                is WidgetModel.Ready -> if (compact) CompactFace(model, style) else FullFace(model, style)
            }
        }
    }
}

/**
 * The painted surface every face sits on.
 *
 * Two boxes rather than one because the inset and the content padding have to nest: Glance
 * turns `padding` into the view's own padding and draws a background behind it, so a single
 * modifier chain cannot express "hold the paint back from the cell, then pad inside it"
 * however the calls are ordered. The outer box stays transparent and full-bleed.
 */
@Composable
internal fun WidgetSurface(
    style: FaceStyle,
    snapshot: WidgetSnapshot,
    contentPadding: Dp,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            // Marked on the outer box: this is the view the system treats as the widget
            // background, and the whole cell should answer a tap even where an inset has
            // left part of it unpainted.
            .appWidgetBackground()
            // A tap opens the app, which is what a tap on a widget conventionally does and
            // what there is now something worth opening for. It used to refresh, which was
            // reasonable while the app held nothing but settings.
            //
            // Refreshing is not lost: the schedule does it, and the app's own Refresh
            // button redraws every widget. What is gone is having to know that a widget
            // was a button at all.
            //
            // A widget with no location still goes straight to the settings rather than to
            // the forecast, which would only have a prompt on it leading back there.
            .clickable(
                if (snapshot is WidgetSnapshot.NeedsLocation) {
                    actionStartActivity<ConfigActivity>()
                } else {
                    actionStartActivity<HomeActivity>()
                },
            )
            .padding(
                start = style.insetX,
                end = style.insetX,
                top = style.insetTop,
                bottom = style.insetBottom,
            ),
    ) {
        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .surfaceFill(style)
                .padding(contentPadding),
        ) {
            content()
        }
    }
}

/**
 * Fill and corners. A null radius sets nothing at all, leaving Android 12's own rounding
 * in place — which is what every version before this did, and so what the default must
 * keep doing. An explicit radius needs API 31 regardless; below that Glance ignores it.
 */
internal fun GlanceModifier.surfaceFill(style: FaceStyle): GlanceModifier {
    val filled = background(style.surface)
    return style.cornerRadius?.let { filled.cornerRadius(it) } ?: filled
}

@Composable
private fun FullFace(model: WidgetModel.Ready, style: FaceStyle) {
    val context = LocalContext.current
    val visible = style.rows.visible()

    // Today's line carries the window times and the figures together, so whichever of the
    // two the user put first decides where the pair sits and the other folds into it.
    val todayAnchor = visible.firstOrNull {
        it == WidgetRows.Row.WINDOW ||
            it == WidgetRows.Row.PEAK ||
            it == WidgetRows.Row.AVERAGE
    }

    // Band is excluded: it sits beside the number rather than taking a line, which is
    // where it has always been and what keeps it free. Its place in the order is the one
    // thing this face cannot honour — the other two faces honour all of theirs.
    val blocks = visible.filter { row ->
        when (row) {
            WidgetRows.Row.BAND, WidgetRows.Row.NUMBER -> false
            WidgetRows.Row.WINDOW, WidgetRows.Row.PEAK, WidgetRows.Row.AVERAGE ->
                row == todayAnchor
            else -> true
        }
    }

    // Spare height is split in two: half above whichever of tomorrow and the footer comes
    // first, half below everything. The upper half keeps the two days from running
    // together, which is what the gap is for; sending all of it there instead welded the
    // forecast to the bottom edge, so the gap grew to swallow every dp the text gave up
    // and a smaller text size opened a chasm mid-face.
    //
    // Unless one of them was dragged to the top, in which case there is no trailing block
    // to separate and all of it belongs at the end — putting it first would push the whole
    // face to the bottom of the cell, which is not what reordering a row should do.
    val slackAt = blocks
        .indexOfFirst { it == WidgetRows.Row.TOMORROW || it == WidgetRows.Row.FOOTER }
        .takeIf { it > 0 }
        ?: -1

    Column(modifier = GlanceModifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Headline(model, size = 56, style = style)
            if (style.rows.band) {
                Spacer(GlanceModifier.width(10.dp))
                Text(
                    // ROOT, not the device locale: UvBand.label is a hardcoded English
                    // string, and case-mapping one of those under e.g. Turkish rules is
                    // simply wrong. It is also the locale read lint rightly objects to.
                    text = model.band.label.uppercase(Locale.ROOT),
                    style = TextStyle(
                        fontSize = style.sp(14),
                        fontWeight = FontWeight.Medium,
                        color = style.secondaryText,
                    ),
                )
            }
        }

        Spacer(GlanceModifier.height(6.dp))

        blocks.forEachIndexed { index, row ->
            if (index == slackAt) Spacer(GlanceModifier.defaultWeight())
            if (index > 0) Spacer(GlanceModifier.height(3.dp))

            when (row) {
                // The reading and what to do about it read as one statement. Coloured by
                // the band so the two agree at a glance, and dimmed along with everything
                // else once the reading goes stale.
                WidgetRows.Row.ADVICE -> Text(
                    text = context.getString(protectionText(model.protection)),
                    style = TextStyle(
                        fontSize = style.sp(12),
                        fontWeight = FontWeight.Medium,
                        // Dimmed once today's window has closed: still worth reading, no
                        // longer a call to act. The band colour would say the opposite.
                        color = if (model.todayEndedAt != null) {
                            style.muted
                        } else {
                            style.headline(model.band, model.staleness)
                        },
                    ),
                )

                WidgetRows.Row.TOMORROW -> Text(
                    text = buildString {
                        append(context.getString(R.string.tomorrow))
                        append(" · ")
                        val tomorrow = model.tomorrow
                        when {
                            // Not knowing is not the same as safe, and only one of them is
                            // a claim the widget is entitled to make.
                            !model.tomorrowKnown ->
                                append(context.getString(R.string.no_forecast))
                            tomorrow == null ->
                                append(context.getString(R.string.no_window_inline))
                            else ->
                                append("${tomorrow.start} → ${tomorrow.end} · peak ${tomorrow.peak}")
                        }
                    },
                    style = TextStyle(fontSize = style.sp(12), color = style.muted),
                )

                WidgetRows.Row.FOOTER -> Text(
                    text = model.footer,
                    style = TextStyle(
                        fontSize = style.sp(10),
                        color = footerColor(model, style),
                    ),
                )

                // The anchor of the window/peak pair; both halves are drawn here.
                else -> TodayLine(model, style, visible, context)
            }
        }

        // The second half. Two weighted spacers share what is left equally, so the gap
        // above the forecast grows at half the rate the face's spare height does.
        Spacer(GlanceModifier.defaultWeight())
    }
}

/**
 * Today's window times and figures on one line.
 *
 * One status slot holds whichever of the three states today is in: never crossed, already
 * finished, or running — in which case the times themselves say so. The two halves are
 * assembled in the user's order, and the line disappears entirely when both are off.
 */
@Composable
private fun TodayLine(
    model: WidgetModel.Ready,
    style: FaceStyle,
    visible: List<WidgetRows.Row>,
    context: android.content.Context,
) {
    val line = buildString {
        visible.forEach { row ->
            when (row) {
                WidgetRows.Row.WINDOW -> {
                    if (isNotEmpty()) append(" · ")
                    val endedAt = model.todayEndedAt
                    val todayWindow = model.today
                    when {
                        model.todaySafe -> append(context.getString(R.string.no_window_inline))
                        endedAt != null ->
                            append(context.getString(R.string.window_ended, endedAt))
                        todayWindow != null ->
                            append("${todayWindow.start} → ${todayWindow.end}")
                        // No peak either: the forecast does not reach today at all.
                        else -> append(context.getString(R.string.no_forecast))
                    }
                }

                WidgetRows.Row.PEAK -> model.todayPeak?.let {
                    if (isNotEmpty()) append(" · ")
                    append("peak ")
                    append(it)
                }

                WidgetRows.Row.AVERAGE -> model.todayAverage?.let {
                    if (isNotEmpty()) append(" · ")
                    append("avg ")
                    append(it)
                }

                else -> Unit
            }
        }
    }

    if (line.isNotEmpty()) Text(
        text = line,
        style = TextStyle(
            fontSize = style.sp(14),
            fontWeight = FontWeight.Medium,
            color = style.primaryText,
        ),
    )
}

/**
 * 2x1: everything the full face carries, in one cell of height.
 *
 * Shared by the resizable widget's narrow bucket and by [UvCompactWidget], so the two can
 * never drift. Four lines in roughly 70dp means small type — the numbers that matter keep
 * the most size, and the footer gets the least.
 */
@Composable
internal fun CompactFace(model: WidgetModel.Ready, style: FaceStyle) {
    val context = LocalContext.current

    Row(
        modifier = GlanceModifier.fillMaxSize(),
        // Centred as a group, which is not the same as centring the text. The column below
        // keeps its lines left-aligned against each other; what moves is the block itself.
        // Previously the column took defaultWeight and so filled the whole remaining width,
        // which left every line hugging the number and all the slack stranded on the right.
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Two cells wide has no room for "2/7.4" beside four lines of text; four cells
        // has plenty. Decided from the width this widget actually got rather than from
        // which provider placed it, because the 4x1 and the 2x1 are the same face and the
        // resizable widget can be dragged between the two.
        val narrow = LocalSize.current.width < STACKED_HEADLINE_BELOW

        Headline(model, size = if (narrow) 26 else 30, style = style, stacked = narrow)
        Spacer(GlanceModifier.width(8.dp))

        // No defaultWeight: the column is as wide as its longest line, which is what lets
        // the pair of them be centred. Every line is still capped at one, so a line that
        // outgrows the widget is ellipsised at the edge rather than wrapping.
        Column {
            // Every line here is capped at one. The face has a fixed budget of four, so a
            // string that wraps does not just look cramped — it pushes the last row out of
            // the widget entirely. Any of these can grow: a longer locale, a 140% text
            // scale, or simply "8:34am → 5:58pm" on a two-cell widget.
            val endedAt = model.todayEndedAt
            val todayWindow = model.today

            // In the user's order rather than a fixed one. This face is a plain stack, so
            // every row can go wherever it is put.
            style.rows.visible().forEach { row ->
                when (row) {
                    WidgetRows.Row.BAND -> Text(
                        text = model.band.label.uppercase(Locale.ROOT),
                        style = TextStyle(fontSize = style.sp(11), color = style.secondaryText),
                        maxLines = 1,
                    )

                    // Not shown by default here, but offerable: four rows is the budget,
                    // and someone may rather read what to do than which band it is.
                    WidgetRows.Row.ADVICE -> Text(
                        text = context.getString(protectionText(model.protection)),
                        style = TextStyle(
                            fontSize = style.sp(11),
                            fontWeight = FontWeight.Medium,
                            color = if (endedAt != null) {
                                style.muted
                            } else {
                                style.headline(model.band, model.staleness)
                            },
                        ),
                        maxLines = 1,
                    )

                    // Today only. At this size a day label would cost a line, and an
                    // unlabelled tomorrow reads as today — the mistake worth designing out.
                    //
                    // Hour-rounded, like the 1x1, because "8:34am → 5:58pm" does not fit
                    // two cells. Unlike the 1x1 it keeps am/pm: there is room for four
                    // more characters here, and a bare "8–6" has to be puzzled over at
                    // exactly the hours a UV window falls in.
                    WidgetRows.Row.WINDOW -> Text(
                        text = when {
                            model.todaySafe -> context.getString(R.string.no_window)
                            endedAt != null -> context.getString(R.string.window_ended, endedAt)
                            todayWindow != null -> todayWindow.rounded
                            else -> context.getString(R.string.no_forecast)
                        },
                        style = TextStyle(
                            fontSize = style.sp(15),
                            fontWeight = FontWeight.Medium,
                            // Dimmed once the window has closed, matching the 1x1: at full
                            // strength a time reads as something still ahead.
                            color = if (endedAt != null) style.muted else style.primaryText,
                        ),
                        maxLines = 1,
                    )

                    WidgetRows.Row.PEAK -> model.todayPeak?.let { peak ->
                        Text(
                            text = "peak $peak",
                            style = TextStyle(
                                fontSize = style.sp(11),
                                color = style.secondaryText,
                            ),
                            maxLines = 1,
                        )
                    }

                    WidgetRows.Row.AVERAGE -> model.todayAverage?.let { average ->
                        Text(
                            text = "avg $average",
                            style = TextStyle(
                                fontSize = style.sp(11),
                                color = style.secondaryText,
                            ),
                            maxLines = 1,
                        )
                    }

                    // Tomorrow without its peak: the full face has width for all three
                    // figures, this one does not, and the hours change a plan.
                    WidgetRows.Row.TOMORROW -> Text(
                        text = buildString {
                            append(context.getString(R.string.tomorrow))
                            append(" · ")
                            val tomorrow = model.tomorrow
                            when {
                                !model.tomorrowKnown ->
                                    append(context.getString(R.string.no_forecast))
                                tomorrow == null ->
                                    append(context.getString(R.string.no_window_inline))
                                else -> append("${tomorrow.start} → ${tomorrow.end}")
                            }
                        },
                        style = TextStyle(fontSize = style.sp(10), color = style.muted),
                        maxLines = 1,
                    )

                    WidgetRows.Row.FOOTER -> Text(
                        text = model.footer,
                        style = TextStyle(
                            fontSize = style.sp(10),
                            color = footerColor(model, style),
                        ),
                        maxLines = 1,
                    )

                    WidgetRows.Row.NUMBER -> Unit
                }
            }
        }
    }
}

@Composable
internal fun Headline(
    model: WidgetModel.Ready,
    size: Int,
    style: FaceStyle,
    stacked: Boolean = false,
) {
    val reading = model.uvNow?.toString() ?: "—"
    val color = style.headline(model.band, model.staleness)

    if (!style.headlinePeak) {
        Text(
            text = reading,
            style = TextStyle(
                fontSize = style.sp(size),
                fontWeight = FontWeight.Bold,
                color = color,
            ),
        )
        return
    }

    // The peak, beside the reading rather than among the day's figures below it. At 8am
    // the current reading is 0 and says nothing; the peak is what decides whether
    // sunscreen goes in the bag, so it belongs where the decision is made.
    //
    // An em dash when the forecast does not reach today. Not "0" — a peak of nothing and
    // a peak nobody knows are very different answers, and only one of them is safe.
    val peak = model.todayPeak ?: "—"

    if (stacked) {
        // Two cells wide has no room for "2/7.4" beside four lines of text, so the pair
        // goes vertical and reads as a fraction. The rule is a thin filled box: Glance has
        // no divider, and a row of hyphens would wrap at the wrong moment.
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = reading,
                style = TextStyle(
                    fontSize = style.sp(size),
                    fontWeight = FontWeight.Bold,
                    color = color,
                ),
            )
            Box(
                modifier = GlanceModifier
                    .height(1.dp)
                    .width((size * style.scale * STACKED_RULE_RATIO).dp)
                    .background(style.muted),
            ) {}
            Text(
                text = peak,
                style = TextStyle(
                    fontSize = style.sp((size * STACKED_PEAK_RATIO).toInt()),
                    fontWeight = FontWeight.Medium,
                    color = style.secondaryText,
                ),
            )
        }
        return
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = reading,
            style = TextStyle(
                fontSize = style.sp(size),
                fontWeight = FontWeight.Bold,
                color = color,
            ),
        )
        // Dimmed and smaller, so the pair reads as one figure qualified by another rather
        // than as two readings of equal weight.
        Text(
            text = "/$peak",
            style = TextStyle(
                fontSize = style.sp((size * INLINE_PEAK_RATIO).toInt()),
                fontWeight = FontWeight.Medium,
                color = style.secondaryText,
            ),
        )
    }
}

/**
 * Below this width the compact face stacks its headline into a fraction.
 *
 * Between a 2x1 (around 110dp) and a 4x1 (around 250dp), nearer the former: a widget
 * dragged a little past two cells still has no room for the pair side by side.
 */
private val STACKED_HEADLINE_BELOW = 170.dp

/** The peak's share of the reading's size, inline and stacked. */
private const val INLINE_PEAK_RATIO = 0.55
private const val STACKED_PEAK_RATIO = 0.62

/** Rule width as a share of the reading's point size — just wider than the digits. */
private const val STACKED_RULE_RATIO = 0.9f

@Composable
private fun SetupFace(style: FaceStyle) {
    Column(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = LocalContext.current.getString(R.string.needs_location),
            style = TextStyle(
                fontSize = style.sp(14),
                fontWeight = FontWeight.Medium,
                color = style.primaryText,
            ),
        )
        Text(
            text = LocalContext.current.getString(R.string.needs_location_detail),
            style = TextStyle(fontSize = style.sp(11), color = style.secondaryText),
        )
    }
}

@Composable
private fun BlankFace(model: WidgetModel.Blank, style: FaceStyle) {
    Column(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = model.headline,
            style = TextStyle(
                fontSize = style.sp(34),
                fontWeight = FontWeight.Bold,
                color = style.muted,
            ),
        )
        Text(
            text = model.detail,
            style = TextStyle(fontSize = style.sp(11), color = style.secondaryText),
        )
    }
}

/** WHO's three protection tiers, as laid out in the Global Solar UV Index guide. */
internal fun protectionText(protection: UvProtection): Int = when (protection) {
    UvProtection.NONE -> R.string.protection_none
    UvProtection.REQUIRED -> R.string.protection_required
    UvProtection.EXTRA -> R.string.protection_extra
}

internal fun footerColor(model: WidgetModel.Ready, style: FaceStyle) = when (model.staleness) {
    Staleness.FRESH -> style.muted
    else -> style.warning
}
