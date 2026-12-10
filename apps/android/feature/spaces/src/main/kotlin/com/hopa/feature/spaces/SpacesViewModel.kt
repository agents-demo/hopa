package com.hopa.feature.spaces

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hopa.spaces.Space
import com.hopa.spaces.SpaceGlyph
import com.hopa.spaces.SpaceKind
import com.hopa.spaces.SpaceLibrary
import com.hopa.spaces.SpaceStage
import com.hopa.spaces.SpaceSummary
import com.hopa.spaces.SpaceTitle
import com.hopa.spaces.SpaceVersion
import com.hopa.spaces.SpacesFilter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class SpacesViewModel @Inject constructor(
    private val dependencies: SpacesDependencies,
) : ViewModel() {
    private val _state = MutableStateFlow(SpacesUiState())
    val state: StateFlow<SpacesUiState> = _state.asStateFlow()
    private var buildJob: Job? = null
    private var undoStack: List<Space> = emptyList()
    private var undoJob: Job? = null

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val spaces = withContext(Dispatchers.IO) { dependencies.spaces.list() }
            _state.update { current ->
                val ids = spaces.mapTo(HashSet()) { it.id }
                current.copy(
                    spaces = spaces,
                    loading = false,
                    selection = current.selection.filterTo(HashSet()) { it in ids },
                )
            }
        }
    }

    /** One entry point for everything the library's own controls change. */
    fun onEvent(event: SpacesEvent) {
        when (event) {
            is SpacesEvent.Query -> _state.update { it.copy(query = event.text) }
            is SpacesEvent.FilterBy -> _state.update {
                it.copy(filter = event.filter, selection = emptySet())
            }
            is SpacesEvent.SortBy -> _state.update { it.copy(sort = event.sort) }
            SpacesEvent.ToggleLayout -> _state.update {
                it.copy(
                    layout = if (it.layout == SpacesLayout.GRID) {
                        SpacesLayout.LIST
                    } else {
                        SpacesLayout.GRID
                    },
                )
            }
            is SpacesEvent.Select -> _state.update { current ->
                val next = current.selection.toMutableSet()
                if (!next.add(event.id)) next.remove(event.id)
                current.copy(selection = next)
            }
            SpacesEvent.ClearSelection -> _state.update { it.copy(selection = emptySet()) }
            is SpacesEvent.SetPinned -> setPinned(event.ids, event.pinned)
            is SpacesEvent.SetKind -> setKind(event.id, event.kind)
            is SpacesEvent.Delete -> delete(event.ids)
            is SpacesEvent.ReviewStale -> _state.update {
                it.copy(selection = event.ids)
            }
        }
    }

    fun create(
        prompt: String,
        existingId: String? = null,
        intent: SpaceKind? = null,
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
                    dependencies.spaceGenerator.generate(clean, intent) { stage ->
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
                    kind = intent ?: existing?.kind ?: SpaceKind.of(title, clean, draft.html),
                    kindManual = intent != null || existing?.kindManual == true,
                    pinned = existing?.pinned ?: false,
                    lastOpenedAt = existing?.lastOpenedAt,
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
                _state.update { it.copy(error = buildError(error)) }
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

    /** Model errors are technical; the sheet needs a sentence a person can act on. */
    private fun buildError(error: Exception): String = when {
        error is IllegalArgumentException ->
            error.message ?: "HOPA couldn't finish that Space."

        error is SocketTimeoutException ->
            "The model took too long to answer. Try again, or describe something smaller."

        error is UnknownHostException ->
            "Can't reach the model. Check your connection and try again."

        error is IOException -> error.message
            ?.takeIf { it.isNotBlank() }
            ?.let { "The model didn't answer: $it" }
            ?: "The model didn't answer. Try again."

        else -> error.message?.takeIf(String::isNotBlank)
            ?: "HOPA couldn't build that Space."
    }

    /** Opening a Space feeds the "Continue" row and the Recently used order. */
    fun markOpened(id: String) {
        val now = System.currentTimeMillis()
        _state.update { current ->
            current.copy(
                spaces = current.spaces.map {
                    if (it.id == id) it.copy(lastOpenedAt = now) else it
                },
            )
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { dependencies.spaces.markOpened(id, now) }
        }
    }

    fun delete(id: String) = delete(setOf(id))

    private fun delete(ids: Set<String>) {
        if (ids.isEmpty()) return
        _state.update { it.copy(selection = emptySet()) }
        viewModelScope.launch {
            val removed = withContext(Dispatchers.IO) {
                ids.mapNotNull { dependencies.spaces.load(it) }
            }
            withContext(Dispatchers.IO) { ids.forEach(dependencies.spaces::delete) }
            undoStack = removed
            _state.update { it.copy(undoCount = removed.size) }
            undoJob?.cancel()
            undoJob = viewModelScope.launch {
                delay(UNDO_MILLIS)
                undoStack = emptyList()
                _state.update { it.copy(undoCount = 0) }
            }
            refresh()
        }
    }

    /** Puts back what the last delete removed, with the same ids and versions. */
    fun undoDelete() {
        val restore = undoStack
        if (restore.isEmpty()) return
        undoStack = emptyList()
        undoJob?.cancel()
        _state.update { it.copy(undoCount = 0) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { restore.forEach { dependencies.spaces.save(it) } }
            refresh()
        }
    }

    fun rename(id: String, title: String) {
        val clean = title.trim()
        if (clean.isBlank()) return
        _state.update { current ->
            current.copy(
                spaces = current.spaces.map { if (it.id == id) it.copy(title = clean) else it },
            )
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { dependencies.spaces.rename(id, clean) }
            refresh()
        }
    }

    fun setPinned(ids: Set<String>, pinned: Boolean) {
        if (ids.isEmpty()) return
        val message = if (pinned) {
            "Pinned. Pinned Spaces stay at the top and survive the 50-Space cap."
        } else {
            null
        }
        _state.update { current ->
            current.copy(
                spaces = current.spaces.map {
                    if (it.id in ids) it.copy(pinned = pinned) else it
                },
                selection = emptySet(),
                notice = message,
            )
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                ids.forEach { dependencies.spaces.setPinned(it, pinned) }
            }
            refresh()
        }
    }

    fun setKind(id: String, kind: SpaceKind) {
        _state.update { current ->
            current.copy(
                spaces = current.spaces.map { if (it.id == id) it.copy(kind = kind) else it },
                selection = emptySet(),
                notice = "Moved to ${if (kind == SpaceKind.GAME) "Games" else "Tools"}.",
            )
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { dependencies.spaces.setKind(id, kind) }
            refresh()
        }
    }

    fun duplicate(id: String) {        viewModelScope.launch {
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

    fun history(id: String, onResult: (List<SpaceVersion>) -> Unit) {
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

    fun find(id: String): SpaceSummary? = _state.value.spaces.firstOrNull { it.id == id }

    /** The chips show how many Spaces each one would reveal. */
    fun count(filter: SpacesFilter): Int = SpaceLibrary.count(_state.value.spaces, filter)

    private companion object {
        /** Matches the snackbar's own Long duration so Undo never is a dead tap. */
        const val UNDO_MILLIS = 10_000L
    }
}
