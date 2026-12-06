package dev.guttermonk.uvwidget.core.source

import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * Real JSON captured from each live upstream on 2026-12-06.
 *
 * Parsing against saved payloads rather than mocks is what makes upstream schema drift a
 * test failure instead of a widget that silently shows nothing. Re-capture with the curl
 * commands recorded in README when a source changes shape.
 */
internal object Fixtures {

    const val OPEN_METEO_SYDNEY = "open-meteo-sydney.json"
    const val OPEN_METEO_DENVER_WINTER = "open-meteo-denver-winter.json"
    const val CURRENT_UV_INDEX_SYDNEY = "currentuvindex-sydney.json"
    const val MET_NO_SYDNEY = "met-no-sydney.json"
    const val GEOCODING_DENVER = "geocoding-denver.json"
    const val GEOCODING_EMPTY = "geocoding-empty.json"

    /** The instant all three fixtures were captured at. */
    val capturedAt: Instant = Instant.parse("2026-12-06T03:00:00Z")

    val clock: Clock = Clock.fixed(capturedAt, ZoneOffset.UTC)

    fun load(name: String): String =
        requireNotNull(Fixtures::class.java.getResourceAsStream("/fixtures/$name")) {
            "missing fixture: $name"
        }.use { it.readBytes().decodeToString() }
}

/** Returns a canned body and records what was asked for. */
internal class RecordingTransport(private val body: String) : HttpTransport {
    var url: String? = null
        private set
    var headers: Map<String, String> = emptyMap()
        private set

    override suspend fun getText(url: String, headers: Map<String, String>): String {
        this.url = url
        this.headers = headers
        return body
    }
}

internal class FailingTransport(private val error: Throwable) : HttpTransport {
    override suspend fun getText(url: String, headers: Map<String, String>): String = throw error
}
