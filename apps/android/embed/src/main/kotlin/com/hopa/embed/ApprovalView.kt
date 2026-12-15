package com.hopa.embed

/** One approval question as the host sees it; never carries a model key. */
data class ApprovalView(
    val requestId: String,
    val turnId: String,
    val title: String,
    val body: String,
    val amount: String,
    val merchant: String,
    val consequence: String,
    val isPayment: Boolean,
    val allowRemember: Boolean,
    val expiresAt: Long,
)
