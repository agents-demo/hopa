package com.hopa.decision.anchor

/** One one-app task a supported anchor app can resolve through its catalog. */
data class AnchorCapabilityTask(
    val id: String,
    val description: String = "",
    val params: Map<String, AnchorCapabilityParam> = emptyMap(),
)
