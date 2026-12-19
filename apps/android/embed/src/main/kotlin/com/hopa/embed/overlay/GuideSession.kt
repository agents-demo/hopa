package com.hopa.embed.overlay

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.capabilities.accessibility.overlay.EntryController
import com.hopa.capabilities.accessibility.overlay.OverlayTexts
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
    private val texts: OverlayTexts,
) {
    /** Set by the installer once the controller exists. */
    lateinit var controller: EntryController

    @Volatile
    private var job: Job? = null

    /** The deferred the current step is parked on; completed by next()/skip(). */
    @Volatile
    private var stepSignal: CompletableDeferred<Signal>? = null

    private var currentTarget: String = ""
    private var currentLabel: String = ""

    fun start(goal: String) {
        val current = job
        if (current != null && current.isActive) {
            controller.onResult(texts.busy)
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
            controller.onResult(texts.busy)
            return
        }
        try {
            val target = deps.targetPackage().trim()
            if (target.isBlank()) {
                controller.onResult(texts.guideCantSee)
                return
            }
            val targetLabel = deps.appLabel(target)
            currentTarget = target
            currentLabel = targetLabel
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
                    why = texts.guideSourceWhy,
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
                        texts.leftApp(targetLabel),
                        "guide_stopped",
                        texts.leftGuide(targetLabel),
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
                        val text = GuideStepText.of(action, node, texts)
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
                                alternatives = outcome.passed.map { texts.noPath(it) },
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
                                            texts.guideSkipOut,
                                            "guide_skipped_out",
                                            texts.guideSkipWhy,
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
                            decision.options.map { texts.option(it) },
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
                            texts.guideNotSure,
                            "no_path",
                            texts.guideNoRungWhy,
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
                            texts.guideNotSure,
                            "decision_failed",
                            texts.guideFailedWhy(decision.error.message),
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
                texts.guideNotSure,
                "guide_step_limit",
                texts.guideStepLimitWhy,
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
                    "answered" -> texts.guideChosenAnswer
                    "asked_user" -> texts.guideChosenAsk
                    else -> texts.guideChosenStop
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
                    message("assistant", guided.joinToString("\n") { texts.guidedLine(it) }),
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
        val outcome = when (endReason) {
            "decision_failed" -> RunOutcome.FAILED
            "guide_stopped", "guide_skipped_out" -> RunOutcome.STOPPED
            else -> RunOutcome.DONE
        }
        safely {
            deps.finishRun(
                conversation.id,
                RunLane.GUIDE,
                currentTarget.takeIf { it.isNotBlank() },
                currentLabel.takeIf { it.isNotBlank() },
                RunEngine.PHONE,
                outcome,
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
    }
}
