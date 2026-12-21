package com.hopa.embed.overlay

/** A stored floating run: its summary plus the messages its card showed. */
data class FloatingRun(
    val summary: FloatingRunSummary,
    val messages: List<FloatingMessage>,
)
