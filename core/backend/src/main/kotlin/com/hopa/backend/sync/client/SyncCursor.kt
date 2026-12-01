package com.hopa.backend.sync.client

/** Where this device stores the seq it has applied up to. */
interface SyncCursor {
    fun read(): Long

    fun write(seq: Long)
}
