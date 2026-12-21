package com.hopa.embed.overlay

import com.hopa.agent.turn.TurnRequest
import com.hopa.approval.UiApprovalGateway
import com.hopa.capabilities.accessibility.overlay.EntryController
import com.hopa.capabilities.accessibility.overlay.EntryState
import com.hopa.capabilities.accessibility.overlay.OverlayTexts
import com.hopa.capabilities.device.UnavailableDevicePort
import com.hopa.contracts.approval.ApprovalRequest
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.MessageProof
import com.hopa.observation.source.ScreenSource
import com.hopa.observation.source.ScreenSourceDevice
import com.hopa.runtime.RunSource
import com.hopa.stores.AppSettings
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The headless in-place ask behind the floating button: one coroutine that pins
 * the run to the app the person is looking at, when there is one, and reports
 * every visible change through [EntryController]. No UI here; the window draws
 * what the controller exposes.
 */
class OverlayRunner(
    private val scope: CoroutineScope,
    private val deps: OverlayDeps,
    private val texts: OverlayTexts,
    private val approvalTimeoutMillis: Long = FloatingConfig().approvalTimeoutMillis,
) {
    /** Set by the installer once the controller exists; the runner only reports through it. */
    lateinit var controller: EntryController

    @Volatile
    private var answerHandle: AnswerHandle? = null

    @Volatile
    private var serverResult: CompletableDeferred<ServerResult>? = null

    fun ask(goal: String) {
        scope.launch { runAsk(goal) }
    }

    fun stop() {
        answerHandle?.stop()
        serverResult?.complete(ServerResult.Stopped)
        deps.cancelGate()
    }

    fun resolveApproval(allow: Boolean) {
        deps.resolveApproval(allow)
    }

    /** The result card's way back into the chat. The id is persisted before the
     * activity starts, so a cold start still lands on the same thread.
     */
    fun openChat(conversationId: String, onOpened: (Boolean) -> Unit) {
        scope.launch { onOpened(deps.openChat(conversationId)) }
    }

    fun openModelSettings() = deps.openModelSettings()

    private suspend fun runAsk(goal: String) {
        val target = deps.targetPackage().trim()
        if (target.isBlank()) {
            // A blank or unreadable foreground runs nothing (FR-610, US2.6).
            controller.onResult(texts.noForeground)
            return
        }
        val pinned = EntryTarget.isPinned(target, deps.ownPackage, deps.homePackage())
        val route = deps.router?.ask() ?: EngineRoute.Phone
        if (!deps.claimGate(goal, RunSource.OVERLAY)) {
            controller.onResult(texts.busy)
            return
        }
        var collector: Job? = null
        var serviceStarted = false
        var timeoutRaised = false
        try {
            if (route is EngineRoute.Host) {
                val targetLabel = runCatching { deps.appLabel(target) }.getOrDefault(target)
                runServerAsk(goal, target, targetLabel, pinned, route.port)
                return
            }
            val targetLabel = if (pinned) deps.appLabel(target) else ""
            val conversation = deps.createConversation()
            val settings = deps.settings()
            deps.useGate(settings.trustedApps.toList())
            deps.useDecisions(settings.decisionMode, settings.shadowDecisions)
            // A person reading an approval, or a slow local model, needs longer
            // than the two-minute default; the service must announce that.
            deps.setApprovalTimeout(approvalTimeoutMillis)
            timeoutRaised = true
            deps.startRunService(WATCHDOG_MILLIS)
            serviceStarted = true

            val started = System.currentTimeMillis()
            // The guard's throw is swallowed by the executor's runCatching, so a
            // foreground mismatch cannot surface as LeftTargetException here. This
            // flag is the real seam: the callback cancels the gate, which the loop
            // reads at the top of every step and before every action.
            val leftTarget = AtomicBoolean(false)
            val surface = ScreenSourceDevice(
                sources = listOf(
                    ScreenSource(
                        name = "accessibility",
                        device = if (pinned) {
                            PinnedOnscreenDevice(
                                deps.device(),
                                target,
                                onLeftTarget = {
                                    leftTarget.set(true)
                                    deps.cancelGate()
                                },
                            )
                        } else {
                            deps.device()
                        },
                        budgetMs = 8_000,
                    ),
                ),
                fallback = UnavailableDevicePort(),
            )
            val request = deps.request(
                goal,
                surface,
                settings,
                "run-overlay-" + UUID.randomUUID().toString().take(8),
                UUID.randomUUID().toString(),
                if (pinned) {
                    "The person is watching this phone. Act on the visible screen of " +
                        "$targetLabel; do not open a hidden display and do not switch apps."
                } else {
                    "The person is watching this phone. Act on what you see; " +
                        "you may open the app the task needs."
                },
                true,
                !pinned,
                pinned,
                BUDGET_MILLIS,
                { text -> controller.onProgress(text) },
            )

            // While the turn runs, an approval may open and close on the gateway;
            // mirror its question into the approval card.
            collector = scope.launch {
                deps.approvalQuestion.collect { question ->
                    if (question != null) {
                        controller.onApproval(
                            mapTitle(question.request),
                            mapDetail(question.request),
                            isPayment(question.request),
                        )
                    } else {
                        controller.onApprovalClosed()
                    }
                }
            }

            val outcome = try {
                deps.runTurn(request) { deps.isCancelled() }
            } catch (left: LeftTargetException) {
                controller.onResult(texts.leftApp(targetLabel))
                deps.finishRun(
                    conversation.id,
                    RunLane.ASK,
                    if (pinned) target else null,
                    targetLabel.takeIf { it.isNotBlank() },
                    RunEngine.PHONE,
                    RunOutcome.STOPPED,
                )
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                controller.onResult(
                    error.message?.takeIf { it.isNotBlank() } ?: texts.failed,
                )
                deps.finishRun(
                    conversation.id,
                    RunLane.ASK,
                    if (pinned) target else null,
                    targetLabel.takeIf { it.isNotBlank() },
                    RunEngine.PHONE,
                    RunOutcome.FAILED,
                )
                return
            }

            // A plan the person must approve (an outward scenario chain) cannot
            // be approved on the floating card: point to the chat instead of
            // showing an empty answer. Nothing ran.
            val planPending = outcome.source == com.hopa.agent.turn.TurnSource.PLAN
            val answer = if (planPending) {
                texts.planNeedsApproval
            } else {
                outcome.answer
            }
            val steps = outcome.replaySteps.ifEmpty {
                outcome.records.map { record ->
                    val target = record.action.app
                        ?: record.action.ref
                        ?: record.action.url
                        ?: record.action.text?.take(40)
                        ?: ""
                    val suffix = if (target.isBlank()) "" else " $target"
                    "${record.step}. ${record.action.kind}$suffix"
                }
            }
            val proof = MessageProof(
                path = "overlay",
                executed = outcome.executed,
                verified = outcome.verified,
                tokens = outcome.usage.totalTokens,
                millis = System.currentTimeMillis() - started,
                steps = steps,
                knowledgeVersion = outcome.knowledgeVersion,
                model = receiptModel(settings),
            )
            val now = System.currentTimeMillis()
            deps.appendMessage(
                conversation.id,
                ChatMessage(
                    id = "m-$now-" + UUID.randomUUID().toString().take(6),
                    role = "user",
                    text = goal,
                    timestamp = now,
                ),
            )
            deps.appendMessage(
                conversation.id,
                ChatMessage(
                    id = "m-${System.currentTimeMillis()}-" + UUID.randomUUID().toString().take(6),
                    role = "assistant",
                    text = answer,
                    timestamp = System.currentTimeMillis(),
                    proof = proof,
                ),
            )
            deps.recordHistory(
                System.currentTimeMillis(),
                goal,
                "overlay",
                steps.size,
                outcome.usage.totalTokens,
                conversation.id,
                outcome.runId,
            )
            val runOutcome = when {
                leftTarget.get() || deps.isCancelled() -> RunOutcome.STOPPED
                outcome.error != null -> RunOutcome.FAILED
                planPending -> RunOutcome.NEEDS_HOST
                else -> RunOutcome.DONE
            }
            deps.finishRun(
                conversation.id,
                RunLane.ASK,
                if (pinned) target else null,
                targetLabel.takeIf { it.isNotBlank() },
                RunEngine.PHONE,
                runOutcome,
            )
            // A stop tapped mid-run is the person's last word: keep the
            // conversation and history, but leave the card on "Stopped." and
            // stay silent instead of reading the turn's own answer over it.
            // Leaving the target app outranks that: the guard already cancelled
            // the gate, so the loop returned "Stopped." but the person needs the
            // real reason, still without a voice reading either sentence.
            when {
                leftTarget.get() -> controller.onResult(texts.leftApp(targetLabel))
                deps.isCancelled() -> controller.onResult(texts.stopped)
                else -> {
                    Speakable.of(answer, texts)?.let { text -> deps.speak(text) }
                    controller.onResult(answer, conversation.id)
                }
            }
        } finally {
            answerHandle = null
            serverResult = null
            collector?.cancel()
            if (serviceStarted) deps.stopRunService()
            // Restore the shared gateway deadline before the gate frees, so a
            // following run (chat or remote) never inherits the raised timeout.
            if (timeoutRaised) deps.setApprovalTimeout(UiApprovalGateway.DEFAULT_TIMEOUT_MILLIS)
            deps.finishGate()
            controller.onApprovalClosed()
        }
    }

    /**
     * Runs an Ask on the host's server agent. No HOPA turn and no ActionExecutor
     * are touched; Stop calls the answer handle. The run is stored with
     * engine SERVER and never appended to a HOPA conversation.
     */
    private suspend fun runServerAsk(
        goal: String,
        target: String,
        targetLabel: String,
        pinned: Boolean,
        port: HostAnswerPort,
    ) {
        val conversation = deps.createConversation()
        val started = System.currentTimeMillis()
        deps.appendMessage(
            conversation.id,
            ChatMessage(
                id = "m-$started-" + UUID.randomUUID().toString().take(6),
                role = "user",
                text = goal,
                timestamp = started,
            ),
        )
        val result = CompletableDeferred<ServerResult>()
        serverResult = result
        val wantsScreenText = port.wantsScreenText()
        val screenText = if (wantsScreenText) {
            deps.screenTextReader?.read(targetLabel.takeIf { it.isNotBlank() })
        } else {
            null
        }
        val screenIncluded = wantsScreenText && screenText != null
        val accumulated = StringBuilder()
        controller.onProgress(texts.askingServer())
        val sink = object : AnswerSink {
            override fun onDelta(text: String) {
                if (result.isCompleted) return
                val current = accumulated.toString()
                if (text.length >= current.length && text.startsWith(current)) {
                    accumulated.setLength(0)
                    accumulated.append(text)
                } else {
                    accumulated.append(text)
                }
                controller.onProgress(accumulated.toString().ifBlank { texts.askingServer() })
            }

            override fun onDone(fullText: String) {
                if (result.isCompleted) return
                result.complete(ServerResult.Done(fullText))
            }

            override fun onNeedsHost(reason: String) {
                if (result.isCompleted) return
                result.complete(ServerResult.NeedsHost(reason))
            }

            override fun onError(kind: AnswerError) {
                if (result.isCompleted) return
                result.complete(ServerResult.Error(kind))
            }
        }
        val handle = port.ask(
            question = goal,
            appLabel = targetLabel.takeIf { it.isNotBlank() },
            screenText = screenText,
            sink = sink,
        )
        answerHandle = handle
        val outcome = result.await()
        answerHandle = null
        val packageName = if (pinned) target else null
        val label = targetLabel.takeIf { it.isNotBlank() }
        when (outcome) {
            is ServerResult.Done -> {
                val answer = serverAnswer(outcome.text, screenIncluded, goal)
                deps.appendMessage(
                    conversation.id,
                    ChatMessage(
                        id = "m-${System.currentTimeMillis()}-" + UUID.randomUUID().toString().take(6),
                        role = "assistant",
                        text = answer,
                        timestamp = System.currentTimeMillis(),
                    ),
                )
                deps.finishRun(
                    conversation.id,
                    RunLane.ASK,
                    packageName,
                    label,
                    RunEngine.SERVER,
                    RunOutcome.DONE,
                )
                Speakable.of(answer, texts)?.let { text -> deps.speak(text) }
                controller.onResult(answer, conversation.id)
            }
            is ServerResult.NeedsHost -> {
                val answer = texts.serverNeedsHost()
                deps.appendMessage(
                    conversation.id,
                    ChatMessage(
                        id = "m-${System.currentTimeMillis()}-" + UUID.randomUUID().toString().take(6),
                        role = "assistant",
                        text = answer,
                        timestamp = System.currentTimeMillis(),
                    ),
                )
                deps.finishRun(
                    conversation.id,
                    RunLane.ASK,
                    packageName,
                    label,
                    RunEngine.SERVER,
                    RunOutcome.NEEDS_HOST,
                )
                controller.onResult(answer, conversation.id)
            }
            is ServerResult.Error -> {
                val stopped = outcome.kind == AnswerError.STOPPED
                deps.finishRun(
                    conversation.id,
                    RunLane.ASK,
                    packageName,
                    label,
                    RunEngine.SERVER,
                    if (stopped) RunOutcome.STOPPED else RunOutcome.FAILED,
                )
                if (stopped) {
                    if (controller.state.value !is EntryState.Result) {
                        controller.onResult(texts.stopped, conversation.id)
                    }
                } else {
                    controller.onResult(serverErrorText(outcome.kind), conversation.id)
                }
            }
            ServerResult.Stopped -> {
                deps.finishRun(
                    conversation.id,
                    RunLane.ASK,
                    packageName,
                    label,
                    RunEngine.SERVER,
                    RunOutcome.STOPPED,
                )
                if (controller.state.value !is EntryState.Result) {
                    controller.onResult(texts.stopped, conversation.id)
                }
            }
        }
    }

    private fun serverAnswer(fullText: String, screenIncluded: Boolean, goal: String): String {
        val parts = mutableListOf<String>()
        fullText.trim().takeIf { it.isNotEmpty() }?.let { parts += it }
        parts += texts.serverAnswered()
        if (screenIncluded) parts += texts.serverScreenSent
        if (asksForTaps(goal)) parts += texts.serverSetupHint()
        return parts.joinToString("\n\n")
    }

    private fun serverErrorText(kind: AnswerError): String = when (kind) {
        AnswerError.UNREACHABLE -> texts.serverUnreachable()
        AnswerError.SIGN_IN_REQUIRED -> texts.serverSignIn()
        AnswerError.REFUSED -> texts.serverRefused()
        AnswerError.STOPPED -> texts.stopped
    }

    private fun asksForTaps(goal: String): Boolean {
        val text = goal.lowercase()
        return TAP_PHRASES.any { text.contains(it) }
    }

    private fun mapTitle(request: ApprovalRequest): String = request.title

    private fun mapDetail(request: ApprovalRequest): String =
        listOf(request.body, request.amount, request.merchant, request.consequence)
            .filter { it.isNotBlank() }
            .joinToString(texts.detailSeparator)
            .take(300)

    private fun isPayment(request: ApprovalRequest): Boolean =
        request.isPayment || request.action.kind in PAYMENT_KINDS

    private suspend fun receiptModel(settings: AppSettings): String =
        if (settings.provider.equals("on-device", ignoreCase = true)) {
            runCatching { deps.onDeviceModelName() }.getOrDefault("on-device")
        } else {
            listOf(settings.provider, settings.model).filter { it.isNotBlank() }.joinToString("/")
        }

    private sealed interface ServerResult {
        data class Done(val text: String) : ServerResult
        data class NeedsHost(val reason: String) : ServerResult
        data class Error(val kind: AnswerError) : ServerResult
        data object Stopped : ServerResult
    }

    private companion object {
        const val BUDGET_MILLIS = 170_000L
        const val WATCHDOG_MILLIS = 175_000L
        val PAYMENT_KINDS = setOf(
            "payment.pay",
            "payment.confirm",
            "payment.checkout",
            "payment.enterCard",
            "payment.authorize",
        )
        val TAP_PHRASES = listOf(
            "turn on",
            "turn off",
            "open ",
            "set ",
            "change ",
            "enable",
            "disable",
            "tap",
            "click",
            "send",
            "call",
            "search for",
            "install",
            "uninstall",
            "book ",
            "order",
            "buy",
            "pay",
        )
    }
}
