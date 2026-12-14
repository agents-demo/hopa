package com.hopa.embed

import com.hopa.approval.ApprovalOutcome
import com.hopa.approval.UiApprovalGateway
import com.hopa.contracts.approval.ApprovalRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Mirrors UiApprovalGateway's open question as a contract [ApprovalView].
 *
 * It only forwards answers; the gateway alone decides. When the question leaves
 * the flow, the close label comes from the gateway's own [ApprovalOutcome], so
 * an answer racing the deadline cannot be reported as allowed when it was not.
 * The remember flag is accepted only when the view offers it; feature 002 has
 * no trusted-app write path for approvals, so it never weakens the payment gate.
 */
internal class ApprovalBridge(
    private val gateway: UiApprovalGateway,
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long,
    private val currentTurnId: () -> String?,
    private val onOpen: (String, ApprovalView) -> Unit,
    private val onClosed: (String, String, String) -> Unit,
) {
    private class Open(
        val request: ApprovalRequest,
        val requestId: String,
        val turnId: String,
        val view: ApprovalView,
        val expiresAt: Long,
    )

    private val lock = Any()
    private var open: Open? = null
    private var nextId = 0L

    fun start() {
        // Unconfined makes the close run inline when the gateway clears its
        // question in finally, before the turn continues to onDone.
        scope.launch(Dispatchers.Unconfined) {
            gateway.question.collect { question -> onQuestion(question?.request) }
        }
    }

    private fun onQuestion(request: ApprovalRequest?) {
        if (request == null) {
            val closed = synchronized(lock) {
                val current = open ?: return
                open = null
                current
            }
            val resolution = gateway.lastResolution
                ?.takeIf { it.request == closed.request }
            val outcome = when (resolution?.outcome) {
                ApprovalOutcome.ALLOWED -> "allowed"
                ApprovalOutcome.DENIED -> "denied"
                ApprovalOutcome.EXPIRED -> "expired"
                null -> if (nowMillis() >= closed.expiresAt) "expired" else "denied"
            }
            onClosed(closed.turnId, closed.requestId, outcome)
            return
        }
        val opened = synchronized(lock) {
            if (open != null) return
            nextId += 1
            val requestId = "req-$nextId"
            val turnId = currentTurnId().orEmpty()
            val expiresAt = nowMillis() + gateway.currentTimeoutMillis()
            val view = ApprovalView(
                requestId = requestId,
                turnId = turnId,
                title = request.title,
                body = request.body,
                amount = request.amount,
                merchant = request.merchant,
                consequence = request.consequence,
                isPayment = request.isPayment,
                allowRemember = !request.isPayment && request.rememberPackage != null,
                expiresAt = expiresAt,
            )
            Open(request, requestId, turnId, view, expiresAt).also { open = it }
        }
        onOpen(opened.turnId, opened.view)
    }

    fun answer(requestId: String, allow: Boolean, remember: Boolean): Boolean {
        val current = synchronized(lock) {
            val opened = open ?: return false
            if (opened.requestId != requestId) return false
            if (nowMillis() >= opened.expiresAt) return false
            opened
        }
        // remember is accepted only where the view allows it; feature 002 has
        // no trusted-app write for approvals, so it never changes the gate.
        if (remember && current.view.allowRemember) {
            // Validated and ignored: no security behaviour is invented here.
        }
        return gateway.resolve(allow)
    }
}
