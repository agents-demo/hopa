package com.hopa.embed

import com.hopa.agent.turn.TurnRequest
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError
import com.hopa.contracts.turn.TurnResult
import com.hopa.embed.link.remote.RemoteRunRequest
import com.hopa.runlog.trail.DecisionEntry
import com.hopa.runlog.trail.DecisionPoint
import com.hopa.runlog.trail.DecisionTrail
import com.hopa.stores.TokenBudget

/**
 * Runs one delivered task through the embedded engine path (003 FR-013): the
 * same [EngineContainer], runner, approvals and policies as a local embedded
 * turn, with the surface and settings the link resolved for this delivery.
 *
 * The caller refreshes the runtime's current settings before calling so the
 * container's policy and decision runtime read the same snapshot. Cost controls
 * follow the old app-side remote path: the daily token gate is checked before a
 * turn starts, the per-turn cap is applied to the request, and finished usage is
 * recorded with the same warning suffix.
 */
internal object EmbeddedRemoteRun {
    suspend fun execute(
        container: EngineContainer,
        config: EngineConfig,
        request: RemoteRunRequest,
        tokenBudget: TokenBudget? = null,
        decisionTrail: DecisionTrail? = null,
    ): TurnResult {
        if (tokenBudget != null) {
            val gate = tokenBudget.gate()
            if (!gate.allowed) {
                runCatching {
                    decisionTrail?.note(
                        DecisionEntry.of(
                            runId = request.runId,
                            step = DecisionEntry.TURN_LEVEL,
                            point = DecisionPoint.END,
                            by = "turn",
                            chosen = "stop",
                            reason = "daily_budget",
                            why = "The daily token budget is used, so the turn did not start.",
                        ),
                    )
                }
                return TurnResult(
                    answer = gate.reason,
                    error = HopaError(ErrorCodes.BUDGET, gate.reason),
                )
            }
        }
        val turn = requestFor(container, config, request, tokenBudget)
        val outcome = container.runner().run(turn, isCancelled = request.isCancelled)
        var answer = outcome.answer
        if (tokenBudget != null) {
            val usage = tokenBudget.record(outcome.usage.totalTokens)
            if (
                usage.warning &&
                outcome.error?.code != ErrorCodes.BUDGET &&
                answer.isNotBlank()
            ) {
                answer = answer.trimEnd() +
                    "\n\nToken budget: ${usage.today} of ${usage.perDay} used today."
            }
        }
        return TurnResult(
            answer = answer,
            records = outcome.records,
            narration = outcome.narration,
            options = outcome.options,
            error = outcome.error,
            usage = outcome.usage,
        )
    }

    /** Builds the embedded request with the current settings and budget cap. */
    internal suspend fun requestFor(
        container: EngineContainer,
        config: EngineConfig,
        request: RemoteRunRequest,
        tokenBudget: TokenBudget? = null,
    ): TurnRequest {
        val current = request.settings
        val device = request.device
        val base = container.request(
            goal = request.goal,
            device = device,
            runId = request.runId,
            traceId = request.traceId,
        ).copy(
            replay = current.replaySkills,
            instantCommands = current.instantCommands,
            useGraphs = current.stepSource != "model",
            graphFallback = current.stepSource != "graph",
            scenarioPlans = current.stepSource != "model",
            cloudFallback = current.cloudFallback || config.cloudFallback,
            planFirst = false,
            planApproved = false,
            vision = current.vision,
            phoneAccess = device.sourceName != "fallback",
            surfaceName = device.sourceName,
            surfaceAvailable = device.sourceName != "fallback",
            surfaceError = device.lastError,
            webAvailable = true,
            visibleWeb = false,
            timeoutMillis = TURN_TIMEOUT_MILLIS,
        )
        return if (tokenBudget != null && base.maxTokensPerTurn <= 0) {
            base.copy(maxTokensPerTurn = tokenBudget.perTurn)
        } else {
            base
        }
    }

    private const val TURN_TIMEOUT_MILLIS = 180_000L
}
