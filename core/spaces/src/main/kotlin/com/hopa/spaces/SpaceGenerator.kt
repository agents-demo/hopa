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
    suspend fun generate(prompt: String, onStage: (SpaceStage) -> Unit = {}): SpaceDraft
}
