package com.hopa.embed

import com.hopa.contracts.approval.ApprovalGateway
import com.hopa.contracts.approval.ApprovalRequest

/**
 * The sender label and waiting hook for the one remote run using the shared
 * engine. The run gate already keeps chat turns and remote runs apart; this
 * holder lets the container's approval gateway tell the two apart without
 * changing local turn titles.
 */
class RemoteRunContext {
    internal data class Active(
        val taskId: String,
        val senderName: String,
        val onWaitingApproval: suspend () -> Unit,
    )

    @Volatile
    private var active: Active? = null

    internal fun current(): Active? = active

    internal suspend fun <T> withActive(next: Active?, block: suspend () -> T): T {
        val previous = active
        active = next
        return try {
            block()
        } finally {
            active = previous
        }
    }
}

/**
 * Approval gateway decorator for the embedded engine (003 FR-013, contract
 * rule 3): while a remote task runs, the card title names the sender and the
 * host hears `waiting_approval`; local chat turns pass straight through with
 * their own title and no event.
 */
class RemoteTaskApprovalGateway(
    private val delegate: ApprovalGateway,
    private val context: RemoteRunContext = RemoteRunContext(),
) : ApprovalGateway {
    override suspend fun approve(request: ApprovalRequest): Boolean {
        val active = context.current() ?: return delegate.approve(request)
        val titled = request.copy(title = remoteApprovalTitle(request.title, active.senderName))
        active.onWaitingApproval()
        return delegate.approve(titled)
    }
}

internal fun remoteApprovalTitle(title: String, senderName: String): String {
    val sender = senderName.trim().replace(WHITESPACE, " ").take(MAX_SENDER_CHARS)
    val base = title.trim()
    if (sender.isEmpty()) return base
    return if (base.isEmpty()) "Approval from $sender" else "$base · from $sender"
}

private val WHITESPACE = Regex("\\s+")
private const val MAX_SENDER_CHARS = 80
