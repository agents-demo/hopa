package com.hopa.contracts.ports

import com.hopa.contracts.wire.Observation

interface DevicePort {
    suspend fun observe(): Observation

    suspend fun tap(ref: String? = null, x: Int? = null, y: Int? = null)

    /** Two presses at the same point; the accessibility adapter dispatches both strokes. */
    suspend fun doubleTap(ref: String? = null, x: Int? = null, y: Int? = null) {
        tap(ref, x, y)
    }

    /** One press held; the accessibility adapter holds it, adb swipes in place. */
    suspend fun longPress(ref: String? = null, x: Int? = null, y: Int? = null) {
        tap(ref, x, y)
    }

    suspend fun type(text: String, ref: String? = null)

    suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int = 600)

    suspend fun pressBack()

    suspend fun pressHome()

    suspend fun launch(packageName: String)

    suspend fun stop(packageName: String)

    suspend fun foreground(): String

    suspend fun screenshot(): ByteArray?

    /** The most recent captured frame, if it is still cached (for read-after-view). */
    fun lastScreenshot(): ByteArray? = null

    /**
     * A frame captured after the system's one-per-second window has passed,
     * so it cannot be a stale cached frame from before the last action.
     */
    suspend fun screenshotFresh(): ByteArray? = screenshot()

    /**
     * The frame a vision model may see. Null unless the adapter can black out
     * the cards, codes and phone numbers it recognises: a raw screenshot is
     * never a fallback, so an adapter without redaction simply sends no image.
     */
    suspend fun screenshotForVision(): ByteArray? = null

    /** Call a typed function an app publishes (Android 16 AppFunctions). */
    suspend fun appFunction(packageName: String, function: String, parameters: String): String =
        throw UnsupportedOperationException(
            "this device does not offer app functions",
        )

    suspend fun apps(): List<InstalledApp>
}
