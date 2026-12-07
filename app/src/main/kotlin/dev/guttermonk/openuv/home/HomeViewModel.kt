package dev.guttermonk.openuv.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.guttermonk.openuv.HomeSnapshot
import dev.guttermonk.openuv.UvGraph
import dev.guttermonk.openuv.widget.redrawAllWidgets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class HomeViewModel(private val graph: UvGraph) : ViewModel() {

    data class State(
        val loading: Boolean = true,
        val refreshing: Boolean = false,
        val snapshot: HomeSnapshot? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    init {
        // The cached forecast first, so the screen has something on it immediately, and
        // then whatever a refresh turns up. Opening the app should not mean watching a
        // spinner while a network round trip decides whether yesterday's reading was fine.
        viewModelScope.launch {
            _state.update { it.copy(snapshot = graph.home(), loading = false) }
        }

        viewModelScope.launch {
            graph.homeUpdates().collect { snapshot ->
                _state.update { it.copy(snapshot = snapshot, loading = false) }
            }
        }
    }

    fun refresh(context: Context) {
        if (_state.value.refreshing) return
        _state.update { it.copy(refreshing = true) }

        viewModelScope.launch {
            val fresh = graph.home(forceRefresh = true)
            _state.update { it.copy(snapshot = fresh, refreshing = false, loading = false) }
            // A reading fetched here is the same reading the widgets should be showing.
            redrawAllWidgets(context)
        }
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    HomeViewModel(UvGraph.from(context)) as T
            }
    }
}
