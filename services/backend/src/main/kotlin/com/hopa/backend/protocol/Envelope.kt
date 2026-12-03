package com.hopa.backend.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * One frame on the gateway WebSocket, and the same shape in a queue row.
 *
 * [groupId] optionally names the group a frame belongs to. Absent means the
 * caller's default group, the group the access token resolves to, so every
 * week 1-3 frame keeps its meaning. A named group is checked against the
 * caller's membership before any handler runs; the server never infers a
 * group from `to` or the body. Unknown fields are ignored by the codec and
 * never re-emitted.
 */
@Serializable
data class Envelope(
    val v: Int = 1,
    val id: String,
    val type: String,
    val ts: Long,
    val trace: String? = null,
    @SerialName("from") val from: String? = null,
    val to: String? = null,
    val task: String? = null,
    val groupId: String? = null,
    val body: JsonObject = JsonObject(emptyMap()),
)

/** A stable, user-facing failure. The UI never parses the message text. */
data class GatewayError(
    val code: String,
    val message: String,
    val retryable: Boolean = false,
)

sealed interface DecodeResult {
    data class Ok(val envelope: Envelope) : DecodeResult

    data class Failed(val error: GatewayError) : DecodeResult
}
