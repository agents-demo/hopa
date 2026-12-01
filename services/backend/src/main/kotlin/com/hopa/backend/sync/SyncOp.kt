package com.hopa.backend.sync

/**
 * One stored op: the server-assigned [seq], the client ids it names, the
 * attested actor and the ciphertext the server never read.
 *
 * [createdAt] is the server's time (millis), the only clock the merge trusts;
 * [clientAt] is the author's, kept for display and advisory ordering.
 */
class SyncOp(
    val seq: Long,
    val opId: String,
    val kind: String,
    val threadId: String,
    val turnId: String?,
    val fromDevice: String,
    val memberId: String,
    val body: ByteArray,
    val clientAt: Long,
    val createdAt: Long,
)
