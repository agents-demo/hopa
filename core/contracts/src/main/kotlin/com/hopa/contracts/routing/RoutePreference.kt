package com.hopa.contracts.routing

/**
 * One app the person already used for a task family, as the router sees it.
 *
 * The app is a package name on Android and a launch id on another client. The
 * router only uses it to break a tie between apps that already fit the task; it
 * never turns an unrelated app into a candidate.
 */
data class RoutePreference(
    val task: String,
    val packageName: String,
    val count: Int = 1,
    val lastUsed: Long = 0,
)
