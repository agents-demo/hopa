package com.hopa.backend.sync.client

/** One page of the caller's op log after a cursor. */
data class PullAnswer(
    val ops: List<RemoteSyncOp>,
    val hasMore: Boolean,
    val head: Long,
)
