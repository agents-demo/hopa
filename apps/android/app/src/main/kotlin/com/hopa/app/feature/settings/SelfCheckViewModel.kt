package com.hopa.app.feature.settings

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hopa.app.di.AppContainer
import com.hopa.bridge.session.BridgeClient
import com.hopa.capabilities.accessibility.state.AccessibilityState
import com.hopa.capabilities.accessibility.state.HopaAccessibilityService
import com.hopa.feature.settings.SelfCheckUiState
import com.hopa.inference.choice.ProviderState
import com.hopa.inference.choice.ProviderStateResolver
import com.hopa.stores.CrashLog
import com.hopa.stores.DiagnosticsLog
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Everything the diagnostics screen reads, gathered once per visit.
 *
 * The last turn, StrictMode and the crash line are process-local; the counts and
 * the last crash line come from the stores. A reading that fails is zero/blank,
 * never a crash on the diagnostics screen itself.
 */
@HiltViewModel
class SelfCheckViewModel @Inject constructor(
    private val container: AppContainer,
) : ViewModel() {
    private val _state = MutableStateFlow(SelfCheckUiState())
    val state: StateFlow<SelfCheckUiState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch { _state.value = collect() }
    }

    fun retry() {
        _state.update { it.copy(checking = true) }
        viewModelScope.launch { _state.value = collect() }
    }

    /** Clear the personal state this screen shows, then read the empty state. */
    fun deleteAll() {
        viewModelScope.launch {
            _state.update { it.copy(deleting = true, deleted = false) }
            withContext(Dispatchers.IO) {
                runCatching { container.recorder.clear() }
                runCatching { container.snapshots.clear() }
                runCatching { container.notifications.clear() }
                runCatching { container.comparisons.clear() }
                runCatching { container.grants.clear() }
                runCatching { container.oauth.forgetAll() }
                runCatching { container.recipes.clear() }
                runCatching { container.conversations.deleteAll() }
                runCatching { container.memory.clear() }
                runCatching { container.skills.clear() }
                runCatching { container.usage.clearAll() }
                runCatching { container.pendingApprovals.clearAll() }
                runCatching { container.providerCallBudget.clear() }
                runCatching { container.tokenBudget.clear() }
                runCatching { crashLog().clear() }
                DiagnosticsLog.reset()
            }
            _state.value = collect().copy(deleted = true)
        }
    }

    private suspend fun collect(): SelfCheckUiState = withContext(Dispatchers.IO) {
        val settings = container.settings.settings.first()
        val key = container.settings.modelKey()
        val token = container.settings.bridgeToken()
        val provider = ProviderStateResolver().resolve(settings.provider, settings.endpoint, key)
        val bridgeOk = if (settings.bridgeUrl.isNotBlank() && token.isNotBlank()) {
            runCatching { BridgeClient(settings.bridgeUrl, token).health() }.isSuccess
        } else {
            null
        }
        val diagnostics = DiagnosticsLog.snapshot()
        val budget = runCatching { container.tokenBudget.usage() }.getOrNull()
        return@withContext SelfCheckUiState(
            provider = settings.provider,
            model = provider.label(),
            bridgeUrl = settings.bridgeUrl,
            bridgeOk = bridgeOk,
            accessibilityEnabled = AccessibilityState.isEnabled(container.context),
            accessibilityLive = HopaAccessibilityService.instance != null,
            sessions = runCatching { container.conversations.all().size }.getOrDefault(0),
            records = runCatching { container.recorder.all().size }.getOrDefault(0),
            facts = runCatching { container.memory.all().size }.getOrDefault(0),
            skills = runCatching { container.skills.all().size }.getOrDefault(0),
            snapshots = runCatching { container.snapshots.count() }.getOrDefault(0),
            notifications = runCatching { container.notifications.today().size }.getOrDefault(0),
            comparisons = runCatching { container.comparisons.count() }.getOrDefault(0),
            grants = runCatching { container.grants.list().size }.getOrDefault(0),
            linked = runCatching { container.linkedAccounts.list().size }.getOrDefault(0),
            recipes = runCatching { container.recipes.all().size }.getOrDefault(0),
            tokensToday = budget?.today ?: 0,
            tokensPerTurn = budget?.perTurn ?: 0,
            tokensPerDay = budget?.perDay ?: 0,
            tokenWarning = budget?.warning ?: false,
            lastTurnAt = diagnostics.turnAt,
            lastTurnSource = diagnostics.turnSource,
            lastTurnError = diagnostics.turnError,
            lastTurnMillis = diagnostics.turnMillis,
            lastTurnTokens = diagnostics.turnTokens,
            surface = diagnostics.surface,
            strictCount = diagnostics.strictCount,
            lastStrict = diagnostics.strictDetail,
            crash = runCatching { crashLog().read() }.getOrDefault(""),
            exitInfo = lastExitInfo(),
            checking = false,
        )
    }

    private fun crashLog(): CrashLog = CrashLog(File(container.context.filesDir, "last-crash.txt"))

    private fun lastExitInfo(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return ""
        }
        return readExitInfo()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun readExitInfo(): String {
        val manager = container.context.getSystemService(ActivityManager::class.java)
            ?: return ""
        val reasons = setOf(
            ApplicationExitInfo.REASON_CRASH,
            ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_ANR,
            ApplicationExitInfo.REASON_LOW_MEMORY,
        )
        val info = runCatching {
            manager.getHistoricalProcessExitReasons(container.context.packageName, 0, 8)
                .firstOrNull { it.reason in reasons }
        }.getOrNull() ?: return ""
        val time = DateFormat.getDateTimeInstance().format(Date(info.timestamp))
        return "${reasonLabel(info.reason)} · $time"
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun reasonLabel(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "Crash"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "Low memory"
        else -> "Exit $reason"
    }
}

private fun ProviderState.label(): String = when (this) {
    ProviderState.CLOUD -> "Cloud model"
    ProviderState.LAN -> "LAN model"
    ProviderState.ON_DEVICE -> "Model on this phone"
    ProviderState.DEMO -> "Demo model (no key)"
    ProviderState.NO_MODEL -> "No model"
}
