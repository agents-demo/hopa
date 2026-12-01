package com.hopa.backend.sync

/**
 * One pull: the ops after the client's cursor, whether more follow the last one,
 * and the household head so the client knows how far it has read.
 */
data class SyncPage(val ops: List<SyncOp>, val hasMore: Boolean, val head: Long)
