package dev.guttermonk.uvwidget.core.source

import dev.guttermonk.uvwidget.core.SourceId
import dev.guttermonk.uvwidget.core.UvForecast
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.Json

/**
 * The only I/O a source performs.
 *
 * Keeping it behind an interface is what lets every adapter — and later the fallback
 * chain — be exercised on a bare JVM against saved fixtures. The OkHttp implementation
 * lives in `:app`, where Android is available.
 */
interface HttpTransport {
    suspend fun getText(url: String, headers: Map<String, String> = emptyMap()): String
}

/**
 * Where to fetch for.
 *
 * [zone] is the location's local zone. Two of the three upstreams report timestamps in UTC
 * with no zone information, so they rely on this; Open-Meteo reports the location's zone
 * itself and that reported value wins.
 */
data class UvRequest(
    val latitude: Double,
    val longitude: Double,
    val zone: ZoneId,
)

interface UvSource {
    val id: SourceId

    /** @throws UvSourceException on any failure, so the chain has one type to branch on. */
    suspend fun fetch(request: UvRequest): UvForecast
}

class UvSourceException(
    val source: SourceId,
    val kind: Kind,
    message: String,
    cause: Throwable? = null,
) : Exception("${source.label}: $message", cause) {

    enum class Kind {
        /** Network failure, timeout, or non-2xx status — worth trying the next source. */
        TRANSPORT,

        /** A response arrived but did not match the expected schema: upstream drift. */
        MALFORMED,

        /** A well-formed response carrying no usable UV samples. */
        NO_DATA,
    }
}

/** Shared parser config. `ignoreUnknownKeys` is mandatory: met.no returns dozens of fields. */
internal val uvJson: Json = Json { ignoreUnknownKeys = true }

/**
 * Runs a request, mapping anything thrown into [UvSourceException.Kind.TRANSPORT].
 *
 * `CancellationException` is rethrown untouched — swallowing it would convert a cancelled
 * widget refresh into a bogus "this source is down" verdict and demote a healthy upstream.
 */
internal suspend fun HttpTransport.fetchText(
    source: SourceId,
    url: String,
    headers: Map<String, String> = emptyMap(),
): String = try {
    getText(url, headers)
} catch (e: CancellationException) {
    throw e
} catch (e: UvSourceException) {
    throw e
} catch (e: Exception) {
    throw UvSourceException(source, UvSourceException.Kind.TRANSPORT, "request failed", e)
}

internal fun <T> decodeOrThrow(source: SourceId, body: String, decode: (String) -> T): T = try {
    decode(body)
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    throw UvSourceException(source, UvSourceException.Kind.MALFORMED, "unparseable response", e)
}

internal fun malformed(source: SourceId, message: String): Nothing =
    throw UvSourceException(source, UvSourceException.Kind.MALFORMED, message)

internal fun noData(source: SourceId, message: String): Nothing =
    throw UvSourceException(source, UvSourceException.Kind.NO_DATA, message)
