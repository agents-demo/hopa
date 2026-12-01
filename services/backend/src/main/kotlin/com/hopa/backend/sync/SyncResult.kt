package com.hopa.backend.sync

import com.hopa.backend.protocol.GatewayError

/** A sync call's answer: a value, or a stable error code the client acts on. */
sealed interface SyncResult<out T> {
    data class Ok<T>(val value: T) : SyncResult<T>

    data class Failed(val error: GatewayError) : SyncResult<Nothing>
}
