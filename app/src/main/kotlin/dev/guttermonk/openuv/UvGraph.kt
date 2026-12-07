package dev.guttermonk.openuv

import android.annotation.SuppressLint
import android.content.Context
import android.text.format.DateFormat
import dev.guttermonk.openuv.core.RefreshSchedule
import dev.guttermonk.openuv.core.SourceId
import dev.guttermonk.openuv.core.UvRepository
import dev.guttermonk.openuv.core.UvState
import dev.guttermonk.openuv.core.source.CurrentUvIndexSource
import dev.guttermonk.openuv.core.source.InMemoryFailureMemo
import dev.guttermonk.openuv.core.source.MetNoSource
import dev.guttermonk.openuv.core.source.OpenMeteoGeocoder
import dev.guttermonk.openuv.core.source.OpenMeteoSource
import dev.guttermonk.openuv.core.source.SourceChain
import dev.guttermonk.openuv.core.source.UvRequest
import dev.guttermonk.openuv.core.source.UvSource
import dev.guttermonk.openuv.core.ui.DayChart
import dev.guttermonk.openuv.core.ui.TimeFormat
import dev.guttermonk.openuv.core.ui.WidgetAppearance
import dev.guttermonk.openuv.core.ui.WidgetModel
import dev.guttermonk.openuv.core.ui.WidgetPresenter
import dev.guttermonk.openuv.data.CoarseLocationProvider
import dev.guttermonk.openuv.data.DataStoreForecastStore
import dev.guttermonk.openuv.data.SettingsStore
import dev.guttermonk.openuv.data.UvSettings
import dev.guttermonk.openuv.net.OkHttpTransport
import java.time.Clock
import java.time.Duration
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

sealed interface WidgetSnapshot {

    /** Carried by every state: even the setup prompt has to honour the chosen colours. */
    val appearance: WidgetAppearance

    /** No location configured and none readable — prompt rather than invent one. */
    data class NeedsLocation(override val appearance: WidgetAppearance) : WidgetSnapshot

    /**
     * [nextRefresh] is computed here because this is the only place the forecast itself is
     * in scope; the widgets and the worker both only need the answer.
     */
    data class Ready(
        val model: WidgetModel,
        val nextRefresh: Duration,
        override val appearance: WidgetAppearance,
    ) : WidgetSnapshot
}

/**
 * What the app's own screen shows, as opposed to a widget.
 *
 * Carries the forecast curve as well as the presented figures, which the widget path has
 * no use for — a 1x1 cell cannot draw a chart, and reading the whole series into a widget
 * snapshot to throw it away would be waste on the draw path.
 */
sealed interface HomeSnapshot {

    data object NeedsLocation : HomeSnapshot

    data class Ready(
        val model: WidgetModel,
        /** Null when the forecast does not reach today, which is not the same as flat. */
        val chart: DayChart?,
        val placeLabel: String,
        val followingLocation: Boolean,
        val threshold: Double,
    ) : HomeSnapshot
}

/**
 * Hand-rolled dependency graph, held as a process singleton.
 *
 * Singleton specifically so the [InMemoryFailureMemo] outlives one widget draw. Building a
 * fresh chain per refresh with a fresh memo would make the memo pure overhead — it would
 * never have anything recorded in it when consulted.
 */
// StaticFieldLeak fires on any static Context field and cannot see that this one is always
// the application context (see from()), which lives for the process anyway. Suppressed with
// that reasoning rather than left as noise, since a standing false positive is how a lint
// report stops being read at all.
@SuppressLint("StaticFieldLeak")
class UvGraph private constructor(private val app: Context) {

    private val clock: Clock = Clock.systemDefaultZone()
    private val memo = InMemoryFailureMemo()

    private val http by lazy { OkHttpTransport(OkHttpTransport.client(app.cacheDir)) }
    private val forecastStore by lazy { DataStoreForecastStore(app) }
    val settings: SettingsStore by lazy { SettingsStore(app) }
    val coarseLocation: CoarseLocationProvider by lazy { CoarseLocationProvider(app) }

    /** Shares the forecast transport, so it shares the HTTP cache and connection pool. */
    val geocoder: OpenMeteoGeocoder by lazy { OpenMeteoGeocoder(http) }

    /**
     * Re-derives the snapshot whenever the settings or the stored forecast change.
     *
     * A widget's composition session outlives a single draw: Glance recomposes a live
     * session rather than calling provideGlance again, so anything read *before* the
     * composition is captured once and never changes. Collecting this inside the
     * composition is what makes a saved setting reach a widget that is already on screen,
     * rather than only the ones whose session happened to have ended.
     *
     * Deliberately never force-refreshes. This is the draw path, and it fires on every
     * settings edit — making it fetch would put the network on the critical path of
     * dragging a slider.
     */
    fun snapshots(): Flow<WidgetSnapshot> =
        combine(settings.flow(), forecastStore.changes()) { config, _ -> config }
            .map { config -> snapshotFor(config, forceRefresh = false) }

    suspend fun snapshot(forceRefresh: Boolean = false): WidgetSnapshot =
        snapshotFor(settings.read(), forceRefresh)

    /**
     * The app screen's view, rebuilt whenever the settings or the stored forecast change.
     *
     * Shares every step with the widget path up to the point where they diverge, so the
     * screen and the widget on the same home screen cannot disagree about the forecast.
     */
    fun homeUpdates(): Flow<HomeSnapshot> =
        combine(settings.flow(), forecastStore.changes()) { config, _ -> config }
            .map { config -> homeFor(config, forceRefresh = false) }

    suspend fun home(forceRefresh: Boolean = false): HomeSnapshot =
        homeFor(settings.read(), forceRefresh)

    private suspend fun homeFor(config: UvSettings, forceRefresh: Boolean): HomeSnapshot {
        resolveRequest(config) ?: return HomeSnapshot.NeedsLocation
        val state = loadState(config, forceRefresh)

        return HomeSnapshot.Ready(
            model = presenterFor(config).present(state),
            chart = (state as? UvState.Loaded)
                ?.let { DayChart.of(it.forecast, clock.instant(), config.threshold) },
            placeLabel = config.fixedLocation?.label.orEmpty(),
            followingLocation = config.followDeviceLocation,
            threshold = config.threshold,
        )
    }

    private suspend fun loadState(config: UvSettings, forceRefresh: Boolean): UvState {
        val request = requireNotNull(resolveRequest(config)) { "no location to load for" }

        val repository = UvRepository(
            chain = SourceChain(
                sources = config.sourceOrder.map(::sourceFor),
                clock = clock,
                memo = memo,
            ),
            store = forecastStore,
            clock = clock,
        )

        return if (forceRefresh) repository.refresh(request) else repository.load(request)
    }

    private fun presenterFor(config: UvSettings) = WidgetPresenter(
        clock = clock,
        threshold = config.threshold,
        primarySource = config.primarySource,
        timeFormat = if (DateFormat.is24HourFormat(app)) TimeFormat.H24 else TimeFormat.H12,
    )

    private suspend fun snapshotFor(config: UvSettings, forceRefresh: Boolean): WidgetSnapshot {
        resolveRequest(config) ?: return WidgetSnapshot.NeedsLocation(config.appearance)

        val state = loadState(config, forceRefresh)
        val presenter = presenterFor(config)

        val nextRefresh = when (state) {
            is UvState.Loaded -> RefreshSchedule.next(state.forecast, clock.instant(), config.threshold)
            // Served nothing at all, so come back soon rather than on the day's rhythm.
            is UvState.Unavailable -> RefreshSchedule.RETRY
        }

        return WidgetSnapshot.Ready(presenter.present(state), nextRefresh, config.appearance)
    }

    private fun sourceFor(id: SourceId): UvSource = when (id) {
        SourceId.OPEN_METEO -> OpenMeteoSource(http, clock)
        SourceId.CURRENT_UV_INDEX -> CurrentUvIndexSource(http, clock)
        SourceId.MET_NO -> MetNoSource(http, USER_AGENT, clock)
    }

    /**
     * A device fix wins when the user asked to follow their location, but a stale or
     * unavailable one falls through to the fixed location rather than failing — being told
     * yesterday's city is better than being told nothing.
     */
    private fun resolveRequest(config: UvSettings): UvRequest? {
        if (config.followDeviceLocation) {
            coarseLocation.lastKnown()?.let { fix ->
                // The device zone is the right read for somewhere the user physically is.
                // A geocoded distant location carries its own zone instead.
                return UvRequest(fix.latitude, fix.longitude, ZoneId.systemDefault())
            }
        }
        return config.fixedLocation?.let { UvRequest(it.latitude, it.longitude, it.zone) }
    }

    companion object {
        @Volatile
        private var instance: UvGraph? = null

        fun from(context: Context): UvGraph =
            instance ?: synchronized(this) {
                instance ?: UvGraph(context.applicationContext).also { instance = it }
            }

        /**
         * MET Norway's terms of service require a User-Agent identifying the application
         * and giving them a way to reach whoever is responsible for the traffic.
         *
         * A repository URL rather than a personal address: it reaches the maintainer
         * through issues, survives an address change, and does not publish an inbox in
         * every outbound request. It only works as a contact while the repository is
         * public — if this ever goes private, put a real address back.
         *
         * Note this is the *application's* contact, not the user's. Asking each user for an
         * email would send their address to a third party to look up a UV index, and would
         * give MET someone who cannot change the app's behaviour anyway.
         *
         * Forks should replace it. Leaving someone else's contact on your traffic is not a
         * courtesy to them.
         */
        private const val USER_AGENT = "openuv/0.1 (+https://github.com/guttermonk/openuv)"
    }
}
