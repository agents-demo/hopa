package com.hopa.app.overlay

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.hopa.agent.turn.TurnOutcome
import com.hopa.agent.turn.TurnRequest
import com.hopa.app.MainActivity
import com.hopa.app.di.AppContainer
import com.hopa.app.di.SettingsModelPort
import com.hopa.app.service.RunService
import com.hopa.approval.ApprovalQuestion
import com.hopa.capabilities.accessibility.overlay.LaneAdvisor
import com.hopa.capabilities.accessibility.state.HopaAccessibilityService
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.Conversation
import com.hopa.contracts.ports.DevicePort
import com.hopa.observation.source.ScreenSourceDevice
import com.hopa.runtime.RunSource
import com.hopa.stores.AppSettings
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/**
 * The narrow seam [OverlayRunner] runs against, so it stays host-testable: no
 * [AppContainer] and no Android. Everything the runner needs is one lambda or
 * flow; [from] is the real wiring, the tests hand the same shape fakes.
 */
class OverlayDeps(
    val claimGate: (goal: String, source: RunSource) -> Boolean,
    val cancelGate: () -> Unit,
    val finishGate: () -> Unit,
    val isCancelled: () -> Boolean,
    val createConversation: suspend () -> Conversation,
    val appendMessage: suspend (conversationId: String, message: ChatMessage) -> Unit,
    val settings: suspend () -> AppSettings,
    val useGate: (trustedApps: Collection<String>) -> Unit,
    val useDecisions: (mode: String, shadow: Boolean) -> Unit,
    val startRunService: (watchdogMillis: Long, stopText: String) -> Unit,
    val stopRunService: () -> Unit,
    val setApprovalTimeout: (millis: Long) -> Unit,
    val request: suspend (
        goal: String,
        device: ScreenSourceDevice,
        settings: AppSettings,
        runId: String,
        traceId: String,
        extraMemory: String,
        phoneAccess: Boolean,
        webAvailable: Boolean,
        visibleWeb: Boolean,
        budgetMillis: Long,
        onProgress: ((String) -> Unit)?,
    ) -> TurnRequest,
    val runTurn: suspend (request: TurnRequest, isCancelled: () -> Boolean) -> TurnOutcome,
    val approvalQuestion: StateFlow<ApprovalQuestion?>,
    val resolveApproval: (allow: Boolean) -> Unit,
    val recordHistory: suspend (
        at: Long,
        goal: String,
        path: String,
        steps: Int,
        tokens: Int,
        conversationId: String,
        runId: String,
    ) -> Unit,
    /** Select [conversationId] and bring HOPA's chat forward; false if it would not start. */
    val openChat: suspend (conversationId: String) -> Boolean,
    val speak: suspend (text: String) -> Boolean,
    val onDeviceModelName: suspend () -> String,
    val device: () -> DevicePort,
    val targetPackage: () -> String,
    val appLabel: suspend (packageName: String) -> String,
    val homePackage: () -> String,
    val ownPackage: String,
    /** Answers the guide-or-act question; null until [from] wires the real model. */
    val laneAdvisor: LaneAdvisor? = null,
) {
    companion object {
        fun from(container: AppContainer): OverlayDeps {
            val home = lazy { resolveHomePackage(container.context) }
            return OverlayDeps(
                claimGate = { goal, source -> container.runGate.claim(goal, source) },
                cancelGate = { container.runGate.cancel() },
                finishGate = { container.runGate.finish() },
                isCancelled = { container.runGate.isCancelled() },
                createConversation = { container.conversations.create() },
                appendMessage = { id, message -> container.conversations.append(id, message) },
                settings = { container.settings.settings.first() },
                useGate = { trustedApps -> container.useGate(trustedApps) },
                useDecisions = { mode, shadow -> container.useDecisions(mode, shadow) },
                startRunService = { watchdogMillis, stopText ->
                    RunService.start(container.context, watchdogMillis, stopText)
                },
                stopRunService = { RunService.stop(container.context) },
                setApprovalTimeout = { millis -> container.approval.setTimeoutMillis(millis) },
                request = { goal, device, settings, runId, traceId, extraMemory, phoneAccess, webAvailable, visibleWeb, budgetMillis, onProgress ->
                    container.runs.request(
                        goal = goal,
                        device = device,
                        settings = settings,
                        runId = runId,
                        traceId = traceId,
                        extraMemory = extraMemory,
                        phoneAccess = phoneAccess,
                        webAvailable = webAvailable,
                        visibleWeb = visibleWeb,
                        onProgress = onProgress,
                        budgetMillis = budgetMillis,
                    )
                },
                runTurn = { request, isCancelled -> container.runs.run(request, isCancelled) },
                approvalQuestion = container.approval.question,
                resolveApproval = { allow -> container.approval.resolve(allow) },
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
                openChat = { id ->
                    // ChatViewModel.load prefers the saved id, so persist before
                    // the activity starts: a cold start then opens this thread.
                    container.settings.update { it.copy(selectedConversation = id) }
                    container.selectedConversation.value = id
                    // The shells and the nav host react to this id. Opening the
                    // chat must not restart the task: a chat turn runs in the
                    // screen's scope, so a restart would cancel it mid-answer.
                    container.openChatRequest.value = id
                    val intent = Intent(container.context, MainActivity::class.java)
                        .addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
                        )
                    runCatching { container.context.startActivity(intent) }.isSuccess
                },
                speak = { text -> container.speak(text) },
                onDeviceModelName = { container.onDeviceModelName() },
                device = { container.device },
                targetPackage = { HopaAccessibilityService.foregroundPackage() },
                appLabel = { packageName ->
                    container.packages.installed()
                        .firstOrNull { it.packageName == packageName }
                        ?.label
                        ?: packageName
                },
                homePackage = { home.value },
                ownPackage = container.context.packageName,
                laneAdvisor = OverlayLaneAdvisor(
                    model = SettingsModelPort(
                        settings = container.settings,
                        factory = container.modelFactory,
                        readTimeoutSeconds = 2,
                    ),
                    settings = { container.settings.settings.first() },
                    modelKey = { container.settings.modelKey() },
                ),
            )
        }

        private fun resolveHomePackage(context: Context): String =
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .let { intent ->
                    context.packageManager
                        .resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                        ?.activityInfo
                        ?.packageName
                        .orEmpty()
                }
    }
}
