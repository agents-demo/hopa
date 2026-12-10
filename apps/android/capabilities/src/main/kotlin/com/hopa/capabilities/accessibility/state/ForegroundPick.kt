package com.hopa.capabilities.accessibility.state

/**
 * Picks the app in front from the accessibility window list.
 *
 * `rootInActiveWindow` follows focus, and HOPA's own card is focusable, so a run
 * started from the card used to read HOPA as the app in front. The application
 * window behind the card is the honest answer: overlays, the input method and
 * HOPA's own windows are skipped.
 */
object ForegroundPick {
    data class Window(
        val packageName: String,
        val application: Boolean,
        val active: Boolean,
        val own: Boolean,
    )

    fun choose(windows: List<Window>): String {
        val apps = windows.filter {
            it.application && it.packageName.isNotBlank() && !it.own
        }
        return apps.firstOrNull { it.active }?.packageName
            ?: apps.firstOrNull()?.packageName
            ?: ""
    }

    /**
     * True when HOPA's own activity is the app in front. The floating icon is
     * drawn by HOPA, so over HOPA's own screen it only covers content the app
     * already shows; the overlay window is not an application window and does
     * not count, so HOPA behind a floating card still reads as "not in front".
     */
    fun ownAppActive(windows: List<Window>): Boolean =
        windows.any { it.own && it.application && it.active }
}
