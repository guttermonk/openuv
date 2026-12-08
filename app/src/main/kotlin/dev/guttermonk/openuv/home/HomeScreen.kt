package dev.guttermonk.openuv.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.guttermonk.openuv.HomeSnapshot
import dev.guttermonk.openuv.R
import dev.guttermonk.openuv.core.Staleness
import dev.guttermonk.openuv.core.ui.WidgetModel
import dev.guttermonk.openuv.widget.UvColors
import dev.guttermonk.openuv.widget.protectionText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenSettings: () -> Unit,
    hourLabel: (Int) -> String,
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    IconButton(
                        onClick = { viewModel.refresh(context) },
                        enabled = !state.refreshing,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            // Not decorative: with no label beside it, this is the only
                            // thing a screen reader has to go on.
                            contentDescription = stringResource(R.string.home_refresh),
                        )
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = stringResource(R.string.home_settings),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            when (val snapshot = state.snapshot) {
                null -> if (state.loading) Loading()
                HomeSnapshot.NeedsLocation -> NeedsLocation(onOpenSettings)
                is HomeSnapshot.Ready -> Ready(snapshot, hourLabel)
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Ready(snapshot: HomeSnapshot.Ready, hourLabel: (Int) -> String) {
    when (val model = snapshot.model) {
        is WidgetModel.Blank -> Unavailable(model)
        is WidgetModel.Ready -> {
            Spacer(Modifier.height(8.dp))
            Now(model, snapshot.placeLabel, snapshot.followingLocation)

            snapshot.chart?.let { chart ->
                Spacer(Modifier.height(16.dp))
                ChartCard(
                    chart = chart,
                    hourLabel = hourLabel,
                    threshold = snapshot.threshold,
                )
            }

            Spacer(Modifier.height(16.dp))
            TodayCard(model)

            Spacer(Modifier.height(16.dp))
            TomorrowCard(model)

            Spacer(Modifier.height(16.dp))
            SourceCard(model)
        }
    }
}

/**
 * The reading, as large as it can reasonably be drawn.
 *
 * Band colour carries the severity, as it does on the widget — the number alone means
 * nothing to most people, and the colour is the part that is read first.
 */
@Composable
private fun Now(model: WidgetModel.Ready, place: String, following: Boolean) {
    val dark = isSystemInDarkTheme()
    val accent = UvColors.band(model.band, dark)

    // The reading and its band name are one statement and take one colour: the band's,
    // dimmed together when the forecast is old, because a colour at full strength asserts
    // a currency a stale reading does not have. Colouring only the number left a grey 0
    // beside a green LOW in the same breath.
    val reading = when (model.staleness) {
        Staleness.FRESH -> accent
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = model.uvNowWhole ?: "—",
                    style = MaterialTheme.typography.displayLarge,
                    fontWeight = FontWeight.Bold,
                    color = reading,
                )

                Spacer(Modifier.width(16.dp))

                Column {
                    Text(
                        text = model.band.label.uppercase(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = reading,
                    )
                    val where = when {
                        following -> stringResource(R.string.home_following_location)
                        place.isNotBlank() -> place
                        else -> ""
                    }
                    if (where.isNotBlank()) {
                        Text(
                            text = where,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // The advice, in a tinted strip so it reads as a conclusion drawn from the
            // number above rather than as another fact alongside it.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .padding(0.dp),
            ) {
                Text(
                    text = stringResource(protectionText(model.protection)),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = accent,
                )
            }
        }
    }
}

@Composable
private fun ChartCard(
    chart: dev.guttermonk.openuv.core.ui.DayChart,
    hourLabel: (Int) -> String,
    threshold: Double,
) {
    SectionCard(stringResource(R.string.home_today_curve)) {
        UvChart(chart = chart, hourLabel = hourLabel, valueLabel = ::formatUv)

        Spacer(Modifier.height(12.dp))

        Text(
            text = stringResource(
                R.string.home_chart_legend,
                formatUv(threshold),
                formatUv(chart.peak),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(10.dp))
        BandKey()
    }
}

/** What the gradient means, in the order it climbs. */
@Composable
private fun BandKey() {
    val dark = isSystemInDarkTheme()

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        dev.guttermonk.openuv.core.UvBand.entries.forEach { band ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(
                    Modifier
                        .height(8.dp)
                        .width(8.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(UvColors.band(band, dark)),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = band.short,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TodayCard(model: WidgetModel.Ready) {
    SectionCard(stringResource(R.string.home_today)) {
        val today = model.today
        when {
            model.todaySafe -> Statement(stringResource(R.string.home_safe_all_day))
            model.todayEndedAt != null -> Statement(
                stringResource(R.string.home_window_ended, model.todayEndedAt!!),
            )
            today != null -> Statement("${today.start} → ${today.end}")
            else -> Statement(stringResource(R.string.home_no_forecast))
        }

        if (model.todayPeakDecimal != null || model.todayAverage != null) {
            Spacer(Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                model.todayPeakDecimal?.let { Figure(stringResource(R.string.home_peak), it) }
                model.todayAverage?.let { Figure(stringResource(R.string.home_average), it) }
            }
        }
    }
}

@Composable
private fun TomorrowCard(model: WidgetModel.Ready) {
    SectionCard(stringResource(R.string.home_tomorrow)) {
        val tomorrow = model.tomorrow
        when {
            // Not knowing is not the same as safe, and only one of them is a claim the app
            // is entitled to make.
            !model.tomorrowKnown -> Statement(stringResource(R.string.home_no_forecast))
            tomorrow == null -> Statement(stringResource(R.string.home_safe_all_day))
            else -> {
                Statement("${tomorrow.start} → ${tomorrow.end}")
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))
                // Both figures, laid out as today's are. Each is the average across the
                // danger window rather than across the whole day, which is the same thing
                // today reports whenever today has a window — so the two cards can be read
                // against each other without a footnote.
                Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                    Figure(stringResource(R.string.home_peak), tomorrow.peak)
                    Figure(stringResource(R.string.home_average), tomorrow.average)
                }
            }
        }
    }
}

@Composable
private fun SourceCard(model: WidgetModel.Ready) {
    SectionCard(stringResource(R.string.home_source)) {
        Text(
            text = model.sourceLabel,
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            text = model.ageLabel,
            style = MaterialTheme.typography.bodyMedium,
            color = when (model.staleness) {
                Staleness.FRESH -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> MaterialTheme.colorScheme.error
            },
        )
        if (model.clearSkyOnly) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.home_clear_sky),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun Statement(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Medium,
    )
}

@Composable
private fun Figure(label: String, value: String) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun Loading() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
    }
}

@Composable
private fun NeedsLocation(onOpenSettings: () -> Unit) {
    Column(modifier = Modifier.padding(top = 48.dp)) {
        Text(
            text = stringResource(R.string.needs_location),
            style = MaterialTheme.typography.headlineSmall,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.home_needs_location_detail),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onOpenSettings) {
            Text(stringResource(R.string.home_choose_location))
        }
    }
}

@Composable
private fun Unavailable(model: WidgetModel.Blank) {
    Column(modifier = Modifier.padding(top = 48.dp)) {
        Text(text = model.headline, style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            text = model.detail,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun formatUv(value: Double): String = if (value >= 10) {
    value.toInt().toString()
} else {
    (Math.round(value * 10) / 10.0).toString()
}
