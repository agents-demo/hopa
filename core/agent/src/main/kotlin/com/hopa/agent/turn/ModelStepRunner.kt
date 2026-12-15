package com.hopa.agent.turn

import com.hopa.agent.loop.StepGate
import com.hopa.contracts.turn.TurnResult

/**
 * Runs one model-loop step inside a scenario: an app the anchors do not cover
 * is handled completely by the general agent loop - the model opens the app
 * and acts through the device interface (accessibility or adb shell). Returns
 * null when the client has no general loop to run (the step then fails
 * honestly instead of being skipped).
 */
fun interface ModelStepRunner {
    suspend fun run(
        request: TurnRequest,
        goal: String,
        beforeStep: suspend () -> StepGate,
        isCancelled: () -> Boolean,
    ): TurnResult?
}
