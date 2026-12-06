package dev.guttermonk.uvwidget.core.source

import dev.guttermonk.uvwidget.core.FakeSource
import dev.guttermonk.uvwidget.core.MutableClock
import dev.guttermonk.uvwidget.core.SYDNEY
import dev.guttermonk.uvwidget.core.SourceId
import dev.guttermonk.uvwidget.core.forecastOf
import java.io.IOException
import java.time.Duration
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class SourceChainTest {

    private val clock = MutableClock()

    private fun chain(
        vararg sources: UvSource,
        memo: FailureMemo = InMemoryFailureMemo(Duration.ofMinutes(15)),
        timeout: Duration = Duration.ofSeconds(6),
    ) = SourceChain(sources.toList(), clock, timeout, memo)

    @Test
    fun `the first source wins and the rest are never contacted`() = runTest {
        val primary = FakeSource.succeeding(SourceId.OPEN_METEO)
        val fallback = FakeSource.succeeding(SourceId.CURRENT_UV_INDEX)

        val result = chain(primary, fallback).fetch(SYDNEY)

        val success = assertIs<ChainResult.Success>(result)
        assertEquals(SourceId.OPEN_METEO, success.forecast.source)
        assertEquals(1, primary.calls)
        assertEquals(0, fallback.calls, "a healthy primary must not cost a second request")
        assertEquals(listOf(Attempt(SourceId.OPEN_METEO, Outcome.SUCCEEDED)), success.attempts)
    }

    @Test
    fun `a failing primary falls through and both attempts are recorded`() = runTest {
        val primary = FakeSource.failing(SourceId.OPEN_METEO)
        val fallback = FakeSource.succeeding(SourceId.CURRENT_UV_INDEX)

        val result = chain(primary, fallback).fetch(SYDNEY)

        val success = assertIs<ChainResult.Success>(result)
        assertEquals(SourceId.CURRENT_UV_INDEX, success.forecast.source)
        assertEquals(
            listOf(Outcome.FAILED_TRANSPORT, Outcome.SUCCEEDED),
            success.attempts.map { it.outcome },
        )
    }

    @Test
    fun `the configured order is absolute, even when a better source is available`() = runTest {
        // met.no is clear-sky only and reads high on cloudy days, but if the user put it
        // first then it goes first. A chain that silently preferred the cloud-adjusted
        // source would make the widget's source label a lie.
        val metNo = FakeSource.succeeding(SourceId.MET_NO)
        val openMeteo = FakeSource.succeeding(SourceId.OPEN_METEO)

        val result = chain(metNo, openMeteo).fetch(SYDNEY)

        val success = assertIs<ChainResult.Success>(result)
        assertEquals(SourceId.MET_NO, success.forecast.source)
        assertTrue(success.forecast.clearSkyOnly)
        assertEquals(0, openMeteo.calls)
    }

    @Test
    fun `every source failing yields a Failure carrying all three attempts`() = runTest {
        val result = chain(
            FakeSource.failing(SourceId.OPEN_METEO, UvSourceException.Kind.TRANSPORT),
            FakeSource.failing(SourceId.CURRENT_UV_INDEX, UvSourceException.Kind.NO_DATA),
            FakeSource.failing(SourceId.MET_NO, UvSourceException.Kind.MALFORMED),
        ).fetch(SYDNEY)

        val failure = assertIs<ChainResult.Failure>(result)
        assertEquals(
            listOf(
                Outcome.FAILED_TRANSPORT,
                Outcome.FAILED_NO_DATA,
                Outcome.FAILED_MALFORMED,
            ),
            failure.attempts.map { it.outcome },
        )
    }

    @Test
    fun `a source that hangs is abandoned at the timeout and the next one serves`() = runTest {
        // runTest's virtual clock makes this instant instead of a six-second test.
        val stalled = FakeSource.hanging(SourceId.OPEN_METEO)
        val fallback = FakeSource.succeeding(SourceId.CURRENT_UV_INDEX)

        val result = chain(stalled, fallback, timeout = Duration.ofSeconds(6)).fetch(SYDNEY)

        val success = assertIs<ChainResult.Success>(result)
        assertEquals(SourceId.CURRENT_UV_INDEX, success.forecast.source)
        assertEquals(Outcome.TIMED_OUT, success.attempts.first().outcome)
    }

    @Test
    fun `a source that just failed is skipped on the next pass`() = runTest {
        val primary = FakeSource.failing(SourceId.OPEN_METEO)
        val fallback = FakeSource.succeeding(SourceId.CURRENT_UV_INDEX)
        val chain = chain(primary, fallback)

        chain.fetch(SYDNEY)
        clock.advance(Duration.ofMinutes(1))
        val second = chain.fetch(SYDNEY)

        assertEquals(1, primary.calls, "the memo should have spared a second timeout")
        assertEquals(
            Outcome.SKIPPED_RECENT_FAILURE,
            assertIs<ChainResult.Success>(second).attempts.first().outcome,
        )
    }

    @Test
    fun `suppression lapses once the memo expires`() = runTest {
        val primary = FakeSource.failing(SourceId.OPEN_METEO)
        val fallback = FakeSource.succeeding(SourceId.CURRENT_UV_INDEX)
        val chain = chain(primary, fallback, memo = InMemoryFailureMemo(Duration.ofMinutes(15)))

        chain.fetch(SYDNEY)
        clock.advance(Duration.ofMinutes(16))
        chain.fetch(SYDNEY)

        assertEquals(2, primary.calls, "a recovered source must get another chance")
    }

    @Test
    fun `the memo cannot starve the chain when every source is suppressed`() = runTest {
        // Three simultaneous upstream outages are far less likely than one local problem —
        // airplane mode, a captive portal. Honouring the memo here would return failure
        // without sending a single request, and keep doing so for the whole TTL.
        val sources = listOf(
            FakeSource.failing(SourceId.OPEN_METEO),
            FakeSource.failing(SourceId.CURRENT_UV_INDEX),
            FakeSource.failing(SourceId.MET_NO),
        )
        val chain = chain(*sources.toTypedArray())

        chain.fetch(SYDNEY)
        clock.advance(Duration.ofMinutes(1))
        val second = chain.fetch(SYDNEY)

        assertTrue(sources.all { it.calls == 2 }, "all three should be retried, not skipped")
        assertTrue(
            assertIs<ChainResult.Failure>(second).attempts
                .none { it.outcome == Outcome.SKIPPED_RECENT_FAILURE },
        )
    }

    @Test
    fun `a success clears the memo for that source`() = runTest {
        var shouldFail = true
        val flaky = FakeSource(SourceId.OPEN_METEO) {
            if (shouldFail) {
                throw UvSourceException(SourceId.OPEN_METEO, UvSourceException.Kind.TRANSPORT, "down")
            }
            forecastOf(source = SourceId.OPEN_METEO)
        }
        val fallback = FakeSource.succeeding(SourceId.CURRENT_UV_INDEX)
        val chain = chain(flaky, fallback)

        chain.fetch(SYDNEY)
        shouldFail = false
        clock.advance(Duration.ofMinutes(16))
        chain.fetch(SYDNEY)
        clock.advance(Duration.ofMinutes(1))
        val third = chain.fetch(SYDNEY)

        // Without the clear on success, the old failure record would still be in the map.
        assertEquals(SourceId.OPEN_METEO, assertIs<ChainResult.Success>(third).forecast.source)
    }

    @Test
    fun `cancelling the refresh does not blame the source`() = runTest {
        val memo = InMemoryFailureMemo(Duration.ofMinutes(15))
        val cancelled = FakeSource.throwing(
            SourceId.OPEN_METEO,
            CancellationException("refresh cancelled"),
        )
        val fallback = FakeSource.succeeding(SourceId.CURRENT_UV_INDEX)

        assertFailsWith<CancellationException> {
            chain(cancelled, fallback, memo = memo).fetch(SYDNEY)
        }

        // The chain aborts rather than failing over, and crucially the source is not
        // recorded as down — otherwise a cancelled refresh would demote a healthy upstream.
        assertEquals(0, fallback.calls)
        assertTrue(!memo.isSuppressed(SourceId.OPEN_METEO, clock.instant()))
    }

    @Test
    fun `an unexpected exception in one adapter does not stop the fallback`() = runTest {
        val buggy = FakeSource.throwing(SourceId.OPEN_METEO, IllegalStateException("adapter bug"))
        val fallback = FakeSource.succeeding(SourceId.CURRENT_UV_INDEX)

        val result = chain(buggy, fallback).fetch(SYDNEY)

        val success = assertIs<ChainResult.Success>(result)
        assertEquals(Outcome.FAILED_UNEXPECTED, success.attempts.first().outcome)
        assertEquals(SourceId.CURRENT_UV_INDEX, success.forecast.source)
    }

    @Test
    fun `a transport failure surfacing as IOException is still classified`() = runTest {
        val source = OpenMeteoSource(FailingTransport(IOException("no route")), clock)
        val fallback = FakeSource.succeeding(SourceId.CURRENT_UV_INDEX)

        val result = chain(source, fallback).fetch(SYDNEY)

        assertEquals(
            Outcome.FAILED_TRANSPORT,
            assertIs<ChainResult.Success>(result).attempts.first().outcome,
        )
    }

    @Test
    fun `a clock that jumped backwards does not mute a source indefinitely`() = runTest {
        val memo = InMemoryFailureMemo(Duration.ofMinutes(15))
        memo.record(SourceId.OPEN_METEO, clock.instant().plus(Duration.ofHours(2)))

        assertTrue(!memo.isSuppressed(SourceId.OPEN_METEO, clock.instant()))
    }

    @Test
    fun `an empty or duplicated chain is rejected`() {
        assertFailsWith<IllegalArgumentException> { SourceChain(emptyList(), clock) }
        assertFailsWith<IllegalArgumentException> {
            SourceChain(
                listOf(
                    FakeSource.succeeding(SourceId.OPEN_METEO),
                    FakeSource.succeeding(SourceId.OPEN_METEO),
                ),
                clock,
            )
        }
    }
}
