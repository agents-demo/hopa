package com.hopa.feature.execution

/**
 * Copy for the "Floating button" row. The mascot is an accessibility overlay,
 * so with screen access off the switch can say "on" and still draw nothing.
 * Keep the saved preference, but replace the dead switch with an action that
 * takes the person to the system toggle.
 */
data class FloatingRowState(
    val enabled: Boolean,
    val subtitle: String,
    /** The label of the replacement action, or null while the switch works. */
    val action: String?,
) {
    companion object {
        fun of(phoneAccess: Boolean, hidden: Boolean): FloatingRowState = when {
            !phoneAccess -> FloatingRowState(
                enabled = false,
                subtitle = if (hidden) {
                    "Off. Android needs HOPA's accessibility service."
                } else {
                    "On, but Android needs HOPA's accessibility service."
                },
                action = "Turn on",
            )

            hidden -> FloatingRowState(
                enabled = true,
                subtitle = "Hidden. Turn it on to show HOPA over other apps.",
                action = null,
            )

            else -> FloatingRowState(
                enabled = true,
                subtitle = "Show HOPA's button over other apps.",
                action = null,
            )
        }
    }
}
