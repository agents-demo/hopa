package com.hopa.feature.capabilities

import com.hopa.capabilities.apps.AppFunctionSource
import com.hopa.capabilities.apps.AppSurface
import com.hopa.capabilities.apps.HandoffCapability
import com.hopa.capabilities.display.client.DeclaredFunction

/** One installed app and what HOPA can actually do with it on this phone. */
data class AppCapability(
    val packageName: String,
    val label: String,
    val version: String,
    val system: Boolean,
    val functions: List<DeclaredFunction>,
    val handoffs: List<HandoffCapability>,
    val links: List<String>,
    val surface: AppSurface = AppSurface(),
)

data class AppCapabilitiesUiState(
    val apps: List<AppCapability> = emptyList(),
    val choices: List<RememberedChoice> = emptyList(),
    val loading: Boolean = true,
    val functionsPending: Boolean = false,
    val functionsSource: AppFunctionSource = AppFunctionSource.NONE,
    val functionsReason: String = "",
)

/** A task family and the app the person used for it, with a count. */
data class RememberedChoice(
    val task: String,
    val label: String,
    val packageName: String,
    val count: Int,
)
