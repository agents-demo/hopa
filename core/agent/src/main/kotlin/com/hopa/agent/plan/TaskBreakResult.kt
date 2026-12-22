package com.hopa.agent.plan

import com.hopa.contracts.model.ModelUsage
import com.hopa.decision.task.AppTask

/**
 * One answer of the single-app break prompt: either one structured app task
 * for the one-app tool, or [multi] when the request spans more than one app
 * and belongs to the multi-app orchestrator. [usage] counts the model call.
 */
data class TaskBreakResult(
    val task: AppTask? = null,
    val multi: Boolean = false,
    val usage: ModelUsage = ModelUsage(),
    /** Why no task came back; safe to show in diagnostics, never the model's raw text. */
    val reason: String = "",
)
