package com.hopa.approval

import com.hopa.contracts.approval.ApprovalRequest

/** The closed question's request, answer and authoritative outcome. */
data class ApprovalResolution(
    val request: ApprovalRequest,
    val answer: ApprovalAnswer,
    val outcome: ApprovalOutcome,
)
