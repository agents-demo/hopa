package com.hopa.feature.execution

/**
 * Copy for the "Floating button" row. The mascot is an accessibility overlay,
 * so with screen access off the switch can say "on" and still draw nothing.
 * Keep the saved preference, but block the switch and say why.
 */
data class FloatingRowState(
    val enabled: Boolean,
    val subtitle: String,
) {
    companion object {
        fun of(phoneAccess: Boolean, hidden: Boolean): FloatingRowState = when {
            !phoneAccess && hidden -> FloatingRowState(
                enabled = false,
                subtitle = "Hidden. Screen access is off.",
            )

            !phoneAccess -> FloatingRowState(
                enabled = false,
                subtitle = "On. Turn on screen access to see it.",
            )

            hidden -> FloatingRowState(
                enabled = true,
                subtitle = "Hidden. Turn it on to show HOPA over other apps.",
            )

            else -> FloatingRowState(
                enabled = true,
                subtitle = "Show HOPA's button over other apps.",
            )
        }
    }
}
