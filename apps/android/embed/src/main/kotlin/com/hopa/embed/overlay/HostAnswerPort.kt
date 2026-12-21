package com.hopa.embed.overlay

/**
 * The host's server agent. The overlay only calls it for an Ask when the host
 * chose [AgentRoute.SERVER] and HOPA is not ready on this phone. It never taps.
 */
interface HostAnswerPort {
    /** Whether the user lets screen text go to the server (Settings, on by default). */
    fun wantsScreenText(): Boolean

    /** Asks the server agent; screenText is null when not wanted or not readable. */
    fun ask(question: String, appLabel: String?, screenText: String?, sink: AnswerSink): AnswerHandle
}
