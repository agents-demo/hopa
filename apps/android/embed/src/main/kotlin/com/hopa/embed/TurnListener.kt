package com.hopa.embed

/** One turn's callbacks. Every callback arrives on the main thread. */
interface TurnListener {
    fun onProgress(turnId: String, line: String)

    fun onApproval(turnId: String, approval: ApprovalView)

    /** [outcome] is exactly "allowed", "denied" or "expired". */
    fun onApprovalClosed(turnId: String, requestId: String, outcome: String)

    fun onDone(turnId: String, summary: TurnSummary)
}
