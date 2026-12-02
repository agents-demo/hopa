package com.hopa.capabilities.apps

/** One Android hand-off an app answers, as declared in its manifest. */
data class HandoffCapability(
    val label: String,
    val action: String,
)
