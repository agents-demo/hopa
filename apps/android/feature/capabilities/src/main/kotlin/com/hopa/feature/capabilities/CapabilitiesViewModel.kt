package com.hopa.feature.capabilities

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hopa.capabilities.accessibility.state.AccessibilityState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The counts on the capabilities page and the two switches they depend on. */
@HiltViewModel
class CapabilitiesViewModel @Inject constructor(
    private val deps: CapabilitiesDependencies,
) : ViewModel() {
    private val _state = MutableStateFlow(CapabilitiesUiState())
    val state: StateFlow<CapabilitiesUiState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            val counts = withContext(Dispatchers.IO) {
                val records = runCatching { deps.recorder.all().size }.getOrDefault(0)
                val facts = runCatching { deps.memory.all().size }.getOrDefault(0)
                val skills = runCatching { deps.skills.all().size }.getOrDefault(0)
                Triple(records, facts, skills)
            }
            val allowed = deps.settings.settings.first().accessibilityAllowed
            _state.update {
                it.copy(
                    records = counts.first,
                    facts = counts.second,
                    skills = counts.third,
                    allowed = allowed,
                )
            }
            withContext(Dispatchers.IO) { AccessibilityState.refresh(deps.context) }
        }
    }

    /** Android settings send this app no event; ask again when the tab comes back. */
    fun refreshAccessibility() {
        viewModelScope.launch { AccessibilityState.refresh(deps.context) }
    }
}
