package com.hopa.decision.anchor

import com.hopa.decision.task.AppTaskTool
import java.time.LocalDate

/**
 * Backwards-compatible adapter over the one app-tasks JSON catalog.
 *
 * The hardcoded links/intents moved into `spec/app-tasks/app-tasks.v1.json`
 * (read by [AppTaskTool]); this object only resolves a mission against that
 * catalog for callers that already hold a parsed anchor mission (the anchor
 * policy's fallback/resume path and the Python-parity adapter tests).
 */
object AnchorIntents {
    private val tool: AppTaskTool by lazy { AppTaskTool() }

    fun allForMission(
        app: AnchorApp,
        kind: String,
        variables: Map<String, String>,
        mode: String? = null,
        now: LocalDate = LocalDate.now(),
    ): List<AnchorIntent> = tool.resolveForAnchor(
        anchorId = app.id.ifBlank { app.name },
        kind = kind,
        variables = variables,
        mode = mode,
        now = now,
    )?.channels.orEmpty()

    fun forMission(
        app: AnchorApp,
        kind: String,
        variables: Map<String, String>,
        mode: String? = null,
        now: LocalDate = LocalDate.now(),
    ): AnchorIntent? = allForMission(app, kind, variables, mode, now).firstOrNull()
}
