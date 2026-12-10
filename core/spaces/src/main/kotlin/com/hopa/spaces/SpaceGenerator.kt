package com.hopa.spaces

/** The visible steps of one build. The model call dominates the first step. */
enum class SpaceStage {
    GENERATING,
    REPAIRING,
    VALIDATING,
    SAVING,
}

/** The one seam between the app's model and the Spaces feature. */
interface SpaceGenerator {
    /**
     * [intent] is what the person asked for. `null` means "decide from the
     * description"; a concrete value switches the whole prompt, so a tool is
     * never built with score, timer and upgrades.
     */
    suspend fun generate(prompt: String, intent: SpaceKind? = null, onStage: (SpaceStage) -> Unit = {}): SpaceDraft
}
