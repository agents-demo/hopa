package com.hopa.feature.spaces

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hopa.spaces.Space
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class SpaceRunnerViewModel @Inject constructor(
    dependencies: SpacesDependencies,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val id: String = savedStateHandle.get<String>("id").orEmpty()
    private val version: Int = savedStateHandle.get<Int>("version") ?: 0
    private val _space = MutableStateFlow<Space?>(null)
    private val _error = MutableStateFlow<String?>(null)
    private val _loading = MutableStateFlow(true)

    val space: StateFlow<Space?> = _space.asStateFlow()
    val error: StateFlow<String?> = _error.asStateFlow()
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    init {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                dependencies.spaces.load(id, version.takeIf { it > 0 })
            }
            _space.value = loaded
            _error.value = if (loaded == null) "This Space could not be opened." else null
            _loading.value = false
        }
    }
}
