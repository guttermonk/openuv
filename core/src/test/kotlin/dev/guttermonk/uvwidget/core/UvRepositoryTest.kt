package dev.guttermonk.uvwidget.core

import dev.guttermonk.uvwidget.core.source.FailureMemo
import dev.guttermonk.uvwidget.core.source.InMemoryFailureMemo
import dev.guttermonk.uvwidget.core.source.SourceChain
import dev.guttermonk.uvwidget.core.source.UvSource
import dev.guttermonk.uvwidget.core.store.ForecastCodec
import java.io.IOException
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class UvRepositoryTest {

    private val clock = MutableClock()
    private val store = FakeStore()

    private fun repository(
        vararg sources: UvSource,
        memo: FailureMemo = InMemoryFailureMemo(Duration.ofMinutes(15)),
    ) = UvRepository(
        chain = SourceChain(sources.toList(), clock, Duration.ofSeconds(6), memo),
        store = store,
        clock = clock,
    )

    /** A forecast whose series brackets the test clock, so the cache counts as current. */
    private fun currentForecast(source: SourceId = SourceId.OPEN_METEO) = forecastOf(
        source = source,
        fetchedAt = clock.instant(),
        startAt = clock.instant().minus(Duration.ofHours(3)),
        uv = listOf(0.0, 2.0, 6.0, 9.0, 6.0, 2.0, 0.0),
    )

    @Test
    fun `a successful refresh writes the cache and reports live data`() = runTest {
        val forecast = currentForecast()
        val state = repository(FakeSource.succeeding(SourceId.OPEN_METEO, forecast)).refresh(SYDNEY)

        val loaded = assertIs<UvState.Loaded>(state)
        assertTrue(!loaded.servedFromCache)
        assertEquals(SourceId.OPEN_METEO, loaded.source)
        assertEquals(Staleness.FRESH, loaded.staleness)
        assertEquals(Duration.ZERO, loaded.age)
        assertEquals(1, store.writes)
        assertNotNull(ForecastCodec.decode(store.payload))
    }

    @Test
    fun `when every source fails the cache keeps the widget populated`() = runTest {
        store.payload = ForecastCodec.encode(currentForecast(), SYDNEY)
        clock.advance(Duration.ofMinutes(40))

        val state = repository(
            FakeSource.failing(SourceId.OPEN_METEO),
            FakeSource.failing(SourceId.CURRENT_UV_INDEX),
        ).refresh(SYDNEY)

        val loaded = assertIs<UvState.Loaded>(state)
        assertTrue(loaded.servedFromCache, "a failed refresh must not blank the widget")
        assertEquals(Duration.ofMinutes(40), loaded.age)
        assertEquals(Staleness.FRESH, loaded.staleness)
        // The failures are still reported, so the widget can show why it is not live.
        assertEquals(2, loaded.attempts.size)
    }

    @Test
    fun `no sources and no cache is the only blank state`() = runTest {
        val state = repository(FakeSource.failing(SourceId.OPEN_METEO)).refresh(SYDNEY)

        val unavailable = assertIs<UvState.Unavailable>(state)
        assertEquals(UvState.Unavailable.Reason.NO_CACHE, unavailable.reason)
        assertEquals(1, unavailable.attempts.size)
    }

    @Test
    fun `a cache for another location is refused`() = runTest {
        // Otherwise switching the widget from Denver to Sydney would render Denver's
        // numbers under Sydney's name — entirely plausible-looking and entirely wrong.
        store.payload = ForecastCodec.encode(currentForecast(), DENVER)

        val state = repository(FakeSource.failing(SourceId.OPEN_METEO)).refresh(SYDNEY)

        assertEquals(
            UvState.Unavailable.Reason.CACHE_WRONG_LOCATION,
            assertIs<UvState.Unavailable>(state).reason,
        )
    }

    @Test
    fun `a cache whose series no longer reaches the present is expired`() = runTest {
        store.payload = ForecastCodec.encode(currentForecast(), SYDNEY)
        // The stored series ends three hours after it was written; step well past that.
        clock.advance(Duration.ofDays(2))

        val state = repository(FakeSource.failing(SourceId.OPEN_METEO)).refresh(SYDNEY)

        assertEquals(
            UvState.Unavailable.Reason.CACHE_EXPIRED,
            assertIs<UvState.Unavailable>(state).reason,
        )
    }

    @Test
    fun `a corrupt cache is reported as corrupt, not as absent`() = runTest {
        store.payload = "{\"version\":1,\"latitude\":"

        val state = repository(FakeSource.failing(SourceId.OPEN_METEO)).refresh(SYDNEY)

        assertEquals(
            UvState.Unavailable.Reason.CACHE_CORRUPT,
            assertIs<UvState.Unavailable>(state).reason,
        )
    }

    @Test
    fun `an unreadable store is distinguished from an empty one`() = runTest {
        store.readFailure = IOException("datastore unavailable")

        val state = repository(FakeSource.failing(SourceId.OPEN_METEO)).refresh(SYDNEY)

        assertEquals(
            UvState.Unavailable.Reason.STORE_UNREADABLE,
            assertIs<UvState.Unavailable>(state).reason,
        )
    }

    @Test
    fun `a failing cache write does not discard the forecast just fetched`() = runTest {
        store.writeFailure = IOException("disk full")

        val state = repository(
            FakeSource.succeeding(SourceId.OPEN_METEO, currentForecast()),
        ).refresh(SYDNEY)

        val loaded = assertIs<UvState.Loaded>(state)
        assertTrue(!loaded.servedFromCache)
        assertEquals(SourceId.OPEN_METEO, loaded.source)
    }

    @Test
    fun `load serves a young cache without touching the network`() = runTest {
        // A resize, a launcher restart or a reboot each redraw the widget. None of them
        // should cost three HTTP requests.
        store.payload = ForecastCodec.encode(currentForecast(), SYDNEY)
        clock.advance(Duration.ofMinutes(5))
        val source = FakeSource.succeeding(SourceId.OPEN_METEO)

        val state = repository(source).load(SYDNEY)

        assertEquals(0, source.calls)
        assertTrue(assertIs<UvState.Loaded>(state).servedFromCache)
    }

    @Test
    fun `load refreshes once the cache passes maxAge`() = runTest {
        store.payload = ForecastCodec.encode(currentForecast(), SYDNEY)
        clock.advance(Duration.ofMinutes(31))
        val source = FakeSource.succeeding(SourceId.OPEN_METEO, currentForecast())

        val state = repository(source).load(SYDNEY)

        assertEquals(1, source.calls)
        assertTrue(!assertIs<UvState.Loaded>(state).servedFromCache)
    }

    @Test
    fun `load falls back to a stale cache when the refresh it triggered fails`() = runTest {
        store.payload = ForecastCodec.encode(currentForecast(), SYDNEY)
        clock.advance(Duration.ofHours(2))

        val state = repository(FakeSource.failing(SourceId.OPEN_METEO)).load(SYDNEY)

        val loaded = assertIs<UvState.Loaded>(state)
        assertTrue(loaded.servedFromCache)
        assertEquals(Duration.ofHours(2), loaded.age)
    }

    @Test
    fun `staleness tiers track the age of the data`() = runTest {
        val repository = repository(FakeSource.failing(SourceId.OPEN_METEO))
        store.payload = ForecastCodec.encode(
            forecastOf(
                fetchedAt = clock.instant(),
                startAt = clock.instant().minus(Duration.ofHours(1)),
                // Long enough that the series still covers "now" a day later.
                uv = List(72) { 1.0 },
            ),
            SYDNEY,
        )

        clock.advance(Duration.ofHours(2))
        assertEquals(Staleness.FRESH, assertIs<UvState.Loaded>(repository.refresh(SYDNEY)).staleness)

        clock.advance(Duration.ofHours(2))
        assertEquals(Staleness.STALE, assertIs<UvState.Loaded>(repository.refresh(SYDNEY)).staleness)

        clock.advance(Duration.ofHours(9))
        assertEquals(
            Staleness.VERY_STALE,
            assertIs<UvState.Loaded>(repository.refresh(SYDNEY)).staleness,
        )
    }

    @Test
    fun `a forecast stamped in the future reads as new rather than negative`() = runTest {
        // Device clock skew, or a forecast fetched just before a manual clock change.
        store.payload = ForecastCodec.encode(
            forecastOf(
                fetchedAt = clock.instant().plus(Duration.ofHours(5)),
                startAt = clock.instant().minus(Duration.ofHours(1)),
                uv = List(24) { 1.0 },
            ),
            SYDNEY,
        )

        val state = repository(FakeSource.failing(SourceId.OPEN_METEO)).refresh(SYDNEY)

        val loaded = assertIs<UvState.Loaded>(state)
        assertEquals(Duration.ZERO, loaded.age)
        assertEquals(Staleness.FRESH, loaded.staleness)
    }

    @Test
    fun `the window survives the cache round trip`() = runTest {
        val repository = repository(FakeSource.succeeding(SourceId.OPEN_METEO, currentForecast()))
        val live = assertIs<UvState.Loaded>(repository.refresh(SYDNEY))
        val liveWindow = DangerWindows.compute(
            live.forecast,
            live.forecast.points.first().time.atZone(live.forecast.zone).toLocalDate(),
        )

        // Same repository, same clock, but now served from what was just written.
        val cached = assertIs<UvState.Loaded>(
            repository(FakeSource.failing(SourceId.OPEN_METEO)).refresh(SYDNEY),
        )
        val cachedWindow = DangerWindows.compute(
            cached.forecast,
            cached.forecast.points.first().time.atZone(cached.forecast.zone).toLocalDate(),
        )

        assertEquals(liveWindow, cachedWindow)
    }
}
