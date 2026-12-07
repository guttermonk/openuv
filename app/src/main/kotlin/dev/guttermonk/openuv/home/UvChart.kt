package dev.guttermonk.openuv.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.guttermonk.openuv.core.ui.DayChart
import dev.guttermonk.openuv.widget.UvColors

/**
 * Today's UV curve.
 *
 * Everything positional arrives as a fraction from [DayChart], so there is no arithmetic
 * here beyond multiplying by the canvas size — which is what keeps the decisions that can
 * be wrong (where the day starts, how high the axis goes, which colour belongs at which
 * height) somewhere they can be tested.
 *
 * The fill is a vertical gradient through the WHO band colours, so the curve is coloured by
 * the danger it represents at every height rather than by one colour taken from its peak. A
 * morning that climbs out of Low and back is then legible as exactly that.
 */
@Composable
internal fun UvChart(
    chart: DayChart,
    hourLabel: (Int) -> String,
    modifier: Modifier = Modifier,
) {
    val dark = isSystemInDarkTheme()
    val measurer = rememberTextMeasurer()

    val axis = MaterialTheme.colorScheme.outlineVariant
    val label = MaterialTheme.colorScheme.onSurfaceVariant
    val nowColor = MaterialTheme.colorScheme.onSurface
    val labelStyle = TextStyle(fontSize = 11.sp, color = label)

    // Bottom-up band colours become top-down gradient stops, since a canvas measures y
    // from the top and the axis measures UV from the bottom.
    val stops = chart.bands
        .flatMap { stop ->
            listOf(
                (1f - stop.toY) to UvColors.band(stop.band, dark),
                (1f - stop.fromY) to UvColors.band(stop.band, dark),
            )
        }
        .sortedBy { it.first }
        .toTypedArray()

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(180.dp),
    ) {
        val labelRoom = 18.dp.toPx()
        val plotHeight = size.height - labelRoom
        val plotWidth = size.width

        fun px(point: DayChart.ChartPoint) = Offset(
            x = point.x * plotWidth,
            y = plotHeight - point.y * plotHeight,
        )

        drawWindow(chart, plotWidth, plotHeight, axis)
        drawThreshold(chart, plotWidth, plotHeight, axis)

        val curve = Path().apply {
            chart.points.forEachIndexed { index, point ->
                val at = px(point)
                if (index == 0) moveTo(at.x, at.y) else lineTo(at.x, at.y)
            }
        }

        // Filled first, then stroked over the top, so the line reads crisply against its
        // own translucent body.
        Path().apply {
            addPath(curve)
            lineTo(plotWidth, plotHeight)
            lineTo(0f, plotHeight)
            close()
        }.let { filled ->
            drawPath(
                path = filled,
                brush = Brush.verticalGradient(colorStops = stops, endY = plotHeight),
                alpha = 0.28f,
            )
        }

        drawPath(
            path = curve,
            brush = Brush.verticalGradient(colorStops = stops, endY = plotHeight),
            style = Stroke(width = 2.5.dp.toPx()),
        )

        drawNow(chart, plotWidth, plotHeight, nowColor, dark)
        drawHourLabels(chart, plotWidth, plotHeight, measurer, labelStyle, hourLabel)
    }
}

/** The danger window as a band of the plot, so its width is legible at a glance. */
private fun DrawScope.drawWindow(chart: DayChart, width: Float, height: Float, color: Color) {
    val from = chart.windowFromX ?: return
    val to = chart.windowToX ?: return

    drawRect(
        color = color,
        topLeft = Offset(from * width, 0f),
        size = androidx.compose.ui.geometry.Size((to - from) * width, height),
        alpha = 0.18f,
    )
}

/** The protection threshold, dashed because it is a rule rather than a reading. */
private fun DrawScope.drawThreshold(chart: DayChart, width: Float, height: Float, color: Color) {
    val y = height - chart.thresholdY * height
    if (y !in 0f..height) return

    drawLine(
        color = color,
        start = Offset(0f, y),
        end = Offset(width, y),
        strokeWidth = 1.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
    )
}

/** Where the day has got to, marked on the curve itself rather than against the axis. */
private fun DrawScope.drawNow(
    chart: DayChart,
    width: Float,
    height: Float,
    color: Color,
    dark: Boolean,
) {
    val x = chart.nowX ?: return
    // The reading at this moment, taken off the drawn curve so the dot cannot float above
    // or below the line it is meant to be sitting on.
    val y = chart.points
        .zipWithNext()
        .firstOrNull { (a, b) -> x in a.x..b.x }
        ?.let { (a, b) ->
            val across = if (b.x == a.x) 0f else (x - a.x) / (b.x - a.x)
            a.y + (b.y - a.y) * across
        }
        ?: return

    drawLine(
        color = color,
        start = Offset(x * width, 0f),
        end = Offset(x * width, height),
        strokeWidth = 1.dp.toPx(),
        alpha = 0.35f,
    )
    drawCircle(
        color = if (dark) Color.Black else Color.White,
        radius = 5.dp.toPx(),
        center = Offset(x * width, height - y * height),
    )
    drawCircle(
        color = color,
        radius = 3.5.dp.toPx(),
        center = Offset(x * width, height - y * height),
    )
}

private fun DrawScope.drawHourLabels(
    chart: DayChart,
    width: Float,
    height: Float,
    measurer: TextMeasurer,
    style: TextStyle,
    hourLabel: (Int) -> String,
) {
    chart.hourTicks.forEach { tick ->
        val text = measurer.measure(hourLabel(tick.hour), style)
        // Clamped so the first and last labels stay inside the canvas instead of being
        // centred on an edge and clipped in half.
        val x = (tick.x * width - text.size.width / 2f)
            .coerceIn(0f, width - text.size.width)

        drawText(textLayoutResult = text, topLeft = Offset(x, height + 4.dp.toPx()))
    }
}
