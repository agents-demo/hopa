package com.hopa.embed.overlay

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.hopa.agent.turn.TextOnlyGoal
import com.hopa.agent.turn.TurnOutcome
import com.hopa.agent.turn.TurnRequest
import com.hopa.approval.ApprovalQuestion
import com.hopa.capabilities.accessibility.overlay.LaneAdvisor
import com.hopa.capabilities.accessibility.state.HopaAccessibilityService
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.Conversation
import com.hopa.contracts.ports.DevicePort
import com.hopa.embed.AndroidEngineRuntime
import com.hopa.embed.EmbeddedRunService
import com.hopa.embed.ModelSettingsActivity
import com.hopa.observation.source.ScreenSourceDevice
import com.hopa.runtime.RunSource
import com.hopa.stores.AppSettings
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/**
 * The narrow seam [OverlayRunner] runs against, so it stays host-testable: no
 * Android and no app container. Everything the runner needs is one lambda or
 * flow; [from] is the :embed wiring, the tests hand the same shape fakes.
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
    val startRunService: (watchdogMillis: Long) -> Unit,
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
    /** Records the finished floating run for the host's Recent runs and append. */
    val finishRun: suspend (
        runId: String,
        lane: RunLane,
        appPackage: String?,
        appLabel: String?,
        engine: RunEngine,
        outcome: RunOutcome,
    ) -> Unit = { _, _, _, _, _, _ -> },
    /** v4 engine choice; null keeps the legacy HOPA-only path. */
    val router: EngineRouter? = null,
    /** v4 server screen context reader; null means none. */
    val screenTextReader: ScreenTextReader? = null,
    /** Opens HOPA's model settings screen from a reason card. */
    val openModelSettings: () -> Unit = {},
) {
    companion object {
        internal fun from(
            runtime: AndroidEngineRuntime,
            ports: FloatingEntryPorts,
            chatStore: FloatingChatStore,
            router: EngineRouter,
            screenTextReader: ScreenTextReader = ScreenTextReader { AndroidScreenTextSource.read() },
        ): OverlayDeps {
            val context = runtime.context
            val home = lazy { resolveHomePackage(context) }
            return OverlayDeps(
                claimGate = { goal, source -> runtime.runGate.claim(goal, source) },
                cancelGate = { runtime.runGate.cancel() },
                finishGate = { runtime.runGate.finish() },
                isCancelled = { runtime.runGate.isCancelled() },
                createConversation = { chatStore.createConversation() },
                appendMessage = { id, message -> chatStore.appendMessage(id, message) },
                settings = { runtime.loadSettings() },
                // Both are no-ops in :embed: the executor reads the saved
                // trusted apps and decision mode on every step.
                useGate = {},
                useDecisions = { _, _ -> },
                startRunService = { watchdogMillis ->
                    EmbeddedRunService.start(context, watchdogMillis)
                },
                stopRunService = { EmbeddedRunService.stop(context) },
                setApprovalTimeout = { millis -> runtime.gateway.setTimeoutMillis(millis) },
                request = { goal, device, settings, runId, traceId, extraMemory, phoneAccess, webAvailable, visibleWeb, budgetMillis, onProgress ->
                    runtime.container.request(
                        goal = goal,
                        device = device,
                        runId = runId,
                        traceId = traceId,
                    ).copy(
                        memory = extraMemory,
                        vision = settings.vision,
                        compactPrompt = settings.provider.trim()
                            .equals("on-device", ignoreCase = true),
                        directChat = settings.provider.trim()
                            .equals("on-device", ignoreCase = true) &&
                            TextOnlyGoal.matches(goal),
                        phoneAccess = phoneAccess,
                        onProgress = onProgress,
                        replay = settings.replaySkills,
                        instantCommands = settings.instantCommands,
                        useGraphs = settings.stepSource != "model",
                        graphFallback = settings.stepSource != "graph",
                        scenarioPlans = settings.stepSource != "model",
                        cloudFallback = runtime.config.cloudFallback,
                        surfaceName = device.sourceName,
                        surfaceAvailable = device.sourceName != "fallback",
                        surfaceError = device.lastError,
                        webAvailable = webAvailable,
                        visibleWeb = visibleWeb,
                        timeoutMillis = budgetMillis,
                    )
                },
                runTurn = { request, isCancelled ->
                    runtime.container.runner().run(request, isCancelled = isCancelled)
                },
                approvalQuestion = runtime.gateway.question,
                resolveApproval = { allow -> runtime.gateway.resolve(allow) },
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
                openChat = { id -> ports.openChat(id) },
                speak = { text -> ports.speak(text) },
                onDeviceModelName = { runtime.onDeviceModelName() },
                device = { runtime.device() },
                targetPackage = { HopaAccessibilityService.foregroundPackage() },
                appLabel = { packageName ->
                    runtime.packages.installed()
                        .firstOrNull { it.packageName == packageName }
                        ?.label
                        ?: packageName
                },
                homePackage = { home.value },
                ownPackage = context.packageName,
                laneAdvisor = OverlayLaneAdvisor(
                    model = runtime.cloudModel,
                    settings = { runtime.settings.settings.first() },
                    modelKey = { runtime.settings.modelKey() },
                ),
                finishRun = { runId, lane, appPackage, appLabel, engine, outcome ->
                    chatStore.finishRun(runId, lane, appPackage, appLabel, engine, outcome)
                },
                router = router,
                screenTextReader = screenTextReader,
                openModelSettings = {
                    runCatching {
                        runtime.context.startActivity(
                            Intent(runtime.context, ModelSettingsActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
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
