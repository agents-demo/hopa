package com.hopa.decision.anchor

/**
 * One anchor app as the planner knows it: the generated, model-facing
 * capability manifest for `spec/anchors/capabilities.v1.json`. It replaces
 * hard-coded prompt hints and scenario templates; no regex appears here.
 */
data class AnchorCapability(
    val id: String,
    val name: String,
    val packageName: String = "",
    /** True when the app has an outward send that the gate always asks before. */
    val sends: Boolean = false,
    /** Scalar values a finished mission can carry back to the planner. */
    val values: List<String> = emptyList(),
    val missions: List<AnchorCapabilityMission> = emptyList(),
    val tasks: List<AnchorCapabilityTask> = emptyList(),
)
