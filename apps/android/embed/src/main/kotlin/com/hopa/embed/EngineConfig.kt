package com.hopa.embed

/**
 * Turn options passed once to [HopaEngine.get].
 *
 * `planFirst` stays off in feature 002; a true value is accepted and ignored.
 * `cloudFallback` lets a turn use the API model when the configured model
 * cannot answer. The first call to [HopaEngine.get] in a process wins.
 */
data class EngineConfig(
    val planFirst: Boolean = false,
    val cloudFallback: Boolean = false,
)
