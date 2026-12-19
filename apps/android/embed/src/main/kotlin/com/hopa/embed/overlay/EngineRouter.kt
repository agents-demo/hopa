package com.hopa.embed.overlay

/**
 * The one place that chooses HOPA or the host's server agent:
 * PHONE -> HOPA; SERVER and HOPA ready -> HOPA; SERVER and HOPA not ready and
 * a host answer port -> the port; Guide always HOPA and unavailable without it.
 */
class EngineRouter(
    private val route: () -> AgentRoute,
    private val hopaReady: () -> Boolean,
    private val hostAnswer: () -> HostAnswerPort?,
) {
    fun ask(): EngineRoute {
        if (route() == AgentRoute.PHONE) return EngineRoute.Phone
        if (hopaReady()) return EngineRoute.Phone
        val port = hostAnswer() ?: return EngineRoute.Phone
        return EngineRoute.Host(port)
    }

    fun guide(): EngineRoute =
        if (hopaReady()) EngineRoute.Phone else EngineRoute.GuideUnavailable

    fun guideAvailable(): Boolean = hopaReady()
}
