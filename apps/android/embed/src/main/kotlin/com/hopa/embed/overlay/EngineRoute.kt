package com.hopa.embed.overlay

/** Where an Ask or Guide runs (contract guarantee 5, FR-610). */
sealed interface EngineRoute {
    data object Phone : EngineRoute

    data class Host(val port: HostAnswerPort) : EngineRoute

    data object GuideUnavailable : EngineRoute
}
