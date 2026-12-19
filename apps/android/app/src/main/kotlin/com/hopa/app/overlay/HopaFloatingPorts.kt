package com.hopa.app.overlay

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.hopa.agent.decision.model.ModelDecisionPolicy
import com.hopa.agent.decision.model.ModelStepPolicy
import com.hopa.app.MainActivity
import com.hopa.app.di.AppContainer
import com.hopa.app.di.SettingsModelPort
import com.hopa.app.permission.MicrophonePermissionActivity
import com.hopa.app.service.RunService
import com.hopa.app.service.RunStopText
import com.hopa.capabilities.accessibility.overlay.MicrophonePort
import com.hopa.capabilities.accessibility.overlay.LaneAdvisor
import com.hopa.capabilities.accessibility.state.HopaAccessibilityService
import com.hopa.embed.overlay.GuideDeps
import com.hopa.embed.overlay.OverlayDeps
import com.hopa.embed.overlay.OverlayLaneAdvisor
import com.hopa.runtime.RunSource
import kotlinx.coroutines.flow.first

/**
 * HOPA's application-side wiring for the floating entry until the app moves to
 * the [com.hopa.embed.overlay.FloatingEntry] facade. It owns the host pieces
 * the engine does not: its conversation store, chat navigation, speech output
 * and microphone permission flow.
 */
class HopaFloatingPorts(
    private val container: AppContainer,
) : MicrophonePort {
    override fun requestMicrophone(onResult: (Boolean) -> Unit) {
        val context = container.context
        if (
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            onResult(true)
            return
        }
        MicrophonePermissionActivity.pending = onResult
        val intent = Intent(context, MicrophonePermissionActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        val started = runCatching { context.startActivity(intent) }.isSuccess
        if (!started) {
            MicrophonePermissionActivity.pending = null
            onResult(false)
        }
    }

    fun overlayDeps(): OverlayDeps {
        val context = container.context
        val home = lazy { resolveHomePackage(context) }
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
            startRunService = { watchdogMillis ->
                RunService.start(
                    context,
                    watchdogMillis,
                    RunStopText.forBudget(watchdogMillis),
                )
            },
            stopRunService = { RunService.stop(context) },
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
                val intent = Intent(context, MainActivity::class.java)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
                    )
                runCatching { context.startActivity(intent) }.isSuccess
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
            ownPackage = context.packageName,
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

    fun guideDeps(): GuideDeps = GuideDeps(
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
