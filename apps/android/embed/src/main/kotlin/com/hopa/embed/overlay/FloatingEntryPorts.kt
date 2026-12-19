package com.hopa.embed.overlay

/**
 * The narrow host seam for the floating entry. The overlay owns its views and
 * run loop; the host owns its own chat, voice and microphone flow.
 */
interface FloatingEntryPorts {
    /** Opens the host's chat on a run; false when the host cannot open it. */
    fun openChat(runId: String): Boolean

    /** Reads an answer aloud when the host has speech output. */
    fun speak(text: String): Boolean

    /** Runs the host's microphone permission flow and reports the answer. */
    fun requestMicrophone(done: (granted: Boolean) -> Unit)
}
