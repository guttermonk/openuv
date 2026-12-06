package dev.guttermonk.uvwidget.core.store

import dev.guttermonk.uvwidget.core.SourceId
import dev.guttermonk.uvwidget.core.UvForecast
import dev.guttermonk.uvwidget.core.UvPoint
import dev.guttermonk.uvwidget.core.source.UvRequest
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * A single persistent slot holding the last good forecast.
 *
 * Deliberately a plain string: the widget renders from this cache on every draw, so the
 * `:app` implementation is one DataStore preferences key and nothing in `:core` needs to
 * know about Android. Serialisation lives in [ForecastCodec].
 */
interface ForecastStore {
    suspend fun read(): String?
    suspend fun write(payload: String)
    suspend fun clear()
}

/**
 * The cached forecast, with the location it was fetched for.
 *
 * Storing the coordinates is what stops a cached Denver forecast being rendered after the
 * user switches the widget to Sydney — the numbers would look entirely plausible and be
 * completely wrong.
 *
 * Times and values are parallel arrays rather than a list of objects: a three-day hourly
 * forecast is 72 points, and this gets written on every successful refresh.
 */
@Serializable
data class StoredForecast(
    val version: Int = ForecastCodec.FORMAT_VERSION,
    val latitude: Double,
    val longitude: Double,
    val zone: String,
    val source: String,
    val fetchedAt: Long,
    val times: List<Long>,
    val values: List<Double>,
) {
    /**
     * Whether this cache entry describes the requested location.
     *
     * The tolerance is about 5 km at the equator, which is well inside the resolution of
     * any of these forecast models — re-fetching because the user drifted across town would
     * be wasted work, but a different city must miss.
     */
    fun matches(request: UvRequest, toleranceDegrees: Double = DEFAULT_TOLERANCE): Boolean =
        abs(latitude - request.latitude) <= toleranceDegrees &&
            abs(longitude - request.longitude) <= toleranceDegrees

    companion object {
        const val DEFAULT_TOLERANCE: Double = 0.05
    }
}

object ForecastCodec {

    /** Bumped when the stored shape changes; an unreadable version is treated as no cache. */
    const val FORMAT_VERSION: Int = 1

    // encodeDefaults is essential, not cosmetic: without it `version` is a default value and
    // so never written, leaving every payload unmarked. A future reader at FORMAT_VERSION 2
    // would then decode a version-1 payload, see the field missing, apply its own default of
    // 2, and accept stale-format data as current.
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(forecast: UvForecast, request: UvRequest): String {
        val stored = StoredForecast(
            latitude = request.latitude,
            longitude = request.longitude,
            zone = forecast.zone.id,
            // The slug, not the enum name: renaming a constant must not orphan the cache.
            source = forecast.source.slug,
            fetchedAt = forecast.fetchedAt.epochSecond,
            times = forecast.points.map { it.time.epochSecond },
            values = forecast.points.map { it.uv },
        )
        return json.encodeToString(stored)
    }

    /** Returns `null` for anything unusable — absent, corrupt, or from a future version. */
    fun decode(payload: String?): StoredForecast? {
        if (payload.isNullOrBlank()) return null
        val stored = runCatching { json.decodeFromString<StoredForecast>(payload) }.getOrNull()
            ?: return null
        if (stored.version != FORMAT_VERSION) return null
        if (stored.times.size != stored.values.size) return null
        if (stored.times.isEmpty()) return null
        return stored
    }

    /** Rebuilds a forecast, or `null` if the zone or source no longer resolves. */
    fun toForecast(stored: StoredForecast): UvForecast? {
        val zone = runCatching { ZoneId.of(stored.zone) }.getOrNull() ?: return null
        val source = SourceId.entries.firstOrNull { it.slug == stored.source } ?: return null

        val points = stored.times.zip(stored.values) { seconds, uv ->
            UvPoint(Instant.ofEpochSecond(seconds), uv)
        }
        return UvForecast.of(
            points = points,
            source = source,
            fetchedAt = Instant.ofEpochSecond(stored.fetchedAt),
            zone = zone,
        )
    }
}
