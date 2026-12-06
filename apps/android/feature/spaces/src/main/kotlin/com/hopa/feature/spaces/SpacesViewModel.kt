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
        _state.update { it.copy(building = true, error = null, notice = null) }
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
                val outcome = withContext(Dispatchers.IO) { dependencies.spaces.save(space) }
                _state.update {
                    it.copy(
                        notice = outcome.evictedTitle?.let { title ->
                            "Removed “$title” to make room for this Space."
                        },
                    )
                }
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

    fun duplicate(id: String) {
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) { dependencies.spaces.duplicate(id) }
            _state.update {
                it.copy(
                    notice = outcome?.evictedTitle?.let { title ->
                        "Removed “$title” to make room for the copy."
                    },
                )
            }
            refresh()
        }
    }

    fun history(id: String, onResult: (List<com.hopa.spaces.SpaceVersion>) -> Unit) {
        viewModelScope.launch {
            val versions = withContext(Dispatchers.IO) { dependencies.spaces.history(id) }
            onResult(versions)
        }
    }

    fun restore(id: String, version: Int, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { dependencies.spaces.restore(id, version) }
            if (ok) refresh()
            onDone(ok)
        }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    fun clearNotice() {
        _state.update { it.copy(notice = null) }
    }
}
