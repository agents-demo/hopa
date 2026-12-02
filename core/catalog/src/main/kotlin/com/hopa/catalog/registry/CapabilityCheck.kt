package com.hopa.catalog.registry

/** Whether the registry will let the action run, and why not when it will not. */
data class CapabilityCheck(
    val allowed: Boolean,
    val reason: String = "",
)
