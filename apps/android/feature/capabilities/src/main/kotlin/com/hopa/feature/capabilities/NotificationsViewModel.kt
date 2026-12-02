package com.hopa.feature.capabilities

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Today's digest and the per-app opt-in list. Nothing here reads a body. */
@HiltViewModel
class NotificationsViewModel @Inject constructor(
    private val deps: CapabilitiesDependencies,
) : ViewModel() {
    private val _state = MutableStateFlow(NotificationsUiState())
    val state: StateFlow<NotificationsUiState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        val installed = withContext(Dispatchers.IO) {
            runCatching { deps.packages.installed() }.getOrDefault(emptyList())
        }
        val allowed = runCatching { deps.settings.settings.first().notificationApps }
            .getOrDefault(emptySet())
        val entries = withContext(Dispatchers.IO) {
            runCatching { deps.notifications.today() }.getOrDefault(emptyList())
        }
        val live: Map<String, List<NotificationAction>> = entries
            .filter { it.key.isNotBlank() }
            .mapNotNull { entry ->
                val actions = deps.notificationActions.actions(entry.key)
                if (actions.isEmpty()) null else entry.key to actions
            }
            .toMap()
        val apps = installed
            .filter {
                it.packageName != deps.context.packageName &&
                    it.label.isNotBlank() &&
                    it.packageName.isNotBlank()
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
            .map { AllowedApp(it.packageName, it.label, it.packageName in allowed) }
        _state.update {
            it.copy(entries = entries, apps = apps, live = live, loading = false)
        }
    }

    fun runAction(entry: com.hopa.stores.DigestEntry, index: Int, text: String?) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { deps.notificationActions.run(entry.key, index, text) }
                    .getOrElse { NotificationActionResult.Failed(it.message.orEmpty()) }
            }
            load()
            val notice = when (result) {
                NotificationActionResult.Done -> ""
                NotificationActionResult.RefusedPayment ->
                    "Payments need approval — open the app to pay."
                NotificationActionResult.NeedsText -> "This action needs a reply."
                is NotificationActionResult.Failed -> result.message
            }
            _state.update { it.copy(notice = notice) }
        }
    }

    fun toggle(packageName: String, allowed: Boolean) {
        viewModelScope.launch {
            deps.settings.update { current ->
                current.copy(
                    notificationApps = if (allowed) {
                        current.notificationApps + packageName
                    } else {
                        current.notificationApps - packageName
                    },
                )
            }
            refresh()
        }
    }

    fun clearOne(postedAt: Long) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { deps.notifications.clearOne(postedAt) }
            }
            refresh()
        }
    }

    fun clearAll() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { deps.notifications.clear() }
            }
            refresh()
        }
    }
}