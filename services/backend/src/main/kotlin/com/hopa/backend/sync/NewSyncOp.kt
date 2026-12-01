package com.hopa.backend.sync

/**
 * What a device pushes: an op id it chose, one of the two op kinds, the thread
 * (and, for a turn, the turn) it writes, the sealed body and the author's clock
 * reading. The actor and the seq are the server's to fill in.
 */
class NewSyncOp(
    val opId: String,
    val kind: String,
    val threadId: String,
    val turnId: String?,
    val body: ByteArray,
    val clientAt: Long,
)
