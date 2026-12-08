package dev.guttermonk.openuv.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.guttermonk.openuv.core.DangerWindows
import dev.guttermonk.openuv.core.SourceId
import dev.guttermonk.openuv.core.ui.FaceSettings
import dev.guttermonk.openuv.core.ui.WidgetAppearance
import dev.guttermonk.openuv.core.ui.WidgetBackground
import dev.guttermonk.openuv.core.ui.WidgetFace
import dev.guttermonk.openuv.core.ui.WidgetPadding
import dev.guttermonk.openuv.core.ui.WidgetRows
import dev.guttermonk.openuv.core.ui.WidgetTextTone
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(name = "settings")

/** A location the user chose, with the zone its forecast should be read in. */
data class FixedLocation(
    val latitude: Double,
    val longitude: Double,
    val zone: ZoneId,
    val label: String,
)

data class UvSettings(
    val appearance: WidgetAppearance,
    /** `null` until a location is chosen; the widget then prompts rather than guessing. */
    val fixedLocation: FixedLocation?,
    val followDeviceLocation: Boolean,
    /** Strict fallback order. The head of this list is the primary. */
    val sourceOrder: List<SourceId>,
    val threshold: Double,
) {
    val primarySource: SourceId get() = sourceOrder.first()

    companion object {
        val DEFAULT_ORDER: List<SourceId> = listOf(
            SourceId.OPEN_METEO,
            SourceId.CURRENT_UV_INDEX,
            SourceId.MET_NO,
        )
    }
}

class SettingsStore(private val context: Context) {

    suspend fun read(): UvSettings = decode(context.settingsDataStore.data.first())

    /**
     * Settings as they change.
     *
     * A widget's composition session outlives a single draw, and Glance recomposes it
     * rather than re-running provideGlance. Anything read before the composition is
     * therefore captured once and never updated — which is why a saved setting used to
     * reach a widget only when its session happened to have ended.
     */
    fun flow(): Flow<UvSettings> = context.settingsDataStore.data.map(::decode)

    private fun decode(prefs: Preferences): UvSettings {
        val latitude = prefs[LATITUDE]
        val longitude = prefs[LONGITUDE]
        val zone = prefs[ZONE]?.let { runCatching { ZoneId.of(it) }.getOrNull() }

        val location = if (latitude != null && longitude != null) {
            FixedLocation(
                latitude = latitude,
                longitude = longitude,
                // Falling back to the device zone is right for a location the user is at.
                // A geocoded far-away place stores its own zone when it is saved.
                zone = zone ?: ZoneId.systemDefault(),
                label = prefs[LABEL].orEmpty(),
            )
        } else {
            null
        }

        return UvSettings(
            appearance = WidgetAppearance(
                // Every face, from the enum rather than by hand. Listing them was how the
                // 4x1 came to be written on save and never read back: it was added to the
                // enum, to the writer and to the settings screen, and missed here, so it
                // silently kept the compiled-in defaults however it was configured.
                large = decodeFace(prefs, WidgetFace.LARGE),
                wide = decodeFace(prefs, WidgetFace.WIDE),
                compact = decodeFace(prefs, WidgetFace.COMPACT),
                mini = decodeFace(prefs, WidgetFace.MINI),
                background = prefs[BACKGROUND]
                    ?.let { WidgetBackground.fromSlug(it) ?: LEGACY_BACKGROUNDS[it] }
                    ?: WidgetBackground.FOLLOW_APP,
                opacity = prefs[OPACITY] ?: WidgetAppearance.DEFAULT_OPACITY,
                textTone = prefs[TEXT_TONE]
                    ?.let { WidgetTextTone.fromSlug(it) ?: LEGACY_TONES[it] }
                    ?: WidgetTextTone.AUTOMATIC,
                insetX = prefs[INSET_X] ?: WidgetAppearance.DEFAULT_INSET,
                insetY = prefs[INSET_Y] ?: WidgetAppearance.DEFAULT_INSET,
                offsetY = prefs[OFFSET_Y] ?: WidgetAppearance.DEFAULT_OFFSET,
                // Absent means "leave the corners to the launcher", which is both the
                // default and what choosing it again writes — by removing the key.
                cornerRadius = prefs[CORNER_RADIUS],
            ),
            fixedLocation = location,
            followDeviceLocation = prefs[FOLLOW_LOCATION] ?: false,
            sourceOrder = decodeOrder(prefs[SOURCE_ORDER]),
            threshold = prefs[THRESHOLD] ?: DangerWindows.DEFAULT_THRESHOLD,
        )
    }

    /**
     * One face's rows and text size.
     *
     * A face with nothing stored for it takes its share of the single global configuration
     * that preceded per-face settings — see [WidgetFace.adopt]. Detected by whether *any*
     * of its own keys is present rather than by a version number: the two are equivalent
     * here, and a missing key is the thing actually being handled.
     */
    private fun decodeFace(prefs: Preferences, face: WidgetFace): FaceSettings {
        // The 4x1 arrived after the 2x1 it was split from, so an install that predates it
        // seeds from that rather than from the defaults: whoever had a 4x1 was configuring
        // it through the compact settings until now, and should keep what they chose.
        if (face == WidgetFace.WIDE && WidgetRows.Row.OPTIONAL.none {
                prefs[rowKey(face, it)] != null
            }
        ) {
            val inherited = decodeFace(prefs, WidgetFace.COMPACT)
            return inherited.copy(rows = face.normalize(inherited.rows))
        }

        val own = WidgetRows.Row.OPTIONAL.associateWith { prefs[rowKey(face, it)] }

        // 0.8.x stored one row for both figures, per face. It carries into the average
        // alone: the peak now sits beside the reading, and bringing it into the row as
        // well would spend a line of a capped face saying the same thing twice.
        val wasBoth = prefs[legacyPeakAverageKey(face)]

        val rows = if (own.values.any { it != null } || wasBoth != null) {
            own.entries.fold(face.defaults) { rows, (row, stored) ->
                val fallback = when (row) {
                    WidgetRows.Row.AVERAGE -> wasBoth ?: face.defaults.shows(row)
                    else -> face.defaults.shows(row)
                }
                rows.with(row, stored ?: fallback)
            }
        } else {
            face.adopt(legacyRows(prefs))
        }

        return FaceSettings(
            // Normalised on the way out as well as in, so a set stored under different caps
            // cannot reach a face that has no room for it.
            rows = face.normalize(rows.copy(order = decodeRowOrder(prefs[orderKey(face)]))),
            textScale = prefs[scaleKey(face)]
                ?: prefs[LEGACY_TEXT_SCALE]
                ?: WidgetAppearance.DEFAULT_TEXT_SCALE,
            // The global key is what 0.6.0 wrote, before this followed text size in being
            // settled per face. Read as a seed for all three, so anyone who set it there
            // keeps what they chose.
            padding = WidgetPadding.fromSlug(prefs[paddingKey(face)])
                ?: WidgetPadding.fromSlug(prefs[LEGACY_PADDING])
                ?: WidgetPadding.NORMAL,
            headlinePeak = prefs[headlinePeakKey(face)] ?: true,
            // Defaulted per face rather than to one value, so an install that never opens
            // the settings gets a 1x1 with a whole number and wider faces with a decimal.
            roundCurrent = prefs[roundCurrentKey(face)] ?: face.roundsByDefault,
            roundPeak = prefs[roundPeakKey(face)] ?: face.roundsByDefault,
        )
    }

    /**
     * A stored row order, as slugs.
     *
     * Unrecognised entries are dropped and missing ones appended by [WidgetRows.ordered],
     * so a list written by a version with a different set of rows still resolves to
     * something every face can draw.
     */
    private fun decodeRowOrder(encoded: String?): List<WidgetRows.Row> {
        if (encoded.isNullOrBlank()) return WidgetRows.Row.OPTIONAL
        return encoded.split(',').mapNotNull { slug ->
            WidgetRows.Row.OPTIONAL.firstOrNull { it.slug == slug.trim() }
        }
    }

    /**
     * The row set written by 0.3.x, which stored one list for all three widgets.
     *
     * Absent keys read as on, which is what that version defaulted to — so a fresh install
     * and an upgrade that changed nothing both land on each face's defaults.
     */
    private fun legacyRows(prefs: Preferences) = WidgetRows(
        band = prefs[LEGACY_ROW_BAND] ?: true,
        advice = prefs[LEGACY_ROW_ADVICE] ?: true,
        window = prefs[LEGACY_ROW_WINDOW] ?: true,
        // 0.8.x had one row for both figures. It maps to the average alone: the peak now
        // sits beside the reading and has no row of its own to carry.
        average = prefs[LEGACY_ROW_PEAK_AVERAGE] ?: true,
        tomorrow = prefs[LEGACY_ROW_TOMORROW] ?: true,
        footer = prefs[LEGACY_ROW_FOOTER] ?: true,
    )

    suspend fun setFixedLocation(location: FixedLocation) {
        context.settingsDataStore.edit { prefs ->
            prefs[LATITUDE] = location.latitude
            prefs[LONGITUDE] = location.longitude
            prefs[ZONE] = location.zone.id
            prefs[LABEL] = location.label
        }
    }

    suspend fun setFollowDeviceLocation(follow: Boolean) {
        context.settingsDataStore.edit { it[FOLLOW_LOCATION] = follow }
    }

    suspend fun setSourceOrder(order: List<SourceId>) {
        require(order.isNotEmpty()) { "at least one source must be enabled" }
        context.settingsDataStore.edit { it[SOURCE_ORDER] = order.joinToString(",") { s -> s.slug } }
    }

    suspend fun setThreshold(threshold: Double) {
        require(threshold > 0.0) { "threshold must be positive" }
        context.settingsDataStore.edit { it[THRESHOLD] = threshold }
    }

    suspend fun setAppearance(appearance: WidgetAppearance) {
        context.settingsDataStore.edit { prefs ->
            prefs[BACKGROUND] = appearance.background.slug
            prefs[OPACITY] = appearance.opacity
            prefs[TEXT_TONE] = appearance.textTone.slug
            prefs[INSET_X] = appearance.insetX
            prefs[INSET_Y] = appearance.insetY
            prefs[OFFSET_Y] = appearance.offsetY

            val radius = appearance.cornerRadius
            if (radius == null) prefs.remove(CORNER_RADIUS) else prefs[CORNER_RADIUS] = radius

            // Every face every time, including rows a face cannot draw. Writing the whole
            // set is what makes "has this face been configured?" answerable on read, and
            // the legacy keys are deliberately left untouched so a downgrade still finds
            // the configuration it wrote.
            WidgetFace.entries.forEach { face ->
                val rows = appearance.rowsFor(face)
                prefs[scaleKey(face)] = appearance.settings(face).textScale
                prefs[paddingKey(face)] = appearance.settings(face).padding.slug
                prefs[headlinePeakKey(face)] = appearance.settings(face).headlinePeak
                prefs[roundCurrentKey(face)] = appearance.settings(face).roundCurrent
                prefs[roundPeakKey(face)] = appearance.settings(face).roundPeak
                prefs[orderKey(face)] = rows.ordered().joinToString(",") { it.slug }
                WidgetRows.Row.OPTIONAL.forEach { row ->
                    prefs[rowKey(face, row)] = rows.shows(row)
                }
            }
        }
    }

    /**
     * Stored as slugs so renaming an enum constant cannot scramble a user's order, and any
     * unrecognised entry is dropped rather than failing the read — a retired source should
     * silently leave the chain, not break the widget.
     */
    private fun decodeOrder(encoded: String?): List<SourceId> {
        if (encoded.isNullOrBlank()) return UvSettings.DEFAULT_ORDER
        val decoded = encoded.split(',')
            .mapNotNull { slug -> SourceId.entries.firstOrNull { it.slug == slug.trim() } }
            .distinct()
        return decoded.ifEmpty { UvSettings.DEFAULT_ORDER }
    }

    private companion object {
        /**
         * Keys built from slugs, so adding a face or a row needs no new constant and no
         * name here depends on an identifier surviving obfuscation.
         */
        fun rowKey(face: WidgetFace, row: WidgetRows.Row) =
            booleanPreferencesKey("row_${face.slug}_${row.slug}")

        fun scaleKey(face: WidgetFace) = floatPreferencesKey("text_scale_${face.slug}")

        fun orderKey(face: WidgetFace) = stringPreferencesKey("row_order_${face.slug}")

        fun paddingKey(face: WidgetFace) = stringPreferencesKey("content_padding_${face.slug}")

        fun headlinePeakKey(face: WidgetFace) =
            booleanPreferencesKey("headline_peak_${face.slug}")

        fun roundCurrentKey(face: WidgetFace) =
            booleanPreferencesKey("round_current_${face.slug}")

        fun roundPeakKey(face: WidgetFace) =
            booleanPreferencesKey("round_peak_${face.slug}")

        /** The combined peak-and-average row, as 0.8.x wrote it per face. */
        fun legacyPeakAverageKey(face: WidgetFace) =
            booleanPreferencesKey("row_${face.slug}_peak_average")

        /**
         * Appearance settings written by 0.2.0 through 0.2.3, which stored the enum
         * constant's name. Spelled out as literals rather than read from the enum: doing
         * the latter would reintroduce the dependency on those names surviving
         * obfuscation, which is the whole reason for moving to slugs.
         *
         * Removable once no install can still be carrying a 0.2.x value.
         */
        val LEGACY_BACKGROUNDS = mapOf(
            "NONE" to WidgetBackground.NONE,
            "FOLLOW_APP" to WidgetBackground.FOLLOW_APP,
            "LIGHT" to WidgetBackground.LIGHT,
            "DARK" to WidgetBackground.DARK,
        )

        val LEGACY_TONES = mapOf(
            "AUTOMATIC" to WidgetTextTone.AUTOMATIC,
            "LIGHT" to WidgetTextTone.LIGHT,
            "DARK" to WidgetTextTone.DARK,
        )

        val LATITUDE = doublePreferencesKey("latitude")
        val LONGITUDE = doublePreferencesKey("longitude")
        val ZONE = stringPreferencesKey("zone")
        val LABEL = stringPreferencesKey("label")
        val FOLLOW_LOCATION = booleanPreferencesKey("follow_location")
        val SOURCE_ORDER = stringPreferencesKey("source_order")
        val THRESHOLD = doublePreferencesKey("threshold")
        val BACKGROUND = stringPreferencesKey("background")
        val OPACITY = floatPreferencesKey("opacity")
        val TEXT_TONE = stringPreferencesKey("text_tone")
        val INSET_X = floatPreferencesKey("background_inset_x")
        val INSET_Y = floatPreferencesKey("background_inset_y")
        val OFFSET_Y = floatPreferencesKey("background_offset_y")
        val CORNER_RADIUS = floatPreferencesKey("corner_radius")
        /** Inner padding as 0.6.0 stored it: one setting shared by all three widgets. */
        val LEGACY_PADDING = stringPreferencesKey("content_padding")
        /**
         * Rows and text size as 0.3.x stored them: one set shared by all three widgets.
         * Read only, to seed a face that has nothing of its own — see [decodeFace].
         */
        val LEGACY_TEXT_SCALE = floatPreferencesKey("text_scale")
        val LEGACY_ROW_BAND = booleanPreferencesKey("row_band")
        val LEGACY_ROW_ADVICE = booleanPreferencesKey("row_advice")
        val LEGACY_ROW_WINDOW = booleanPreferencesKey("row_window")
        val LEGACY_ROW_PEAK_AVERAGE = booleanPreferencesKey("row_peak_average")
        val LEGACY_ROW_TOMORROW = booleanPreferencesKey("row_tomorrow")
        val LEGACY_ROW_FOOTER = booleanPreferencesKey("row_footer")
    }
}
