package com.hopa.capabilities.accessibility.overlay

import android.accessibilityservice.AccessibilityService

/**
 * The one seam between the accessibility service and the app's installer.
 *
 * The service pushes connect/disconnect; the installer registers the two
 * callbacks at boot. This object lives in the capabilities module so the service
 * can call it without importing app code, and the installer can listen without
 * knowing anything about the service beyond the [AccessibilityService] handle it
 * is handed. The service passes `this`; a JVM test passes `null`.
 */
object FloatingEntryBridge {
    @Volatile
    private var attachHandler: ((AccessibilityService?) -> Unit)? = null

    @Volatile
    private var detachHandler: (() -> Unit)? = null

    fun install(attach: (AccessibilityService?) -> Unit, detach: () -> Unit) {
        attachHandler = attach
        detachHandler = detach
    }

    fun serviceConnected(service: AccessibilityService?) {
        attachHandler?.invoke(service)
    }

    fun serviceDisconnected() {
        detachHandler?.invoke()
    }
}
