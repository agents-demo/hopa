package com.hopa.agent.action

import com.hopa.contracts.wire.Action
import java.net.URLEncoder

/**
 * A navigation goal gets a real Maps directions link. The model may guess an
 * app scheme such as `google.navigation:` that the link rule refuses; the
 * destination is already in the goal, so the client builds the https link
 * instead of asking the person to repeat it.
 */
object MapsLink {
    private val DESTINATION = Regex(
        """\b(?:navigate|directions?|route|drive)\s+to\s+(.+)$""",
        RegexOption.IGNORE_CASE,
    )

    fun rewrite(action: Action, goal: String): Action {
        if (action.kind != "system.openLink") {
            return action
        }
        val destination = destination(goal) ?: return action
        val url = (action.url ?: action.text.orEmpty()).trim()
        if (url.startsWith("https://", true) || url.startsWith("http://", true)) {
            return action
        }
        return action.copy(url = directions(destination))
    }

    /** The place after "navigate/directions/route/drive to", or null. */
    fun destination(goal: String): String? = DESTINATION.find(goal)
        ?.groupValues
        ?.get(1)
        ?.trim()
        ?.trimEnd('.', ',')
        ?.takeIf { it.isNotBlank() }

    private fun directions(destination: String): String {
        val encoded = URLEncoder.encode(destination, "UTF-8")
        return "https://www.google.com/maps/dir/?api=1&destination=$encoded"
    }
}
