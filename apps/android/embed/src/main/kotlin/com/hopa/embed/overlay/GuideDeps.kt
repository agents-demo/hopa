package com.hopa.embed.overlay

import com.hopa.agent.decision.DecisionPolicy
import com.hopa.agent.decision.model.ModelDecisionPolicy
import com.hopa.agent.decision.model.ModelStepPolicy
import com.hopa.capabilities.accessibility.state.HopaAccessibilityService
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.Conversation
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.embed.AndroidEngineRuntime
import com.hopa.runlog.record.RunRecordDraft
import com.hopa.runlog.trail.DecisionTrail
import com.hopa.runtime.RunSource

/**
 * The narrow seam [GuideSession] runs against, so it stays host-testable: no
 * Android and no app container. A guide never acts, so the seam carries no
 * mutating device call; [device] is the raw port the session wraps in
 * [PinnedOnscreenDevice] for its read-only `observe()`/`foreground()`.
 */
class GuideDeps(
    val claimGate: (goal: String, source: RunSource) -> Boolean,
    val finishGate: () -> Unit,
    val isCancelled: () -> Boolean,
    val device: () -> DevicePort,
    val targetPackage: () -> String,
    val appLabel: suspend (packageName: String) -> String,
    val installedApps: suspend () -> List<InstalledApp>,
    val vision: suspend () -> Boolean,
    val policy: () -> DecisionPolicy,
    val appendRecord: suspend (draft: RunRecordDraft) -> Unit,
    val createConversation: suspend () -> Conversation,
    val appendMessage: suspend (conversationId: String, message: ChatMessage) -> Unit,
    /** Where each guide decision goes, so its Run history card can show them. */
    val trail: DecisionTrail,
    val recordHistory: suspend (
        at: Long,
        goal: String,
        path: String,
        steps: Int,
        tokens: Int,
        conversationId: String,
        runId: String,
    ) -> Unit,
    val finishRun: suspend (
        runId: String,
        lane: RunLane,
        appPackage: String?,
        appLabel: String?,
        engine: RunEngine,
        outcome: RunOutcome,
    ) -> Unit = { _, _, _, _, _, _ -> },
) {
    companion object {
        internal fun from(runtime: AndroidEngineRuntime, chatStore: FloatingChatStore): GuideDeps = GuideDeps(
            claimGate = { goal, source -> runtime.runGate.claim(goal, source) },
            finishGate = { runtime.runGate.finish() },
            isCancelled = { runtime.runGate.isCancelled() },
            device = { runtime.device() },
            targetPackage = { HopaAccessibilityService.foregroundPackage() },
            appLabel = { packageName ->
                runtime.packages.installed()
                    .firstOrNull { it.packageName == packageName }
                    ?.label
                    ?: packageName
            },
            installedApps = { runtime.packages.installed() },
            vision = { runtime.loadSettings().vision },
            policy = {
                ModelDecisionPolicy(
                    steps = ModelStepPolicy(runtime.model),
                    knowledge = { runtime.knowledgeSource.current() },
                )
            },
            appendRecord = { draft -> runtime.recorder.append(draft) },
            createConversation = { chatStore.createConversation() },
            appendMessage = { id, message -> chatStore.appendMessage(id, message) },
            trail = runtime.decisionTrail,
            recordHistory = { at, goal, path, steps, tokens, conversationId, runId ->
                runtime.runHistory.record(
                    at = at,
                    goal = goal,
                    path = path,
                    steps = steps,
                    tokens = tokens,
                    conversationId = conversationId,
                    runId = runId,
                )
            },
            finishRun = { runId, lane, appPackage, appLabel, engine, outcome ->
                chatStore.finishRun(runId, lane, appPackage, appLabel, engine, outcome)
            },
        )
    }
}
