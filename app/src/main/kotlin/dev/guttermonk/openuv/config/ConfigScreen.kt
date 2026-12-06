package dev.guttermonk.openuv.config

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
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import dev.guttermonk.openuv.R
import dev.guttermonk.openuv.core.SourceId
import dev.guttermonk.openuv.core.source.GeoPlace
import dev.guttermonk.openuv.core.ui.WidgetAppearance
import dev.guttermonk.openuv.core.ui.WidgetBackground
import dev.guttermonk.openuv.core.ui.WidgetRows
import dev.guttermonk.openuv.core.ui.WidgetTextTone
import dev.guttermonk.openuv.widget.redrawAllWidgets
import dev.guttermonk.openuv.work.RefreshScheduler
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
        // Every face, always. The settings they read have just changed underneath them.
        redrawAllWidgets(context)
        // The existing schedule was derived from the old threshold and location, and a
        // first-time setup has no schedule at all yet.
        RefreshScheduler.onSettingsChanged(context)
        onFinished()
    }

    // Survives rotation, so tuning appearance does not bounce you back to the location tab.
    var tab by rememberSaveable { mutableIntStateOf(0) }

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Text(
                text = stringResource(R.string.config_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp),
            )

            TabRow(selectedTabIndex = tab) {
                Tab(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    text = { Text(stringResource(R.string.config_tab_forecast)) },
                )
                Tab(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    text = { Text(stringResource(R.string.config_tab_appearance)) },
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
            ) {
                if (tab == 0) {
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
                } else {
                    AppearanceTab(
                        appearance = state.appearance,
                        onChange = viewModel::onAppearanceChange,
                    )
                }

                Spacer(Modifier.height(24.dp))
            }

            // Below the tabs rather than inside one: Save commits both, and the widget
            // configuration contract needs a result regardless of which tab is showing.
            Column(modifier = Modifier.padding(20.dp)) {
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
}

@Composable
private fun AppearanceTab(
    appearance: WidgetAppearance,
    onChange: ((WidgetAppearance) -> WidgetAppearance) -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]

    Section(stringResource(R.string.config_background))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BackgroundChoice(R.string.config_background_none, WidgetBackground.NONE, appearance, onChange)
        BackgroundChoice(R.string.config_background_follow, WidgetBackground.FOLLOW_APP, appearance, onChange)
        BackgroundChoice(R.string.config_background_light, WidgetBackground.LIGHT, appearance, onChange)
        BackgroundChoice(R.string.config_background_dark, WidgetBackground.DARK, appearance, onChange)
    }
    if (appearance.background == WidgetBackground.NONE) {
        Hint(stringResource(R.string.config_background_none_note))
    }

    Section(stringResource(R.string.config_opacity))
    Slider(
        value = appearance.opacity,
        onValueChange = { value -> onChange { it.copy(opacity = value) } },
        valueRange = 0f..1f,
        steps = 19,
        // Disabled rather than hidden, so it is visible that the setting exists and why
        // it is not doing anything right now.
        enabled = appearance.background != WidgetBackground.NONE,
    )
    Text(
        text = stringResource(
            R.string.config_opacity_value,
            String.format(locale, "%.0f", appearance.effectiveOpacity * 100),
        ),
        style = MaterialTheme.typography.bodyMedium,
    )

    Section(stringResource(R.string.config_text_colour))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ToneChoice(R.string.config_text_auto, WidgetTextTone.AUTOMATIC, appearance, onChange)
        ToneChoice(R.string.config_text_light, WidgetTextTone.LIGHT, appearance, onChange)
        ToneChoice(R.string.config_text_dark, WidgetTextTone.DARK, appearance, onChange)
    }
    if (appearance.textTone == WidgetTextTone.AUTOMATIC) {
        Hint(stringResource(R.string.config_text_auto_note))
    }
    Hint(stringResource(R.string.config_band_note))

    // Immediately above text size, because the two trade against each other: a row turned
    // off is what buys the room for the rest to grow.
    Section(stringResource(R.string.config_show))
    RowToggle(R.string.config_row_band, appearance.rows.band, onChange) { it.copy(band = !it.band) }
    RowToggle(R.string.config_row_advice, appearance.rows.advice, onChange) { it.copy(advice = !it.advice) }
    RowToggle(R.string.config_row_window, appearance.rows.window, onChange) { it.copy(window = !it.window) }
    RowToggle(R.string.config_row_peak, appearance.rows.peakAverage, onChange) { it.copy(peakAverage = !it.peakAverage) }
    RowToggle(R.string.config_row_tomorrow, appearance.rows.tomorrow, onChange) { it.copy(tomorrow = !it.tomorrow) }
    RowToggle(R.string.config_row_footer, appearance.rows.footer, onChange) { it.copy(footer = !it.footer) }
    Hint(stringResource(R.string.config_show_note))

    Section(stringResource(R.string.config_text_size))
    Slider(
        value = appearance.textScale,
        onValueChange = { value ->
            // Snapped to 5% steps; finer than that is not perceptible at widget sizes.
            onChange { it.copy(textScale = (value * 20).roundToInt() / 20f) }
        },
        valueRange = WidgetAppearance.MIN_TEXT_SCALE..WidgetAppearance.MAX_TEXT_SCALE,
        steps = 11,
    )
    Text(
        text = stringResource(
            R.string.config_text_size_value,
            String.format(locale, "%.0f", appearance.effectiveTextScale * 100),
        ),
        style = MaterialTheme.typography.bodyMedium,
    )
}

/**
 * One row's visibility. The whole line toggles, not just the switch — a 40dp target in a
 * list of six is needlessly fiddly.
 */
@Composable
private fun RowToggle(
    label: Int,
    checked: Boolean,
    onChange: ((WidgetAppearance) -> WidgetAppearance) -> Unit,
    toggle: (WidgetRows) -> WidgetRows,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange { it.copy(rows = toggle(it.rows)) } }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(label),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            // Null so the row's own click handles it; a switch with its own handler would
            // fire twice when the row is tapped.
            onCheckedChange = null,
        )
    }
}

@Composable
private fun BackgroundChoice(
    label: Int,
    value: WidgetBackground,
    appearance: WidgetAppearance,
    onChange: ((WidgetAppearance) -> WidgetAppearance) -> Unit,
) {
    FilterChip(
        selected = appearance.background == value,
        onClick = { onChange { it.copy(background = value) } },
        label = { Text(stringResource(label)) },
    )
}

@Composable
private fun ToneChoice(
    label: Int,
    value: WidgetTextTone,
    appearance: WidgetAppearance,
    onChange: ((WidgetAppearance) -> WidgetAppearance) -> Unit,
) {
    FilterChip(
        selected = appearance.textTone == value,
        onClick = { onChange { it.copy(textTone = value) } },
        label = { Text(stringResource(label)) },
    )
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
