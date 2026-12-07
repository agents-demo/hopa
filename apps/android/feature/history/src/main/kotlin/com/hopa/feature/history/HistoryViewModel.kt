package com.hopa.feature.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The run history: the filter and the rows it selects. */
@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val deps: HistoryDependencies,
) : ViewModel() {
    private val _state = MutableStateFlow(HistoryUiState())
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch { load(_state.value.filter) }
    }

    fun setFilter(filter: String) {
        _state.update { it.copy(filter = filter) }
        viewModelScope.launch { load(filter) }
    }

    fun clearAll() {
        viewModelScope.launch {
            deps.runHistory.clear()
            runCatching { deps.decisionTrail.clear() }
            _state.update { HistoryUiState(filter = it.filter) }
        }
    }

    /** Opens or closes one card's "Decisions taken"; the entries load on first open. */
    fun toggleDecisions(runId: String) {
        if (runId.isBlank()) {
            return
        }
        if (runId in _state.value.openDecisions) {
            _state.update { it.copy(openDecisions = it.openDecisions - runId) }
            return
        }
        viewModelScope.launch {
            val entries = runCatching { deps.decisionTrail.forRun(runId) }.getOrDefault(emptyList())
            _state.update { it.copy(openDecisions = it.openDecisions + (runId to entries)) }
        }
    }

    private suspend fun load(filter: String) {
        val rows = deps.runHistory.latest(filter.ifBlank { null })
        val counts = runCatching { deps.decisionTrail.counts(rows.map { it.runId }) }.getOrDefault(emptyMap())
        _state.update { it.copy(rows = rows, decisionCounts = counts) }
    }
}
