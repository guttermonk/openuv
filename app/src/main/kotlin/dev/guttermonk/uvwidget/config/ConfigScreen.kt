package dev.guttermonk.uvwidget.config

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.updateAll
import androidx.compose.runtime.LaunchedEffect
import dev.guttermonk.uvwidget.R
import dev.guttermonk.uvwidget.core.SourceId
import dev.guttermonk.uvwidget.core.source.GeoPlace
import dev.guttermonk.uvwidget.widget.UvMiniWidget
import dev.guttermonk.uvwidget.widget.UvWidget
import dev.guttermonk.uvwidget.work.RefreshScheduler
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun ConfigScreen(
    viewModel: ConfigViewModel,
    locationPermission: String,
    hasLocationPermission: () -> Boolean,
    onFinished: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) viewModel.setFollowDeviceLocation(true) else viewModel.onPermissionDenied()
    }

    LaunchedEffect(state.saved) {
        if (!state.saved) return@LaunchedEffect
        // Both providers, always. The settings they read have just changed underneath them.
        UvWidget().updateAll(context)
        UvMiniWidget().updateAll(context)
        // The existing schedule was derived from the old threshold and location, and a
        // first-time setup has no schedule at all yet.
        RefreshScheduler.onSettingsChanged(context)
        onFinished()
    }

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        ) {
            Text(
                text = stringResource(R.string.config_title),
                style = MaterialTheme.typography.headlineSmall,
            )

            Section(stringResource(R.string.config_location))
            LocationSection(
                state = state,
                onFixedChosen = { viewModel.setFollowDeviceLocation(false) },
                onFollowChosen = {
                    // Ask only when it is not already granted; a granted permission
                    // re-requested shows no dialog and silently does nothing.
                    if (hasLocationPermission()) {
                        viewModel.setFollowDeviceLocation(true)
                    } else {
                        permissionLauncher.launch(locationPermission)
                    }
                },
                onQueryChange = viewModel::onQueryChange,
                onPick = viewModel::onPick,
            )

            Section(stringResource(R.string.config_sources))
            SourceOrderSection(
                order = state.order,
                onMoveUp = viewModel::moveUp,
                onMoveDown = viewModel::moveDown,
            )

            Section(stringResource(R.string.config_threshold))
            ThresholdSection(
                threshold = state.threshold,
                onThresholdChange = viewModel::onThresholdChange,
            )

            Spacer(Modifier.height(28.dp))

            Button(
                onClick = viewModel::save,
                enabled = state.canSave,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.config_save))
            }

            if (!state.canSave && !state.loading && !state.saving) {
                Hint(stringResource(R.string.config_save_blocked))
            }
        }
    }
}

@Composable
private fun LocationSection(
    state: ConfigViewModel.State,
    onFixedChosen: () -> Unit,
    onFollowChosen: () -> Unit,
    onQueryChange: (String) -> Unit,
    onPick: (GeoPlace) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = !state.followDeviceLocation,
            onClick = onFixedChosen,
            label = { Text(stringResource(R.string.config_location_fixed)) },
        )
        FilterChip(
            selected = state.followDeviceLocation,
            onClick = onFollowChosen,
            label = { Text(stringResource(R.string.config_location_follow)) },
        )
    }

    if (state.followDeviceLocation) {
        Hint(stringResource(R.string.config_follow_explainer))
    }
    if (state.permissionDenied) {
        Text(
            text = stringResource(R.string.config_permission_denied),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(top = 8.dp),
        )
    }

    Spacer(Modifier.height(12.dp))

    OutlinedTextField(
        value = state.query,
        onValueChange = onQueryChange,
        label = { Text(stringResource(R.string.config_search_label)) },
        supportingText = { Text(stringResource(R.string.config_search_hint)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    if (state.searching) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
    }

    when (val message = state.searchMessage) {
        ConfigViewModel.SearchMessage.NoMatches -> Hint(stringResource(R.string.config_no_matches))
        is ConfigViewModel.SearchMessage.Failed -> Text(
            text = message.message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(top = 8.dp),
        )

        null -> Unit
    }

    state.results.forEach { place ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onPick(place) }
                .padding(vertical = 10.dp),
        ) {
            Text(text = place.label, style = MaterialTheme.typography.bodyLarge)
            // The zone is shown because it is the whole reason these results differ: five
            // places called Denver span four timezones.
            Text(
                text = place.zone.id,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalDivider()
    }

    Spacer(Modifier.height(12.dp))
    Text(
        text = state.selected
            ?.let { stringResource(R.string.config_selected, it.label) }
            ?: stringResource(R.string.config_none_selected),
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun SourceOrderSection(
    order: List<SourceId>,
    onMoveUp: (Int) -> Unit,
    onMoveDown: (Int) -> Unit,
) {
    order.forEachIndexed { index, source ->
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${index + 1}",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(end = 12.dp),
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(text = source.label, style = MaterialTheme.typography.bodyLarge)

                val caveats = buildList {
                    if (index == 0) add(stringResource(R.string.config_source_primary))
                    if (source.clearSkyOnly) add(stringResource(R.string.config_clear_sky))
                    // Only met.no lacks history, and it is worth saying out loud: picking it
                    // first means an afternoon refresh cannot report when the window opened.
                    if (source == SourceId.MET_NO) add(stringResource(R.string.config_no_morning))
                }
                if (caveats.isNotEmpty()) {
                    Text(
                        text = caveats.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Bare arrow glyphs are invisible to a screen reader, so each carries an
            // explicit description naming what it moves.
            val moveUp = stringResource(R.string.config_move_up, source.label)
            val moveDown = stringResource(R.string.config_move_down, source.label)

            TextButton(
                onClick = { onMoveUp(index) },
                enabled = index > 0,
                modifier = Modifier.semantics { contentDescription = moveUp },
            ) { Text("▲") }
            TextButton(
                onClick = { onMoveDown(index) },
                enabled = index < order.lastIndex,
                modifier = Modifier.semantics { contentDescription = moveDown },
            ) { Text("▼") }
        }
    }

    Hint(stringResource(R.string.config_sources_explainer))
}

@Composable
private fun ThresholdSection(threshold: Double, onThresholdChange: (Double) -> Unit) {
    // Read through LocalConfiguration so a locale change recomposes this. The threshold is
    // a user-facing decimal, so it genuinely needs the device's separator — a German user
    // should see 3,5.
    val locale = LocalConfiguration.current.locales[0]

    Slider(
        value = threshold.toFloat(),
        // Snapped to halves: 15 positions from 1.0 to 8.0 is 13 steps between the ends.
        onValueChange = { onThresholdChange((it * 2).roundToInt() / 2.0) },
        valueRange = 1f..8f,
        steps = 13,
    )
    Text(
        text = stringResource(
            R.string.config_threshold_value,
            String.format(locale, "%.1f", threshold),
        ),
        style = MaterialTheme.typography.bodyMedium,
    )
    Hint(stringResource(R.string.config_threshold_default_note))
}

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(28.dp))
    Text(text = title, style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )
}
