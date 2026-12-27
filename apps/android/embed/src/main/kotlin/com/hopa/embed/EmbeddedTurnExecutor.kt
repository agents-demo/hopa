package com.hopa.embed

import com.hopa.agent.turn.TurnOutcome

/**
 * Builds the [TurnRequest] from the shared [EngineContainer] and runs it.
 *
 * The container supplies the runner and the executor, so every action still
 * passes ActionExecutor and the payment gate. Plan-first is off in feature 002.
 */
internal class EmbeddedTurnExecutor(
    private val container: EngineContainer,
    private val config: EngineConfig,
    private val context: suspend () -> EmbeddedTurnContext,
) {
    suspend fun run(
        turnId: String,
        goal: String,
        onProgress: (String) -> Unit,
        isCancelled: () -> Boolean,
    ): TurnOutcome {
        val current = context()
        val request = container.request(
            goal = goal,
            device = current.device,
            runId = turnId,
            traceId = turnId,
        ).copy(
            onProgress = onProgress,
            replay = current.settings.replaySkills,
            instantCommands = current.settings.instantCommands,
            useGraphs = current.settings.stepSource != "model",
            plannerFirst = current.settings.stepSource == "auto" && current.settings.plannerFirst,
            graphFallback = current.settings.stepSource != "graph",
            cloudFallback = current.settings.stepSourceBeforeOffline.isBlank() && config.cloudFallback,
            planFirst = false,
            planApproved = false,
            vision = false,
            phoneAccess = current.screenAccess,
            surfaceName = current.surfaceName,
            surfaceAvailable = true,
            webAvailable = true,
            visibleWeb = false,
            timeoutMillis = TURN_TIMEOUT_MILLIS,
        )
        return container.runner().run(request, isCancelled = isCancelled)
    }

    private companion object {
        // Longer than UiApprovalGateway's 120 s approval timeout so an unanswered approval
        // expires (and the turn can finish) instead of the turn deadline cancelling it as denied.
        const val TURN_TIMEOUT_MILLIS = 180_000L
    }
}
