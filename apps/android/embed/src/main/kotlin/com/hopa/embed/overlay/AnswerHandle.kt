package com.hopa.embed.overlay

/** One in-flight host answer; [stop] asks the host to cancel it. */
interface AnswerHandle {
    fun stop()
}
