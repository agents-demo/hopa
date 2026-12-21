package com.hopa.embed.overlay

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import com.hopa.capabilities.accessibility.overlay.EntrySkin
import com.hopa.capabilities.accessibility.overlay.MicrophonePort
import com.hopa.capabilities.accessibility.state.HopaAccessibilityService
import com.hopa.embed.AndroidEngineRuntime
import com.hopa.embed.ModelState

/**
 * The floating entry facade on the embeddable HOPA engine (contract
 * `floating-entry-facade.md`). One instance per process, returned by
 * `HopaEngine.floatingEntry()`.
 */
class FloatingEntry internal constructor(
    private val runtime: AndroidEngineRuntime?,
    private val store: FloatingChatStore,
) {
    private val lock = Any()
    private var installer: FloatingEntryInstaller? = null
    private var config: FloatingConfig? = null
    private var ports: FloatingEntryPorts? = null
    private var installed = false
    private var micDenied = false

    /** Once per process, from Application.onCreate. Idempotent. */
    fun install(skin: FloatingSkin, config: FloatingConfig, ports: FloatingEntryPorts) {
        synchronized(lock) {
            if (installed) return
            val runtime = runtime ?: return
            installed = true
            this.config = config
            this.ports = ports
            val context = runtime.context
            val router = EngineRouter(
                route = { ports.agentRoute() },
                hopaReady = {
                    runtime.statusSource.model() == ModelState.READY &&
                        runtime.statusSource.screenAccess()
                },
                hostAnswer = { ports.hostAnswer },
            )
            val screenReader = ScreenTextReader { AndroidScreenTextSource.read() }
            val overlayDeps = OverlayDeps.from(runtime, ports, store, router, screenReader)
            val guideDeps = GuideDeps.from(runtime, store)
            val microphone = MicrophonePort { callback ->
                ports.requestMicrophone { granted ->
                    micDenied = !granted
                    callback(granted)
                    notifyPorts()
                }
            }
            val entryInstaller = FloatingEntryInstaller(
                context = context,
                deps = { overlayDeps },
                guideDeps = { guideDeps },
                runGate = runtime.runGate,
                skin = skin.toEntrySkin(),
                config = config,
                microphone = microphone,
                stateListener = { notifyPorts() },
                homePackage = { overlayDeps.homePackage() },
            )
            this.installer = entryInstaller
            entryInstaller.install()
            notifyPorts()
        }
    }

    /** The user's switch. false hides Beebou and stops a running overlay task. */
    fun setEnabled(enabled: Boolean) {
        synchronized(lock) { installer?.setEnabled(enabled) }
        notifyPorts()
    }

    fun status(): FloatingStatus {
        val current = installer
        if (current == null) {
            return FloatingStatus(
                enabled = config?.defaultEnabled ?: false,
                serviceConnected = HopaAccessibilityService.instance != null,
                shown = false,
                running = false,
                microphone = currentMicState(),
            )
        }
        return current.status(currentMicState())
    }

    /** Every finished run not yet appended by the host, oldest first. */
    fun pendingRuns(): List<FloatingRunSummary> = store.pendingRuns()

    /** All runs kept (for Recent runs), newest first, at most [limit]. */
    @JvmOverloads
    fun recentRuns(limit: Int = 20): List<FloatingRunSummary> = store.recentRuns(limit)

    fun readRun(runId: String): FloatingRun? = store.readRun(runId)

    fun markAppended(runIds: List<String>) {
        store.markAppended(runIds)
    }

    /** Opens the overlay over the app in front (FR-613). */
    fun summon(mode: SummonMode): SummonResult =
        installer?.summon(mode) ?: SummonResult.NO_SCREEN_ACCESS

    private fun currentMicState(): MicState {
        val context = runtime?.context ?: return if (micDenied) MicState.DENIED else MicState.NOT_ASKED
        val granted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        return when {
            granted -> MicState.GRANTED
            micDenied -> MicState.DENIED
            else -> MicState.NOT_ASKED
        }
    }

    private fun notifyPorts() {
        val currentPorts = ports ?: return
        val current = status()
        runCatching { currentPorts.onStateChanged(current) }
    }

    private fun FloatingSkin.toEntrySkin(): EntrySkin = EntrySkin(
        mascot = mascot,
        mascotWorking = if (mascotWorking == 0) mascot else mascotWorking,
        brand = brand,
        accent = accent,
        openChatLabel = openChatLabel.takeIf { it != 0 },
    )
}
