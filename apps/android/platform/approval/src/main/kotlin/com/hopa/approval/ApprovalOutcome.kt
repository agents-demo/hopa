package com.hopa.approval

/** What actually closed an approval question, decided by [UiApprovalGateway]. */
enum class ApprovalOutcome {
    ALLOWED,
    DENIED,
    EXPIRED,
}
