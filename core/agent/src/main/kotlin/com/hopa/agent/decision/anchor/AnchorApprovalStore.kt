package com.hopa.agent.decision.anchor

import java.util.concurrent.atomic.AtomicReference

/**
 * The pending [AnchorApproval] a person's answer resumes. The policy stores it
 * when it asks; the person's next turn answers with one of the exact option
 * texts the question offered, and a fresh policy instance resumes from this
 * record - only for the exact screen the person reviewed, and only once
 * ([take] is atomic, so concurrent "yes" turns cannot both run the step).
 * A bare "Yes"/"No" typed elsewhere never matches, because the option strings
 * themselves carry the approval identity. The store outlives one turn, so the
 * runner owns one per run source.
 */
class AnchorApprovalStore {
    private val pending = AtomicReference<AnchorApproval?>()

    /** Offer the next question's answer; a stale pending is replaced. */
    fun offer(value: AnchorApproval) {
        pending.set(value)
    }

    /** The pending approval this answer resumes, without consuming it. */
    fun peek(answer: String): AnchorApproval? = pending.get()?.takeIf { it.matches(answer) }

    /**
     * Consume the pending approval for [answer] exactly once. Returns null when
     * no pending approval matches the answer, or when another turn already
     * consumed it - the caller must treat null as "already answered; nothing
     * to do", so the same draft can never be sent twice.
     */
    fun take(answer: String): AnchorApproval? {
        val current = pending.get() ?: return null
        if (!current.matches(answer)) return null
        return if (pending.compareAndSet(current, null)) current else null
    }

    private fun AnchorApproval.matches(answer: String): Boolean {
        val said = answer.trim()
        return said == yes || said == no
    }
}
