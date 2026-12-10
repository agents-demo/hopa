package com.hopa.app.overlay

import com.hopa.agent.decision.DecisionPolicy
import com.hopa.agent.decision.model.ModelDecisionPolicy
import com.hopa.agent.decision.model.ModelStepPolicy
import com.hopa.app.di.AppContainer
import com.hopa.capabilities.accessibility.state.HopaAccessibilityService
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.Conversation
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.runlog.record.RunRecordDraft
import com.hopa.runlog.trail.DecisionTrail
import com.hopa.runtime.RunSource
import kotlinx.coroutines.flow.first

/**
 * The narrow seam [GuideSession] runs against, so it stays host-testable: no
 * [AppContainer] and no Android. A guide never acts, so the seam carries no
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
) {
    companion object {
        fun from(container: AppContainer): GuideDeps = GuideDeps(
            claimGate = { goal, source -> container.runGate.claim(goal, source) },
            finishGate = { container.runGate.finish() },
            isCancelled = { container.runGate.isCancelled() },
            device = { container.device },
            targetPackage = { HopaAccessibilityService.foregroundPackage() },
            appLabel = { packageName ->
                container.packages.installed()
                    .firstOrNull { it.packageName == packageName }
                    ?.label
                    ?: packageName
            },
            installedApps = { container.packages.installed() },
            vision = { container.settings.settings.first().vision },
            policy = {
                ModelDecisionPolicy(
                    steps = ModelStepPolicy(container.model),
                    knowledge = { container.knowledge },
                )
            },
            appendRecord = { draft -> container.recorder.append(draft) },
            createConversation = { container.conversations.create() },
            appendMessage = { id, message -> container.conversations.append(id, message) },
            trail = container.decisionTrail,
            recordHistory = { at, goal, path, steps, tokens, conversationId, runId ->
                container.runHistory.record(
                    at = at,
                    goal = goal,
                    path = path,
                    steps = steps,
                    tokens = tokens,
                    conversationId = conversationId,
                    runId = runId,
                )
            },
        )
    }
}
