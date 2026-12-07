package com.hopa.feature.history

import com.hopa.data.database.entity.DecisionTrailEntity
import com.hopa.data.database.entity.RunHistoryEntity

/** Finished turns, filtered by the surface they ran on. */
data class HistoryUiState(
    val rows: List<RunHistoryEntity> = emptyList(),
    val filter: String = "",
    /** How many decisions each run noted, by run id; a run without any shows no section. */
    val decisionCounts: Map<String, Int> = emptyMap(),
    /** The runs whose "Decisions taken" section is open, with their entries. */
    val openDecisions: Map<String, List<DecisionTrailEntity>> = emptyMap(),
)
