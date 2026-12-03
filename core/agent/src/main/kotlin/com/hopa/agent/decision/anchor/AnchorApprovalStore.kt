package com.hopa.agent.decision.anchor

import java.util.concurrent.atomic.AtomicReference

/**
 * The pending [AnchorApproval] a person's answer resumes. The policy stores it
 * when it asks; the person's next turn answers with one of the options
 * ("Yes"/"No"), and a fresh policy instance resumes from this record - only
 * for the exact screen the person reviewed, and only once. The store outlives
 * one turn, so the runner owns one per run source.
 */
class AnchorApprovalStore {
    private val pending = AtomicReference<AnchorApproval?>()

    /** The option words the policy offers and the store recognizes. */
    val options = listOf("Yes", "No")

    /** Offer the next question's answer; a stale pending is replaced. */
    fun offer(value: AnchorApproval) {
        pending.set(value)
    }

    /** The pending approval this answer resolves, without consuming it. */
    fun peek(answer: String): AnchorApproval? = pending.get()?.takeIf { answer.matchesOption() }

    /**
     * Consume the pending approval for [answer] exactly once. Returns null when
     * no pending approval matches the answer, or when another turn already
     * consumed it - so the same draft can never be sent twice.
     */
    fun take(answer: String): AnchorApproval? {
        val current = pending.get() ?: return null
        if (!answer.matchesOption()) return null
        return if (pending.compareAndSet(current, null)) current else null
    }

    private fun String.matchesOption(): Boolean = trim().lowercase() in setOf("yes", "no")
}
