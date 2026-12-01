package com.hopa.backend.sync.client

/**
 * One op ready for the wire: [ct] is standard base64 of
 * `PayloadCipher.seal(contentKey, payload)`.
 */
data class SealedOp(
    val opId: String,
    val kind: SyncKind,
    val threadId: String,
    val turnId: String?,
    val ct: String,
    val clientAt: Long,
)
