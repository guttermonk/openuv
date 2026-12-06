package dev.guttermonk.openuv.config

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.guttermonk.openuv.UvGraph
import dev.guttermonk.openuv.core.DangerWindows
import dev.guttermonk.openuv.core.SourceId
import dev.guttermonk.openuv.core.SourceOrder
import dev.guttermonk.openuv.core.source.GeoPlace
import dev.guttermonk.openuv.core.source.GeocodeResult
import dev.guttermonk.openuv.core.source.OpenMeteoGeocoder
import dev.guttermonk.openuv.core.ui.WidgetAppearance
import dev.guttermonk.openuv.data.FixedLocation
import dev.guttermonk.openuv.data.UvSettings
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ConfigViewModel(private val graph: UvGraph) : ViewModel() {

    data class State(
        val loading: Boolean = true,
        val followDeviceLocation: Boolean = false,
        val selected: FixedLocation? = null,
        val query: String = "",
        val searching: Boolean = false,
        val results: List<GeoPlace> = emptyList(),
        val searchMessage: SearchMessage? = null,
        val permissionDenied: Boolean = false,
        val order: List<SourceId> = UvSettings.DEFAULT_ORDER,
        val threshold: Double = DangerWindows.DEFAULT_THRESHOLD,
        val appearance: WidgetAppearance = WidgetAppearance(),
        val saving: Boolean = false,
        val saved: Boolean = false,
    ) {
        /**
         * Saving with neither a place nor location following would leave the widget with
         * nothing to fetch for, so it is blocked rather than silently producing a blank face.
         */
        val canSave: Boolean
            get() = !loading && !saving && (followDeviceLocation || selected != null)
    }

    /** Search outcomes the screen has to render. [Failed] carries the upstream's own words. */
    sealed interface SearchMessage {
        data object NoMatches : SearchMessage
        data class Failed(val message: String) : SearchMessage
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var searchJob: Job? = null

    init {
        viewModelScope.launch {
            val settings = graph.settings.read()
            _state.update {
                it.copy(
                    loading = false,
                    followDeviceLocation = settings.followDeviceLocation,
                    selected = settings.fixedLocation,
                    order = settings.sourceOrder,
                    threshold = settings.threshold,
                    appearance = settings.appearance,
                )
            }
        }
    }

    fun onQueryChange(query: String) {
        _state.update { it.copy(query = query) }

        // Cancelling in flight is why the geocoder rethrows CancellationException instead of
        // reporting it: otherwise every keystroke would flash an error line.
        searchJob?.cancel()

        if (query.trim().length < OpenMeteoGeocoder.MIN_QUERY_LENGTH) {
            _state.update { it.copy(results = emptyList(), searching = false, searchMessage = null) }
            return
        }

        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            _state.update { it.copy(searching = true, searchMessage = null) }

            when (val result = graph.geocoder.search(query, language = language())) {
                is GeocodeResult.Found -> _state.update {
                    it.copy(searching = false, results = result.places, searchMessage = null)
                }

                GeocodeResult.NoMatches -> _state.update {
                    it.copy(
                        searching = false,
                        results = emptyList(),
                        searchMessage = SearchMessage.NoMatches,
                    )
                }

                is GeocodeResult.Failed -> _state.update {
                    it.copy(
                        searching = false,
                        results = emptyList(),
                        searchMessage = SearchMessage.Failed(result.message),
                    )
                }
            }
        }
    }

    fun onPick(place: GeoPlace) {
        searchJob?.cancel()
        _state.update {
            it.copy(
                // The place's own zone, not the device's — four of the five places called
                // "Denver" are in a different one.
                selected = FixedLocation(place.latitude, place.longitude, place.zone, place.label),
                query = "",
                results = emptyList(),
                searching = false,
                searchMessage = null,
            )
        }
    }

    fun setFollowDeviceLocation(follow: Boolean) {
        _state.update { it.copy(followDeviceLocation = follow, permissionDenied = false) }
    }

    fun onPermissionDenied() {
        _state.update { it.copy(followDeviceLocation = false, permissionDenied = true) }
    }

    fun moveUp(index: Int) = reorder(index, index - 1)

    fun moveDown(index: Int) = reorder(index, index + 1)

    private fun reorder(from: Int, to: Int) {
        _state.update { it.copy(order = SourceOrder.moved(it.order, from, to)) }
    }

    fun onThresholdChange(threshold: Double) {
        _state.update { it.copy(threshold = threshold) }
    }

    fun onAppearanceChange(transform: (WidgetAppearance) -> WidgetAppearance) {
        _state.update { it.copy(appearance = transform(it.appearance)) }
    }

    fun save() {
        val current = _state.value
        if (!current.canSave) return
        _state.update { it.copy(saving = true) }

        viewModelScope.launch {
            current.selected?.let { graph.settings.setFixedLocation(it) }
            graph.settings.setFollowDeviceLocation(current.followDeviceLocation)
            graph.settings.setSourceOrder(current.order)
            graph.settings.setThreshold(current.threshold)
            graph.settings.setAppearance(current.appearance)

            // No need to clear the forecast cache: it records the coordinates it was fetched
            // for, so a changed location already reads as a miss and triggers a refetch.
            _state.update { it.copy(saving = false, saved = true) }
        }
    }

    private fun language(): String = OpenMeteoGeocoder.languageFor(Locale.getDefault())

    companion object {
        /** Long enough that ordinary typing does not fire a request per keystroke. */
        private const val SEARCH_DEBOUNCE_MS = 350L

        fun factory(context: Context): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                ConfigViewModel(UvGraph.from(context)) as T
        }
    }
}
