package com.hopa.backend.sync.client

/** The server's answer to one op of a push. [seq] is stable for a duplicate. */
data class PushAck(
    val opId: String,
    val seq: Long,
    val duplicate: Boolean,
)

/** The answer to a push: the household head after it and one ack per op. */
data class PushAnswer(
    val head: Long,
    val accepted: List<PushAck>,
)
