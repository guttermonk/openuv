package dev.guttermonk.openuv.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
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
import dev.guttermonk.openuv.WidgetSnapshot
import dev.guttermonk.openuv.config.ConfigActivity
import dev.guttermonk.openuv.core.Staleness
import dev.guttermonk.openuv.core.UvProtection
import dev.guttermonk.openuv.core.ui.WidgetModel
import dev.guttermonk.openuv.core.ui.WindowDay
import dev.guttermonk.openuv.work.RefreshScheduler
import java.util.Locale

/**
 * The resizable face: 4x2 down to 2x1.
 *
 * Drops to [CompactFace] below two cells of height, where the footer and the peak/average
 * line no longer fit. The 1x1 is a separate provider — see [UvMiniWidget] for why.
 */
class UvWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(setOf(WIDE, MEDIUM, NARROW))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = UvGraph.from(context).snapshot()
        provideContent { Face(snapshot) }
    }

    private companion object {
        val WIDE = DpSize(250.dp, 110.dp)
        val MEDIUM = DpSize(180.dp, 110.dp)
        val NARROW = DpSize(110.dp, 40.dp)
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
private fun Face(snapshot: WidgetSnapshot) =
    UvFace(snapshot, compact = LocalSize.current.height < 80.dp)

/**
 * The shared chrome: background, tap target, and the choice of face.
 *
 * [UvCompactWidget] renders this with `compact = true` unconditionally, so the dedicated
 * 2x1 provider and this widget resized down to 2x1 produce the same thing.
 */
@Composable
internal fun UvFace(snapshot: WidgetSnapshot, compact: Boolean) {
    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(UvColors.surface)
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
            WidgetSnapshot.NeedsLocation -> SetupFace()
            is WidgetSnapshot.Ready -> when (val model = snapshot.model) {
                is WidgetModel.Blank -> BlankFace(model)
                is WidgetModel.Ready -> if (compact) CompactFace(model) else FullFace(model)
            }
        }
    }
}

@Composable
private fun FullFace(model: WidgetModel.Ready) {
    val window = model.window

    Column(modifier = GlanceModifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Headline(model, size = 56)
            Spacer(GlanceModifier.width(10.dp))
            // The band alone. The day marker used to sit under it, where it read as
            // modifying "LOW" rather than the window — it now prefixes the times instead.
            Text(
                // ROOT, not the device locale: UvBand.label is a hardcoded English
                // string, and case-mapping one of those under e.g. Turkish rules is
                // simply wrong. It is also the locale read lint rightly objects to.
                text = model.band.label.uppercase(Locale.ROOT),
                style = TextStyle(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = UvColors.secondaryText,
                ),
            )
        }

        Spacer(GlanceModifier.height(6.dp))

        // Directly under the band: the reading and what to do about it read as one
        // statement. Coloured by the band so the two agree at a glance, and dimmed along
        // with everything else once the reading goes stale.
        Text(
            text = LocalContext.current.getString(protectionText(model.protection)),
            style = TextStyle(
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                // Once today's window has closed this describes tomorrow, so it is dimmed
                // rather than removed: still worth reading tonight, no longer a call to
                // act now. The band colour would assert the opposite.
                color = if (model.todayEndedAt != null) {
                    UvColors.muted
                } else {
                    UvColors.headline(model.band, model.staleness)
                },
            ),
        )

        // Today's own figures, which on a day below the threshold are the only numbers
        // describing today at all — the window below may well belong to tomorrow.
        model.todayPeak?.let { peak ->
            val context = LocalContext.current
            Text(
                // No "today" prefix: this line's position under the headline already says
                // which day it describes, and the word cost room the figures can use.
                // Three states share one slot: never crossed, already finished, or still to
                // come. Without the middle one today's numbers read as live all evening.
                text = buildString {
                    val endedAt = model.todayEndedAt
                    if (model.todaySafe) {
                        append(context.getString(R.string.no_window_inline))
                        append(" · ")
                    } else if (endedAt != null) {
                        append(context.getString(R.string.window_ended, endedAt))
                        append(" · ")
                    }
                    append("peak ")
                    append(peak)
                    model.todayAverage?.let {
                        append(" · avg ")
                        append(it)
                    }
                },
                style = TextStyle(fontSize = 13.sp, color = UvColors.secondaryText),
            )
        }

        // All of the slack sits here, which anchors the forecast to the bottom of the
        // widget and keeps the two clusters — what it is now, and what the day looks like
        // — visually separate rather than running together.
        Spacer(GlanceModifier.defaultWeight())

        if (window == null) {
            Text(
                text = LocalContext.current.getString(R.string.no_window),
                style = TextStyle(fontSize = 16.sp, color = UvColors.secondaryText),
            )
        } else {
            if (model.day == WindowDay.TOMORROW) {
                Text(
                    text = LocalContext.current.getString(R.string.tomorrow),
                    style = TextStyle(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = UvColors.muted,
                    ),
                )
            }
            // Peak on the same line as the times it belongs to, so the number up top and
            // the number down here can never be mistaken for each other.
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "${window.start} → ${window.end}",
                    style = TextStyle(
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Medium,
                        color = UvColors.primaryText,
                    ),
                )
                Spacer(GlanceModifier.width(6.dp))
                Text(
                    // Same middot used between every other pair of figures on the face.
                    text = "· peak ${window.peak}",
                    style = TextStyle(fontSize = 13.sp, color = UvColors.secondaryText),
                )
            }
        }

        Spacer(GlanceModifier.height(4.dp))

        Text(
            text = model.footer,
            style = TextStyle(fontSize = 10.sp, color = footerColor(model)),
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
internal fun CompactFace(model: WidgetModel.Ready) {
    val window = model.window
    val context = LocalContext.current

    Row(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Headline(model, size = 34)
        Spacer(GlanceModifier.width(8.dp))

        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(
                text = model.band.label.uppercase(Locale.ROOT),
                style = TextStyle(fontSize = 9.sp, color = UvColors.secondaryText),
            )

            if (window == null) {
                Text(
                    text = context.getString(R.string.no_window),
                    style = TextStyle(fontSize = 12.sp, color = UvColors.secondaryText),
                )
            } else {
                // Prefixed onto the times rather than placed near the band, where it
                // looked like it was qualifying the severity instead of the window.
                val prefix = if (model.day == WindowDay.TOMORROW) {
                    context.getString(R.string.tomorrow) + " · "
                } else {
                    ""
                }
                Text(
                    text = "$prefix${window.start} → ${window.end}",
                    style = TextStyle(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = UvColors.primaryText,
                    ),
                )
                Text(
                    text = "peak ${window.peak} · avg ${window.average}",
                    style = TextStyle(fontSize = 9.sp, color = UvColors.secondaryText),
                )
            }

            Text(
                text = model.footer,
                style = TextStyle(fontSize = 8.sp, color = footerColor(model)),
            )
        }
    }
}

@Composable
internal fun Headline(model: WidgetModel.Ready, size: Int) {
    Text(
        text = model.uvNow?.toString() ?: "—",
        style = TextStyle(
            fontSize = size.sp,
            fontWeight = FontWeight.Bold,
            color = UvColors.headline(model.band, model.staleness),
        ),
    )
}

@Composable
private fun SetupFace() {
    Column(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = LocalContext.current.getString(R.string.needs_location),
            style = TextStyle(
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = UvColors.primaryText,
            ),
        )
        Text(
            text = LocalContext.current.getString(R.string.needs_location_detail),
            style = TextStyle(fontSize = 11.sp, color = UvColors.secondaryText),
        )
    }
}

@Composable
private fun BlankFace(model: WidgetModel.Blank) {
    Column(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = model.headline,
            style = TextStyle(
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold,
                color = UvColors.muted,
            ),
        )
        Text(
            text = model.detail,
            style = TextStyle(fontSize = 11.sp, color = UvColors.secondaryText),
        )
    }
}

/** WHO's three protection tiers, as laid out in the Global Solar UV Index guide. */
internal fun protectionText(protection: UvProtection): Int = when (protection) {
    UvProtection.NONE -> R.string.protection_none
    UvProtection.REQUIRED -> R.string.protection_required
    UvProtection.EXTRA -> R.string.protection_extra
}

internal fun footerColor(model: WidgetModel.Ready) = when (model.staleness) {
    Staleness.FRESH -> UvColors.muted
    else -> UvColors.warning
}
