package com.hopa.feature.capabilities

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Grants the person gave, and the one being granted from this screen. */
@HiltViewModel
class ConnectedAppsViewModel @Inject constructor(
    private val deps: CapabilitiesDependencies,
) : ViewModel() {
    private val _state = MutableStateFlow(ConnectedAppsUiState())
    val state: StateFlow<ConnectedAppsUiState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            val installed = withContext(Dispatchers.IO) {
                runCatching { deps.packages.installed() }.getOrDefault(emptyList())
            }
            val labels = installed.associate { it.packageName to it.label }
            val now = System.currentTimeMillis()
            val grants = withContext(Dispatchers.IO) {
                runCatching { deps.grants.list() }.getOrDefault(emptyList())
            }.map { grant ->
                    GrantRow(
                        app = grant.app,
                        label = labels[grant.app] ?: grant.app,
                        scopes = grant.scopes,
                        grantedAt = grant.grantedAt,
                        revoked = !grant.active(now),
                    )
                }
            val apps = installed
                .filter {
                    it.packageName != deps.context.packageName &&
                        it.label.isNotBlank() &&
                        it.packageName.isNotBlank()
                }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase() }
                .map { AppChoice(it.packageName, it.label) }
            val providers = withContext(Dispatchers.IO) {
                runCatching { deps.oauthProviders.all() }.getOrDefault(emptyList())
            }
            val linked = withContext(Dispatchers.IO) {
                runCatching { deps.linkedAccounts.list() }.getOrDefault(emptyList())
            }
            val usage = withContext(Dispatchers.IO) {
                providers.associate { provider ->
                    val used = deps.providerCallBudget.usage(provider.id)
                    provider.id to ProviderUsageRow(
                        today = used.today,
                        perDay = used.perDay,
                        turn = used.turn,
                        perTurn = used.perTurn,
                    )
                }
            }
            _state.update {
                it.copy(
                    grants = grants,
                    apps = apps,
                    providers = providers,
                    linked = linked,
                    usage = usage,
                    loading = false,
                )
            }
        }
    }

    fun select(packageName: String) {
        _state.update { it.copy(selected = packageName) }
    }

    fun grant() {
        val app = _state.value.selected
        if (app.isBlank()) {
            return
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { deps.grants.grant(app, listOf(ACT)) }
            }
            refresh()
        }
    }

    fun revoke(app: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { deps.grants.revoke(app) }
            }
            refresh()
        }
    }

    /** Opens the provider's page; the redirect comes back to MainActivity. */
    fun link(providerId: String) {
        val url = deps.oauthLink.start(providerId) ?: return
        runCatching {
            deps.context.startActivity(
                android.content.Intent(
                    android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse(url),
                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    fun unlink(providerId: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { deps.oauthLink.unlink(providerId) }
            }
            refresh()
        }
    }

    private companion object {
        const val ACT = "act"
    }
}
