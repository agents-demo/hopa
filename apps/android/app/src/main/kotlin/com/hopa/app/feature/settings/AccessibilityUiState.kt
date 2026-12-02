package com.hopa.app.feature.settings

/** The accessibility page: whether the switch is on, which build this is, and the floating button. */
data class AccessibilityUiState(
    val allowed: Boolean = true,
    val installedAt: String = "",
    /** True when the floating button is hidden; the switch shows the inverse. */
    val floatingHidden: Boolean = false,
)
