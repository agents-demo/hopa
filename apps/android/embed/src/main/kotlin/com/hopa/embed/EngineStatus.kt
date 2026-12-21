package com.hopa.embed

/** A synchronous, network-free snapshot of the engine's readiness. */
data class EngineStatus(
    val model: ModelState,
    val screenAccess: Boolean,
    val hiddenScreen: Boolean,
    val busy: Boolean,
)
