package com.hopa.feature.capabilities

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The last read-only comparison the model showed. */
@HiltViewModel
class ComparisonViewModel @Inject constructor(
    private val deps: CapabilitiesDependencies,
) : ViewModel() {
    private val _state = MutableStateFlow(ComparisonUiState())
    val state: StateFlow<ComparisonUiState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            val latest = withContext(Dispatchers.IO) {
                runCatching { deps.comparisons.latest() }.getOrNull()
            }
            _state.value = ComparisonUiState(
                rows = latest?.rows.orEmpty(),
                createdAt = latest?.createdAt ?: 0,
                loading = false,
            )
        }
    }

    fun clear() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { deps.comparisons.clear() }
            }
            refresh()
        }
    }
}
