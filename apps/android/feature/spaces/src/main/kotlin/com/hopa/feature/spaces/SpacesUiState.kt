package com.hopa.feature.spaces

import com.hopa.spaces.SpaceLibrary
import com.hopa.spaces.SpaceKind
import com.hopa.spaces.SpaceSection
import com.hopa.spaces.SpaceStage
import com.hopa.spaces.SpaceSummary
import com.hopa.spaces.SpacesFilter
import com.hopa.spaces.SpacesSort

/** Grid is the default once the library grows; list stays one switch away. */
enum class SpacesLayout { GRID, LIST }

/** The library state; the runner has its own small state. */
data class SpacesUiState(
    val spaces: List<SpaceSummary> = emptyList(),
    val loading: Boolean = true,
    val building: Boolean = false,
    val stage: SpaceStage? = null,
    val error: String? = null,
    val notice: String? = null,
    val query: String = "",
    val filter: SpacesFilter = SpacesFilter.ALL,
    val sort: SpacesSort = SpacesSort.RECENTLY_USED,
    val layout: SpacesLayout = SpacesLayout.GRID,
    val selection: Set<String> = emptySet(),
    /** How many Spaces were just deleted and can still be restored. */
    val undoCount: Int = 0,
) {
    val selecting: Boolean get() = selection.isNotEmpty()

    val matching: List<SpaceSummary>
        get() = SpaceLibrary.visible(spaces, query, filter)

    val sections: List<SpaceSection>
        get() = SpaceLibrary.sections(matching, sort)

    val continueRow: List<SpaceSummary>
        get() {
            if (spaces.size < MIN_FOR_CONTINUE) return emptyList()
            if (query.isNotBlank() || filter != SpacesFilter.ALL) return emptyList()
            return SpaceLibrary.recent(spaces)
        }

    val stale: List<SpaceSummary> get() = SpaceLibrary.stale(spaces)

    val browsing: Boolean get() = query.isNotBlank() || filter != SpacesFilter.ALL

    private companion object {
        /** A rail above four tiles is noise; it only earns its place in a longer library. */
        const val MIN_FOR_CONTINUE = 8
    }
}

/** What the library asks the view model to change. */
sealed interface SpacesEvent {
    data class Query(val text: String) : SpacesEvent
    data class FilterBy(val filter: SpacesFilter) : SpacesEvent
    data class SortBy(val sort: SpacesSort) : SpacesEvent
    data object ToggleLayout : SpacesEvent
    data class Select(val id: String) : SpacesEvent
    data object ClearSelection : SpacesEvent
    data class SetPinned(val ids: Set<String>, val pinned: Boolean) : SpacesEvent
    data class SetKind(val id: String, val kind: SpaceKind) : SpacesEvent
    data class Delete(val ids: Set<String>) : SpacesEvent
    data class ReviewStale(val ids: Set<String>) : SpacesEvent
}
