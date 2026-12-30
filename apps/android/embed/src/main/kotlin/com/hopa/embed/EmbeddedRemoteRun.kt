package com.hopa.embed

import com.hopa.contracts.turn.TurnResult
import com.hopa.embed.link.remote.RemoteRunRequest

/**
 * Runs one delivered task through the embedded engine path (003 FR-013): the
 * same [EngineContainer], runner, approvals and policies as a local embedded
 * turn, with the surface and settings the link resolved for this delivery.
 */
internal object EmbeddedRemoteRun {
    suspend fun execute(
        container: EngineContainer,
        config: EngineConfig,
        request: RemoteRunRequest,
    ): TurnResult {
        val current = request.settings
        val device = request.device
        val turn = container.request(
            goal = request.goal,
            device = device,
            runId = request.runId,
            traceId = request.traceId,
        ).copy(
            replay = current.replaySkills,
            instantCommands = current.instantCommands,
            useGraphs = current.stepSource != "model",
            graphFallback = current.stepSource != "graph",
            cloudFallback = config.cloudFallback,
            planFirst = false,
            planApproved = false,
            vision = false,
            phoneAccess = device.sourceName != "fallback",
            surfaceName = device.sourceName,
            surfaceAvailable = device.sourceName != "fallback",
            surfaceError = device.lastError,
            webAvailable = true,
            visibleWeb = false,
            timeoutMillis = TURN_TIMEOUT_MILLIS,
        )
        val outcome = container.runner().run(turn, isCancelled = request.isCancelled)
        return TurnResult(
            answer = outcome.answer,
            records = outcome.records,
            narration = outcome.narration,
            options = outcome.options,
            error = outcome.error,
            usage = outcome.usage,
        )
    }

    private const val TURN_TIMEOUT_MILLIS = 180_000L
}
