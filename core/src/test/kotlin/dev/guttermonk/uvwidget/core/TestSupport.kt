package dev.guttermonk.uvwidget.core

import dev.guttermonk.uvwidget.core.source.UvRequest
import dev.guttermonk.uvwidget.core.source.UvSource
import dev.guttermonk.uvwidget.core.source.UvSourceException
import dev.guttermonk.uvwidget.core.store.ForecastStore
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.delay

/** Midnight UTC on the day the fixtures were captured. */
internal val T0: Instant = Instant.parse("2026-12-06T00:00:00Z")

internal val SYDNEY: UvRequest = UvRequest(-33.8688, 151.2093, ZoneId.of("Australia/Sydney"))
internal val DENVER: UvRequest = UvRequest(39.7392, -104.9847, ZoneId.of("America/Denver"))

/** A clock the test drives by hand, so nothing depends on wall-clock time. */
internal class MutableClock(private var now: Instant = T0) : Clock() {
    override fun instant(): Instant = now
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId): Clock = this

    fun advance(by: Duration) {
        now = now.plus(by)
    }

    fun set(to: Instant) {
        now = to
    }
}

internal fun forecastOf(
    source: SourceId = SourceId.OPEN_METEO,
    zone: ZoneId = ZoneOffset.UTC,
    fetchedAt: Instant = T0,
    startAt: Instant = T0,
    uv: List<Double> = listOf(0.0, 2.0, 6.0, 9.0, 6.0, 2.0, 0.0),
    stepMinutes: Long = 60,
): UvForecast = UvForecast.of(
    points = uv.mapIndexed { i, value ->
        UvPoint(startAt.plus(Duration.ofMinutes(stepMinutes * i)), value)
    },
    source = source,
    fetchedAt = fetchedAt,
    zone = zone,
)

/** A source whose behaviour the test dictates, counting how often it was asked. */
internal class FakeSource(
    override val id: SourceId,
    private val behaviour: suspend () -> UvForecast,
) : UvSource {

    var calls: Int = 0
        private set

    override suspend fun fetch(request: UvRequest): UvForecast {
        calls++
        return behaviour()
    }

    companion object {
        fun succeeding(id: SourceId, forecast: UvForecast = forecastOf(source = id)) =
            FakeSource(id) { forecast }

        fun failing(
            id: SourceId,
            kind: UvSourceException.Kind = UvSourceException.Kind.TRANSPORT,
        ) = FakeSource(id) { throw UvSourceException(id, kind, "simulated failure") }

        /** Never returns; used with virtual time to exercise the per-source timeout. */
        fun hanging(id: SourceId) = FakeSource(id) {
            delay(Long.MAX_VALUE)
            error("unreachable")
        }

        fun throwing(id: SourceId, error: Throwable) = FakeSource(id) { throw error }
    }
}

internal class FakeStore(initial: String? = null) : ForecastStore {

    var payload: String? = initial
    var writes: Int = 0
        private set
    var readFailure: Throwable? = null
    var writeFailure: Throwable? = null

    override suspend fun read(): String? {
        readFailure?.let { throw it }
        return payload
    }

    override suspend fun write(payload: String) {
        writeFailure?.let { throw it }
        writes++
        this.payload = payload
    }

    override suspend fun clear() {
        payload = null
    }
}
