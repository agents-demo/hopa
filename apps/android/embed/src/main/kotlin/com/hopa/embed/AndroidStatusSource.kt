package com.hopa.embed

import android.content.Context
import com.hopa.capabilities.accessibility.state.AccessibilityState
import com.hopa.runtime.ScreenAccess
import com.hopa.stores.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/** The production status probe: bounded reads, no network, no helper start. */
internal class AndroidStatusSource(
    private val context: Context,
    private val settings: SettingsRepository,
    private val health: HiddenScreenHealth,
    private val localModels: EmbeddedLocalModels,
) : EngineStatusSource {
    override fun model(): ModelState = bounded(ModelState.MISSING) {
        val current = settings.settings.first()
        val keySaved = settings.hasModelKey()
        val key = settings.modelKey()
        ModelStatus.resolve(
            settings = current,
            key = key,
            keySaved = keySaved,
            localModelReady = localModels.activeFile(current.activeModelId) != null,
        )
    }

    override fun screenAccess(): Boolean = bounded(false) {
        val allowed = settings.settings.first().accessibilityAllowed
        val enabled = runCatching { AccessibilityState.isEnabled(context) }.getOrDefault(false)
        ScreenAccess.switchedOn(allowed = allowed, enabled = enabled)
    }

    override fun hiddenScreen(): Boolean = runCatching { health.isRunning() }.getOrDefault(false)

    private fun <T> bounded(fallback: T, block: suspend () -> T): T = runCatching {
        runBlocking {
            withTimeoutOrNull(BOUND_MILLIS) { block() } ?: fallback
        }
    }.getOrDefault(fallback)

    private companion object {
        const val BOUND_MILLIS = 2_000L
    }
}
