package com.hopa.catalog.routing

/**
 * What the router decided for one goal.
 *
 * [target] is null when nothing fit or when [choices] holds two installed apps
 * that fit equally: the person has to pick. [reason] is the one line the model
 * may say before the first action, and it is empty when there is nothing useful
 * to say (for example, the goal named the app itself).
 */
data class RouteMatch(
    val target: RouteTarget?,
    val score: Int,
    val term: String,
    val reason: String = "",
    val choices: List<RouteTarget> = emptyList(),
    val preferred: Boolean = false,
) {
    /** True when two or more launchable targets fit and none was chosen. */
    val needsChoice: Boolean get() = target == null && choices.size > 1
}
