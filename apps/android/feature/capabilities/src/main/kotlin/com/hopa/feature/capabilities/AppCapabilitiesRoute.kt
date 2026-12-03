package com.hopa.feature.capabilities

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun AppCapabilitiesRoute(
    onBack: () -> Unit,
) {
    val viewModel: AppCapabilitiesViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.refresh()
    }

    AppCapabilitiesScreen(
        state = state,
        onBack = onBack,
        onOpenApp = viewModel::openApp,
        onClearChoice = viewModel::clearChoice,
        onClearChoices = viewModel::clearChoices,
    )
}
