package com.hopa.backend.sync

/**
 * What one pushed op got: the seq it is stored at, and whether the server had
 * already stored it (a replay is acked with its first seq and writes nothing).
 */
data class SyncAck(val opId: String, val seq: Long, val duplicate: Boolean)
