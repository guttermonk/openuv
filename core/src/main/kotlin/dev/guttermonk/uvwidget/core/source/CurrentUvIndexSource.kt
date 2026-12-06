package dev.guttermonk.uvwidget.core.source

import dev.guttermonk.uvwidget.core.SourceId
import dev.guttermonk.uvwidget.core.UvForecast
import dev.guttermonk.uvwidget.core.UvPoint
import java.time.Clock
import java.time.Instant
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString

/**
 * currentuvindex.com — first fallback.
 *
 * The response splits into `history`, `now` and `forecast`, and all three are merged here.
 * Merging `history` is not optional: `forecast` begins at the next whole hour, so without
 * the backfill an afternoon refresh would compute today's window from mid-afternoon onward
 * and report a start hours later than the truth. The history window observed in practice
 * reaches back about 14 hours, which covers the local morning.
 *
 * Timestamps are UTC with no zone information, so the request's zone is used as-is.
 */
class CurrentUvIndexSource(
    private val http: HttpTransport,
    private val clock: Clock = Clock.systemUTC(),
) : UvSource {

    override val id: SourceId = SourceId.CURRENT_UV_INDEX

    override suspend fun fetch(request: UvRequest): UvForecast {
        val body = http.fetchText(id, url(request))
        val response = decodeOrThrow(id, body) { uvJson.decodeFromString<Response>(it) }

        if (!response.ok) noData(id, "service reported ok=false")

        val entries = response.history + listOfNotNull(response.now) + response.forecast
        if (entries.isEmpty()) noData(id, "no history, now or forecast entries")

        val points = entries.map { entry ->
            val time = runCatching { Instant.parse(entry.time) }.getOrNull()
                ?: malformed(id, "unparseable timestamp '${entry.time}'")
            UvPoint(time, entry.uvi)
        }

        // of() sorts and de-duplicates, which is what reconciles the overlap between
        // `now` and the adjacent history/forecast entry.
        return UvForecast.of(points, id, clock.instant(), request.zone)
    }

    private fun url(request: UvRequest): String = buildString {
        append(ENDPOINT)
        append("?latitude=").append(coord(request.latitude))
        append("&longitude=").append(coord(request.longitude))
    }

    private fun coord(value: Double): String = String.format(Locale.ROOT, "%.4f", value)

    @Serializable
    private data class Response(
        val ok: Boolean = false,
        val now: Entry? = null,
        val forecast: List<Entry> = emptyList(),
        val history: List<Entry> = emptyList(),
    ) {
        @Serializable
        data class Entry(val time: String, val uvi: Double)
    }

    companion object {
        const val ENDPOINT: String = "https://currentuvindex.com/api/v1/uvi"
    }
}
