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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Owns the floating entry button's one window and one controller for the
 * process, and is the source of the "hidden" preference the settings switch
 * reads and writes.
 *
 * [install] registers with [FloatingEntryBridge] at boot and, if the process was
 * started by the accessibility service, attaches at once. Attach is idempotent:
 * a repeated connect with a live window does nothing, so an active run is never
 * reset by a re-delivered connect. The controller's actions are [OverlayEntryActions],
 * which hand the ask off to a real [OverlayRunner] built from [deps] and the
 * guide off to a real [GuideSession] built from [guideDeps].
 */
class FloatingEntryInstaller(
    context: Context,
    private val deps: () -> OverlayDeps,
    private val guideDeps: () -> GuideDeps,
    /** The one run owner: its busy flag hides the floating icon while HOPA works. */
    private val runGate: RunGate,
    private val skin: EntrySkin = EntrySkin.HOPA,
    private val config: FloatingConfig = FloatingConfig(),
    private val microphone: MicrophonePort? = null,
) {
    private val texts = OverlayTexts.from(context, context.getString(skin.brand))
    private val persistence = SharedPrefsEntryPersistence(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var window: FloatingEntryWindow? = null
    private var hiddenJob: Job? = null
    private var busyJob: Job? = null
    /** A disconnect stopped a run; the next connect says so instead of the icon. */
    private var interruptedRun = false

    var controller: EntryController? = null
        private set

    // Seeded from the persisted flag so the settings switch reads the right
    // value even before the service connects.
    private val _hidden = MutableStateFlow(persistence.hidden())
    val hidden: StateFlow<Boolean> = _hidden.asStateFlow()

    fun install() {
        FloatingEntryBridge.install(
            attach = { service -> attach(service) },
            detach = { detach() },
            ownAppInFront = { inFront -> window?.setOwnAppInFront(inFront) },
        )
        // A process started by the service already has an instance by the time
        // the app's own code runs; attach now instead of waiting for a re-bind.
        HopaAccessibilityService.instance?.let { attach(it) }
    }

    fun setHidden(hidden: Boolean) {
        controller?.let { current -> current.setHidden(hidden) }
            ?: run {
                persistence.saveHidden(hidden)
                _hidden.value = hidden
            }
    }

    private fun attach(service: AccessibilityService?) {
        if (service == null) return
        // A repeated connect with a live window must not reset an active run.
        if (window != null) return
        val overlay = deps()
        val runner = OverlayRunner(scope, overlay, texts, config.approvalTimeoutMillis)
        val session = GuideSession(scope, guideDeps(), texts)
        val controller = EntryController(persistence, OverlayEntryActions(runner, session), texts)
        runner.controller = controller
        session.controller = controller
        this.controller = controller
        // Follow the controller's flag so a hide chosen from the panel reaches
        // the settings switch; cancel the previous collector on a rebuild.
        hiddenJob = scope.launch {
            controller.hidden.collect { current -> _hidden.value = current }
        }
        _hidden.value = controller.hidden.value
        // Connect before attaching so the window renders the icon (not Hidden)
        // and can honestly report whether the view was actually added.
        controller.onServiceConnected(true)
        val window = FloatingEntryWindow(service, controller, persistence, overlay.laneAdvisor, texts, skin, microphone)
        // A reconnect can happen while HOPA's own screen is up (the service
        // restarts with the app), so seed the front check before the first render.
        window.setOwnAppInFront((service as? HopaAccessibilityService)?.ownAppInFront() == true)
        // A reconnect during a run (or a service that starts mid-run) must not
        // put the icon back over the app being driven.
        window.setSuppressed(runGate.state.value.busy)
        if (window.attach()) {
            this.window = window
            // Follow the busy flag, not the overlay's own EntryState: a chat or
            // scenario run never moves the controller out of Icon, yet the icon
            // would sit on top of the target app (Gmail's Send, Maps' tabs).
            busyJob = scope.launch {
                runGate.state
                    .map { it.busy }
                    .distinctUntilChanged()
                    .collect { busy -> window.setSuppressed(busy) }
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
        }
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
    }
}
