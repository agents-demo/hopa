package com.hopa.spaces

/** The one seam between the app's model and the Spaces feature. */
interface SpaceGenerator {
    suspend fun generate(prompt: String): SpaceDraft
}
