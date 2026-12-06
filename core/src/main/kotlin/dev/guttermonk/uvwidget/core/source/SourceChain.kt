package dev.guttermonk.uvwidget.core.source

import dev.guttermonk.uvwidget.core.SourceId
import dev.guttermonk.uvwidget.core.UvForecast
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/** What became of one source on one pass through the chain. */
data class Attempt(
    val source: SourceId,
    val outcome: Outcome,
    val detail: String? = null,
)

enum class Outcome {
    SUCCEEDED,
    TIMED_OUT,
    FAILED_TRANSPORT,
    FAILED_MALFORMED,
    FAILED_NO_DATA,

    /** The adapter threw something unexpected — a bug, not an upstream problem. */
    FAILED_UNEXPECTED,

    /** Not contacted: it failed recently enough to still be suppressed. */
    SKIPPED_RECENT_FAILURE,
}

sealed interface ChainResult {
    val attempts: List<Attempt>

    data class Success(val forecast: UvForecast, override val attempts: List<Attempt>) : ChainResult
    data class Failure(override val attempts: List<Attempt>) : ChainResult
}

/**
 * Remembers which sources just failed, so a dead primary does not cost a full timeout on
 * every refresh in quick succession.
 *
 * The default implementation is in-memory, which means process death clears it. For a
 * widget refreshing every half hour that is nearly always the case, so the memo mostly
 * earns its keep across bursts — tap-to-refresh, or a resize immediately after a failure.
 * Persisting it is a deliberate non-goal for now; this interface is the seam if that
 * changes.
 */
interface FailureMemo {
    fun isSuppressed(source: SourceId, now: Instant): Boolean
    fun record(source: SourceId, at: Instant)
    fun clear(source: SourceId)
}

class InMemoryFailureMemo(
    private val ttl: Duration = SourceChain.DEFAULT_MEMO_TTL,
) : FailureMemo {

    private val failures = ConcurrentHashMap<SourceId, Instant>()

    override fun isSuppressed(source: SourceId, now: Instant): Boolean {
        val failedAt = failures[source] ?: return false
        val elapsed = Duration.between(failedAt, now)
        // A negative elapsed means the clock moved backwards. Suppressing on that would
        // mute the source until wall-clock time caught up again.
        return !elapsed.isNegative && elapsed < ttl
    }

    override fun record(source: SourceId, at: Instant) {
        failures[source] = at
    }

    override fun clear(source: SourceId) {
        failures.remove(source)
    }
}

/**
 * Tries each source in the order the user configured and returns the first success.
 *
 * The order is absolute. No source is promoted for having better data or demoted for being
 * clear-sky only — the user picked the order, and a chain that quietly reorders itself
 * would make the widget's source label a lie. The only deviation is the failure memo, which
 * can skip a source but never reorder one.
 */
class SourceChain(
    private val sources: List<UvSource>,
    private val clock: Clock = Clock.systemUTC(),
    private val timeout: Duration = DEFAULT_TIMEOUT,
    private val memo: FailureMemo = InMemoryFailureMemo(),
) {

    init {
        require(sources.isNotEmpty()) { "the chain needs at least one source" }
        require(sources.map { it.id }.distinct().size == sources.size) {
            "duplicate sources in chain: ${sources.map { it.id }}"
        }
    }

    suspend fun fetch(request: UvRequest): ChainResult {
        val suppressed = suppressedSources()
        val attempts = mutableListOf<Attempt>()

        for (source in sources) {
            if (source.id in suppressed) {
                attempts += Attempt(source.id, Outcome.SKIPPED_RECENT_FAILURE)
                continue
            }

            try {
                val forecast = withTimeout(timeout.toMillis()) { source.fetch(request) }
                memo.clear(source.id)
                attempts += Attempt(source.id, Outcome.SUCCEEDED)
                return ChainResult.Success(forecast, attempts)
            } catch (e: TimeoutCancellationException) {
                attempts += record(source.id, Outcome.TIMED_OUT, "no response in ${timeout.toSeconds()}s")
            } catch (e: CancellationException) {
                // The refresh itself was cancelled. Not this source's fault, and recording
                // it would demote a healthy upstream on the next pass.
                throw e
            } catch (e: UvSourceException) {
                attempts += record(source.id, e.kind.toOutcome(), e.message)
            } catch (e: Exception) {
                // A bug in one adapter must not stop the fallback from reaching the others.
                attempts += record(source.id, Outcome.FAILED_UNEXPECTED, e.toString())
            }
        }

        return ChainResult.Failure(attempts)
    }

    /**
     * Sources currently muted by the memo — unless that would mute all of them.
     *
     * When every source is suppressed the cause is almost certainly local (airplane mode,
     * captive portal) rather than three simultaneous upstream outages. Honouring the memo
     * then would return failure without a single request, and keep doing so for as long as
     * the user kept trying. Better to pay the timeouts than to guarantee no data.
     */
    private fun suppressedSources(): Set<SourceId> {
        val now = clock.instant()
        val muted = sources.filter { memo.isSuppressed(it.id, now) }.map { it.id }.toSet()
        return if (muted.size == sources.size) emptySet() else muted
    }

    private fun record(source: SourceId, outcome: Outcome, detail: String?): Attempt {
        memo.record(source, clock.instant())
        return Attempt(source, outcome, detail)
    }

    private fun UvSourceException.Kind.toOutcome(): Outcome = when (this) {
        UvSourceException.Kind.TRANSPORT -> Outcome.FAILED_TRANSPORT
        UvSourceException.Kind.MALFORMED -> Outcome.FAILED_MALFORMED
        UvSourceException.Kind.NO_DATA -> Outcome.FAILED_NO_DATA
    }

    companion object {
        /**
         * Per-source budget. Three sources at 6s each still fits inside WorkManager's
         * 10-minute execution window many times over, while keeping tap-to-refresh from
         * feeling hung when the primary is black-holing packets.
         */
        val DEFAULT_TIMEOUT: Duration = Duration.ofSeconds(6)

        val DEFAULT_MEMO_TTL: Duration = Duration.ofMinutes(15)
    }
}
