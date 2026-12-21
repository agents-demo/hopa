package com.hopa.embed.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import com.hopa.capabilities.accessibility.overlay.EntryController
import com.hopa.capabilities.accessibility.overlay.EntrySkin
import com.hopa.capabilities.accessibility.overlay.FloatingEntryBridge
import com.hopa.capabilities.accessibility.overlay.FloatingEntryWindow
import com.hopa.capabilities.accessibility.overlay.MicrophonePort
import com.hopa.capabilities.accessibility.overlay.OverlayTexts
import com.hopa.capabilities.accessibility.overlay.SharedPrefsEntryPersistence
import com.hopa.capabilities.accessibility.state.HopaAccessibilityService
import com.hopa.runtime.RunGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Owns the floating entry button's one window and one controller for the
 * process, and owns the `enabled` preference (Close turns it off; turning it on
 * clears HOPA's `hidden` flag).
 *
 * [install] registers with [FloatingEntryBridge] at boot and, if the process was
 * started by the accessibility service, attaches at once. Attach is idempotent:
 * a repeated connect with a live window does nothing, so an active run is never
 * reset by a re-delivered connect.
 */
class FloatingEntryInstaller(
    private val context: Context,
    private val deps: () -> OverlayDeps,
    private val guideDeps: () -> GuideDeps,
    /**
     * The one run owner: its busy flag hides the floating icon over the app
     * being driven while HOPA works, but leaves it reachable over Home.
     */
    private val runGate: RunGate,
    private val skin: EntrySkin = EntrySkin.HOPA,
    private val config: FloatingConfig = FloatingConfig(),
    private val microphone: MicrophonePort? = null,
    private val stateListener: () -> Unit = {},
    private val hostInFront: () -> Boolean = {
        HopaAccessibilityService.instance?.ownAppInFront() == true
    },
    private val serviceConnected: () -> Boolean = {
        HopaAccessibilityService.instance != null
    },
    private val foregroundPackage: () -> String = {
        HopaAccessibilityService.foregroundPackage()
    },
    private val homePackage: () -> String = { "" },
) {
    private val enabledPrefs = context.applicationContext
        .getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
    private val _enabled = MutableStateFlow(
        enabledPrefs.getBoolean(KEY_ENABLED, config.defaultEnabled),
    )
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val texts = OverlayTexts.from(context, context.getString(skin.brand))
    private val persistence = SharedPrefsEntryPersistence(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var window: FloatingEntryWindow? = null
    private var hiddenJob: Job? = null
    private var busyJob: Job? = null
    private var stateJob: Job? = null
    /** A disconnect stopped a run; the next connect says so instead of the icon. */
    private var interruptedRun = false
    private var installed = false
    private var syncingHidden = false
    private var iconSuppressed = false

    var controller: EntryController? = null
        private set

    // Seeded from the persisted flag so the settings switch reads the right
    // value even before the service connects.
    private val _hidden = MutableStateFlow(persistence.hidden())
    val hidden: StateFlow<Boolean> = _hidden.asStateFlow()

    init {
        if (!enabledPrefs.contains(KEY_ENABLED)) {
            enabledPrefs.edit().putBoolean(KEY_ENABLED, config.defaultEnabled).apply()
        }
    }

    val isEnabled: Boolean get() = _enabled.value

    val isHidden: Boolean get() = _hidden.value

    val isAttached: Boolean get() = window != null

    internal val isIconSuppressed: Boolean get() = iconSuppressed

    val isRunning: Boolean get() = controller?.running == true

    val hiddenState: StateFlow<Boolean> get() = _hidden

    fun install() {
        if (installed) return
        installed = true
        FloatingEntryBridge.install(
            attach = { service -> attach(service) },
            detach = { detach() },
            ownAppInFront = { inFront ->
                window?.setOwnAppInFront(inFront)
                // Moving between Home and another app changes the foreground
                // package, so busy suppression has to be recomputed too.
                applySuppression()
            },
        )
        // A process started by the service already has an instance by the time
        // the app's own code runs; attach now instead of waiting for a re-bind.
        HopaAccessibilityService.instance?.let { attach(it) }
    }

    /** The user's switch: false hides Beebou and stops a running task. */
    fun setEnabled(enabled: Boolean) {
        val changed = _enabled.value != enabled
        enabledPrefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        _enabled.value = enabled
        syncingHidden = true
        try {
            if (enabled) {
                val controller = controller
                if (controller != null) {
                    controller.setHidden(false)
                    _hidden.value = controller.hidden.value
                } else {
                    persistence.saveHidden(false)
                    _hidden.value = false
                }
            } else {
                val controller = controller
                if (controller != null) {
                    controller.setHidden(true)
                    _hidden.value = controller.hidden.value
                } else {
                    persistence.saveHidden(true)
                    _hidden.value = true
                }
            }
        } finally {
            syncingHidden = false
        }
        if (changed) notifyChanged()
    }

    fun setHidden(hidden: Boolean) {
        controller?.let { current -> current.setHidden(hidden) }
            ?: run {
                persistence.saveHidden(hidden)
                _hidden.value = hidden
            }
        notifyChanged()
    }

    fun status(microphone: MicState): FloatingStatus {
        val connected = serviceConnected()
        return FloatingStatus(
            enabled = _enabled.value,
            serviceConnected = connected,
            shown = _enabled.value && !_hidden.value && connected && window != null,
            running = controller?.running == true,
            microphone = microphone,
        )
    }

    fun summon(mode: SummonMode): SummonResult {
        if (!serviceConnected()) return SummonResult.NO_SCREEN_ACCESS
        if (hostInFront()) return SummonResult.HOST_IN_FRONT
        val controller = controller ?: return SummonResult.NO_SCREEN_ACCESS
        when (mode) {
            SummonMode.TALK -> controller.onSummonedVoice()
            SummonMode.MENU -> controller.onSummonedMenu()
        }
        notifyChanged()
        return SummonResult.SHOWN
    }

    private fun onCloseChosen() {
        if (syncingHidden) return
        enabledPrefs.edit().putBoolean(KEY_ENABLED, false).apply()
        _enabled.value = false
        notifyChanged()
    }

    private fun attach(service: AccessibilityService?) {
        if (service == null) return
        // A repeated connect with a live window must not reset an active run.
        if (window != null) return
        val overlay = deps()
        val runner = OverlayRunner(scope, overlay, texts, config.approvalTimeoutMillis)
        val session = GuideSession(scope, guideDeps(), texts)
        val controller = EntryController(
            persistence,
            OverlayEntryActions(runner, session),
            texts,
            openModelSettings = { runner.openModelSettings() },
            guideAvailable = { overlay.router?.guideAvailable() ?: true },
            onHidden = { onCloseChosen() },
        )
        runner.controller = controller
        session.controller = controller
        this.controller = controller
        // Follow the controller's flag so a hide chosen from the panel reaches
        // the settings switch; cancel the previous collector on a rebuild.
        hiddenJob = scope.launch {
            controller.hidden.collect { current ->
                _hidden.value = current
                notifyChanged()
            }
        }
        _hidden.value = controller.hidden.value
        // Connect before attaching so the window renders the icon (not Hidden)
        // and can honestly report whether the view was actually added.
        controller.onServiceConnected(true)
        if (!_enabled.value) {
            val wasSyncing = syncingHidden
            syncingHidden = true
            try {
                controller.setHidden(true)
            } finally {
                syncingHidden = wasSyncing
            }
            _hidden.value = controller.hidden.value
        }
        val window = FloatingEntryWindow(
            service,
            controller,
            persistence,
            overlay.laneAdvisor,
            texts,
            skin,
            microphone,
        )
        // A reconnect can happen while HOPA's own screen is up (the service
        // restarts with the app), so seed the front check before the first render.
        window.setOwnAppInFront((service as? HopaAccessibilityService)?.ownAppInFront() == true)
        // A reconnect during a run (or a service that starts mid-run) must not
        // put the icon back over the app being driven, but Home stays tappable.
        applySuppression(window)
        if (window.attach()) {
            this.window = window
            // Follow the busy flag, not the overlay's own EntryState: a chat or
            // scenario run never moves the controller out of Icon, yet the icon
            // would sit on top of the target app (Gmail's Send, Maps' tabs).
            busyJob = scope.launch {
                combine(
                    runGate.state.map { it.busy },
                    runGate.working,
                ) { busy, working -> busy || working }
                    .distinctUntilChanged()
                    .collect { applySuppression(window) }
            }
            stateJob = scope.launch {
                controller.state.collect { notifyChanged() }
            }
            // A reconnect stops a live run because the screen can no longer be
            // read. Say so on the rebuilt card; dropping to the icon in silence
            // looks like HOPA forgot what the person was doing.
            if (interruptedRun) {
                interruptedRun = false
                controller.onResult(texts.screenReset)
            }
        } else {
            // The overlay could not be added (for example no overlay permission):
            // do not mark the window live, so the next connect retries.
            window.detach()
            controller.onServiceConnected(false)
            this.controller = null
            hiddenJob?.cancel()
            hiddenJob = null
            busyJob?.cancel()
            busyJob = null
            stateJob?.cancel()
            stateJob = null
        }
        notifyChanged()
    }

    private fun applySuppression(target: FloatingEntryWindow? = window) {
        val foreground = foregroundPackage()
        val working = runGate.state.value.busy || runGate.working.value
        val suppressed = working &&
            foreground.isNotBlank() &&
            foreground != homePackage()
        iconSuppressed = suppressed
        target?.setSuppressed(suppressed)
    }

    private fun detach() {
        // Read the state before the disconnect below stops the run and clears
        // it; only a run in flight earns the "screen access was reset" card.
        if (controller?.running == true) {
            interruptedRun = true
        }
        window?.detach()
        window = null
        controller?.onServiceConnected(false)
        controller = null
        hiddenJob?.cancel()
        hiddenJob = null
        busyJob?.cancel()
        busyJob = null
        stateJob?.cancel()
        stateJob = null
        notifyChanged()
    }

    private fun notifyChanged() {
        runCatching { stateListener() }
    }

    private companion object {
        const val PREFS_FILE = "floating_entry"
        const val KEY_ENABLED = "enabled"
    }
}
