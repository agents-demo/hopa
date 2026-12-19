package com.hopa.embed.overlay

/** One card-visible message of a floating run, without keys or screenshots. */
data class FloatingMessage(
    val fromUser: Boolean,
    val text: String,
    val at: Long,
)
