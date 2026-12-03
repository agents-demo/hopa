package com.hopa.feature.capabilities

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hopa.capabilities.apps.AppIntentCatalog
import com.hopa.capabilities.apps.AppSurface
import com.hopa.capabilities.apps.AppSurfaceCatalog
import com.hopa.catalog.routing.AppLinks
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Reads every installed app, the typed actions it declares, and its known links. */
@HiltViewModel
class AppCapabilitiesViewModel @Inject constructor(
    private val deps: CapabilitiesDependencies,
) : ViewModel() {
    private val _state = MutableStateFlow(AppCapabilitiesUiState())
    val state: StateFlow<AppCapabilitiesUiState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            val installed = withContext(Dispatchers.IO) {
                runCatching { deps.packages.installed() }.getOrDefault(emptyList())
            }
            val packages = installed.map { it.packageName }.toSet()
            val handoffs = withContext(Dispatchers.IO) {
                runCatching { AppIntentCatalog.supported(deps.context, packages) }
                    .getOrDefault(emptyMap())
            }
            val base = installed.map { app ->
                AppCapability(
                    packageName = app.packageName,
                    label = app.label,
                    version = app.version,
                    system = app.system,
                    functions = emptyList(),
                    handoffs = handoffs[app.packageName].orEmpty(),
                    links = AppLinks.linksFor(app.packageName),
                )
            }
            val labels = installed.associate { it.packageName to it.label }
            val choices = runCatching { deps.usage.all() }.getOrDefault(emptyList())
                .map { choice ->
                    RememberedChoice(
                        task = choice.task,
                        label = labels[choice.packageName] ?: choice.packageName,
                        packageName = choice.packageName,
                        count = choice.count,
                    )
                }
            // Show the apps before the typed catalogue and the manifest surface:
            // both are slower, and an empty list must not look like "no apps".
            _state.update {
                it.copy(apps = base, choices = choices, loading = false, functionsPending = true)
            }
            val surfaces = withContext(Dispatchers.IO) {
                runCatching { AppSurfaceCatalog.read(deps.context, packages) }
                    .getOrDefault(emptyMap())
            }
            val functions = withContext(Dispatchers.IO) {
                runCatching { deps.appFunctions.snapshot() }.getOrNull()
            }
            val detailed = base.map { app ->
                app.copy(
                    functions = functions?.functions?.get(app.packageName).orEmpty(),
                    surface = surfaces[app.packageName] ?: AppSurface(),
                )
            }
            _state.update {
                it.copy(
                    apps = detailed,
                    functionsPending = false,
                    functionsSource = functions?.source
                        ?: com.hopa.capabilities.apps.AppFunctionSource.NONE,
                    functionsReason = functions?.reason.orEmpty(),
                )
            }
        }
    }

    /** Open the app itself; opening is navigation, not a typed result. */
    fun openApp(packageName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { deps.packages.launch(packageName) }
        }
    }

    /** Forget one task's choice. */
    fun clearChoice(task: String) {
        viewModelScope.launch {
            runCatching { deps.usage.clear(task) }
            refreshChoices()
        }
    }

    /** Forget every remembered choice. */
    fun clearChoices() {
        viewModelScope.launch {
            runCatching { deps.usage.clearAll() }
            refreshChoices()
        }
    }

    private suspend fun refreshChoices() {
        val labels = _state.value.apps.associate { it.packageName to it.label }
        val choices = runCatching { deps.usage.all() }.getOrDefault(emptyList())
            .map { choice ->
                RememberedChoice(
                    task = choice.task,
                    label = labels[choice.packageName] ?: choice.packageName,
                    packageName = choice.packageName,
                    count = choice.count,
                )
            }
        _state.update { it.copy(choices = choices) }
    }
}
