package com.hopa.capabilities.accessibility.overlay

/**
 * The tap and long-press decisions for the mascot's touch handler, kept free of
 * Android so a host test owns the drag/tap/hold rule.
 *
 * The caller reads [longPressTimeoutMs] from `ViewConfiguration`, so this stays
 * pure Kotlin and the platform timeout stays in one place.
 */
object EntryGestures {
    /** True only when the press was a quick, stationary tap: no drag, under the hold timeout. */
    fun isTap(dragging: Boolean, pressDurationMs: Long, longPressTimeoutMs: Long): Boolean =
        !dragging && pressDurationMs < longPressTimeoutMs

    /** True only when the press was stationary and held at least the platform timeout. */
    fun isLongPress(dragging: Boolean, pressDurationMs: Long, longPressTimeoutMs: Long): Boolean =
        !dragging && pressDurationMs >= longPressTimeoutMs
}
