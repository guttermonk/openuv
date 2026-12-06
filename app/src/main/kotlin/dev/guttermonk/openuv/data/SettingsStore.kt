package dev.guttermonk.openuv.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.guttermonk.openuv.core.DangerWindows
import dev.guttermonk.openuv.core.SourceId
import dev.guttermonk.openuv.core.ui.WidgetAppearance
import dev.guttermonk.openuv.core.ui.WidgetBackground
import dev.guttermonk.openuv.core.ui.WidgetTextTone
import java.time.ZoneId
import kotlinx.coroutines.flow.first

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

    suspend fun read(): UvSettings {
        val prefs = context.settingsDataStore.data.first()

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
                // Stored as names rather than ordinals: reordering an enum must not
                // silently repaint every installed widget.
                background = prefs[BACKGROUND]
                    ?.let { name -> WidgetBackground.entries.firstOrNull { it.name == name } }
                    ?: WidgetBackground.FOLLOW_APP,
                opacity = prefs[OPACITY] ?: WidgetAppearance.DEFAULT_OPACITY,
                textTone = prefs[TEXT_TONE]
                    ?.let { name -> WidgetTextTone.entries.firstOrNull { it.name == name } }
                    ?: WidgetTextTone.AUTOMATIC,
                textScale = prefs[TEXT_SCALE] ?: WidgetAppearance.DEFAULT_TEXT_SCALE,
            ),
            fixedLocation = location,
            followDeviceLocation = prefs[FOLLOW_LOCATION] ?: false,
            sourceOrder = decodeOrder(prefs[SOURCE_ORDER]),
            threshold = prefs[THRESHOLD] ?: DangerWindows.DEFAULT_THRESHOLD,
        )
    }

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
            prefs[BACKGROUND] = appearance.background.name
            prefs[OPACITY] = appearance.opacity
            prefs[TEXT_TONE] = appearance.textTone.name
            prefs[TEXT_SCALE] = appearance.textScale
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
        val TEXT_SCALE = floatPreferencesKey("text_scale")
    }
}
