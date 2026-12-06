package dev.guttermonk.uvwidget.widget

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
import dev.guttermonk.uvwidget.R
import dev.guttermonk.uvwidget.UvGraph
import dev.guttermonk.uvwidget.WidgetSnapshot
import dev.guttermonk.uvwidget.config.ConfigActivity
import dev.guttermonk.uvwidget.core.Staleness
import dev.guttermonk.uvwidget.core.ui.WidgetModel
import dev.guttermonk.uvwidget.core.ui.WindowDay
import dev.guttermonk.uvwidget.work.RefreshScheduler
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
private fun Face(snapshot: WidgetSnapshot) {
    val compact = LocalSize.current.height < 80.dp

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
            Headline(model, size = 46)
            Spacer(GlanceModifier.width(10.dp))
            Column {
                Text(
                    // ROOT, not the device locale: UvBand.label is a hardcoded English
                    // string, and case-mapping one of those under e.g. Turkish rules is
                    // simply wrong. It is also the locale read lint rightly objects to.
                    text = model.band.label.uppercase(Locale.ROOT),
                    style = TextStyle(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = UvColors.secondaryText,
                    ),
                )
                if (model.day == WindowDay.TOMORROW) {
                    Text(
                        text = LocalContext.current.getString(R.string.tomorrow),
                        style = TextStyle(fontSize = 11.sp, color = UvColors.muted),
                    )
                }
            }
        }

        Spacer(GlanceModifier.height(8.dp))

        if (window == null) {
            Text(
                text = LocalContext.current.getString(R.string.no_window),
                style = TextStyle(fontSize = 14.sp, color = UvColors.secondaryText),
            )
        } else {
            Text(
                text = "${window.start} → ${window.end}",
                style = TextStyle(
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = UvColors.primaryText,
                ),
            )
            Text(
                text = "peak ${window.peak} · avg ${window.average}",
                style = TextStyle(fontSize = 12.sp, color = UvColors.secondaryText),
            )
        }

        Spacer(GlanceModifier.defaultWeight())

        Text(
            text = model.footer,
            style = TextStyle(fontSize = 10.sp, color = footerColor(model)),
        )
    }
}

/** 2x1: the number and the window, nothing else fits. */
@Composable
private fun CompactFace(model: WidgetModel.Ready) {
    Row(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Headline(model, size = 30)
        Spacer(GlanceModifier.width(8.dp))
        Column {
            Text(
                text = model.window?.compact ?: "—",
                style = TextStyle(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = UvColors.primaryText,
                ),
            )
            model.window?.let {
                Text(
                    text = "${it.peak} ⌀${it.average}",
                    style = TextStyle(fontSize = 10.sp, color = UvColors.secondaryText),
                )
            }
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

internal fun footerColor(model: WidgetModel.Ready) = when (model.staleness) {
    Staleness.FRESH -> UvColors.muted
    else -> UvColors.warning
}
