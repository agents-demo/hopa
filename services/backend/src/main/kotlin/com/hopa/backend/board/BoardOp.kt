package com.hopa.backend.board

/**
 * One stored op: the server-assigned [seq], the attested actor and the ciphertext.
 * [actorPermissions] is the author's permission set when the op was appended,
 * sorted (ADR-0033 Amendment 3): clients check the author's rights against it.
 */
class BoardOp(
    val seq: Long,
    val scope: String,
    val opId: String,
    val fromDevice: String,
    val memberId: String,
    val keyEpoch: Int,
    val body: ByteArray,
    val createdAt: Long,
    val actorPermissions: List<String> = emptyList(),
)
