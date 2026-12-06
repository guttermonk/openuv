package dev.guttermonk.openuv.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.guttermonk.openuv.core.store.ForecastStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.forecastDataStore by preferencesDataStore(name = "forecast")

/**
 * The last good forecast, in one preferences key.
 *
 * A single JSON string rather than a structured schema: the whole payload is read on every
 * widget draw and written only on a successful refresh, so there is nothing to query and
 * versioning is handled by [dev.guttermonk.openuv.core.store.ForecastCodec].
 */
class DataStoreForecastStore(private val context: Context) : ForecastStore {

    override suspend fun read(): String? = context.forecastDataStore.data.first()[KEY]

    /**
     * Emits whenever the stored forecast changes, so a live composition session picks up a
     * refresh rather than holding the payload it was started with.
     */
    fun changes(): Flow<String?> = context.forecastDataStore.data.map { it[KEY] }

    override suspend fun write(payload: String) {
        context.forecastDataStore.edit { it[KEY] = payload }
    }

    override suspend fun clear() {
        context.forecastDataStore.edit { it.remove(KEY) }
    }

    private companion object {
        val KEY = stringPreferencesKey("payload")
    }
}
