package dev.guttermonk.openuv.core.source

import dev.guttermonk.openuv.core.SourceId
import dev.guttermonk.openuv.core.UvForecast
import dev.guttermonk.openuv.core.UvPoint
import java.time.Clock
import java.time.Instant
import java.util.Locale
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString

/**
 * MET Norway Locationforecast 2.0 — last fallback, and the weakest of the three.
 *
 * Two caveats, both deliberate and both surfaced rather than hidden:
 *
 *  - It publishes `ultraviolet_index_clear_sky` only. Cloud cover is ignored, so readings
 *    run high on an overcast day; [SourceId.MET_NO] carries `clearSkyOnly = true` so the
 *    widget can mark it.
 *  - The series starts at the request time with no history, so an afternoon refresh cannot
 *    see when today's window opened. `DangerWindow.startClipped` reports that rather than
 *    letting the widget state a start time it cannot know.
 *
 * The `complete` endpoint is required: `compact` omits the UV field entirely.
 *
 * MET's terms of service require an identifying User-Agent with contact information, so
 * [userAgent] has no default — a generic one would put the caller in violation.
 */
class MetNoSource(
    private val http: HttpTransport,
    private val userAgent: String,
    private val clock: Clock = Clock.systemUTC(),
) : UvSource {

    init {
        require(userAgent.isNotBlank()) {
            "met.no requires an identifying User-Agent"
        }
        // The terms ask for a way to reach whoever is responsible for the traffic, so a
        // bare product name is a violation even though it is a valid header. Checking here
        // means the chain cannot be assembled in a non-compliant state at all.
        require(userAgent.contains("@") || userAgent.contains("http")) {
            "met.no requires contact details in the User-Agent: an address or a URL, got '$userAgent'"
        }
    }

    override val id: SourceId = SourceId.MET_NO

    override suspend fun fetch(request: UvRequest): UvForecast {
        val headers = mapOf("User-Agent" to userAgent)
        val body = http.fetchText(id, url(request), headers)
        val response = decodeOrThrow(id, body) { uvJson.decodeFromString<Response>(it) }

        val timeseries = response.properties?.timeseries
            ?: malformed(id, "no properties.timeseries block")
        if (timeseries.isEmpty()) malformed(id, "empty timeseries")

        val points = timeseries.mapNotNull { entry ->
            // Entries beyond roughly three days carry no UV at all; in the captured
            // fixture 27 of 91 are null. Dropping them is correct, not a parse failure.
            val uv = entry.data?.instant?.details?.uv ?: return@mapNotNull null
            val time = runCatching { Instant.parse(entry.time) }.getOrNull()
                ?: malformed(id, "unparseable timestamp '${entry.time}'")
            UvPoint(time, uv)
        }

        if (points.isEmpty()) noData(id, "timeseries held no UV values")

        return UvForecast.of(points, id, clock.instant(), request.zone)
    }

    private fun url(request: UvRequest): String = buildString {
        append(ENDPOINT)
        append("?lat=").append(coord(request.latitude))
        append("&lon=").append(coord(request.longitude))
    }

    private fun coord(value: Double): String = String.format(Locale.ROOT, "%.4f", value)

    @Serializable
    private data class Response(val properties: Properties? = null) {

        @Serializable
        data class Properties(val timeseries: List<Entry> = emptyList())

        @Serializable
        data class Entry(val time: String, val data: Data? = null)

        @Serializable
        data class Data(val instant: InstantBlock? = null)

        @Serializable
        data class InstantBlock(val details: Details? = null)

        @Serializable
        data class Details(
            @SerialName("ultraviolet_index_clear_sky") val uv: Double? = null,
        )
    }

    companion object {
        /** `complete`, not `compact` — only the former carries the UV field. */
        const val ENDPOINT: String = "https://api.met.no/weatherapi/locationforecast/2.0/complete"
    }
}
