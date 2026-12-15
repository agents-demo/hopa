package com.hopa.embed

import com.hopa.agent.turn.TurnOutcome
import com.hopa.agent.turn.TurnSource
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError

/** Maps HOPA's turn result to the facade's stable summary and error codes. */
internal object TurnOutcomeMapper {
    private const val MODEL_MISSING_MESSAGE =
        "A model key is needed. Open model settings."
    private const val MODEL_INVALID_MESSAGE =
        "The saved model settings or key need attention. Open model settings."
    private const val NO_SCREEN_MESSAGE =
        "Screen access is off. Turn it on in Android accessibility settings."
    private const val ENGINE_FAILED_MESSAGE =
        "The engine failed to finish this turn."

    fun preflight(turnId: String, state: ModelState): TurnSummary? = when (state) {
        ModelState.READY -> null
        ModelState.MISSING -> failure(turnId, "MODEL_MISSING", MODEL_MISSING_MESSAGE)
        ModelState.INVALID -> failure(turnId, "MODEL_INVALID", MODEL_INVALID_MESSAGE)
    }

    fun stopped(turnId: String): TurnSummary = TurnSummary(
        turnId = turnId,
        answer = "Stopped.",
        steps = emptyList(),
        source = "",
        error = TurnError("STOPPED", "Stopped."),
    )

    fun failed(turnId: String): TurnSummary =
        failure(turnId, "ENGINE_FAILED", ENGINE_FAILED_MESSAGE)

    fun fromOutcome(
        turnId: String,
        outcome: TurnOutcome,
        cancelled: Boolean,
        screenAccess: Boolean,
    ): TurnSummary {
        val hopaError = outcome.error
        val error = when {
            cancelled -> TurnError("STOPPED", "Stopped.")
            outcome.source == TurnSource.UNAVAILABLE -> TurnError("NO_SCREEN_ACCESS", NO_SCREEN_MESSAGE)
            hopaError != null -> mapError(hopaError, screenAccess)
            !screenAccess && outcome.records.any { !it.executed && it.error == ErrorCodes.DEVICE } ->
                TurnError("NO_SCREEN_ACCESS", NO_SCREEN_MESSAGE)
            else -> null
        }
        return TurnSummary(
            turnId = turnId,
            answer = if (cancelled) outcome.answer.ifBlank { "Stopped." } else outcome.answer,
            steps = outcome.narration,
            source = outcome.source.name,
            error = error,
            usage = TurnUsage(
                inputTokens = outcome.usage.promptTokens,
                outputTokens = outcome.usage.completionTokens,
            ),
        )
    }

    private fun mapError(error: HopaError, screenAccess: Boolean): TurnError = when (error.code) {
        ErrorCodes.TIMEOUT -> if (error.message.contains("ran out of time", ignoreCase = true)) {
            TurnError("TIMEOUT", error.message)
        } else {
            TurnError(error.code, error.message)
        }
        ErrorCodes.DEVICE -> if (
            !screenAccess ||
            error.message.contains("accessibility", ignoreCase = true) ||
            error.message.contains("screen", ignoreCase = true)
        ) {
            TurnError("NO_SCREEN_ACCESS", NO_SCREEN_MESSAGE)
        } else {
            TurnError(error.code, error.message)
        }
        else -> TurnError(error.code, error.message)
    }

    private fun failure(turnId: String, code: String, message: String): TurnSummary =
        TurnSummary(
            turnId = turnId,
            answer = message,
            steps = emptyList(),
            source = "",
            error = TurnError(code, message),
        )
}
