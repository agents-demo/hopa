package com.hopa.feature.capabilities

/**
 * One intent that answered a probe: what the person can trigger, the activity
 * that answered it and the action used, so a declared hand-off can be matched
 * by action instead of by its human label.
 */
data class ProbedIntent(
    val label: String,
    val activity: String,
    val action: String,
)
