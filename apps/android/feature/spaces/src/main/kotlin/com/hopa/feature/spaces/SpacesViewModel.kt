package com.hopa.feature.spaces

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hopa.spaces.Space
import com.hopa.spaces.SpaceTitle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class SpacesViewModel @Inject constructor(
    private val dependencies: SpacesDependencies,
) : ViewModel() {
    private val _state = MutableStateFlow(SpacesUiState())
    val state: StateFlow<SpacesUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val spaces = withContext(Dispatchers.IO) { dependencies.spaces.list() }
            _state.update { it.copy(spaces = spaces, loading = false) }
        }
    }

    fun create(
        prompt: String,
        existingId: String? = null,
        onCreated: (String) -> Unit,
    ) {
        val clean = prompt.trim()
        if (clean.isBlank() || _state.value.building) return
        _state.update { it.copy(building = true, error = null) }
        viewModelScope.launch {
            try {
                val draft = withContext(Dispatchers.IO) {
                    dependencies.spaceGenerator.generate(clean)
                }
                val existing = existingId?.let {
                    withContext(Dispatchers.IO) { dependencies.spaces.load(it) }
                }
                val now = System.currentTimeMillis()
                val space = Space(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    title = SpaceTitle.fromPrompt(clean),
                    prompt = clean,
                    html = draft.html,
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                    version = (existing?.version ?: 0) + 1,
                )
                withContext(Dispatchers.IO) { dependencies.spaces.save(space) }
                onCreated(space.id)
                refresh()
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        error = error.message?.takeIf(String::isNotBlank)
                            ?: "HOPA couldn't build that Space.",
                    )
                }
            } finally {
                _state.update { it.copy(building = false) }
            }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { dependencies.spaces.delete(id) }
            refresh()
        }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }
}
