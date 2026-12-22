package com.hopa.decision.anchor

/** One typed parameter of a one-app task in the generated capability manifest. */
data class AnchorCapabilityParam(
    val type: String = "text",
    val required: Boolean = true,
    val description: String = "",
    val values: List<String> = emptyList(),
    val default: String = "",
    val example: String = "",
)
