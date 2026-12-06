package dev.guttermonk.uvwidget.core

import dev.guttermonk.uvwidget.core.source.Attempt
import dev.guttermonk.uvwidget.core.source.ChainResult
import dev.guttermonk.uvwidget.core.source.SourceChain
import dev.guttermonk.uvwidget.core.source.UvRequest
import dev.guttermonk.uvwidget.core.store.ForecastCodec
import dev.guttermonk.uvwidget.core.store.ForecastStore
import java.time.Clock
import java.time.Duration

/** How much to trust the age of what is on screen. */
enum class Staleness {
    /** Recent enough to render plainly. */
    FRESH,

    /** Show the age and dim the reading: the amber badge, and desaturation on the 1x1. */
    STALE,

    /** Old enough that the shape of the day may have changed materially. */
    VERY_STALE,
}

sealed interface UvState {

    val attempts: List<Attempt>

    data class Loaded(
        val forecast: UvForecast,
        val servedFromCache: Boolean,
        val age: Duration,
        val staleness: Staleness,
        override val attempts: List<Attempt>,
    ) : UvState {
        val source: SourceId get() = forecast.source
        val clearSkyOnly: Boolean get() = forecast.clearSkyOnly
    }

    /** Every source failed *and* the cache could not stand in. The only blank state. */
    data class Unavailable(
        override val attempts: List<Attempt>,
        val reason: Reason,
    ) : UvState {
        enum class Reason {
            NO_CACHE,
            CACHE_WRONG_LOCATION,
            CACHE_EXPIRED,
            CACHE_CORRUPT,
            STORE_UNREADABLE,
        }
    }
}

/**
 * Joins the fallback chain to the cache.
 *
 * The widget renders from whatever this returns and never from a live fetch, which is what
 * keeps it from going blank: a failed refresh leaves the last good forecast on screen with
 * its age showing, rather than an empty box.
 */
class UvRepository(
    private val chain: SourceChain,
    private val store: ForecastStore,
    private val clock: Clock = Clock.systemUTC(),
    private val staleAfter: Duration = DEFAULT_STALE_AFTER,
    private val veryStaleAfter: Duration = DEFAULT_VERY_STALE_AFTER,
) {

    /**
     * The draw path. Serves the cache when it is younger than [maxAge], otherwise refreshes.
     *
     * Widgets are redrawn for reasons that have nothing to do with new data — a resize, a
     * launcher restart, a reboot. Those must not each cost three HTTP requests.
     */
    suspend fun load(request: UvRequest, maxAge: Duration = DEFAULT_MAX_AGE): UvState {
        val cached = readCache(request)
        if (cached is CacheRead.Hit) {
            val age = ageOf(cached.forecast)
            if (age < maxAge) return loaded(cached.forecast, servedFromCache = true, emptyList())
        }
        return refresh(request)
    }

    /** The refresh path: always goes to the network, falling back to the cache. */
    suspend fun refresh(request: UvRequest): UvState =
        when (val result = chain.fetch(request)) {
            is ChainResult.Success -> {
                // Best-effort. A store that cannot be written is a reason to log, not a
                // reason to discard a forecast that was just fetched successfully.
                runCatching { store.write(ForecastCodec.encode(result.forecast, request)) }
                loaded(result.forecast, servedFromCache = false, result.attempts)
            }

            is ChainResult.Failure -> when (val read = readCache(request)) {
                is CacheRead.Hit -> loaded(read.forecast, servedFromCache = true, result.attempts)
                is CacheRead.Miss -> UvState.Unavailable(result.attempts, read.reason)
            }
        }

    private sealed interface CacheRead {
        data class Hit(val forecast: UvForecast) : CacheRead
        data class Miss(val reason: UvState.Unavailable.Reason) : CacheRead
    }

    private suspend fun readCache(request: UvRequest): CacheRead {
        val payload = runCatching { store.read() }
            .getOrElse { return CacheRead.Miss(UvState.Unavailable.Reason.STORE_UNREADABLE) }

        val stored = ForecastCodec.decode(payload) ?: return CacheRead.Miss(
            if (payload.isNullOrBlank()) {
                UvState.Unavailable.Reason.NO_CACHE
            } else {
                UvState.Unavailable.Reason.CACHE_CORRUPT
            },
        )

        if (!stored.matches(request)) {
            return CacheRead.Miss(UvState.Unavailable.Reason.CACHE_WRONG_LOCATION)
        }

        val forecast = ForecastCodec.toForecast(stored)
            ?: return CacheRead.Miss(UvState.Unavailable.Reason.CACHE_CORRUPT)

        // Recency of the *write* is not the question — whether the series still reaches the
        // present is. A forecast fetched two hours ago that ended at midnight is useless.
        if (!forecast.covers(clock.instant())) {
            return CacheRead.Miss(UvState.Unavailable.Reason.CACHE_EXPIRED)
        }

        return CacheRead.Hit(forecast)
    }

    private fun loaded(
        forecast: UvForecast,
        servedFromCache: Boolean,
        attempts: List<Attempt>,
    ): UvState.Loaded {
        val age = ageOf(forecast)
        return UvState.Loaded(
            forecast = forecast,
            servedFromCache = servedFromCache,
            age = age,
            staleness = stalenessOf(age),
            attempts = attempts,
        )
    }

    // Clamped: a forecast stamped in the future, from clock skew or a timezone mishap on
    // the device, should read as brand new rather than as a negative age.
    private fun ageOf(forecast: UvForecast): Duration =
        Duration.between(forecast.fetchedAt, clock.instant()).coerceAtLeast(Duration.ZERO)

    private fun stalenessOf(age: Duration): Staleness = when {
        age < staleAfter -> Staleness.FRESH
        age < veryStaleAfter -> Staleness.STALE
        else -> Staleness.VERY_STALE
    }

    companion object {
        /** Matches the densest planned refresh cadence, so a redraw reuses the last fetch. */
        val DEFAULT_MAX_AGE: Duration = Duration.ofMinutes(30)

        val DEFAULT_STALE_AFTER: Duration = Duration.ofHours(3)
        val DEFAULT_VERY_STALE_AFTER: Duration = Duration.ofHours(12)
    }
}
