package com.hopa.embed.overlay

/** Everything the host's settings and plugin need to know about the entry. */
data class FloatingStatus(
    val enabled: Boolean,
    val serviceConnected: Boolean,
    val shown: Boolean,
    val running: Boolean,
    val microphone: MicState,
)
