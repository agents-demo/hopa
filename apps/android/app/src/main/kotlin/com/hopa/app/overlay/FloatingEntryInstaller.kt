package com.hopa.app.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import com.hopa.capabilities.accessibility.overlay.EntryActions
import com.hopa.capabilities.accessibility.overlay.EntryController
import com.hopa.capabilities.accessibility.overlay.FloatingEntryBridge
import com.hopa.capabilities.accessibility.overlay.FloatingEntryWindow
import com.hopa.capabilities.accessibility.overlay.SharedPrefsEntryPersistence
import com.hopa.capabilities.accessibility.state.HopaAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Owns the floating entry button's one window and one controller for the
 * process, and is the source of the "hidden" preference the settings switch
 * reads and writes.
 *
 * [install] registers with [FloatingEntryBridge] at boot and, if the process was
 * started by the accessibility service, attaches at once. Attach is idempotent:
 * a repeated connect with a live window does nothing, so an active run is never
 * reset by a re-delivered connect. Until Task 5 lands the controller gets a
 * [NoopEntryActions]; [OverlayEntryActions] replaces it then.
 */
class FloatingEntryInstaller(
    context: Context,
) {
    private val persistence = SharedPrefsEntryPersistence(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var window: FloatingEntryWindow? = null
    private var hiddenJob: Job? = null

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
        val controller = EntryController(persistence, NoopEntryActions)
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
        val window = FloatingEntryWindow(service, controller, persistence)
        if (window.attach()) {
            this.window = window
        } else {
            // The overlay could not be added (for example no overlay permission):
            // do not mark the window live, so the next connect retries.
            window.detach()
            controller.onServiceConnected(false)
            this.controller = null
            hiddenJob?.cancel()
            hiddenJob = null
        }
    }

    private fun detach() {
        window?.detach()
        window = null
        controller?.onServiceConnected(false)
        controller = null
        hiddenJob?.cancel()
        hiddenJob = null
    }

    /** Until Task 5, the button hands off to nothing; every method is empty. */
    private object NoopEntryActions : EntryActions {
        override fun ask(goal: String) = Unit
        override fun guide(goal: String) = Unit
        override fun guideNext() = Unit
        override fun guideSkip() = Unit
        override fun resolveApproval(allow: Boolean) = Unit
        override fun stop() = Unit
    }
}
