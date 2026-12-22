package com.hopa.decision.task

import com.hopa.decision.anchor.AnchorIntent
import java.time.LocalDate

/**
 * The one-app expert tool (ADR-0037): it receives an app-bound task (either
 * the model break prompt's structured `{app, task, arguments}` or a mission
 * already planned by the multi-app orchestrator), reads the one app-tasks JSON
 * catalog and decides which paths to try, in order:
 *
 *   deeplink -> intent -> api (an existing internal HOPA action) -> anchor UI
 *
 * It never switches apps and never runs outside ActionExecutor: it only
 * resolves and validates templates into [AnchorIntent] plans. The anchor
 * policy executes them and falls back to the app's UI graph when every channel
 * misses. [apiAvailable] is the client hook for the internal API channel: an
 * `api.call` or `app.function` entry is only offered when the host declares it
 * available; built-in `system.*` capabilities stay available by default.
 */
class AppTaskTool(
    val catalog: AppTaskCatalog = AppTaskCatalog.load(),
    private val apiAvailable: (AnchorIntent) -> Boolean = { intent ->
        intent.channelType != "api" || intent.actionKind.startsWith("system.")
    },
) {
    fun resolve(task: AppTask, now: LocalDate = LocalDate.now()): ResolvedAppTask? =
        catalog.resolve(task, now)?.filtered()

    fun resolveForAnchor(
        anchorId: String,
        kind: String,
        variables: Map<String, String>,
        mode: String?,
        now: LocalDate = LocalDate.now(),
    ): ResolvedAppTask? = catalog.resolveForAnchor(anchorId, kind, variables, mode, now)?.filtered()

    private fun ResolvedAppTask.filtered(): ResolvedAppTask {
        if (channels.isEmpty()) return this
        return copy(channels = channels.filter { apiAvailable(it) })
    }
}
