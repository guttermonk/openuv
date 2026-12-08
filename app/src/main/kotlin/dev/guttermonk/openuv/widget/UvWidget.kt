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
import androidx.glance.layout.fillMaxWidth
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
 * The resizable widget: 4x2 down to 2x1.
 *
 * Which face it draws is decided from its size rather than from this class — see [UvFace].
 * The 1x1 is a separate provider; see [UvMiniWidget] for why.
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
    // The one widget that genuinely can be any of the three, so the one that has to read
    // its own size. Dragged below two cells of height it draws a one-cell face, and which
    // of the two depends on how wide it was left.
    val cell = LocalSize.current
    val roomy = cell.height.value > 0f && cell.width.value / cell.height.value >= WIDE_ASPECT

    UvFace(
        snapshot,
        face = when {
            cell.height >= TALL_FROM -> WidgetFace.LARGE
            roomy -> WidgetFace.WIDE
            else -> WidgetFace.COMPACT
        },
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
    // Taken from the caller rather than measured. A provider that exists at one size knows
    // which face it is, and deriving it from the cell instead put the fixed widgets at the
    // mercy of a ratio — a 2x1 on a launcher with wide cells reads as a 4x1 and starts
    // drawing a layout nobody asked it for. Only the resizable widget has to guess, and
    // only because it genuinely can be either.
    val compact = face != WidgetFace.LARGE
    val stacked = face == WidgetFace.COMPACT

    val style = FaceStyle.of(snapshot.appearance, face, availableDp, fontScale, stacked)

    WidgetSurface(style, snapshot, contentPadding = style.contentPadding) {
        when (snapshot) {
            is WidgetSnapshot.NeedsLocation -> SetupFace(style)
            is WidgetSnapshot.Ready -> when (val model = snapshot.model) {
                is WidgetModel.Blank -> BlankFace(model, style)
                is WidgetModel.Ready ->
                    if (compact) CompactFace(model, style, face) else FullFace(model, style)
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
    // The window owns the line and the average rides it, so the pair sits where the window
    // sits. Only when the window is hidden does the average decide, which keeps the figures
    // on screen rather than dropping them with the row they were attached to.
    val todayAnchor = visible.firstOrNull { it == WidgetRows.Row.WINDOW }
        ?: visible.firstOrNull { it == WidgetRows.Row.AVERAGE }

    // Band is excluded: it sits beside the number rather than taking a line, which is
    // where it has always been and what keeps it free. Its place in the order is the one
    // thing this face cannot honour — the other two faces honour all of theirs.
    val blocks = visible.filter { row ->
        when (row) {
            WidgetRows.Row.BAND, WidgetRows.Row.NUMBER -> false
            WidgetRows.Row.WINDOW, WidgetRows.Row.AVERAGE -> row == todayAnchor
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
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Before the reading, not after it. Anywhere to the right it sat next to the
            // peak — "7.4 LOW" reading as the band of the peak — and no amount of space
            // between them fixed the order they were read in. In front, the line reads as
            // one statement: LOW 0/2.9.
            if (style.rows.band) {
                Text(
                    // The short form at this size: "VERY HIGH" beside a two-digit pair is
                    // more than four cells hold, and a band name is not worth truncating.
                    //
                    // ROOT, not the device locale: the label is a hardcoded English string
                    // and case-mapping one of those under e.g. Turkish rules is simply
                    // wrong. It is also the locale read lint rightly objects to.
                    text = model.band.short.uppercase(Locale.ROOT),
                    style = TextStyle(
                        // The same size as the figures it introduces. At two sizes the
                        // smaller one reads as a label for the larger; at one they read as
                        // a sentence.
                        fontSize = style.sp(HEADLINE_PAIR_SIZE),
                        fontWeight = FontWeight.Medium,
                        color = style.headline(model.band, model.staleness),
                    ),
                    maxLines = 1,
                )

                // The band holds the left, the figures the right, and the gap between them
                // is whatever is left over. With no band the figures have nothing to be
                // opposite, so they sit at the left where every line below them starts.
                Spacer(GlanceModifier.width(10.dp))
                Spacer(GlanceModifier.defaultWeight())
            }

            Headline(model, size = 56, style = style)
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
                        fontSize = style.sp(14),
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
                                append(context.getString(R.string.no_forecast_inline))
                            tomorrow == null ->
                                append(context.getString(R.string.no_window_inline))
                            else ->
                                append("${tomorrow.start} → ${tomorrow.end} · peak ${tomorrow.peak}")
                        }
                    },
                    // Secondary rather than muted. It was the dimmest tone on the face at
                    // the same size as the advice above it, which read as smaller — the
                    // eye takes low contrast for small type.
                    style = TextStyle(fontSize = style.sp(14), color = style.secondaryText),
                )

                // Twelve, not ten. Nothing on this face should be smaller than the advice
                // line, and the footer was the one thing that was.
                WidgetRows.Row.FOOTER -> Text(
                    text = model.footer,
                    style = TextStyle(
                        fontSize = style.sp(14),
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
                        model.todaySafe -> append(context.getString(R.string.no_window_leading))
                        endedAt != null ->
                            append(context.getString(R.string.window_ended, endedAt))
                        todayWindow != null ->
                            append("${todayWindow.start} → ${todayWindow.end}")
                        // No peak either: the forecast does not reach today at all.
                        else -> append(context.getString(R.string.no_forecast))
                    }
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
            fontSize = style.sp(16),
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
internal fun CompactFace(model: WidgetModel.Ready, style: FaceStyle, face: WidgetFace) {
    // Four cells of width, which is what the wide face is: real times rather than rounded
    // hours, and tomorrow with its peak.
    val roomy = face == WidgetFace.WIDE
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
        Headline(model, size = if (roomy) 30 else 26, style = style, stacked = !roomy)

        // Twenty-four on four cells, eight on two, with the pair centred either way.
        //
        // Measured rather than reasoned about, which is what three earlier attempts at this
        // were missing. A 4x1 started with about 40dp of padding each side; a tenth of that
        // is 4dp, and because the block is centred, widening the gap by 8 takes exactly 4
        // off each side. Twice over leaves roughly 32dp a side. One number, and the
        // arithmetic is the whole of it.
        Spacer(GlanceModifier.width(if (roomy) 24.dp else 8.dp))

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
                        style = TextStyle(
                            fontSize = style.sp(11),
                            // The band's own colour, as on every other face.
                            color = style.headline(model.band, model.staleness),
                        ),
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
                    // Hour-rounded on two cells, because "8:34am → 5:58pm" does not fit
                    // there. Unlike the 1x1 it keeps am/pm: there is room for four more
                    // characters, and a bare "8–6" has to be puzzled over at exactly the
                    // hours a UV window falls in.
                    //
                    // Four cells get the real times. Rounding them there would be throwing
                    // away precision to fit a width that is not short — and the hours are
                    // rounded *outward*, so the abbreviation is deliberately pessimistic
                    // and worth escaping whenever it can be.
                    WidgetRows.Row.WINDOW -> Text(
                        text = buildString {
                            when {
                                model.todaySafe -> append(context.getString(R.string.no_window))
                                endedAt != null ->
                                    append(context.getString(R.string.window_ended, endedAt))
                                todayWindow == null ->
                                    append(context.getString(R.string.no_forecast))
                                roomy -> append("${todayWindow.start} → ${todayWindow.end}")
                                else -> append(todayWindow.rounded)
                            }

                            // The average rides this line rather than taking one of its
                            // own, whatever the line happens to say. Appending it only
                            // where there were window times to append it to meant a safe
                            // day dropped the figure entirely: its own line was suppressed
                            // for riding this one, and this one had not carried it.
                            if (WidgetRows.Row.AVERAGE in face.attached && style.rows.average) {
                                model.todayAverage?.let { append(" · avg $it") }
                            }
                        },
                        style = TextStyle(
                            fontSize = style.sp(15),
                            fontWeight = FontWeight.Medium,
                            // Full strength whether or not the window has closed, matching
                            // the 4x2. Dimming it was meant to say "this is behind you", but
                            // the row already says so in words — "Ended 17:58" is not a time
                            // that can be mistaken for one still ahead — so all the dimming
                            // did was make the evening's figures hard to read. Only the 1x1
                            // still dims, where the row is bare hours with nothing to say it.
                            color = style.primaryText,
                        ),
                        maxLines = 1,
                    )

                    // Only reached where the average has a line of its own. On the wide
                    // face it rides the window's line and is drawn there instead.
                    WidgetRows.Row.AVERAGE -> if (WidgetRows.Row.AVERAGE !in face.attached) {
                        model.todayAverage?.let { average ->
                            Text(
                                text = "avg $average",
                                style = TextStyle(
                                    fontSize = style.sp(11),
                                    color = style.secondaryText,
                                ),
                                maxLines = 1,
                            )
                        }
                    }

                    // Tomorrow keeps its peak only where there is width for all three
                    // figures. On two cells the hours are what change a plan, so the peak
                    // is what goes.
                    WidgetRows.Row.TOMORROW -> Text(
                        text = buildString {
                            append(context.getString(R.string.tomorrow))
                            append(" · ")
                            val tomorrow = model.tomorrow
                            when {
                                !model.tomorrowKnown ->
                                    append(context.getString(R.string.no_forecast_inline))
                                tomorrow == null ->
                                    append(context.getString(R.string.no_window_inline))
                                // Rounded on two cells, like the window row above it:
                                // the same width constrains both, and one row of the
                                // pair showing 8am-6pm while the other showed
                                // 8:34am to 5:58pm was the face disagreeing with
                                // itself about how much room it had.
                                else -> {
                                    if (roomy) {
                                        append("${tomorrow.start} → ${tomorrow.end}")
                                        append(" · peak ${tomorrow.peak}")
                                    } else {
                                        append(tomorrow.rounded)
                                    }
                                }
                            }
                        },
                        // Secondary, as on the large face. It is the smallest line these
                        // faces draw, so it is the one that can least afford the dimmest
                        // tone on top — and the footer below it is the designated quiet
                        // one, which left two lines competing to be least important.
                        style = TextStyle(fontSize = style.sp(10), color = style.secondaryText),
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
    // Whole or to one decimal place, per the setting for this face. Both forms come off the
    // model already formatted, so the four faces cannot round the same figure differently.
    val reading = (if (style.roundCurrent) model.uvNowWhole else model.uvNowDecimal) ?: "—"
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
    val peak = (if (style.roundPeak) model.todayPeakWhole else model.todayPeakDecimal) ?: "—"

    // One size for both figures: the mean of the two they used to be drawn at. A pair
    // reading "2/7.4" in two different sizes looks like a mistake rather than a ratio —
    // the hierarchy is carried by weight and colour instead, which says the same thing
    // without making the second number look like a footnote.
    val pair = (size * PAIR_SIZE_RATIO).toInt()

    if (stacked) {
        // Two cells wide has no room for "2/7.4" beside four lines of text, so the pair
        // goes vertical and reads as a fraction. The rule is a thin filled box: Glance has
        // no divider, and a row of hyphens would wrap at the wrong moment.
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = reading,
                style = TextStyle(
                    fontSize = style.sp(pair),
                    fontWeight = FontWeight.Bold,
                    color = color,
                ),
            )
            Box(
                modifier = GlanceModifier
                    .height(1.dp)
                    .width((pair * style.scale * STACKED_RULE_RATIO).dp)
                    .background(style.muted),
            ) {}
            Text(
                text = peak,
                style = TextStyle(
                    fontSize = style.sp(pair),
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
                fontSize = style.sp(pair),
                fontWeight = FontWeight.Bold,
                color = color,
            ),
        )
        // Same size, lighter weight and dimmed: the pair reads as one figure qualified by
        // another rather than as two readings of equal standing.
        Text(
            text = "/$peak",
            style = TextStyle(
                fontSize = style.sp(pair),
                fontWeight = FontWeight.Medium,
                color = style.secondaryText,
            ),
        )
    }
}

/**
 * How many times its own height a compact widget must be before it counts as wide.
 *
 * A shape rather than a size, because a size is not knowable in advance. Launcher cells
 * vary enough between devices that a 2x1 on a roomy one measures wider than a 4x1 on a
 * cramped one — a fixed dp threshold picked for one phone had the 2x1 taking the wide
 * branch on another, which is how this started out wrong.
 *
 * The ratio does not have that problem: two cells beside one is about 2:1 and four is
 * about 4:1 whatever a cell happens to measure, so 2.8 sits clear of both. Reading the
 * shape also follows the resizable 4x2 as it is dragged across the line, which neither a
 * fixed width nor a per-provider setting can do.
 */
private const val WIDE_ASPECT = 2.8f

/** Two cells of height or more: the point at which the large face has room to draw. */
private val TALL_FROM = 80.dp

/**
 * The size both headline figures are drawn at, as a share of the reading's own.
 *
 * The mean of the two they were previously drawn at — the reading at full size and the
 * peak at a little over half — so the pair is one size without the number shrinking to
 * the peak's or the peak swelling to the number's.
 */
private const val PAIR_SIZE_RATIO = 0.78

/**
 * The size the large face draws its headline figures at: its 56 taken through the pairing
 * ratio. Named because the band name in front of them has to match it.
 */
private const val HEADLINE_PAIR_SIZE = (56 * PAIR_SIZE_RATIO).toInt()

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
