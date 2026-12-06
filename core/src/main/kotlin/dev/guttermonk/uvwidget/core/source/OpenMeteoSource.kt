package dev.guttermonk.uvwidget.core.source

import dev.guttermonk.uvwidget.core.SourceId
import dev.guttermonk.uvwidget.core.UvForecast
import dev.guttermonk.uvwidget.core.UvPoint
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString

/**
 * Open-Meteo — the preferred source.
 *
 * Two properties make it the primary rather than merely one of three: `uv_index` is
 * cloud-adjusted, and with `timezone=auto` the hourly grid starts at the location's local
 * midnight. The latter matters more than it looks — the other two upstreams begin their
 * series at the request time, so an afternoon refresh cannot see when the window opened.
 *
 * No key, no rate-limit headers, no required User-Agent.
 */
class OpenMeteoSource(
    private val http: HttpTransport,
    private val clock: Clock = Clock.systemUTC(),
    private val forecastDays: Int = DEFAULT_FORECAST_DAYS,
) : UvSource {

    override val id: SourceId = SourceId.OPEN_METEO

    override suspend fun fetch(request: UvRequest): UvForecast {
        val body = http.fetchText(id, url(request))
        val response = decodeOrThrow(id, body) { uvJson.decodeFromString<Response>(it) }

        val hourly = response.hourly ?: malformed(id, "no hourly block")

        // Prefer the zone the API reports for the location over the caller's guess.
        val zone = response.timezone
            ?.let { runCatching { ZoneId.of(it) }.getOrNull() }
            ?: request.zone

        // Deliberately not falling back to uv_index_clear_sky when uv_index is absent:
        // substituting it would file clear-sky numbers under a source this app labels
        // cloud-adjusted, which is exactly the confusion SourceId.clearSkyOnly prevents.
        if (hourly.uvIndex.isEmpty()) malformed(id, "no uv_index values")
        if (hourly.time.size != hourly.uvIndex.size) {
            malformed(id, "time/uv_index length mismatch: ${hourly.time.size} vs ${hourly.uvIndex.size}")
        }

        val points = hourly.time.zip(hourly.uvIndex).mapNotNull { (stamp, value) ->
            // A null entry is Open-Meteo's "no value for this hour", not a schema problem.
            if (value == null) return@mapNotNull null
            val local = runCatching { LocalDateTime.parse(stamp) }.getOrNull()
                ?: malformed(id, "unparseable timestamp '$stamp'")
            // Times are zone-local and naive. On a fall-back DST day the repeated local
            // hour is ambiguous and resolves to the earlier offset; harmless here, since
            // DST transitions happen at night when UV is 0, and UvForecast.of collapses
            // any resulting duplicate instant.
            UvPoint(local.atZone(zone).toInstant(), value)
        }

        if (points.isEmpty()) noData(id, "hourly block held no usable samples")

        return UvForecast.of(points, id, clock.instant(), zone)
    }

    private fun url(request: UvRequest): String = buildString {
        append(ENDPOINT)
        // Locale.ROOT or a comma-decimal locale would emit "latitude=-33,87" and break it.
        append("?latitude=").append(coord(request.latitude))
        append("&longitude=").append(coord(request.longitude))
        append("&hourly=uv_index,uv_index_clear_sky")
        append("&timezone=auto")
        append("&forecast_days=").append(forecastDays)
    }

    private fun coord(value: Double): String = String.format(Locale.ROOT, "%.4f", value)

    @Serializable
    private data class Response(
        val timezone: String? = null,
        @SerialName("utc_offset_seconds") val utcOffsetSeconds: Int? = null,
        val hourly: Hourly? = null,
    ) {
        @Serializable
        data class Hourly(
            val time: List<String> = emptyList(),
            @SerialName("uv_index") val uvIndex: List<Double?> = emptyList(),
            @SerialName("uv_index_clear_sky") val uvIndexClearSky: List<Double?> = emptyList(),
        )
    }

    companion object {
        const val ENDPOINT: String = "https://api.open-meteo.com/v1/forecast"

        /** Today plus two: enough to roll the display forward past a finished window. */
        const val DEFAULT_FORECAST_DAYS: Int = 3
    }
}
