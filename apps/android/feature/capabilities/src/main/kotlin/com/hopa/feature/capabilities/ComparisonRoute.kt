package com.hopa.feature.capabilities

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun ComparisonRoute(
    onBack: () -> Unit,
) {
    val viewModel: ComparisonViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.refresh()
    }

    ComparisonScreen(
        state = state,
        onBack = onBack,
        onClear = viewModel::clear,
    )
}
