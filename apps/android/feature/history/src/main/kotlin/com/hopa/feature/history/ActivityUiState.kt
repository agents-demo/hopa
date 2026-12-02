package com.hopa.feature.history

import com.hopa.contracts.wire.RunRecord

data class ActivityUiState(
    val records: List<RunRecord> = emptyList(),
    val weekActions: Int = 0,
    val weekDone: Int = 0,
    val weekApps: Int = 0,
    val lastGoal: String = "",
    val lastSteps: List<String> = emptyList(),
    val snapshots: List<com.hopa.agent.snapshot.Snapshot> = emptyList(),
    val busy: Boolean = false,
    val ready: Boolean = false,
)
