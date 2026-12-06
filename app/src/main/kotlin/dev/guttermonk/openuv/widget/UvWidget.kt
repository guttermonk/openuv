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
import androidx.glance.LocalContext
import androidx.glance.LocalSize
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
import dev.guttermonk.openuv.core.ui.WidgetAppearance
import dev.guttermonk.openuv.WidgetSnapshot
import dev.guttermonk.openuv.config.ConfigActivity
import dev.guttermonk.openuv.core.Staleness
import dev.guttermonk.openuv.core.UvProtection
import dev.guttermonk.openuv.core.ui.WidgetModel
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
    val compact = LocalSize.current.height < 80.dp
    val rows = snapshot.appearance.rows
    val fontScale = LocalContext.current.resources.configuration.fontScale

    UvFace(
        snapshot,
        compact = compact,
        fitLimit = minOf(
            // Dragged down to two cells this draws CompactFace, so it inherits that face's
            // measured ceiling rather than the large face's full range.
            if (compact) FaceStyle.COMPACT_MAX_SCALE else WidgetAppearance.MAX_TEXT_SCALE,
            WidgetAppearance.fitScale(
                requested = snapshot.appearance.effectiveTextScale,
                available = LocalSize.current.height.value,
                neededAtUnitScale = if (compact) {
                    FaceStyle.compactContentDp(rows, fontScale)
                } else {
                    FaceStyle.fullContentDp(rows, fontScale)
                },
            ),
        ),
    )
}

/**
 * The shared chrome: background, tap target, and the choice of face.
 *
 * [UvCompactWidget] renders this with `compact = true` unconditionally, so the dedicated
 * 2x1 provider and this widget resized down to 2x1 produce the same thing.
 */
@Composable
internal fun UvFace(
    snapshot: WidgetSnapshot,
    compact: Boolean,
    fitLimit: Float = Float.POSITIVE_INFINITY,
) {
    val style = FaceStyle.of(snapshot.appearance, fitLimit)
    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(style.surface)
            .appWidgetBackground()
            // On the setup face a tap must lead somewhere actionable; refreshing a widget
            // that has no location configured would do precisely nothing.
            .clickable(
                if (snapshot is WidgetSnapshot.NeedsLocation) {
                    actionStartActivity<ConfigActivity>()
                } else {
                    actionRunCallback<RefreshAction>()
                },
            )
            .padding(if (compact) 8.dp else 12.dp),
    ) {
        when (snapshot) {
            is WidgetSnapshot.NeedsLocation -> SetupFace(style)
            is WidgetSnapshot.Ready -> when (val model = snapshot.model) {
                is WidgetModel.Blank -> BlankFace(model, style)
                is WidgetModel.Ready -> if (compact) CompactFace(model, style) else FullFace(model, style)
            }
        }
    }
}

@Composable
private fun FullFace(model: WidgetModel.Ready, style: FaceStyle) {
    val context = LocalContext.current

    Column(modifier = GlanceModifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Headline(model, size = 56, style = style)
            Spacer(GlanceModifier.width(10.dp))
            // The band alone. The day marker used to sit under it, where it read as
            // modifying "LOW" rather than the window — it now prefixes the times instead.
            if (style.rows.band) Text(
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

        Spacer(GlanceModifier.height(6.dp))

        // Directly under the band: the reading and what to do about it read as one
        // statement. Coloured by the band so the two agree at a glance, and dimmed along
        // with everything else once the reading goes stale.
        if (style.rows.advice) Text(
            text = context.getString(protectionText(model.protection)),
            style = TextStyle(
                fontSize = style.sp(12),
                fontWeight = FontWeight.Medium,
                // Dimmed once today's window has closed: still worth reading, no longer a
                // call to act. The band colour would assert the opposite.
                color = if (model.todayEndedAt != null) {
                    style.muted
                } else {
                    style.headline(model.band, model.staleness)
                },
            ),
        )

        Spacer(GlanceModifier.height(2.dp))

        // Today's line, carrying its window times as well as its figures. One status slot
        // holds whichever of the three states today is in: never crossed, already
        // finished, or running/ahead — in which case the times themselves say so.
        // Status and figures share a line, so each half is included only if its row is on
        // and the line itself disappears when both are off.
        val todayLine = buildString {
            if (style.rows.window) {
                val endedAt = model.todayEndedAt
                val todayWindow = model.today
                when {
                    model.todaySafe -> append(context.getString(R.string.no_window_inline))
                    endedAt != null -> append(context.getString(R.string.window_ended, endedAt))
                    todayWindow != null -> append("${todayWindow.start} → ${todayWindow.end}")
                    // No peak either: the forecast does not reach today at all.
                    else -> append(context.getString(R.string.no_forecast))
                }
            }
            if (style.rows.peakAverage) {
                model.todayPeak?.let {
                    if (isNotEmpty()) append(" · ")
                    append("peak ")
                    append(it)
                }
                model.todayAverage?.let {
                    if (isNotEmpty()) append(" · ")
                    append("avg ")
                    append(it)
                }
            }
        }
        if (todayLine.isNotEmpty()) Text(
            text = todayLine,
            style = TextStyle(
                fontSize = style.sp(14),
                fontWeight = FontWeight.Medium,
                color = style.primaryText,
            ),
        )

        // All of the slack sits here, which anchors tomorrow to the bottom of the widget
        // and keeps the two days from running together.
        Spacer(GlanceModifier.defaultWeight())

        if (style.rows.tomorrow) Text(
            text = buildString {
                append(context.getString(R.string.tomorrow))
                append(" · ")
                val tomorrow = model.tomorrow
                when {
                    // Not knowing is not the same as safe, and only one of them is a claim
                    // the widget is entitled to make.
                    !model.tomorrowKnown -> append(context.getString(R.string.no_forecast))
                    tomorrow == null -> append(context.getString(R.string.no_window_inline))
                    else -> append("${tomorrow.start} → ${tomorrow.end} · peak ${tomorrow.peak}")
                }
            },
            style = TextStyle(fontSize = style.sp(12), color = style.muted),
        )

        Spacer(GlanceModifier.height(4.dp))

        if (style.rows.footer) Text(
            text = model.footer,
            style = TextStyle(fontSize = style.sp(10), color = footerColor(model, style)),
        )
    }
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
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Headline(model, size = 30, style = style)
        Spacer(GlanceModifier.width(8.dp))

        Column(modifier = GlanceModifier.defaultWeight()) {
            // Every line here is capped at one. The face has a fixed budget of four, so a
            // string that wraps does not just look cramped — it pushes the footer out of
            // the widget entirely. Any of these can grow: a longer locale, a 140% text
            // scale, or simply "8:34am → 5:58pm" on a two-cell widget.
            if (style.showsBandLabel && style.rows.band) {
                Text(
                    text = model.band.label.uppercase(Locale.ROOT),
                    style = TextStyle(fontSize = style.sp(11), color = style.secondaryText),
                    maxLines = 1,
                )
            }

            // Today only. At this size a day label would cost a line, and an unlabelled
            // tomorrow reads as today — the one mistake worth designing out.
            val todayWindow = model.today
            val endedAt = model.todayEndedAt
            if (style.rows.window) Text(
                text = when {
                    model.todaySafe -> context.getString(R.string.no_window)
                    endedAt != null -> context.getString(R.string.window_ended, endedAt)
                    todayWindow != null -> "${todayWindow.start} → ${todayWindow.end}"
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

            if (style.rows.peakAverage) {
                model.todayPeak?.let { peak ->
                    Text(
                        text = "peak $peak" + (model.todayAverage?.let { " · avg $it" } ?: ""),
                        style = TextStyle(fontSize = style.sp(9), color = style.secondaryText),
                        maxLines = 1,
                    )
                }
            }

            if (style.showsFooter && style.rows.footer) {
                Text(
                    text = model.footer,
                    style = TextStyle(fontSize = style.sp(10), color = footerColor(model, style)),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun Headline(model: WidgetModel.Ready, size: Int, style: FaceStyle) {
    Text(
        text = model.uvNow?.toString() ?: "—",
        style = TextStyle(
            fontSize = style.sp(size),
            fontWeight = FontWeight.Bold,
            color = style.headline(model.band, model.staleness),
        ),
    )
}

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
