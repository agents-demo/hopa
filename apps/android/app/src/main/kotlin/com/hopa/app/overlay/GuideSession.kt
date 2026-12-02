package com.hopa.app.overlay

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.capabilities.accessibility.overlay.EntryController
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.Conversation
import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.turn.TurnContext
import com.hopa.runlog.record.RunRecordDraft
import com.hopa.runtime.RunSource
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The guide-me coach: observe the visible app, ask the decision policy for the
 * next step, and show it to the person instead of acting. It performs no action
 * at all; the pinned device is only read through [PinnedOnscreenDevice], and a
 * per-step foreground check ends the session the moment the person leaves the
 * app. Human-paced, so there is no RunService and each step parks on [next] or
 * [skip].
 */
class GuideSession(
    private val scope: CoroutineScope,
    private val deps: GuideDeps,
) {
    /** Set by the installer once the controller exists. */
    lateinit var controller: EntryController

    @Volatile
    private var job: Job? = null

    /** The deferred the current step is parked on; completed by next()/skip(). */
    @Volatile
    private var stepSignal: CompletableDeferred<Signal>? = null

    fun start(goal: String) {
        job = scope.launch { run(goal) }
    }

    fun next() {
        stepSignal?.complete(Signal.Next)
    }

    fun skip() {
        stepSignal?.complete(Signal.Skip)
    }

    fun stop() {
        job?.cancel()
    }

    private suspend fun run(goal: String) {
        if (!deps.claimGate(goal, RunSource.OVERLAY)) {
            controller.onResult(BUSY_TEXT)
            return
        }
        try {
            val target = deps.targetPackage().trim()
            if (target.isBlank()) {
                controller.onResult(CANT_SEE_TEXT)
                return
            }
            val targetLabel = deps.appLabel(target)
            val context = TurnContext(
                goal = goal,
                installedApps = deps.installedApps(),
                platform = "android",
                vision = deps.vision(),
            )
            val device = PinnedOnscreenDevice(deps.device(), target)
            val policy = deps.policy()
            val conversation = deps.createConversation()
            deps.appendMessage(conversation.id, message("user", goal))

            val runId = "guide-" + UUID.randomUUID().toString().take(8)
            val notes = mutableListOf<ModelMessage>()
            val guided = mutableListOf<String>()
            var tokens = 0
            var skips = 0

            var step = 0
            while (step < MAX_STEPS) {
                if (deps.isCancelled()) return
                val observation = device.observe()
                val foreground = device.foreground()
                if (!target.equals(foreground, ignoreCase = true)) {
                    finish(conversation, guided, tokens, goal, "You left $targetLabel, so I stopped.")
                    return
                }
                val outcome = policy.decide(DecisionInput(context, observation, step, notes))
                tokens += outcome.usage.totalTokens
                outcome.raw?.let { notes += ModelMessage("assistant", it) }
                when (val decision = outcome.decision) {
                    is Decision.Act -> {
                        val node = GuideTarget.find(decision.action, observation)
                        val text = GuideStepText.of(decision.action, node)
                        val bounds = GuideTarget.bounds(node)
                        controller.onGuideStep(step + 1, MAX_STEPS, text, bounds)
                        deps.appendRecord(
                            RunRecordDraft(
                                runId = runId,
                                step = step,
                                traceId = UUID.randomUUID().toString(),
                                action = decision.action,
                                classification = "guided",
                                approved = null,
                                observationHash = observation.hash,
                                verified = false,
                                executed = false,
                            ),
                        )
                        guided += text
                        val signal = CompletableDeferred<Signal>()
                        stepSignal = signal
                        when (signal.await()) {
                            Signal.Next -> {
                                notes += ModelMessage("assistant", "The person did this step.")
                                skips = 0
                            }
                            Signal.Skip -> {
                                notes += ModelMessage("assistant", "The person skipped this step.")
                                skips++
                                if (skips >= SKIP_LIMIT) {
                                    finish(conversation, guided, tokens, goal, SKIP_TEXT)
                                    return
                                }
                            }
                        }
                    }
                    is Decision.Say -> {
                        finish(conversation, guided, tokens, goal, decision.answer)
                        return
                    }
                    is Decision.Ask -> {
                        finish(conversation, guided, tokens, goal, decision.answer)
                        return
                    }
                    Decision.NoPath -> {
                        finish(conversation, guided, tokens, goal, NOT_SURE_TEXT)
                        return
                    }
                    is Decision.Failed -> {
                        finish(conversation, guided, tokens, goal, NOT_SURE_TEXT)
                        return
                    }
                }
                step++
            }
            finish(conversation, guided, tokens, goal, NOT_SURE_TEXT)
        } finally {
            stepSignal = null
            deps.finishGate()
        }
    }

    private suspend fun finish(
        conversation: Conversation,
        guided: List<String>,
        tokens: Int,
        goal: String,
        result: String,
    ) {
        deps.appendMessage(
            conversation.id,
            message("assistant", guided.joinToString("\n") { "guided: $it" }),
        )
        deps.recordHistory(
            System.currentTimeMillis(),
            goal,
            "guide",
            guided.size,
            tokens,
            conversation.id,
        )
        controller.onResult(result)
    }

    private fun message(role: String, text: String): ChatMessage = ChatMessage(
        id = "m-${System.currentTimeMillis()}-" + UUID.randomUUID().toString().take(6),
        role = role,
        text = text,
        timestamp = System.currentTimeMillis(),
    )

    private sealed interface Signal {
        data object Next : Signal
        data object Skip : Signal
    }

    private companion object {
        const val MAX_STEPS = 20
        const val SKIP_LIMIT = 3
        const val BUSY_TEXT = "HOPA is busy right now. Finish the other task first."
        const val CANT_SEE_TEXT = "I can't see the screen right now. Check HOPA's screen access."
        const val NOT_SURE_TEXT = "I'm not sure what to tap here. Tell me again what you want."
        const val SKIP_TEXT = "I'm not finding the right step. Tell me what to do and I'll try again."
    }
}
