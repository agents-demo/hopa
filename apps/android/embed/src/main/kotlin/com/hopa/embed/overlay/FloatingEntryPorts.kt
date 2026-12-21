package com.hopa.embed.overlay

/**
 * The narrow host seam for the floating entry. The overlay owns its views and
 * run loop; the host owns its own chat, voice, agent toggle and server agent.
 */
interface FloatingEntryPorts {
    /** Opens the host's chat on a run; false when the host cannot open it. */
    fun openChat(runId: String): Boolean

    /** v4: read at the start of every Ask; the host's Agent toggle. */
    fun agentRoute(): AgentRoute

    /** v4: null in HOPA. Used only when agentRoute() == SERVER and HOPA is not ready. */
    val hostAnswer: HostAnswerPort?

    /** Reads an answer aloud when the host has speech output. */
    fun speak(text: String): Boolean

    /** Runs the host's microphone permission flow and reports the answer. */
    fun requestMicrophone(done: (granted: Boolean) -> Unit)

    /** Reports state changes so the host's settings and plugin can refresh. */
    fun onStateChanged(status: FloatingStatus)
}
