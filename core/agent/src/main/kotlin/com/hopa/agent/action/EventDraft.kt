package com.hopa.agent.action

/** A fully parsed event the system calendar can open in its editor. */
data class EventDraft(
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    val description: String = "",
)
