package com.hopa.feature.capabilities

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun NotificationsRoute(
    onBack: () -> Unit,
) {
    val viewModel: NotificationsViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.refresh()
    }

    NotificationsScreen(
        state = state,
        onBack = onBack,
        onToggle = viewModel::toggle,
        onClearOne = viewModel::clearOne,
        onClearAll = viewModel::clearAll,
        onRunAction = viewModel::runAction,
    )
}
