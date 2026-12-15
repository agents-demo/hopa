package com.hopa.app.overlay

import com.hopa.agent.turn.TurnRequest
import com.hopa.app.service.RunStopText
import com.hopa.capabilities.accessibility.overlay.EntryController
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
) {
    /** Set by the installer once the controller exists; the runner only reports through it. */
    lateinit var controller: EntryController

    fun ask(goal: String) {
        scope.launch { runAsk(goal) }
    }

    fun stop() {
        deps.cancelGate()
    }

    fun resolveApproval(allow: Boolean) {
        deps.resolveApproval(allow)
    }

    /**
     * The result card's way back into the chat. The id is persisted before the
     * activity starts, so a cold start still lands on the same thread.
     */
    fun openChat(conversationId: String, onOpened: (Boolean) -> Unit) {
        scope.launch { onOpened(deps.openChat(conversationId)) }
    }

    private suspend fun runAsk(goal: String) {
        val target = deps.targetPackage().trim()
        val pinned = EntryTarget.isPinned(target, deps.ownPackage, deps.homePackage())
        if (!deps.claimGate(goal, RunSource.OVERLAY)) {
            controller.onResult(BUSY_TEXT)
            return
        }
        var collector: Job? = null
        try {
            val targetLabel = if (pinned) deps.appLabel(target) else ""
            val conversation = deps.createConversation()
            val settings = deps.settings()
            deps.useGate(settings.trustedApps.toList())
            deps.useDecisions(settings.decisionMode, settings.shadowDecisions)
            // A person reading an approval, or a slow local model, needs longer
            // than the two-minute default; the service must announce that.
            deps.setApprovalTimeout(OVERLAY_APPROVAL_TIMEOUT_MILLIS)
            deps.startRunService(WATCHDOG_MILLIS, RunStopText.forBudget(WATCHDOG_MILLIS))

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
                controller.onResult("You left $targetLabel, so I stopped.")
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                controller.onResult(
                    error.message?.takeIf { it.isNotBlank() } ?: FAILED_TEXT,
                )
                return
            }

            // A plan the person must approve (an outward scenario chain) cannot
            // be approved on the floating card: point to the chat instead of
            // showing an empty answer. Nothing ran.
            val planPending = outcome.source == com.hopa.agent.turn.TurnSource.PLAN
            val answer = if (planPending) {
                PLAN_NEEDS_APPROVAL_TEXT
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
            // A stop tapped mid-run is the person's last word: keep the
            // conversation and history, but leave the card on "Stopped." and
            // stay silent instead of reading the turn's own answer over it.
            // Leaving the target app outranks that: the guard already cancelled
            // the gate, so the loop returned "Stopped." but the person needs the
            // real reason, still without a voice reading either sentence.
            when {
                leftTarget.get() -> controller.onResult("You left $targetLabel, so I stopped.")
                deps.isCancelled() -> controller.onResult(EntryController.STOPPED_TEXT)
                else -> {
                    Speakable.of(answer)?.let { text -> deps.speak(text) }
                    controller.onResult(answer, conversation.id)
                }
            }
        } finally {
            collector?.cancel()
            deps.stopRunService()
            // Restore the shared gateway deadline before the gate frees, so a
            // following run (chat or remote) never inherits the raised timeout.
            deps.setApprovalTimeout(DEFAULT_APPROVAL_TIMEOUT_MILLIS)
            deps.finishGate()
            controller.onApprovalClosed()
        }
    }

    private fun mapTitle(request: ApprovalRequest): String = request.title

    private fun mapDetail(request: ApprovalRequest): String =
        listOf(request.body, request.amount, request.merchant, request.consequence)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
            .take(300)

    private fun isPayment(request: ApprovalRequest): Boolean =
        request.isPayment || request.action.kind in PAYMENT_KINDS

    private suspend fun receiptModel(settings: AppSettings): String =
        if (settings.provider.equals("on-device", ignoreCase = true)) {
            runCatching { deps.onDeviceModelName() }.getOrDefault("on-device")
        } else {
            listOf(settings.provider, settings.model).filter { it.isNotBlank() }.joinToString("/")
        }

    private companion object {
        const val BUDGET_MILLIS = 170_000L
        const val WATCHDOG_MILLIS = 175_000L
        const val OVERLAY_APPROVAL_TIMEOUT_MILLIS = 150_000L
        const val DEFAULT_APPROVAL_TIMEOUT_MILLIS = 120_000L
        const val BUSY_TEXT = "HOPA is busy right now. Finish the other task first."
        const val FAILED_TEXT = "Something went wrong. Try again."
        const val PLAN_NEEDS_APPROVAL_TEXT =
            "This plan needs your approval before anything runs. Open the chat to review it."
        val PAYMENT_KINDS = setOf(
            "payment.pay",
            "payment.confirm",
            "payment.checkout",
            "payment.enterCard",
            "payment.authorize",
        )
    }
}
