package dev.guttermonk.openuv.work

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dev.guttermonk.openuv.widget.UvCompactWidgetReceiver
import dev.guttermonk.openuv.widget.UvMiniWidgetReceiver
import dev.guttermonk.openuv.widget.UvWideWidgetReceiver
import dev.guttermonk.openuv.widget.UvWidgetReceiver
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * Owns when [RefreshWorker] runs.
 *
 * Two pieces of work, for two different reasons:
 *
 *  - **Adaptive**: a one-time request that reschedules itself, so each wake can be timed
 *    from the shape of the actual forecast rather than a fixed interval.
 *  - **Backstop**: a plain periodic request. A self-rescheduling chain has exactly one
 *    failure mode, and it is fatal — drop a single link and it never runs again. A crash in
 *    the worker, a force-stop, or the OS dropping the request under Doze would otherwise
 *    leave the widget frozen until something touched it by hand. The backstop re-seeds the
 *    chain, and costs four runs a day to insure against that.
 */
object RefreshScheduler {

    private const val ADAPTIVE_WORK = "uv-refresh-adaptive"
    private const val BACKSTOP_WORK = "uv-refresh-backstop"

    private val BACKSTOP_INTERVAL = Duration.ofHours(6)

    /** Every provider: presence has to be judged across all of them, not one at a time. */
    private val providers = listOf(
        UvWidgetReceiver::class.java,
        UvCompactWidgetReceiver::class.java,
        UvWideWidgetReceiver::class.java,
        UvMiniWidgetReceiver::class.java,
    )

    private val constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    fun scheduleNext(context: Context, delay: Duration) {
        val request = OneTimeWorkRequestBuilder<RefreshWorker>()
            .setInitialDelay(delay.coerceAtLeast(Duration.ZERO).toMillis(), TimeUnit.MILLISECONDS)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
            .build()

        WorkManager.getInstance(context)
            .enqueueUniqueWork(ADAPTIVE_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    fun scheduleNow(context: Context) = scheduleNext(context, Duration.ZERO)

    /** Settings changed, so the current schedule was computed from stale inputs. */
    fun onSettingsChanged(context: Context) {
        ensureBackstop(context)
        scheduleNow(context)
    }

    /**
     * Called from every receiver's `onEnabled`/`onDisabled`.
     *
     * The combined count across all providers is what matters. `onDisabled` fires when the
     * last instance of *one* provider goes away, so cancelling there would stop refreshing
     * the others while they are still on the home screen.
     */
    fun onWidgetPresenceChanged(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val placed = providers.sumOf { provider ->
            manager.getAppWidgetIds(ComponentName(context, provider)).size
        }

        if (placed == 0) cancelAll(context) else onSettingsChanged(context)
    }

    private fun ensureBackstop(context: Context) {
        val request = PeriodicWorkRequestBuilder<RefreshWorker>(
            BACKSTOP_INTERVAL.toMinutes(),
            TimeUnit.MINUTES,
        )
            .setConstraints(constraints)
            .build()

        // KEEP, not REPLACE: replacing restarts the interval, so repeated calls — every
        // widget add, every settings save — would keep pushing the backstop into the future
        // and it would never actually fire.
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(BACKSTOP_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun cancelAdaptive(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(ADAPTIVE_WORK)
    }

    private fun cancelAll(context: Context) {
        WorkManager.getInstance(context).apply {
            cancelUniqueWork(ADAPTIVE_WORK)
            cancelUniqueWork(BACKSTOP_WORK)
        }
    }
}
