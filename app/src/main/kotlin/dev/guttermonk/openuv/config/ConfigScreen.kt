package dev.guttermonk.openuv.config

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.runtime.LaunchedEffect
import dev.guttermonk.openuv.R
import dev.guttermonk.openuv.core.SourceId
import dev.guttermonk.openuv.core.source.GeoPlace
import dev.guttermonk.openuv.core.ui.WidgetAppearance
import dev.guttermonk.openuv.core.ui.WidgetBackground
import dev.guttermonk.openuv.core.ui.WidgetFace
import dev.guttermonk.openuv.core.ui.WidgetPadding
import dev.guttermonk.openuv.core.ui.WidgetRows
import dev.guttermonk.openuv.core.ui.WidgetTextTone
import dev.guttermonk.openuv.widget.FaceStyle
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
                    text = { Text(stringResource(R.string.config_tab_widgets)) },
                )
                Tab(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    text = { Text(stringResource(R.string.config_tab_appearance)) },
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
            ) {
                if (tab != 0) {
                    if (tab == 1) {
                        WidgetsTab(
                            appearance = state.appearance,
                            onChange = viewModel::onAppearanceChange,
                        )
                    } else {
                        AppearanceTab(
                            appearance = state.appearance,
                            onChange = viewModel::onAppearanceChange,
                        )
                    }
                } else {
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

    // An inset rather than a width and a height: the launcher hands out the cell, and all
    // a widget can do is decline to paint part of it.
    Section(stringResource(R.string.config_background_size))
    InsetSlider(
        label = R.string.config_inset_x,
        value = appearance.effectiveInsetX,
        enabled = appearance.background != WidgetBackground.NONE,
        locale = locale,
        onChange = { value -> onChange { it.copy(insetX = value) } },
    )
    InsetSlider(
        label = R.string.config_inset_y,
        value = appearance.effectiveInsetY,
        enabled = appearance.background != WidgetBackground.NONE,
        locale = locale,
        onChange = { value -> onChange { it.copy(insetY = value) } },
    )
    if (appearance.effectiveInsetY > 0f) {
        Hint(stringResource(R.string.config_inset_y_note))
    }

    // A margin is one setting across three widgets with very different room, so the 1x1
    // runs out of it long before the 4x2 does. Named here rather than left to be found by
    // spotting a clipped line on the home screen.
    val fontScale = LocalConfiguration.current.fontScale
    val tightest = WidgetFace.entries.minByOrNull {
        FaceStyle.maxVerticalPadding(appearance, it, fontScale)
    }
    if (tightest != null) {
        val allowed = FaceStyle.maxVerticalPadding(appearance, tightest, fontScale)
        if (allowed < appearance.verticalPadding - 1f) {
            Hint(
                stringResource(
                    R.string.config_inset_y_limited,
                    stringResource(faceLabel(tightest)),
                    String.format(locale, "%.0f", allowed / 2f),
                ),
            )
        }
    }

    // Separate from the margins above, which can only shrink the background about its own
    // centre. Moving it is a different question and needs its own answer.
    Section(stringResource(R.string.config_offset_y))
    Text(
        text = stringResource(
            R.string.config_offset_y_value,
            String.format(locale, "%+.0f", appearance.effectiveOffsetY),
        ),
        style = MaterialTheme.typography.bodyMedium,
    )
    Slider(
        value = appearance.effectiveOffsetY,
        onValueChange = { value -> onChange { it.copy(offsetY = value.roundToInt().toFloat()) } },
        valueRange = -WidgetAppearance.MAX_OFFSET..WidgetAppearance.MAX_OFFSET,
        steps = (WidgetAppearance.MAX_OFFSET.toInt()) - 1,
        enabled = appearance.background != WidgetBackground.NONE,
    )
    // Pinned: no margin left on the far side to move into, so shifting further shortens the
    // background rather than relocating it.
    val shift = appearance.effectiveOffsetY
    val pinned = shift > 0f && appearance.insetBottom <= 0f ||
        shift < 0f && appearance.insetTop <= 0f
    Hint(
        stringResource(
            if (pinned) R.string.config_offset_y_pinned else R.string.config_offset_y_note,
        ),
    )

    Section(stringResource(R.string.config_corner_radius))
    val radius = appearance.effectiveCornerRadius
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = radius == null,
            // Removes the setting rather than storing a number that happens to match: the
            // system radius differs by device, and matching it today would not match it on
            // the next phone.
            onClick = { onChange { it.copy(cornerRadius = null) } },
            label = { Text(stringResource(R.string.config_corner_system)) },
        )
        FilterChip(
            selected = radius != null,
            onClick = { onChange { it.copy(cornerRadius = it.cornerRadius ?: DEFAULT_RADIUS) } },
            label = { Text(stringResource(R.string.config_corner_custom)) },
        )
    }
    Slider(
        value = radius ?: DEFAULT_RADIUS,
        onValueChange = { value ->
            onChange { it.copy(cornerRadius = value.roundToInt().toFloat()) }
        },
        valueRange = 0f..WidgetAppearance.MAX_CORNER_RADIUS,
        steps = 11,
        enabled = radius != null && appearance.background != WidgetBackground.NONE,
    )
    Text(
        text = radius
            ?.let { stringResource(R.string.config_dp_value, String.format(locale, "%.0f", it)) }
            ?: stringResource(R.string.config_corner_system_note),
        style = MaterialTheme.typography.bodyMedium,
    )
    if (radius != null) {
        Hint(stringResource(R.string.config_corner_support_note))
    }
}

/** A radius that reads as deliberate on a widget without looking like a pill. */
private const val DEFAULT_RADIUS = 16f

@Composable
private fun InsetSlider(
    label: Int,
    value: Float,
    enabled: Boolean,
    locale: Locale,
    onChange: (Float) -> Unit,
) {
    Text(
        text = stringResource(
            label,
            String.format(locale, "%.0f", value),
        ),
        style = MaterialTheme.typography.bodyMedium,
    )
    Slider(
        value = value,
        // Whole dp: half a dp is not a distinction anything on a home screen can show.
        onValueChange = { onChange(it.roundToInt().toFloat()) },
        valueRange = 0f..WidgetAppearance.MAX_INSET,
        steps = (WidgetAppearance.MAX_INSET.toInt() / 2) - 1,
        enabled = enabled,
    )
}

/**
 * Rows and text size, per widget.
 *
 * Per widget because the three have wildly different room: six rows that fit a 4x2 cannot
 * fit one cell, and a single shared list meant the 1x1 silently ignored half of it. The
 * selector swaps which one is being edited rather than giving each a tab of its own, which
 * would have put five across a phone's width.
 */
@Composable
private fun WidgetsTab(
    appearance: WidgetAppearance,
    onChange: ((WidgetAppearance) -> WidgetAppearance) -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    // The ordinal rather than the constant: rememberSaveable needs something it can put in
    // a Bundle, and an enum is not that without a custom Saver.
    var faceIndex by rememberSaveable { mutableIntStateOf(0) }
    val face = WidgetFace.entries[faceIndex]
    val rows = appearance.rowsFor(face)
    val cap = face.cap

    Section(stringResource(R.string.config_widget))
    // Scrollable: four chips do not fit a narrow phone, and a chip row that silently
    // clips its last entry hides a whole widget's settings.
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WidgetFace.entries.forEachIndexed { index, entry ->
            FilterChip(
                selected = index == faceIndex,
                onClick = { faceIndex = index },
                label = { Text(stringResource(faceLabel(entry))) },
            )
        }
    }

    Section(
        if (cap == null) {
            stringResource(R.string.config_show)
        } else {
            // The count is in the heading rather than beside the switches: it is a property
            // of the set, and it has to stay visible once the switches below are disabled.
            // Lines rather than rows: a row drawn on another's line costs no line, and
            // counting it would make merging the two pointless.
            stringResource(R.string.config_show_capped, face.linesUsed(rows), cap)
        },
    )

    // Only rows this face can draw. A greyed-out "Protection advice" on the 1x1 would be
    // honest about the limit but useless as a control, and one cell cannot show that line
    // at any size — it is absent, not merely crowded out.
    val movable = face.movable(rows)
    ReorderableRows(
        items = movable,
        ridersOf = { face.riders(rows, it) },
        isShown = rows::shows,
        canEnable = { face.canEnable(rows, it) },
        onToggle = { row ->
            onChange { current ->
                current.mapFace(face) { it.copy(rows = rows.with(row, !rows.shows(row))) }
            }
        },
        onMove = { from, to ->
            onChange { current ->
                // Only rows that own a line take part in the ordering. A rider has no
                // position of its own to move — it is wherever the row it rides is.
                current.mapFace(face) {
                    it.copy(rows = rows.movedWithin(movable.toSet(), from, to))
                }
            }
        },
    )
    if (face.attached.isNotEmpty()) {
        Hint(stringResource(R.string.config_rows_attached_note))
    }
    Hint(stringResource(R.string.config_rows_reorder_note))

    // Above the rows rather than among them: it costs no line, so it is not subject to the
    // cap and listing it with things that are would misrepresent both.
    Section(stringResource(R.string.config_headline_peak))
    RowToggle(
        label = R.string.config_headline_peak_label,
        checked = appearance.headlinePeakOn(face),
        enabled = true,
        held = false,
        onToggle = {
            onChange { current ->
                current.mapFace(face) { it.copy(headlinePeak = !it.headlinePeak) }
            }
        },
        onMoveBy = {},
        onDrag = {},
        onDragEnd = {},
        showHandle = false,
    )
    Hint(stringResource(R.string.config_headline_peak_note))
    Hint(
        if (cap == null) {
            stringResource(R.string.config_show_note)
        } else {
            stringResource(R.string.config_show_cap_note, cap)
        },
    )
    if (face == WidgetFace.LARGE) {
        // Said here rather than discovered by dragging it and seeing nothing happen.
        Hint(stringResource(R.string.config_rows_large_note))
    }

    // Two switches rather than one, because the figures are read differently: the peak is a
    // planning number worth a decimal anywhere, while the reading at this instant is noise
    // below the point. Neither costs a line, so both sit outside the cap with the pair
    // switch above.
    Section(stringResource(R.string.config_rounding))
    RowToggle(
        label = R.string.config_round_current,
        checked = appearance.roundCurrentOn(face),
        enabled = true,
        held = false,
        onToggle = {
            onChange { current ->
                current.mapFace(face) { it.copy(roundCurrent = !it.roundCurrent) }
            }
        },
        onMoveBy = {},
        onDrag = {},
        onDragEnd = {},
        showHandle = false,
    )
    RowToggle(
        label = R.string.config_round_peak,
        checked = appearance.roundPeakOn(face),
        // The peak is only ever drawn beside the reading, so with the pair switched off
        // there is no figure for this to round. Shown greyed rather than hidden: a switch
        // that vanishes looks like a setting that was lost.
        enabled = appearance.headlinePeakOn(face),
        held = false,
        onToggle = {
            onChange { current ->
                current.mapFace(face) { it.copy(roundPeak = !it.roundPeak) }
            }
        },
        onMoveBy = {},
        onDrag = {},
        onDragEnd = {},
        showHandle = false,
    )
    Hint(stringResource(R.string.config_rounding_note))

    // Directly above text size, because the two trade against each other for the same
    // height: on the 2x1 this padding is about a fifth of what the face needs.
    Section(stringResource(R.string.config_inner_padding))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PaddingChoice(R.string.config_padding_none, WidgetPadding.NONE, face, appearance, onChange)
        PaddingChoice(R.string.config_padding_tight, WidgetPadding.TIGHT, face, appearance, onChange)
        PaddingChoice(R.string.config_padding_normal, WidgetPadding.NORMAL, face, appearance, onChange)
        PaddingChoice(R.string.config_padding_roomy, WidgetPadding.ROOMY, face, appearance, onChange)
    }
    Hint(stringResource(R.string.config_inner_padding_note))

    Section(stringResource(R.string.config_text_size))
    val requested = appearance.textScaleFor(face)
    Slider(
        value = requested,
        onValueChange = { value ->
            // Snapped to 5% steps; finer than that is not perceptible at widget sizes.
            onChange { current ->
                current.mapFace(face) { it.copy(textScale = (value * 20).roundToInt() / 20f) }
            }
        },
        valueRange = WidgetAppearance.MIN_TEXT_SCALE..WidgetAppearance.MAX_TEXT_SCALE,
        steps = 11,
    )
    Text(
        text = stringResource(
            R.string.config_text_size_value,
            String.format(locale, "%.0f", requested * 100),
        ),
        style = MaterialTheme.typography.bodyMedium,
    )

    // What the widget will actually draw at, computed by the same code the widget uses so
    // the two cannot disagree. Said out loud because the alternative — a slider that moves
    // while the widget does not — reads as a bug, and it was reported as one.
    val drawn = FaceStyle.drawnScale(
        appearance = appearance,
        face = face,
        fontScale = LocalConfiguration.current.fontScale,
    )
    if (drawn < requested - SCALE_EPSILON) {
        Hint(
            stringResource(
                R.string.config_text_size_limited,
                String.format(locale, "%.0f", drawn * 100),
            ),
        )
    }
}

/** Below a step of the slider, so rounding alone never trips the "limited" hint. */
private const val SCALE_EPSILON = 0.01f

private fun faceLabel(face: WidgetFace): Int = when (face) {
    WidgetFace.LARGE -> R.string.config_face_large
    WidgetFace.WIDE -> R.string.config_face_wide
    WidgetFace.COMPACT -> R.string.config_face_compact
    WidgetFace.MINI -> R.string.config_face_mini
}

private fun rowLabel(row: WidgetRows.Row): Int = when (row) {
    WidgetRows.Row.BAND -> R.string.config_row_band
    WidgetRows.Row.ADVICE -> R.string.config_row_advice
    WidgetRows.Row.WINDOW -> R.string.config_row_window
    WidgetRows.Row.AVERAGE -> R.string.config_row_average
    WidgetRows.Row.TOMORROW -> R.string.config_row_tomorrow
    WidgetRows.Row.FOOTER -> R.string.config_row_footer
    // Never reached: the number is not in Row.OPTIONAL, which is what this iterates.
    WidgetRows.Row.NUMBER -> R.string.config_row_number
}

/**
 * The row list: toggle by tapping, reorder by dragging the handle.
 *
 * A plain Column rather than a lazy list — there are at most six items and they are all on
 * screen, so the usual reason to go lazy does not apply and a fixed set makes the drag
 * arithmetic simple. Rows shift by whole heights as the dragged one passes them, and the
 * move is committed once on release rather than on every frame.
 *
 * Dragging starts on the handle alone, not on a long press anywhere. The list sits inside
 * a vertically scrolling screen, and a long-press drag would spend its first moments
 * indistinguishable from a scroll.
 */
@Composable
private fun ReorderableRows(
    items: List<WidgetRows.Row>,
    ridersOf: (WidgetRows.Row) -> List<WidgetRows.Row>,
    isShown: (WidgetRows.Row) -> Boolean,
    canEnable: (WidgetRows.Row) -> Boolean,
    onToggle: (WidgetRows.Row) -> Unit,
    onMove: (Int, Int) -> Unit,
) {
    var dragging by remember { mutableStateOf<Int?>(null) }
    var dragDelta by remember { mutableFloatStateOf(0f) }
    var rowHeight by remember { mutableIntStateOf(0) }

    fun targetOf(from: Int): Int = (from + slotsMoved(dragDelta, rowHeight))
        .coerceIn(0, items.lastIndex)

    Column {
        items.forEachIndexed { index, row ->
            val held = dragging == index
            // Everything the dragged row has passed over steps the other way, so the gap
            // it will land in is visible before the finger lifts.
            val shift = dragging?.let { from ->
                when {
                    held -> dragDelta
                    from < index && index <= targetOf(from) -> -rowHeight.toFloat()
                    from > index && index >= targetOf(from) -> rowHeight.toFloat()
                    else -> 0f
                }
            } ?: 0f

            RowToggle(
                label = rowLabel(row),
                checked = isShown(row),
                enabled = canEnable(row),
                held = held,
                onToggle = { onToggle(row) },
                onMoveBy = { steps ->
                    onMove(index, (index + steps).coerceIn(0, items.lastIndex))
                },
                onDrag = { amount ->
                    if (dragging == null) {
                        dragging = index
                        dragDelta = 0f
                    }
                    dragDelta += amount
                },
                onDragEnd = {
                    dragging?.let { from ->
                        val to = targetOf(from)
                        if (to != from) onMove(from, to)
                    }
                    dragging = null
                    dragDelta = 0f
                },
                modifier = Modifier
                    .onSizeChanged { if (it.height > 0) rowHeight = it.height }
                    .zIndex(if (held) 1f else 0f)
                    .graphicsLayer { translationY = shift },
            )

            // Drawn on the line above, so shown indented and without a handle: it has a
            // switch of its own but no position of its own. Carried along by the same
            // shift, so a drag moves the pair together.
            ridersOf(row).forEach { rider ->
                RowToggle(
                    label = rowLabel(rider),
                    checked = isShown(rider),
                    enabled = canEnable(rider),
                    held = held,
                    onToggle = { onToggle(rider) },
                    onMoveBy = {},
                    onDrag = {},
                    onDragEnd = {},
                    modifier = Modifier
                        .zIndex(if (held) 1f else 0f)
                        .graphicsLayer { translationY = shift },
                    showHandle = false,
                    indented = true,
                )
            }
        }
    }
}

/** How many places a drag of [delta] has carried a row, at [rowHeight] pixels each. */
private fun slotsMoved(delta: Float, rowHeight: Int): Int =
    if (rowHeight <= 0) 0 else (delta / rowHeight).roundToInt()

/**
 * One row: a drag handle, its name, and its switch.
 *
 * The whole line toggles, not just the switch — a 40dp target in a list of six is
 * needlessly fiddly. [enabled] false means the face's cap is reached; disabled rather than
 * silently ignoring the tap, with the heading above carrying the count that explains why.
 *
 * Reordering is also offered as accessibility actions, since a drag handle is unusable
 * with a screen reader.
 */
@Composable
private fun RowToggle(
    label: Int,
    checked: Boolean,
    enabled: Boolean,
    held: Boolean,
    onToggle: () -> Unit,
    onMoveBy: (Int) -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
    /** False for a switch that is not a row and so has nothing to reorder. */
    showHandle: Boolean = true,
    /** True for a row drawn on the line above it, which the indent says. */
    indented: Boolean = false,
) {
    val name = stringResource(label)
    val moveUp = stringResource(R.string.config_row_move_up, name)
    val moveDown = stringResource(R.string.config_row_move_down, name)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                if (showHandle) {
                    customActions = listOf(
                        CustomAccessibilityAction(moveUp) { onMoveBy(-1); true },
                        CustomAccessibilityAction(moveDown) { onMoveBy(1); true },
                    )
                }
            }
            .clickable(enabled = enabled, onClick = onToggle)
            .padding(start = if (indented) 28.dp else 0.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showHandle) Text(
            text = "≡",
            style = MaterialTheme.typography.titleMedium,
            color = if (held) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier
                // Padding rather than a bare glyph: this is the only part of the row that
                // starts a drag, so it needs a finger-sized area of its own.
                .padding(end = 16.dp, top = 8.dp, bottom = 8.dp)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragEnd = onDragEnd,
                        onDragCancel = onDragEnd,
                        onDrag = { change, amount ->
                            // Consumed so the surrounding vertical scroll does not also
                            // act on it and carry the screen away under the finger.
                            change.consume()
                            onDrag(amount.y)
                        },
                    )
                }
                // The glyph itself is decorative; the move actions above are what a screen
                // reader should find.
                .semantics { contentDescription = "" },
        )
        Text(
            text = name,
            style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            // Null so the row's own click handles it; a switch with its own handler would
            // fire twice when the row is tapped.
            onCheckedChange = null,
            enabled = enabled,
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
private fun PaddingChoice(
    label: Int,
    value: WidgetPadding,
    face: WidgetFace,
    appearance: WidgetAppearance,
    onChange: ((WidgetAppearance) -> WidgetAppearance) -> Unit,
) {
    FilterChip(
        selected = appearance.paddingFor(face) == value,
        onClick = { onChange { it.mapFace(face) { s -> s.copy(padding = value) } } },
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
