package dev.guttermonk.uvwidget.work

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.guttermonk.uvwidget.UvGraph
import dev.guttermonk.uvwidget.WidgetSnapshot
import dev.guttermonk.uvwidget.widget.UvMiniWidget
import dev.guttermonk.uvwidget.widget.UvWidget
import kotlin.coroutines.cancellation.CancellationException

/**
 * Fetches, redraws, and decides when to run again.
 *
 * Runs for both the adaptive chain and the periodic backstop — they differ only in how they
 * are enqueued, so a backstop run naturally re-seeds the adaptive chain by rescheduling it
 * at the end like any other run.
 */
class RefreshWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        val context = applicationContext

        return try {
            when (val snapshot = UvGraph.from(context).snapshot(forceRefresh = true)) {
                WidgetSnapshot.NeedsLocation -> {
                    redraw()
                    // Nothing to fetch for, so stop burning wakeups on it. ConfigActivity
                    // restarts the chain the moment a location is saved.
                    RefreshScheduler.cancelAdaptive(context)
                    Result.success()
                }

                is WidgetSnapshot.Ready -> {
                    // Redraw before rescheduling. Enqueuing the next run under the same
                    // unique name replaces work that is still notionally in flight — this
                    // one — so anything that must happen has to happen first.
                    redraw()
                    RefreshScheduler.scheduleNext(context, snapshot.nextRefresh)
                    Result.success()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // UvRepository already falls back to the cache and reports Unavailable rather
            // than throwing, so landing here means something genuinely unexpected. Retry
            // with WorkManager's backoff instead of returning failure, which would end the
            // chain and leave the widget frozen.
            Result.retry()
        }
    }

    private suspend fun redraw() {
        UvWidget().updateAll(applicationContext)
        UvMiniWidget().updateAll(applicationContext)
    }
}
