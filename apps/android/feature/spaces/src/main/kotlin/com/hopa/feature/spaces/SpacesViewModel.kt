package com.hopa.feature.spaces

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hopa.spaces.Space
import com.hopa.spaces.SpaceGlyph
import com.hopa.spaces.SpaceStage
import com.hopa.spaces.SpaceTitle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    private var buildJob: Job? = null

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
        _state.update {
            it.copy(building = true, stage = SpaceStage.GENERATING, error = null, notice = null)
        }
        buildJob = viewModelScope.launch {
            try {
                val draft = withContext(Dispatchers.IO) {
                    dependencies.spaceGenerator.generate(clean) { stage ->
                        _state.update { it.copy(stage = stage) }
                    }
                }
                val existing = existingId?.let {
                    withContext(Dispatchers.IO) { dependencies.spaces.load(it) }
                }
                val now = System.currentTimeMillis()
                val title = draft.title.ifBlank { SpaceTitle.fromPrompt(clean) }
                val space = Space(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    title = title,
                    prompt = clean,
                    html = draft.html,
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                    version = (existing?.version ?: 0) + 1,
                    glyph = SpaceGlyph.of(title, clean),
                )
                _state.update { it.copy(stage = SpaceStage.SAVING) }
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
            } catch (error: CancellationException) {
                _state.update { it.copy(error = "Build cancelled.") }
                throw error
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        error = error.message?.takeIf(String::isNotBlank)
                            ?: "HOPA couldn't build that Space.",
                    )
                }
            } finally {
                buildJob = null
                _state.update { it.copy(building = false, stage = null) }
            }
        }
    }

    fun cancelBuild() {
        buildJob?.cancel()
        buildJob = null
        _state.update { it.copy(building = false, stage = null, error = "Build cancelled.") }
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
