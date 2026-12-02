package com.hopa.feature.capabilities

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun ConnectedAppsRoute(
    onBack: () -> Unit,
) {
    val viewModel: ConnectedAppsViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.refresh()
    }

    ConnectedAppsScreen(
        state = state,
        onBack = onBack,
        onSelect = viewModel::select,
        onGrant = viewModel::grant,
        onRevoke = viewModel::revoke,
        onLink = viewModel::link,
        onUnlink = viewModel::unlink,
    )
}
