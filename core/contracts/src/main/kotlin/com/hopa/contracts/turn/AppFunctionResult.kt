package com.hopa.contracts.turn

/**
 * One typed app call that ran in this turn: which app and function, whether it
 * returned, and the payload the app produced (capped for the card).
 */
data class AppFunctionResult(
    val app: String,
    val function: String,
    val status: String,
    val payload: String = "",
)
