package com.hopa.agent.recipe

import com.hopa.contracts.wire.Action

/**
 * A goal, the actions that satisfied it once, and what each action acted on.
 *
 * A ref (`e21`) is a position in one tree; [anchors] holds the text/description/id
 * of the control each step touched, so a replay can find the same control after
 * the tree has been redrawn. A step without an anchor is positional and must not
 * be replayed.
 *
 * [screenHash] and [endHash] are the trees the run started and ended on. They are
 * kept as evidence; the anchors, not the hashes, are what a replay trusts,
 * because a framework window id changes between launches.
 */
data class Recipe(
    val goal: String,
    val steps: List<Action>,
    val at: Long,
    val anchors: List<String> = emptyList(),
    val screenHash: String = "",
    val endHash: String = "",
    /** What the run answered, so the list reads as one scenario, not taps. */
    val summary: String = "",
    /** One result per step: done, or the error it carried. */
    val results: List<String> = emptyList(),
    /** Package to versionName at the time the steps worked. */
    val versions: Map<String, String> = emptyMap(),
    /** 3 is the current line format; 2 is a line written before the extras. */
    val revision: Int = 3,
) {
    /** The app this recipe opens first; empty when it works on whatever is on screen. */
    val app: String = steps.firstOrNull { it.kind == "ui.launch" }?.app.orEmpty()

    fun anchorAt(index: Int): String = anchors.getOrElse(index) { "" }

    /**
     * True when every app the steps used is installed at the version that
     * worked. A changed version refuses the replay instead of guessing.
     */
    fun supports(installed: List<com.hopa.contracts.ports.InstalledApp>): Boolean =
        versions.all { (packageName, version) ->
            val app = installed.firstOrNull { it.packageName.equals(packageName, true) }
            app != null && (version.isBlank() || app.version.isBlank() || app.version == version)
        }

    /** Every step either names no ref, or records what its ref pointed at. */
    val replayable: Boolean = steps.indices.all { index ->
        steps[index].ref.isNullOrBlank() || anchorAt(index).isNotBlank()
    }
}
