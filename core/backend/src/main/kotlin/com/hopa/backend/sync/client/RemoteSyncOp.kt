package com.hopa.backend.sync.client

/**
 * One op as the server stores it and hands it back. [ciphertext] is still
 * sealed; only [SyncCodec.open] sees plaintext.
 *
 * [kind] is null when this build does not know the op's wire kind, so an old
 * client can skip a newer client's op instead of failing the whole pull.
 *
 * Equality and hashing use [seq] only: two views of the same log position are
 * the same op, and [ciphertext] is a `ByteArray` (whose identity equality would
 * otherwise surprise callers).
 */
class RemoteSyncOp(
    val seq: Long,
    val opId: String,
    val kind: SyncKind?,
    val threadId: String,
    val turnId: String?,
    val fromDevice: String,
    val memberId: String,
    val clientAt: Long,
    val at: String,
    val ciphertext: ByteArray,
) {
    override fun equals(other: Any?): Boolean = other is RemoteSyncOp && other.seq == seq

    override fun hashCode(): Int = seq.hashCode()

    override fun toString(): String = "RemoteSyncOp(seq=$seq, opId=$opId, kind=$kind)"
}
