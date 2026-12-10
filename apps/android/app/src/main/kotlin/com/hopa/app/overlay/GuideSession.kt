package com.hopa.app.overlay

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.capabilities.accessibility.overlay.EntryController
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.Conversation
import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.turn.TurnContext
import com.hopa.runlog.record.RunRecordDraft
import com.hopa.runlog.trail.DecisionEntry
import com.hopa.runlog.trail.DecisionPoint
import com.hopa.runtime.RunSource
import java.util.UUID
import kotlinx.coroutines.CancellationException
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
        val current = job
        if (current != null && current.isActive) {
            controller.onResult(BUSY_TEXT)
            return
        }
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
            note(
                DecisionEntry.of(
                    runId = runId,
                    step = DecisionEntry.TURN_LEVEL,
                    point = DecisionPoint.SOURCE,
                    by = "guide",
                    chosen = "guide",
                    reason = "source_guide",
                    why = "You asked to be shown the steps, so the guide points at each one " +
                        "and never taps.",
                ),
            )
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
                    finish(
                        conversation,
                        runId,
                        guided,
                        tokens,
                        goal,
                        "You left $targetLabel, so I stopped.",
                        "guide_stopped",
                        "You left $targetLabel, so the guide stopped.",
                    )
                    return
                }
                val outcome = policy.decide(DecisionInput(context, observation, step, notes))
                tokens += outcome.usage.totalTokens
                outcome.raw?.let { notes += ModelMessage("assistant", it) }
                when (val decision = outcome.decision) {
                    is Decision.Act -> {
                        val action = decision.action
                        val node = GuideTarget.find(action, observation)
                        val text = GuideStepText.of(action, node)
                        // A point-based step carries x/y and no ref, so find()
                        // returns null by design. Draw a 96dp box centred on the
                        // coordinates instead of a card pointing at nothing.
                        val x = action.x
                        val y = action.y
                        val bounds = if (node == null && x != null && y != null) {
                            listOf(x - 48, y - 48, x + 48, y + 48)
                        } else {
                            GuideTarget.bounds(node)
                        }
                        // Publish the fresh signal before the step is shown, so a
                        // next()/skip() that lands as soon as the step appears is
                        // not swallowed by the previous step's completed deferred.
                        val signal = CompletableDeferred<Signal>()
                        stepSignal = signal
                        controller.onGuideStep(step + 1, MAX_STEPS, text, bounds)
                        safely {
                            deps.appendRecord(
                                RunRecordDraft(
                                    runId = runId,
                                    step = step,
                                    traceId = UUID.randomUUID().toString(),
                                    action = action,
                                    classification = "guided",
                                    approved = null,
                                    observationHash = observation.hash,
                                    verified = false,
                                    executed = false,
                                ),
                            )
                        }
                        note(
                            DecisionEntry.of(
                                runId = runId,
                                step = step,
                                point = DecisionPoint.PROPOSE,
                                by = outcome.policy ?: policy.name,
                                chosen = text,
                                reason = "proposed",
                                why = outcome.why.orEmpty(),
                                alternatives = outcome.passed.map { "$it: no path on this screen" },
                            ),
                        )
                        guided += text
                        try {
                            when (signal.await()) {
                                Signal.Next -> {
                                    notes += ModelMessage("assistant", "The person did this step.")
                                    skips = 0
                                }
                                Signal.Skip -> {
                                    notes += ModelMessage("assistant", "The person skipped this step.")
                                    skips++
                                    if (skips >= SKIP_LIMIT) {
                                        finish(
                                            conversation,
                                            runId,
                                            guided,
                                            tokens,
                                            goal,
                                            SKIP_TEXT,
                                            "guide_skipped_out",
                                            "Three steps in a row were skipped, so the guide stopped.",
                                        )
                                        return
                                    }
                                }
                            }
                        } finally {
                            // Clear only when this step ends, so a tap during the
                            // next observe/decide cannot hit a stale deferred.
                            stepSignal = null
                        }
                    }
                    is Decision.Say -> {
                        finish(
                            conversation,
                            runId,
                            guided,
                            tokens,
                            goal,
                            decision.answer,
                            if (decision.error == null) "answered" else "missing_input",
                            outcome.why ?: decision.answer,
                        )
                        return
                    }
                    is Decision.Ask -> {
                        finish(
                            conversation,
                            runId,
                            guided,
                            tokens,
                            goal,
                            decision.answer,
                            "asked_user",
                            decision.answer,
                            decision.options.map { "option: $it" },
                        )
                        return
                    }
                    Decision.NoPath -> {
                        finish(
                            conversation,
                            runId,
                            guided,
                            tokens,
                            goal,
                            NOT_SURE_TEXT,
                            "no_path",
                            "No rung knew a safe next step on this screen.",
                        )
                        return
                    }
                    is Decision.Failed -> {
                        finish(
                            conversation,
                            runId,
                            guided,
                            tokens,
                            goal,
                            NOT_SURE_TEXT,
                            "decision_failed",
                            "No next step could be decided: ${decision.error.message}",
                        )
                        return
                    }
                }
                step++
            }
            finish(
                conversation,
                runId,
                guided,
                tokens,
                goal,
                NOT_SURE_TEXT,
                "guide_step_limit",
                "The guide reached its step limit.",
            )
        } finally {
            stepSignal = null
            deps.finishGate()
        }
    }

    private suspend fun finish(
        conversation: Conversation,
        runId: String,
        guided: List<String>,
        tokens: Int,
        goal: String,
        result: String,
        endReason: String,
        endWhy: String,
        endAlternatives: List<String> = emptyList(),
    ) {
        note(
            DecisionEntry.of(
                runId = runId,
                step = DecisionEntry.TURN_LEVEL,
                point = DecisionPoint.END,
                by = "guide",
                chosen = when (endReason) {
                    "answered" -> "answer"
                    "asked_user" -> "ask you"
                    else -> "stop"
                },
                reason = endReason,
                why = endWhy,
                alternatives = endAlternatives,
            ),
        )
        safely {
            if (guided.isNotEmpty()) {
                deps.appendMessage(
                    conversation.id,
                    message("assistant", guided.joinToString("\n") { "guided: $it" }),
                )
            }
        }
        safely {
            deps.recordHistory(
                System.currentTimeMillis(),
                goal,
                "guide",
                guided.size,
                tokens,
                conversation.id,
                runId,
            )
        }
        controller.onResult(result)
    }

    /** A decision is data about the guide, never the guide itself. */
    private suspend fun note(entry: DecisionEntry) {
        try {
            deps.trail.note(entry)
        } catch (cancelled: CancellationException) {
            // A stopped guide must stop, even mid-write (see AgentLoop).
            throw cancelled
        } catch (_: Throwable) {
        }
    }

    /** Persistence is best-effort: a storage failure must never deny the result. */
    private suspend fun safely(block: suspend () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
        }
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
