package com.hopa.feature.capabilities

import com.hopa.contracts.turn.ComparisonRow

data class ComparisonUiState(
    val rows: List<ComparisonRow> = emptyList(),
    val createdAt: Long = 0,
    val loading: Boolean = true,
)
