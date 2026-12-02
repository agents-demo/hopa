package com.hopa.catalog.registry

/**
 * One action an app can take, in the single shape the prompt, the router and
 * the call path should share: who can do it, with which parameters, for which
 * app version, under which auth, and whether it is available right now.
 */
data class CapabilityAction(
    val app: String,
    val action: String,
    val parameters: List<String> = emptyList(),
    val version: String = "",
    val auth: String = "none",
    val available: Boolean = true,
    val reason: String = "",
)
