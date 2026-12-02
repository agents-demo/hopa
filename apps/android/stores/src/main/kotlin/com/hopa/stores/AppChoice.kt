package com.hopa.stores

import kotlinx.serialization.Serializable

/**
 * One remembered app choice: the task family and the app that was used for it.
 * Counts and the last use make the memory visible and keep it honest.
 */
@Serializable
data class AppChoice(
    val task: String,
    val packageName: String,
    val count: Int = 1,
    val lastUsed: Long = 0,
)
